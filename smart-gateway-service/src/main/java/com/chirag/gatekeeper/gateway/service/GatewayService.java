package com.chirag.gatekeeper.gateway.service;

import com.chirag.gatekeeper.gateway.dto.responseDto.GatewayErrorResponse;
import com.chirag.gatekeeper.gateway.dto.responseDto.GatewayRoute;
import com.chirag.gatekeeper.gateway.dto.responseDto.HeaderRule;
import com.chirag.gatekeeper.gateway.event.AccessEventFilter;
import com.chirag.gatekeeper.gateway.exception.GatewayPolicyException;
import com.chirag.gatekeeper.gateway.model.CompiledRoute;
import com.chirag.gatekeeper.gateway.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.PathContainer;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
public class GatewayService {

    private static final String CORRELATION_ID = AccessEventFilter.CORRELATION_HEADER;
    private static final List<String> CONNECTION_HEADERS = List.of(
            "Connection", "Keep-Alive", "Proxy-Authenticate", "Proxy-Authorization",
            "Proxy-Connection", "TE", "Trailer", "Transfer-Encoding", "Upgrade",
            "Host", "Content-Length", "Expect", "HTTP2-Settings");

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final IdempotencyService idempotencyService;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public GatewayService(RouteRegistry routeRegistry, ObjectMapper objectMapper,
                          RateLimitService rateLimitService, IdempotencyService idempotencyService) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitService = rateLimitService;
        this.idempotencyService = idempotencyService;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request, HttpServletResponse servletResponse) {
        String correlationId = (String) request.getAttribute(AccessEventFilter.CORRELATION);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }

        CompiledRoute matched = routeRegistry.find(request.getRequestURI()).orElse(null);
        if (matched == null) {
            request.setAttribute(AccessEventFilter.OUTCOME, "ROUTE_NOT_FOUND");
            return error(HttpStatus.NOT_FOUND, "No active route matches this request",
                    correlationId, new HttpHeaders());
        }

        GatewayRoute route = matched.getGatewayRoute();
        request.setAttribute(AccessEventFilter.ROUTE, route);
        HttpHeaders policyHeaders = new HttpHeaders();
        try {
            authorize(route, request);
            if (!route.getAllowedMethods().contains(request.getMethod())) {
                request.setAttribute(AccessEventFilter.OUTCOME, "METHOD_NOT_ALLOWED");
                policyHeaders.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));
                return error(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this route",
                        correlationId, policyHeaders);
            }

            RateLimitResult rateLimit = rateLimitService.check(route, request.getRemoteAddr());
            if (rateLimit.getLimit() > 0) {
                policyHeaders.set("X-RateLimit-Limit", String.valueOf(rateLimit.getLimit()));
                policyHeaders.set("X-RateLimit-Remaining", String.valueOf(rateLimit.getRemaining()));
            }
            if (!rateLimit.isAllowed()) {
                request.setAttribute(AccessEventFilter.OUTCOME, "RATE_LIMITED");
                policyHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimit.getRetryAfterSeconds()));
                return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded", correlationId, policyHeaders);
            }
            boolean protectedPost = route.isIdempotencyEnabled() && "POST".equals(request.getMethod());
            String key = protectedPost ? idempotencyService.requireKey(request) : null;
            byte[] body = request.getInputStream().readAllBytes();
            ResponseEntity<byte[]> response;
            if (protectedPost) {
                IdempotencyService.Attempt attempt = idempotencyService.begin(route, request, key, body);
                if (attempt.replay() != null) {
                    request.setAttribute(AccessEventFilter.REPLAY, true);
                    policyHeaders.set("Idempotency-Replayed", "true");
                    response = attempt.replay().toResponse();
                }
                else {
                    response = forward(request, matched, correlationId, body);
                    idempotencyService.finish(attempt, response);
                }
            }
            else {
                response = forward(request, matched, correlationId, body);
            }

            HttpHeaders headers = new HttpHeaders();
            headers.putAll(response.getHeaders());
            headers.remove("Idempotency-Replayed");
            policyHeaders.forEach(headers::put);
            headers.set(CORRELATION_ID, correlationId);
            applyDateHeaderPolicy(route, headers, servletResponse);
            return ResponseEntity.status(response.getStatusCode()).headers(headers).body(response.getBody());
        }
        catch (GatewayPolicyException exception) {
            return policyError(request, exception, correlationId, policyHeaders);
        }
        catch (TimeoutException exception) {
            request.setAttribute(AccessEventFilter.OUTCOME, "UPSTREAM_TIMEOUT");
            return error(HttpStatus.GATEWAY_TIMEOUT, "Target request timed out", correlationId, policyHeaders);
        }
        catch (InterruptedException exception) {
            request.setAttribute(AccessEventFilter.OUTCOME, "UPSTREAM_INTERRUPTED");
            Thread.currentThread().interrupt();
            return error(HttpStatus.BAD_GATEWAY, "Target request interrupted", correlationId, policyHeaders);
        }
        catch (IOException | ExecutionException | IllegalArgumentException exception) {
            request.setAttribute(AccessEventFilter.OUTCOME, "UPSTREAM_ERROR");
            return error(HttpStatus.BAD_GATEWAY, "Unable to forward request to target", correlationId, policyHeaders);
        }
    }

    private void applyDateHeaderPolicy(GatewayRoute route, HttpHeaders headers, HttpServletResponse response) {
        boolean removeDate = route.getHeaderRules().reversed().stream()
                .filter(rule -> "RESPONSE".equals(rule.getDirection())
                        && HttpHeaders.DATE.equalsIgnoreCase(rule.getHeaderName()))
                .findFirst()
                .map(rule -> "REMOVE".equals(rule.getAction()))
                .orElse(false);
        if (removeDate) {
            headers.remove(HttpHeaders.DATE);
        }
        if (removeDate || headers.containsHeader(HttpHeaders.DATE)) {
            // Clear the default Date before Spring writes the upstream headers.
            response.setHeader(HttpHeaders.DATE, null);
        }
    }

    private void authorize(GatewayRoute route, HttpServletRequest request) {
        if (!route.isAuthenticationRequired()) {
            return;
        }
        if (!(request.getUserPrincipal() instanceof JwtAuthenticationToken authentication)) {
            throw new GatewayPolicyException(HttpStatus.UNAUTHORIZED,
                    "A valid bearer token is required for this route", "UNAUTHENTICATED");
        }

        String role = authentication.getToken().getClaimAsString("role");
        Object tenant = authentication.getToken().getClaim("organizationId");
        boolean outsideTenant = tenant instanceof Number tenantId
                ? !Long.valueOf(tenantId.longValue()).equals(route.getOrganizationId())
                : tenant != null || "TENANT_ADMIN".equals(role);
        if (outsideTenant || (!route.getAllowedRoles().isEmpty() && !route.getAllowedRoles().contains(role))) {
            throw new GatewayPolicyException(HttpStatus.FORBIDDEN,
                    "This identity is not allowed on the route", "FORBIDDEN");
        }
    }

    private ResponseEntity<byte[]> policyError(HttpServletRequest request, GatewayPolicyException exception,
                                               String correlationId, HttpHeaders headers) {
        request.setAttribute(AccessEventFilter.OUTCOME, exception.getOutcome());
        if (exception.getStatus() == HttpStatus.UNAUTHORIZED) {
            headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return error(exception.getStatus(), exception.getMessage(), correlationId, headers);
    }

    private ResponseEntity<byte[]> forward(HttpServletRequest request, CompiledRoute matched,
                                           String correlationId, byte[] body)
            throws ExecutionException, InterruptedException, TimeoutException {
        GatewayRoute route = matched.getGatewayRoute();
        HttpHeaders headers = new HttpHeaders();
        for (String name : Collections.list(request.getHeaderNames())) {
            headers.put(name, Collections.list(request.getHeaders(name)));
        }
        applyHeaderRules(headers, route.getHeaderRules(), "REQUEST");
        headers.set(CORRELATION_ID, correlationId);

        HttpRequest.Builder outbound = HttpRequest.newBuilder(targetUri(request, matched))
                .method(request.getMethod(), body.length == 0
                        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach((name, values) -> values.forEach(value -> outbound.header(name, value)));

        var exchange = httpClient.sendAsync(outbound.build(), HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = exchange.get(route.getResponseTimeoutMs(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException | InterruptedException exception) {
            exchange.cancel(true);
            throw exception;
        }

        HttpHeaders responseHeaders = new HttpHeaders();
        response.headers().map().forEach(responseHeaders::put);
        applyHeaderRules(responseHeaders, route.getHeaderRules(), "RESPONSE");
        return ResponseEntity.status(response.statusCode()).headers(responseHeaders).body(response.body());
    }

    private URI targetUri(HttpServletRequest request, CompiledRoute matched) {
        GatewayRoute route = matched.getGatewayRoute();
        URI base = URI.create(route.getTargetBaseUrl());
        if (base.getHost() == null || base.getRawUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || !List.of("http", "https").contains(base.getScheme())) {
            throw new IllegalArgumentException("Invalid target base URL");
        }
        URI prefix = URI.create(route.getTargetPathPrefix());
        if (!route.getTargetPathPrefix().startsWith("/") || prefix.getRawAuthority() != null
                || prefix.getRawQuery() != null || prefix.getRawFragment() != null) {
            throw new IllegalArgumentException("Invalid target path prefix");
        }

        String suffix = matched.getPathPattern()
                .extractPathWithinPattern(PathContainer.parsePath(request.getRequestURI())).value();
        String target = base.toString().replaceAll("/+$", "") + prefix.getRawPath();
        if (!suffix.isEmpty()) {
            target = target.replaceAll("/+$", "") + "/" + suffix.replaceFirst("^/+", "");
        }
        String query = request.getQueryString();
        return URI.create(query == null ? target : target + "?" + query);
    }

    private void applyHeaderRules(HttpHeaders headers, List<HeaderRule> rules, String direction) {
        removeConnectionHeaders(headers);
        for (HeaderRule rule : rules) {
            if (direction.equals(rule.getDirection())) {
                if ("REMOVE".equals(rule.getAction())) {
                    headers.remove(rule.getHeaderName());
                }
                else if ("ADD".equals(rule.getAction())) {
                    headers.add(rule.getHeaderName(), rule.getHeaderValue());
                }
            }
        }
        removeConnectionHeaders(headers);
    }

    private void removeConnectionHeaders(HttpHeaders headers) {
        List<String> connection = headers.get(HttpHeaders.CONNECTION);
        if (connection != null) {
            connection.stream().flatMap(value -> Arrays.stream(value.split(",")))
                    .map(String::trim).forEach(headers::remove);
        }
        CONNECTION_HEADERS.forEach(headers::remove);
    }

    private ResponseEntity<byte[]> error(HttpStatus status, String message,
                                         String correlationId, HttpHeaders headers) {
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(CORRELATION_ID, correlationId);
        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());
        return ResponseEntity.status(status).headers(headers).body(objectMapper.writeValueAsBytes(response));
    }
}

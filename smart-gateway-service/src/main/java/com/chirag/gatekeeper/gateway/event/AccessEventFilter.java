package com.chirag.gatekeeper.gateway.event;

import com.chirag.gatekeeper.gateway.dto.responseDto.GatewayRoute;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class AccessEventFilter extends OncePerRequestFilter {

    public static final String CORRELATION_HEADER = "X-Correlation-ID";
    public static final String CORRELATION = AccessEventFilter.class.getName() + ".correlation";
    public static final String ROUTE = AccessEventFilter.class.getName() + ".route";
    public static final String OUTCOME = AccessEventFilter.class.getName() + ".outcome";
    public static final String REPLAY = AccessEventFilter.class.getName() + ".replay";
    private static final Pattern CORRELATION_FORMAT = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private final AccessEventPublisher publisher;

    public AccessEventFilter(AccessEventPublisher publisher) {
        this.publisher = publisher;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "/health".equals(request.getServletPath());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Instant occurredAt = Instant.now();
        long started = System.nanoTime();
        String incoming = request.getHeader(CORRELATION_HEADER);
        String correlationId = incoming != null && CORRELATION_FORMAT.matcher(incoming).matches()
                ? incoming : UUID.randomUUID().toString();
        request.setAttribute(CORRELATION, correlationId);
        response.setHeader(CORRELATION_HEADER, correlationId);
        boolean failed = true;
        try {
            chain.doFilter(request, response);
            failed = false;
        }
        finally {
            int status = failed ? 500 : response.getStatus();
            GatewayRoute route = (GatewayRoute) request.getAttribute(ROUTE);
            String outcome = (String) request.getAttribute(OUTCOME);
            boolean replay = Boolean.TRUE.equals(request.getAttribute(REPLAY));
            if (failed) {
                outcome = "GATEWAY_ERROR";
            }
            else if (replay) {
                outcome = "IDEMPOTENCY_REPLAY";
            }
            else if (outcome == null) {
                outcome = responseOutcome(route, status);
            }
            publisher.publish(new GatewayAccessEvent(UUID.randomUUID().toString(), occurredAt, correlationId,
                    route == null ? null : route.getOrganizationId(), route == null ? null : route.getRouteId(),
                    request.getMethod(), status, outcome, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started),
                    "RATE_LIMITED".equals(outcome), replay && !failed));
        }
    }

    private String responseOutcome(GatewayRoute route, int status) {
        if (route == null) {
            return switch (status) {
                case 401 -> "UNAUTHENTICATED";
                case 403 -> "FORBIDDEN";
                default -> "GATEWAY_RESPONSE";
            };
        }
        return switch (status / 100) {
            case 2 -> "UPSTREAM_SUCCESS";
            case 4 -> "UPSTREAM_CLIENT_ERROR";
            case 5 -> "UPSTREAM_SERVER_ERROR";
            default -> "UPSTREAM_RESPONSE";
        };
    }
}

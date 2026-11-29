package com.chirag.gatekeeper.gateway.service;

import com.chirag.gatekeeper.gateway.dto.responseDto.GatewayRoute;
import com.chirag.gatekeeper.gateway.exception.GatewayPolicyException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class IdempotencyService {

    private static final Duration RETENTION = Duration.ofHours(24);

    private static final DefaultRedisScript<String> CLAIM = new DefaultRedisScript<>("""
            local current = redis.call('GET', KEYS[1])
            if current then return current end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return ''
            """, String.class);

    private static final DefaultRedisScript<Long> FINISH = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            if ARGV[2] == '' then
                redis.call('DEL', KEYS[1])
            else
                redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public IdempotencyService(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public String requireKey(HttpServletRequest request) {
        List<String> values = java.util.Collections.list(request.getHeaders("Idempotency-Key"));
        if (values.size() != 1 || values.getFirst().isBlank() || values.getFirst().length() > 255) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Send one non-blank Idempotency-Key of up to 255 characters", "INVALID_IDEMPOTENCY_KEY");
        }
        return values.getFirst();
    }

    public Attempt begin(GatewayRoute route, HttpServletRequest request, String key, byte[] body) {
        Principal principal = request.getUserPrincipal();
        Object caller = principal == null ? List.of("anonymous", request.getRemoteAddr()) : principal.getName();
        String redisKey = "gateway:idempotency:" + hash(route.getOrganizationId(), route.getRouteId(), caller, key);
        String fingerprint = hash(request.getRequestURI(), request.getQueryString(),
                request.getContentType(), request.getHeader(HttpHeaders.CONTENT_ENCODING), body);
        String pending = fingerprint + ":P:" + UUID.randomUUID();
        String current;
        try {
            long pendingTtl = RETENTION.plusMillis(route.getResponseTimeoutMs()).toMillis();
            current = redis.execute(CLAIM, List.of(redisKey), pending, Long.toString(pendingTtl));
            if (current == null) {
                throw unavailable();
            }
            if (current.isEmpty()) {
                return new Attempt(redisKey, pending, fingerprint, null);
            }

            String[] state = current.split(":", 3);
            if (state.length != 3) {
                throw unavailable();
            }
            if (!fingerprint.equals(state[0])) {
                throw new GatewayPolicyException(HttpStatus.CONFLICT,
                        "This Idempotency-Key was used with a different request", "IDEMPOTENCY_CONFLICT");
            }
            if ("P".equals(state[1])) {
                throw new GatewayPolicyException(HttpStatus.CONFLICT,
                        "A request with this Idempotency-Key is still in progress or its outcome is unknown",
                        "IDEMPOTENCY_PENDING");
            }
            if (!"C".equals(state[1])) {
                throw unavailable();
            }
            return new Attempt(redisKey, pending, fingerprint, mapper.readValue(state[2], SavedResponse.class));
        }
        catch (DataAccessException | JacksonException exception) {
            throw unavailable();
        }
    }

    public void finish(Attempt attempt, ResponseEntity<byte[]> response) {
        String completed;
        try {
            if (response.getStatusCode().is2xxSuccessful()) {
                Map<String, List<String>> headers = new LinkedHashMap<>();
                response.getHeaders().forEach(headers::put);
                SavedResponse saved = new SavedResponse(response.getStatusCode().value(), headers, response.getBody());
                completed = attempt.fingerprint() + ":C:" + mapper.writeValueAsString(saved);
            }
            else if (response.getStatusCode().is4xxClientError()) {
                completed = "";
            }
            else {
                // Leave the claim in place when the upstream operation may have committed.
                return;
            }
            Long result = redis.execute(FINISH, List.of(attempt.redisKey()), attempt.pending(), completed,
                    Long.toString(RETENTION.toMillis()));
            if (!Long.valueOf(1).equals(result)) {
                throw unavailable();
            }
        }
        catch (DataAccessException | JacksonException exception) {
            throw unavailable();
        }
    }

    private String hash(Object... values) {
        try {
            byte[] data = mapper.writeValueAsBytes(Arrays.asList(values));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "POST idempotency is temporarily unavailable", "POLICY_UNAVAILABLE");
    }

    public record Attempt(String redisKey, String pending, String fingerprint, SavedResponse replay) {}

    public record SavedResponse(int status, Map<String, List<String>> headers, byte[] body) {
        public ResponseEntity<byte[]> toResponse() {
            HttpHeaders responseHeaders = new HttpHeaders();
            headers.forEach(responseHeaders::put);
            return ResponseEntity.status(status).headers(responseHeaders).body(body);
        }
    }
}

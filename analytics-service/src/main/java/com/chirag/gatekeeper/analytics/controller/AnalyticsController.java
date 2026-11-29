package com.chirag.gatekeeper.analytics.controller;

import com.chirag.gatekeeper.analytics.service.AnalyticsService;
import org.bson.Document;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService analytics;

    public AnalyticsController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @GetMapping("/stats")
    public Document stats(@AuthenticationPrincipal Jwt jwt,
                          @RequestParam(required = false) Long organizationId,
                          @RequestParam(required = false) String routeId,
                          @RequestParam(required = false) Instant from,
                          @RequestParam(required = false) Instant to) {
        String role = jwt.getClaimAsString("role");
        if ("TENANT_ADMIN".equals(role)) {
            Object claim = jwt.getClaim("organizationId");
            if (!(claim instanceof Number tenant) || (organizationId != null && organizationId != tenant.longValue())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant scope does not match");
            }
            organizationId = tenant.longValue();
        }
        else if (!"PLATFORM_ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Analytics access requires an administrator");
        }

        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(Duration.ofDays(1)) : from;
        if (!start.isBefore(end)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from must be earlier than to");
        }
        return analytics.stats(organizationId, routeId, start, end);
    }
}

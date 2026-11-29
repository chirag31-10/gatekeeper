package com.chirag.gatekeeper.gateway.event;

import java.time.Instant;

public record GatewayAccessEvent(String eventId, Instant occurredAt, String correlationId,
                                 Long organizationId, String routeId, String method, int status,
                                 String outcome, long durationMs, boolean rateLimited,
                                 boolean idempotencyReplay) {}

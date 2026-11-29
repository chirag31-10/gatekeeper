package com.chirag.gatekeeper.analytics.event;

import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.FieldType;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.time.Instant;

@Document(GatewayAccessEvent.COLLECTION)
@CompoundIndexes({
        @CompoundIndex(name = "by_time", def = "{'occurredAt': -1}"),
        @CompoundIndex(name = "by_tenant_and_time", def = "{'organizationId': 1, 'occurredAt': -1}")
})
public record GatewayAccessEvent(@MongoId(FieldType.STRING) String eventId, Instant occurredAt,
                                 String correlationId, Long organizationId, String routeId,
                                 String method, int status, String outcome, long durationMs,
                                 boolean rateLimited, boolean idempotencyReplay) {

    public static final String COLLECTION = "gateway_access_events";
}

package com.chirag.gatekeeper.analytics.event;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class AccessEventConsumer {

    private final MongoTemplate mongo;
    private final ObjectMapper mapper;

    public AccessEventConsumer(MongoTemplate mongo, ObjectMapper mapper) {
        this.mongo = mongo;
        this.mapper = mapper;
    }

    @KafkaListener(topics = "${gateway.kafka.access-topic}")
    public void receive(String json) {
        GatewayAccessEvent event;
        try {
            event = mapper.readValue(json, GatewayAccessEvent.class);
        }
        catch (JacksonException exception) {
            throw new IllegalArgumentException("Invalid gateway access event JSON");
        }
        if (event == null || event.eventId() == null || event.eventId().isBlank()
                || event.occurredAt() == null || event.outcome() == null || event.method() == null
                || event.durationMs() < 0 || event.status() < 100 || event.status() > 599) {
            throw new IllegalArgumentException("Incomplete gateway access event");
        }
        try {
            mongo.insert(event);
        }
        catch (DuplicateKeyException exception) {
            // MongoDB's unique _id index makes Kafka redelivery safe.
        }
    }
}

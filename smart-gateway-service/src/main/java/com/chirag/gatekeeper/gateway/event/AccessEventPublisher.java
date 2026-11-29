package com.chirag.gatekeeper.gateway.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Component
public class AccessEventPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(AccessEventPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper mapper;
    private final Executor executor;
    private final String topic;

    public AccessEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper mapper,
                                @Qualifier("accessEventExecutor") Executor executor,
                                @Value("${gateway.kafka.access-topic}") String topic) {
        this.kafka = kafka;
        this.mapper = mapper;
        this.executor = executor;
        this.topic = topic;
    }

    public void publish(GatewayAccessEvent event) {
        try {
            executor.execute(() -> send(event));
        }
        catch (RejectedExecutionException exception) {
            LOG.warn("Access-event queue is full or stopped, eventId={}", event.eventId());
        }
    }

    private void send(GatewayAccessEvent event) {
        try {
            kafka.send(topic, event.eventId(), mapper.writeValueAsString(event))
                    .whenComplete((result, error) -> {
                        if (error != null) {
                            LOG.warn("Access event delivery failed, eventId={}", event.eventId(), error);
                        }
                    });
        }
        catch (RuntimeException exception) {
            LOG.warn("Access event could not be published, eventId={}", event.eventId(), exception);
        }
    }
}

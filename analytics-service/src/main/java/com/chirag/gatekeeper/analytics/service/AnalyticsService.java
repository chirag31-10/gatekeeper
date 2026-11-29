package com.chirag.gatekeeper.analytics.service;

import com.chirag.gatekeeper.analytics.event.GatewayAccessEvent;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Date;
import java.util.List;

@Service
public class AnalyticsService {

    private final MongoTemplate mongo;

    public AnalyticsService(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    public Document stats(Long organizationId, String routeId, Instant from, Instant to) {
        Document match = new Document("occurredAt", new Document("$gte", Date.from(from)).append("$lt", Date.from(to)));
        if (organizationId != null) {
            match.append("organizationId", organizationId);
        }
        if (routeId != null) {
            match.append("routeId", routeId);
        }

        Document totals = new Document("_id", null)
                .append("requestCount", new Document("$sum", 1))
                .append("averageDurationMs", new Document("$avg", "$durationMs"))
                .append("rateLimitRejections", countFlag("rateLimited"))
                .append("idempotencyReplays", countFlag("idempotencyReplay"));
        Document byRoute = new Document("_id", new Document("organizationId", "$organizationId")
                .append("routeId", "$routeId"))
                .append("requestCount", new Document("$sum", 1))
                .append("averageDurationMs", new Document("$avg", "$durationMs"))
                .append("idempotencyReplays", countFlag("idempotencyReplay"))
                .append("rateLimitRejections", countFlag("rateLimited"));
        Document facet = new Document("totals", List.of(new Document("$group", totals),
                new Document("$project", new Document("_id", 0))))
                .append("outcomes", List.of(
                        new Document("$group", new Document("_id", "$outcome")
                                .append("requestCount", new Document("$sum", 1))),
                        new Document("$sort", new Document("_id", 1)),
                        new Document("$project", new Document("_id", 0)
                                .append("outcome", "$_id").append("requestCount", 1))))
                .append("slowRoutes", List.of(new Document("$match", new Document("routeId", new Document("$ne", null))),
                        new Document("$group", byRoute),
                        new Document("$sort", new Document("averageDurationMs", -1)
                                .append("_id.organizationId", 1).append("_id.routeId", 1)),
                        new Document("$limit", 10),
                        new Document("$project", new Document("_id", 0)
                                .append("organizationId", "$_id.organizationId").append("routeId", "$_id.routeId")
                                .append("requestCount", 1).append("averageDurationMs", 1)
                                .append("idempotencyReplays", 1).append("rateLimitRejections", 1))));

        Document result = mongo.getCollection(GatewayAccessEvent.COLLECTION)
                .aggregate(List.of(new Document("$match", match), new Document("$facet", facet))).first();
        List<Document> summaries = result == null ? List.of() : result.getList("totals", Document.class);
        Document summary = summaries.isEmpty() ? new Document("requestCount", 0)
                .append("averageDurationMs", 0).append("rateLimitRejections", 0).append("idempotencyReplays", 0)
                : summaries.getFirst();
        return new Document("from", from.toString()).append("to", to.toString())
                .append("summary", summary)
                .append("outcomes", result == null ? List.of() : result.getList("outcomes", Document.class))
                .append("slowRoutes", result == null ? List.of() : result.getList("slowRoutes", Document.class));
    }

    private Document countFlag(String field) {
        return new Document("$sum", new Document("$cond", List.of("$" + field, 1, 0)));
    }
}

package com.chirag.gatekeeper.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public class OrderRepository {

    private static final RowMapper<Order> ORDER_ROW = (row, index) -> new Order(
            row.getObject("id", UUID.class), row.getString("product_id"), row.getInt("quantity"),
            row.getObject("created_at", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;
    private final String ordersTable;

    public OrderRepository(JdbcClient jdbc, @Value("${spring.flyway.default-schema}") String schema) {
        this.jdbc = jdbc;
        this.ordersTable = "\"" + schema.replace("\"", "\"\"") + "\".orders";
    }

    public List<Order> findByOrganization(long organizationId) {
        return jdbc.sql("""
                SELECT id, product_id, quantity, created_at
                FROM %s WHERE organization_id = :organizationId
                ORDER BY created_at, id
                """.formatted(ordersTable))
                .param("organizationId", organizationId)
                .query(ORDER_ROW)
                .list();
    }

    public Order create(long organizationId, String productId, int quantity) {
        return jdbc.sql("""
                INSERT INTO %s (id, organization_id, product_id, quantity)
                VALUES (:id, :organizationId, :productId, :quantity)
                RETURNING id, product_id, quantity, created_at
                """.formatted(ordersTable))
                .param("id", UUID.randomUUID())
                .param("organizationId", organizationId)
                .param("productId", productId)
                .param("quantity", quantity)
                .query(ORDER_ROW)
                .single();
    }
}

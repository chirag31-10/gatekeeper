package com.chirag.gatekeeper.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
public class OrderController {

    private final OrderRepository orders;

    public OrderController(OrderRepository orders) {
        this.orders = orders;
    }


    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("service", "order-service", "status", "UP");
    }

    @GetMapping("/orders")
    public List<Order> list(@AuthenticationPrincipal Jwt jwt) {
        return orders.findByOrganization(organizationId(jwt));
    }

    @PostMapping("/orders")
    public ResponseEntity<Order> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OrderRequest request) {
        Order order = orders.create(organizationId(jwt), request.productId(), request.quantity());
        return ResponseEntity.status(201).body(order);
    }

    private long organizationId(Jwt jwt) {
        Object claim = jwt.getClaim("organizationId");
        if (!"TENANT_ADMIN".equals(jwt.getClaimAsString("role")) || !(claim instanceof Number organization)
                || organization.longValue() <= 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A tenant administrator is required");
        }
        return organization.longValue();
    }

    public record OrderRequest(@NotBlank String productId, @Positive int quantity) {}
}

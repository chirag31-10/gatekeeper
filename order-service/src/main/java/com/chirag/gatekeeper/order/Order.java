package com.chirag.gatekeeper.order;

import java.time.Instant;
import java.util.UUID;

public record Order(UUID id, String productId, int quantity, Instant createdAt) {}

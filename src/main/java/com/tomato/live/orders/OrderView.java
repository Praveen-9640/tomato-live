package com.tomato.live.orders;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record OrderView(UUID id, OrderStatus status, BigDecimal total, String paymentStatus, UUID customerId,
                        UUID restaurantId, UUID riderId, List<Item> items, Instant createdAt, Instant paidAt,
                        Instant acceptedAt, Instant readyAt, Instant assignedAt, Instant pickedUpAt,
                        Instant deliveredAt, Instant cancelledAt) {

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Item(UUID menuItemId, String name, int quantity, BigDecimal unitPrice) {
    }
}

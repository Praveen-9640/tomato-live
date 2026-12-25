package com.tomato.live.support;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class OrderLookupTool {
    public record OrderFacts(UUID id, UUID customerId, String status, String paymentStatus, String restaurant,
                             UUID riderId, String riderName, Instant createdAt, Instant paidAt, Instant acceptedAt,
                             Instant readyAt, Instant assignedAt, Instant pickedUpAt, Instant deliveredAt,
                             Instant cancelledAt, Instant now) {
    }

    private final JdbcClient jdbc;

    public OrderLookupTool(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public OrderFacts lookup(UUID orderId) {
        return jdbc.sql("""
                SELECT o.*, ru.name AS restaurant_name, du.name AS rider_name, clock_timestamp() AS now
                FROM orders o
                JOIN users ru ON ru.id = o.restaurant_id
                LEFT JOIN users du ON du.id = o.rider_id
                WHERE o.id = :id""")
                .param("id", orderId)
                .query((rs, n) -> new OrderFacts(orderId, rs.getObject("customer_id", UUID.class),
                        rs.getString("status"), rs.getString("payment_status"), rs.getString("restaurant_name"),
                        rs.getObject("rider_id", UUID.class), rs.getString("rider_name"),
                        Db.instant(rs, "created_at"), Db.instant(rs, "paid_at"), Db.instant(rs, "accepted_at"),
                        Db.instant(rs, "ready_at"), Db.instant(rs, "assigned_at"), Db.instant(rs, "picked_up_at"),
                        Db.instant(rs, "delivered_at"), Db.instant(rs, "cancelled_at"), Db.instant(rs, "now")))
                .optional().orElseThrow(() -> ApiException.notFound("Order"));
    }
}

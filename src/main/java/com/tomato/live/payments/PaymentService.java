package com.tomato.live.payments;

import com.tomato.live.common.ApiException;
import com.tomato.live.orders.OrderChanged;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public PaymentService(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /** Everything, including the replay marker, commits or rolls back together. */
    @Transactional
    public Map<String, Object> process(String eventId, String type, UUID orderId, BigDecimal amount) {
        int fresh = jdbc.sql("""
                INSERT INTO webhook_events (event_id, type) VALUES (:id, :type) ON CONFLICT DO NOTHING""")
                .param("id", eventId).param("type", type).update();
        if (fresh == 0) {
            throw ApiException.conflict("DUPLICATE_EVENT", "Event was already processed");
        }
        boolean succeeded = type.equals("payment.succeeded");
        if (!succeeded && !type.equals("payment.failed")) {
            return Map.of("received", true, "ignored", true);
        }
        var rows = jdbc.sql("SELECT status, payment_status, total FROM orders WHERE id = :id FOR UPDATE")
                .param("id", orderId).query().listOfRows();
        if (rows.isEmpty()) {
            throw ApiException.notFound("Order");
        }
        String status = (String) rows.get(0).get("status");
        String paymentStatus = (String) rows.get(0).get("payment_status");
        boolean settled = paymentStatus.equals("PAID") || paymentStatus.equals("REFUND_PENDING");
        if (!succeeded) {
            if (!settled) {
                jdbc.sql("UPDATE orders SET payment_status = 'FAILED' WHERE id = :id").param("id", orderId).update();
            }
            return Map.of("received", true);
        }
        if (amount == null || amount.compareTo((BigDecimal) rows.get(0).get("total")) != 0) {
            throw ApiException.badRequest("Payment amount does not match the order total");
        }
        if (settled) {
            throw ApiException.conflict("ALREADY_PAID", "Order is already paid");
        }
        jdbc.sql("INSERT INTO payments (order_id, event_id, amount) VALUES (:o, :e, :a)")
                .param("o", orderId).param("e", eventId).param("a", amount).update();
        if (status.equals("CANCELLED")) {
            jdbc.sql("UPDATE orders SET payment_status = 'REFUND_PENDING' WHERE id = :id")
                    .param("id", orderId).update();
        } else {
            jdbc.sql("""
                    UPDATE orders SET payment_status = 'PAID', paid_at = clock_timestamp(),
                      status = 'ACCEPTED', accepted_at = clock_timestamp()
                    WHERE id = :id AND status = 'PLACED'""")
                    .param("id", orderId).update();
            events.publishEvent(new OrderChanged(orderId, "ORDER_STATUS_CHANGED"));
        }
        return Map.of("received", true, "order_id", orderId);
    }
}

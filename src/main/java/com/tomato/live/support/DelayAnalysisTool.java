package com.tomato.live.support;

import com.tomato.live.riders.RiderLocationService.RiderFix;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class DelayAnalysisTool {
    private final JdbcClient jdbc;

    public DelayAnalysisTool(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Classifies and records each category once per order for operational analysis. */
    public List<DelayClassifier.Category> analyze(OrderLookupTool.OrderFacts o, RiderFix fix) {
        List<DelayClassifier.Category> found = DelayClassifier.classify(new DelayClassifier.Input(
                o.status(), o.paymentStatus().equals("PAID") || o.paymentStatus().equals("REFUND_PENDING"),
                o.createdAt(), o.paidAt(), o.acceptedAt(), o.readyAt(), o.assignedAt(), o.cancelledAt(),
                o.deliveredAt(), o.riderId() != null, fix == null || !fix.online(),
                fix == null ? null : fix.speedKmh(), o.now()));
        for (DelayClassifier.Category category : found) {
            jdbc.sql("""
                    INSERT INTO delay_classifications (order_id, category)
                    SELECT :o, :c WHERE NOT EXISTS
                      (SELECT 1 FROM delay_classifications WHERE order_id = :o AND category = :c)""")
                    .param("o", o.id()).param("c", category.name()).update();
        }
        return found;
    }
}

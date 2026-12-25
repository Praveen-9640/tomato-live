package com.tomato.live.dispatch;

import com.tomato.live.common.Db;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Queue and reservation primitives. Callers must already hold the order row lock. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class DispatchQueue {
    private final JdbcClient jdbc;

    public DispatchQueue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void enqueue(UUID orderId) {
        jdbc.sql("""
                INSERT INTO dispatch_jobs (order_id) VALUES (:o)
                ON CONFLICT (order_id) DO UPDATE SET status = 'PENDING', run_at = now(), attempts = 0,
                  failures = 0, locked_until = NULL, last_error = NULL, completed_at = NULL""")
                .param("o", orderId).update();
    }

    public void releaseRider(UUID riderId) {
        jdbc.sql("UPDATE riders SET active_load = active_load - 1 WHERE id = :id").param("id", riderId).update();
    }

    public void cancel(UUID orderId) {
        List<UUID> riders = jdbc.sql("""
                UPDATE rider_offers SET status = 'CANCELLED', responded_at = clock_timestamp()
                WHERE order_id = :o AND status IN ('PENDING','ACCEPTED') RETURNING rider_id""")
                .param("o", orderId).query(Db.UUID_COLUMN).list();
        riders.forEach(this::releaseRider);
        jdbc.sql("UPDATE dispatch_jobs SET status = 'CANCELLED', locked_until = NULL WHERE order_id = :o")
                .param("o", orderId).update();
    }
}

package com.tomato.live.dispatch;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import com.tomato.live.config.AppProperties;
import com.tomato.live.orders.OrderChanged;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lock order is always: order row, then rider row. Every path that changes an offer
 * takes the order lock first, so decisions about one order are serialised.
 */
@Service
public class DispatchService {
    public record Job(long id, UUID orderId) {
    }

    public record Offer(UUID offer_id, UUID order_id) {
    }

    private final JdbcClient jdbc;
    private final DispatchQueue queue;
    private final AppProperties props;
    private final ApplicationEventPublisher events;

    public DispatchService(JdbcClient jdbc, DispatchQueue queue, AppProperties props,
                           ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.queue = queue;
        this.props = props;
        this.events = events;
    }

    /** Leases due jobs, including RUNNING jobs whose worker died. */
    @Transactional
    public List<Job> claim(int limit) {
        return jdbc.sql("""
                UPDATE dispatch_jobs SET status = 'RUNNING', attempts = attempts + 1,
                  locked_until = now() + interval '30 seconds'
                WHERE id IN (
                  SELECT id FROM dispatch_jobs
                  WHERE (status = 'PENDING' AND run_at <= now())
                     OR (status = 'RUNNING' AND locked_until < now())
                  ORDER BY run_at
                  FOR UPDATE SKIP LOCKED
                  LIMIT :limit)
                RETURNING id, order_id""")
                .param("limit", limit)
                .query((rs, n) -> new Job(rs.getLong("id"), rs.getObject("order_id", UUID.class)))
                .list();
    }

    @Transactional
    public void process(Job job) {
        var order = jdbc.sql("SELECT status, rider_id, restaurant_id FROM orders WHERE id = :id FOR UPDATE")
                .param("id", job.orderId()).query().singleRow();
        boolean needsRider = "READY".equals(order.get("status")) && order.get("rider_id") == null;
        boolean offered = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM rider_offers
                               WHERE order_id = :o AND status IN ('PENDING','ACCEPTED'))""")
                .param("o", job.orderId()).query(Boolean.class).single();
        if (!needsRider || offered) {
            complete(job);
            return;
        }
        Optional<UUID> rider = lockNearestRider(job.orderId(), (UUID) order.get("restaurant_id"));
        if (rider.isEmpty()) {
            // Exponential backoff capped at 15 s; having no rider is not a failure.
            jdbc.sql("""
                    UPDATE dispatch_jobs SET status = 'PENDING', locked_until = NULL,
                      run_at = now() + make_interval(secs => LEAST(15, power(2, LEAST(attempts, 4)))),
                      last_error = 'NO_ELIGIBLE_RIDER'
                    WHERE id = :id""").param("id", job.id()).update();
            return;
        }
        jdbc.sql("UPDATE riders SET active_load = active_load + 1 WHERE id = :id")
                .param("id", rider.get()).update();
        jdbc.sql("""
                INSERT INTO rider_offers (order_id, rider_id, expires_at)
                VALUES (:o, :r, clock_timestamp() + make_interval(secs => :ttl))""")
                .param("o", job.orderId()).param("r", rider.get()).param("ttl", props.offerTimeoutSeconds())
                .update();
        complete(job);
    }

    private Optional<UUID> lockNearestRider(UUID orderId, UUID restaurantId) {
        return jdbc.sql("""
                SELECT r.id
                FROM riders r
                JOIN rider_locations l ON l.rider_id = r.id
                JOIN restaurants rs ON rs.id = :restaurant
                WHERE r.active_load < r.capacity
                  AND l.last_seen_at > clock_timestamp() - make_interval(secs => :offline)
                  AND ST_DWithin(l.location, rs.location, :meters)
                  AND NOT EXISTS (
                    SELECT 1 FROM rider_offers o
                    WHERE o.order_id = :order AND o.rider_id = r.id AND o.status IN ('REJECTED','EXPIRED')
                      AND o.responded_at > clock_timestamp() - make_interval(secs => :cooldown))
                ORDER BY l.location <-> rs.location
                LIMIT 1
                FOR NO KEY UPDATE OF r""")
                .param("restaurant", restaurantId).param("order", orderId)
                .param("offline", props.riderOfflineSeconds())
                .param("meters", props.dispatchRadiusKm() * 1000)
                .param("cooldown", props.declineCooldownSeconds())
                .query(Db.UUID_COLUMN).optional();
    }

    private void complete(Job job) {
        jdbc.sql("""
                UPDATE dispatch_jobs SET status = 'COMPLETED', locked_until = NULL, last_error = NULL,
                  completed_at = clock_timestamp()
                WHERE id = :id""").param("id", job.id()).update();
    }

    @Transactional
    public void recordFailure(Job job, String error) {
        jdbc.sql("""
                UPDATE dispatch_jobs SET failures = failures + 1, locked_until = NULL,
                  status = CASE WHEN failures >= 9 THEN 'FAILED' ELSE 'PENDING' END,
                  run_at = now() + make_interval(secs => LEAST(30, failures + 1)),
                  last_error = :error
                WHERE id = :id AND status = 'RUNNING'""")
                .param("error", error).param("id", job.id()).update();
    }

    public List<Offer> openOffers(UUID riderId) {
        return jdbc.sql("""
                SELECT id, order_id FROM rider_offers
                WHERE rider_id = :r AND status = 'PENDING' AND expires_at > clock_timestamp()
                ORDER BY created_at""")
                .param("r", riderId)
                .query((rs, n) -> new Offer(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class)))
                .list();
    }

    /** Repeating a successful accept succeeds again; anything expired or withdrawn is a 409. */
    @Transactional
    public Offer accept(UUID riderId, UUID offerId) {
        UUID orderId = lockOrderOfOffer(riderId, offerId);
        int updated = jdbc.sql("""
                UPDATE rider_offers SET status = 'ACCEPTED', responded_at = clock_timestamp()
                WHERE id = :id AND status = 'PENDING' AND expires_at > clock_timestamp()""")
                .param("id", offerId).update();
        if (updated == 0) {
            if (offerStatus(offerId).equals("ACCEPTED")) {
                return new Offer(offerId, orderId);
            }
            throw ApiException.conflict("OFFER_NOT_AVAILABLE", "Offer expired or was withdrawn");
        }
        int assigned = jdbc.sql("""
                UPDATE orders SET rider_id = :r, assigned_at = clock_timestamp()
                WHERE id = :o AND status = 'READY' AND rider_id IS NULL""")
                .param("r", riderId).param("o", orderId).update();
        if (assigned != 1) {
            throw ApiException.conflict("ORDER_NOT_ASSIGNABLE", "Order can no longer be assigned");
        }
        events.publishEvent(new OrderChanged(orderId, "RIDER_ASSIGNED"));
        return new Offer(offerId, orderId);
    }

    @Transactional
    public void reject(UUID riderId, UUID offerId) {
        UUID orderId = lockOrderOfOffer(riderId, offerId);
        int updated = jdbc.sql("""
                UPDATE rider_offers SET status = 'REJECTED', responded_at = clock_timestamp()
                WHERE id = :id AND status = 'PENDING'""").param("id", offerId).update();
        if (updated == 1) {
            queue.releaseRider(riderId);
            queue.enqueue(orderId);
        } else if (!offerStatus(offerId).equals("REJECTED")) {
            throw ApiException.conflict("OFFER_NOT_AVAILABLE", "Offer can no longer be rejected");
        }
    }

    public List<Offer> overdueOffers() {
        return jdbc.sql("""
                SELECT id, order_id FROM rider_offers
                WHERE status = 'PENDING' AND expires_at <= clock_timestamp() ORDER BY expires_at LIMIT 200""")
                .query((rs, n) -> new Offer(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class)))
                .list();
    }

    @Transactional
    public void expire(Offer offer) {
        jdbc.sql("SELECT id FROM orders WHERE id = :id FOR UPDATE")
                .param("id", offer.order_id()).query(Db.UUID_COLUMN).single();
        List<UUID> riders = jdbc.sql("""
                UPDATE rider_offers SET status = 'EXPIRED', responded_at = clock_timestamp()
                WHERE id = :id AND status = 'PENDING' AND expires_at <= clock_timestamp()
                RETURNING rider_id""").param("id", offer.offer_id()).query(Db.UUID_COLUMN).list();
        if (!riders.isEmpty()) {
            queue.releaseRider(riders.get(0));
            queue.enqueue(offer.order_id());
        }
    }

    private UUID lockOrderOfOffer(UUID riderId, UUID offerId) {
        UUID orderId = jdbc.sql("SELECT order_id FROM rider_offers WHERE id = :id AND rider_id = :r")
                .param("id", offerId).param("r", riderId).query(Db.UUID_COLUMN).optional()
                .orElseThrow(() -> ApiException.notFound("Offer"));
        jdbc.sql("SELECT id FROM orders WHERE id = :id FOR UPDATE").param("id", orderId)
                .query(Db.UUID_COLUMN).single();
        return orderId;
    }

    private String offerStatus(UUID offerId) {
        return jdbc.sql("SELECT status FROM rider_offers WHERE id = :id").param("id", offerId)
                .query(String.class).single();
    }
}

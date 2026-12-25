package com.tomato.live.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Pure rules over recorded timestamps. Thresholds are deliberately simple and documented. */
public final class DelayClassifier {
    public enum Category {
        PAYMENT_DELAY, RESTAURANT_PREPARATION_DELAY, RIDER_UNAVAILABLE, LOCATION_STALE, RIDER_MOVING_SLOWLY,
        UNKNOWN
    }

    public record Input(String status, boolean paid, Instant createdAt, Instant paidAt, Instant acceptedAt,
                        Instant readyAt, Instant assignedAt, Instant cancelledAt, Instant deliveredAt,
                        boolean hasRider, boolean locationStale, Double speedKmh, Instant now) {
    }

    private DelayClassifier() {
    }

    public static List<Category> classify(Input in) {
        Instant end = in.cancelledAt() != null ? in.cancelledAt()
                : in.deliveredAt() != null ? in.deliveredAt() : in.now();
        boolean active = !in.status().equals("DELIVERED") && !in.status().equals("CANCELLED");
        List<Category> found = new ArrayList<>();
        Instant paid = in.paidAt() != null ? in.paidAt() : in.paid() ? null : end;
        if (longer(in.createdAt(), paid, 5)) {
            found.add(Category.PAYMENT_DELAY);
        }
        if (longer(in.acceptedAt(), in.readyAt() != null ? in.readyAt() : end, 20)) {
            found.add(Category.RESTAURANT_PREPARATION_DELAY);
        }
        if (longer(in.readyAt(), in.assignedAt() != null ? in.assignedAt() : end, 2)) {
            found.add(Category.RIDER_UNAVAILABLE);
        }
        if (active && in.hasRider() && in.locationStale()) {
            found.add(Category.LOCATION_STALE);
        }
        if (in.status().equals("PICKED_UP") && !in.locationStale() && in.speedKmh() != null && in.speedKmh() < 8) {
            found.add(Category.RIDER_MOVING_SLOWLY);
        }
        if (found.isEmpty()) {
            found.add(Category.UNKNOWN);
        }
        return found;
    }

    private static boolean longer(Instant from, Instant to, int minutes) {
        return from != null && to != null && Duration.between(from, to).compareTo(Duration.ofMinutes(minutes)) > 0;
    }
}

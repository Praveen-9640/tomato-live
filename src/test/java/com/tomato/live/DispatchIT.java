package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tomato.live.common.ApiException;
import com.tomato.live.orders.OrderStatus;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class DispatchIT extends IntegrationTestBase {

    @Test
    void offersNearestRiderAndAssignsOnAccept() {
        AuthUser near = rider(0.001, 2);
        AuthUser far = rider(0.01, 2);
        UUID order = readyOrder(user(Role.CUSTOMER, HOME, null), restaurant());
        assertThat(dispatch.openOffers(near.id())).isEmpty(); // nothing happens inside the request
        worker.runOnce();
        assertThat(dispatch.openOffers(far.id())).isEmpty();
        var offer = dispatch.openOffers(near.id()).get(0);
        dispatch.accept(near.id(), offer.offer_id());
        assertThat(orders.get(near, order).riderId()).isEqualTo(near.id());
    }

    @Test
    void simultaneousAcceptsAssignOnce() throws Exception {
        AuthUser first = rider(0.001, 2);
        AuthUser second = rider(0.002, 2);
        UUID order = readyOrder(user(Role.CUSTOMER, HOME, null), restaurant());
        worker.runOnce();
        var stale = dispatch.openOffers(first.id()).get(0);
        forceExpiry(stale.offer_id());
        worker.expireOffers();
        worker.runOnce();
        var current = dispatch.openOffers(second.id()).get(0);

        List<Boolean> results = race(List.of(
                () -> dispatch.accept(first.id(), stale.offer_id()),
                () -> dispatch.accept(second.id(), current.offer_id()),
                () -> dispatch.accept(second.id(), current.offer_id())));

        assertThat(results).containsExactly(false, true, true);
        assertThat(orders.get(second, order).riderId()).isEqualTo(second.id());
        assertThat(count("SELECT count(*) FROM rider_offers WHERE status = 'ACCEPTED'")).isEqualTo(1);
        assertThat(count("SELECT sum(active_load) FROM riders")).isEqualTo(1);
    }

    @Test
    void concurrentWorkersNeverExceedCapacityOrDoubleOffer() throws Exception {
        IntStream.range(0, 10).forEach(i -> rider(0.001 + i * 0.0001, 2));
        AuthUser restaurant = restaurant();
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        IntStream.range(0, 30).forEach(i -> readyOrder(customer, restaurant));

        race(IntStream.range(0, 8).<Callable<?>>mapToObj(i -> () -> {
            worker.runOnce();
            return null;
        }).toList());
        worker.runOnce(); // picks up anything retried after a transient lock conflict

        assertThat(count("SELECT count(*) FROM rider_offers WHERE status = 'PENDING'")).isEqualTo(20);
        assertThat(count("SELECT count(DISTINCT order_id) FROM rider_offers")).isEqualTo(20);
        assertThat(count("SELECT count(*) FROM riders WHERE active_load <> 2")).isZero();
    }

    @Test
    void ordersCompetingForOneRiderRespectCapacity() throws Exception {
        AuthUser only = rider(0.001, 2);
        AuthUser restaurant = restaurant();
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        IntStream.range(0, 5).forEach(i -> readyOrder(customer, restaurant));
        race(IntStream.range(0, 5).<Callable<?>>mapToObj(i -> () -> {
            worker.runOnce();
            return null;
        }).toList());
        assertThat(dispatch.openOffers(only.id())).hasSize(2);
        assertThat(count("SELECT active_load FROM riders")).isEqualTo(2);
    }

    @Test
    void acceptAfterTimeoutIsRejected() {
        AuthUser rider = rider(0.001, 2);
        readyOrder(user(Role.CUSTOMER, HOME, null), restaurant());
        worker.runOnce();
        var offer = dispatch.openOffers(rider.id()).get(0);
        forceExpiry(offer.offer_id());
        assertThat(dispatch.openOffers(rider.id())).isEmpty();
        assertThatThrownBy(() -> dispatch.accept(rider.id(), offer.offer_id())).isInstanceOf(ApiException.class);
        worker.expireOffers();
        assertThat(count("SELECT active_load FROM riders")).isZero();
    }

    @Test
    void offlineAndOutOfRadiusRidersAreSkipped() {
        AuthUser offline = rider(0.001, 2);
        AuthUser distant = rider(1.0, 2);
        jdbc.sql("UPDATE rider_locations SET last_seen_at = now() - interval '61 seconds' WHERE rider_id = :r")
                .param("r", offline.id()).update();
        readyOrder(user(Role.CUSTOMER, HOME, null), restaurant());
        worker.runOnce();
        assertThat(dispatch.openOffers(offline.id())).isEmpty();
        assertThat(dispatch.openOffers(distant.id())).isEmpty();
        assertThat(count("SELECT count(*) FROM dispatch_jobs WHERE status = 'PENDING'")).isEqualTo(1);
    }

    @Test
    void cancellationReleasesReservationAndIsIdempotent() {
        rider(0.001, 2);
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        UUID order = readyOrder(customer, restaurant());
        worker.runOnce();
        orders.transition(customer, order, OrderStatus.CANCELLED);
        var again = orders.transition(customer, order, OrderStatus.CANCELLED);
        assertThat(again.paymentStatus()).isEqualTo("REFUND_PENDING");
        assertThat(count("SELECT active_load FROM riders")).isZero();
    }
}

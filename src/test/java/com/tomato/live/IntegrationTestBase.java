package com.tomato.live;

import com.tomato.live.common.Geo.Point;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.dispatch.DispatchWorker;
import com.tomato.live.orders.CreateOrderRequest;
import com.tomato.live.orders.OrderService;
import com.tomato.live.orders.OrderStatus;
import com.tomato.live.payments.PaymentService;
import com.tomato.live.riders.RiderLocationService;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.JwtService;
import com.tomato.live.security.Role;
import com.tomato.live.users.AccountService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "app.jwt-secret=test-only-jwt-secret-0123456789-abcdef", "app.webhook-secret=test-webhook-secret-only_r2_test",
        "app.scheduling-enabled=false", "app.eval-enabled=true", "app.rate-limit-per-minute=100000"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
abstract class IntegrationTestBase {

    static final Point HOME = new Point(16.5, 80.6);

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JwtService jwt;
    @Autowired AccountService accounts;
    @Autowired OrderService orders;
    @Autowired PaymentService payments;
    @Autowired DispatchService dispatch;
    @Autowired DispatchWorker worker;
    @Autowired RiderLocationService locations;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE users CASCADE").update();
        jdbc.sql("TRUNCATE webhook_events CASCADE").update();
    }

    AuthUser user(Role role, Point location, Integer capacity) {
        UUID id = accounts.create(UUID.randomUUID() + "@test.local", "unused", role.name(), role, location, capacity);
        return new AuthUser(id, role);
    }

    String bearer(AuthUser user) {
        return "Bearer " + jwt.issue(user.id(), user.role());
    }

    AuthUser restaurant() {
        AuthUser restaurant = user(Role.RESTAURANT, HOME, null);
        jdbc.sql("INSERT INTO menu_items (restaurant_id, name, price) VALUES (:r, 'Biryani', 250)")
                .param("r", restaurant.id()).update();
        return restaurant;
    }

    AuthUser rider(double latOffset, int capacity) {
        AuthUser rider = user(Role.RIDER, null, capacity);
        locations.record(rider.id(), HOME.lat() + latOffset, HOME.lng());
        return rider;
    }

    CreateOrderRequest request(AuthUser restaurant, int quantity) {
        return new CreateOrderRequest(restaurant.id(),
                List.of(new CreateOrderRequest.Line(null, "Biryani", quantity)), null);
    }

    UUID placedOrder(AuthUser customer, AuthUser restaurant) {
        return orders.create(customer, UUID.randomUUID().toString(), request(restaurant, 1)).order().id();
    }

    UUID readyOrder(AuthUser customer, AuthUser restaurant) {
        UUID id = placedOrder(customer, restaurant);
        payments.process("evt_" + id, "payment.succeeded", id, new BigDecimal("250.00"));
        orders.transition(restaurant, id, OrderStatus.READY);
        return id;
    }

    void forceExpiry(UUID offerId) {
        jdbc.sql("UPDATE rider_offers SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", offerId).update();
    }

    long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    /** Releases all tasks at once and reports whether each one succeeded. */
    static List<Boolean> race(List<Callable<?>> tasks) throws Exception {
        var pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        task.call();
                        return true;
                    } catch (Exception e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}

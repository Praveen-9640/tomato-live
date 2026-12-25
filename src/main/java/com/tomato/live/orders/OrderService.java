package com.tomato.live.orders;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import com.tomato.live.dispatch.DispatchQueue;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {
    public record Created(OrderView order, boolean isNew) {
    }

    private record Priced(UUID id, String name, BigDecimal price, int quantity) {
    }

    private record Locked(OrderStatus status, String paymentStatus, UUID customerId, UUID restaurantId,
                          UUID riderId) {
    }

    private record Existing(UUID id, String hash) {
    }

    private final JdbcClient jdbc;
    private final DispatchQueue queue;
    private final ApplicationEventPublisher events;

    public OrderService(JdbcClient jdbc, DispatchQueue queue, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.queue = queue;
        this.events = events;
    }

    @Transactional
    public Created create(AuthUser user, String key, CreateOrderRequest request) {
        if (user.role() != Role.CUSTOMER) {
            throw ApiException.forbidden();
        }
        if (key == null || key.isBlank() || key.length() > 100) {
            throw ApiException.badRequest("Idempotency-Key must be 1 to 100 characters");
        }
        String hash = hash(request);
        Optional<Existing> prior = findByKey(user.id(), key);
        if (prior.isPresent()) {
            return replay(prior.get(), hash);
        }

        boolean open = jdbc.sql("SELECT is_open FROM restaurants WHERE id = :id")
                .param("id", request.restaurant_id()).query(Boolean.class).optional()
                .orElseThrow(() -> ApiException.notFound("Restaurant"));
        if (!open) {
            throw ApiException.conflict("RESTAURANT_CLOSED", "Restaurant is not accepting orders");
        }
        List<Priced> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CreateOrderRequest.Line line : request.items()) {
            Priced item = price(request.restaurant_id(), line);
            lines.add(item);
            total = total.add(item.price().multiply(BigDecimal.valueOf(item.quantity())));
        }

        UUID id = UUID.randomUUID();
        Double lat = request.delivery() == null ? null : request.delivery().lat();
        Double lng = request.delivery() == null ? null : request.delivery().lng();
        if (lat == null) {
            var saved = jdbc.sql("""
                    SELECT ST_Y(location::geometry) AS lat, ST_X(location::geometry) AS lng
                    FROM customers WHERE id = :id AND location IS NOT NULL""")
                    .param("id", user.id()).query().listOfRows();
            if (saved.isEmpty()) {
                throw ApiException.badRequest("delivery location is required");
            }
            lat = (Double) saved.get(0).get("lat");
            lng = (Double) saved.get(0).get("lng");
        }
        int inserted = jdbc.sql("""
                INSERT INTO orders (id, customer_id, restaurant_id, status, total, delivery_location,
                                    idempotency_key, request_hash)
                VALUES (:id, :c, :r, 'PLACED', :total, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                        :key, :hash)
                ON CONFLICT (customer_id, idempotency_key) DO NOTHING""")
                .param("id", id).param("c", user.id()).param("r", request.restaurant_id()).param("total", total)
                .param("lng", lng).param("lat", lat).param("key", key).param("hash", hash).update();
        if (inserted == 0) {
            // A concurrent request with the same key committed first.
            return replay(findByKey(user.id(), key).orElseThrow(), hash);
        }
        for (Priced line : lines) {
            jdbc.sql("""
                    INSERT INTO order_items (order_id, menu_item_id, name, quantity, unit_price)
                    VALUES (:o, :m, :name, :q, :price)""")
                    .param("o", id).param("m", line.id()).param("name", line.name())
                    .param("q", line.quantity()).param("price", line.price()).update();
        }
        return new Created(load(id), true);
    }

    private Optional<Existing> findByKey(UUID customerId, String key) {
        return jdbc.sql("SELECT id, request_hash FROM orders WHERE customer_id = :c AND idempotency_key = :k")
                .param("c", customerId).param("k", key)
                .query((rs, n) -> new Existing(rs.getObject("id", UUID.class), rs.getString("request_hash")))
                .optional();
    }

    private Created replay(Existing existing, String hash) {
        if (!existing.hash().equals(hash)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "Key was used with a different payload");
        }
        return new Created(load(existing.id()), false);
    }

    private Priced price(UUID restaurantId, CreateOrderRequest.Line line) {
        if (line.menu_item_id() == null && line.name() == null) {
            throw ApiException.badRequest("Each item needs menu_item_id or name");
        }
        String column = line.menu_item_id() != null ? "id" : "name";
        Object value = line.menu_item_id() != null ? line.menu_item_id() : line.name();
        return jdbc.sql("SELECT id, name, price FROM menu_items WHERE restaurant_id = :r AND available AND "
                        + column + " = :v")
                .param("r", restaurantId).param("v", value)
                .query((rs, n) -> new Priced(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getBigDecimal("price"), line.quantity()))
                .optional()
                .orElseThrow(() -> ApiException.badRequest("Menu item is not available at this restaurant"));
    }

    static String hash(CreateOrderRequest request) {
        String lines = String.join("\n", request.items().stream()
                .map(l -> l.menu_item_id() + "|" + l.name() + "|" + l.quantity()).sorted().toList());
        String canonical = request.restaurant_id() + "\n" + lines + "\n" + request.delivery();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public OrderView get(AuthUser user, UUID id) {
        OrderView order = load(id);
        boolean participant = user.isAdmin() || user.id().equals(order.customerId())
                || user.id().equals(order.restaurantId()) || user.id().equals(order.riderId());
        if (!participant) {
            throw ApiException.forbidden();
        }
        return order;
    }

    public List<OrderView> list(AuthUser user, int limit) {
        return jdbc.sql("""
                SELECT id FROM orders
                WHERE :admin OR customer_id = :u OR restaurant_id = :u OR rider_id = :u
                ORDER BY created_at DESC LIMIT :limit""")
                .param("admin", user.isAdmin()).param("u", user.id()).param("limit", limit)
                .query(Db.UUID_COLUMN).list().stream().map(this::load).toList();
    }

    private OrderView load(UUID id) {
        List<OrderView.Item> items = jdbc.sql("""
                SELECT menu_item_id, name, quantity, unit_price FROM order_items WHERE order_id = :id ORDER BY id""")
                .param("id", id)
                .query((rs, n) -> new OrderView.Item(rs.getObject("menu_item_id", UUID.class), rs.getString("name"),
                        rs.getInt("quantity"), rs.getBigDecimal("unit_price")))
                .list();
        return jdbc.sql("SELECT * FROM orders WHERE id = :id").param("id", id)
                .query((rs, n) -> new OrderView(id, OrderStatus.valueOf(rs.getString("status")),
                        rs.getBigDecimal("total"), rs.getString("payment_status"),
                        rs.getObject("customer_id", UUID.class), rs.getObject("restaurant_id", UUID.class),
                        rs.getObject("rider_id", UUID.class), items, Db.instant(rs, "created_at"),
                        Db.instant(rs, "paid_at"), Db.instant(rs, "accepted_at"), Db.instant(rs, "ready_at"),
                        Db.instant(rs, "assigned_at"), Db.instant(rs, "picked_up_at"),
                        Db.instant(rs, "delivered_at"), Db.instant(rs, "cancelled_at")))
                .optional().orElseThrow(() -> ApiException.notFound("Order"));
    }

    /** Holds the order row lock for the whole transition. Repeating the current status is a no-op. */
    @Transactional
    public OrderView transition(AuthUser user, UUID id, OrderStatus target) {
        Locked order = jdbc.sql("""
                SELECT status, payment_status, customer_id, restaurant_id, rider_id
                FROM orders WHERE id = :id FOR UPDATE""")
                .param("id", id)
                .query((rs, n) -> new Locked(OrderStatus.valueOf(rs.getString("status")),
                        rs.getString("payment_status"), rs.getObject("customer_id", UUID.class),
                        rs.getObject("restaurant_id", UUID.class), rs.getObject("rider_id", UUID.class)))
                .optional().orElseThrow(() -> ApiException.notFound("Order"));
        authorize(user, order, target);
        if (order.status() == target) {
            return load(id);
        }
        if (!OrderStateMachine.canTransition(order.status(), target)) {
            throw ApiException.conflict("ILLEGAL_TRANSITION", order.status() + " cannot become " + target);
        }
        if (target == OrderStatus.ACCEPTED && !order.paymentStatus().equals("PAID")) {
            throw ApiException.conflict("PAYMENT_REQUIRED", "Payment has not been verified");
        }
        if (target == OrderStatus.PICKED_UP && order.riderId() == null) {
            throw ApiException.conflict("NO_RIDER", "No rider has accepted this order");
        }
        String stamp = switch (target) {
            case ACCEPTED -> "accepted_at";
            case READY -> "ready_at";
            case PICKED_UP -> "picked_up_at";
            case DELIVERED -> "delivered_at";
            case CANCELLED -> "cancelled_at";
            case PLACED -> throw new IllegalStateException("PLACED is never a target");
        };
        jdbc.sql("UPDATE orders SET status = :s, " + stamp + " = clock_timestamp() WHERE id = :id")
                .param("s", target.name()).param("id", id).update();

        if (target == OrderStatus.READY) {
            queue.enqueue(id);
        } else if (target == OrderStatus.DELIVERED) {
            queue.releaseRider(order.riderId());
            events.publishEvent(new OrderChanged(id, "ORDER_DELIVERED"));
        } else if (target == OrderStatus.CANCELLED) {
            queue.cancel(id);
            jdbc.sql("""
                    UPDATE orders SET rider_id = NULL,
                      payment_status = CASE WHEN payment_status = 'PAID' THEN 'REFUND_PENDING' ELSE payment_status END
                    WHERE id = :id""").param("id", id).update();
        }
        events.publishEvent(new OrderChanged(id, "ORDER_STATUS_CHANGED"));
        return load(id);
    }

    private void authorize(AuthUser user, Locked order, OrderStatus target) {
        boolean restaurant = user.id().equals(order.restaurantId());
        boolean allowed = user.isAdmin() || switch (target) {
            case ACCEPTED, READY -> restaurant;
            case PICKED_UP, DELIVERED -> user.id().equals(order.riderId());
            case CANCELLED -> restaurant || user.id().equals(order.customerId());
            case PLACED -> false;
        };
        if (!allowed) {
            throw ApiException.forbidden();
        }
    }
}

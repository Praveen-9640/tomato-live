package com.tomato.live.tracking;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import com.tomato.live.orders.OrderChanged;
import com.tomato.live.riders.RiderMoved;
import com.tomato.live.security.AuthUser;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Subscribers live in this process, so SSE assumes a single application instance. */
@Service
public class TrackingService {
    public record Rider(UUID id, Double lat, Double lng) {
    }

    public record Payload(UUID orderId, String status, Rider rider, Integer etaMinutes, Instant timestamp) {
    }

    private final Map<UUID, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final EtaService etas;
    private final JdbcClient jdbc;

    public TrackingService(EtaService etas, JdbcClient jdbc) {
        this.etas = etas;
        this.jdbc = jdbc;
    }

    public SseEmitter subscribe(AuthUser user, UUID orderId) {
        EtaService.State state = etas.state(orderId);
        if (!user.isAdmin() && !user.id().equals(state.customerId())) {
            throw ApiException.forbidden();
        }
        SseEmitter emitter = new SseEmitter(30 * 60 * 1000L);
        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> remove(orderId, emitter));
        emitter.onError(e -> remove(orderId, emitter));
        subscribers.compute(orderId, (k, list) -> {
            List<SseEmitter> result = list == null ? new CopyOnWriteArrayList<>() : list;
            result.add(emitter);
            return result;
        });
        send(orderId, emitter, "ORDER_STATUS_CHANGED", payload(etas.state(orderId)));
        return emitter;
    }

    @Async("trackingExecutor")
    @TransactionalEventListener(fallbackExecution = true)
    public void onOrderChanged(OrderChanged event) {
        if (!subscribers.containsKey(event.orderId())) {
            return;
        }
        EtaService.State state = etas.state(event.orderId());
        broadcast(state, event.eventType());
        if (state.eta().minutes() != null) {
            broadcast(state, "ETA_UPDATED");
        }
        boolean finished = state.status().equals("DELIVERED") || state.status().equals("CANCELLED");
        if (finished && event.eventType().equals("ORDER_STATUS_CHANGED")) {
            subscribers.getOrDefault(event.orderId(), List.of()).forEach(SseEmitter::complete);
            subscribers.remove(event.orderId());
        }
    }

    @Async("trackingExecutor")
    @TransactionalEventListener(fallbackExecution = true)
    public void onRiderMoved(RiderMoved event) {
        if (subscribers.isEmpty()) {
            return;
        }
        List<UUID> orders = jdbc.sql(
                        "SELECT id FROM orders WHERE rider_id = :r AND status IN ('READY','PICKED_UP')")
                .param("r", event.riderId()).query(Db.UUID_COLUMN).list();
        for (UUID orderId : orders) {
            if (subscribers.containsKey(orderId)) {
                EtaService.State state = etas.state(orderId);
                broadcast(state, "RIDER_LOCATION_UPDATED");
                broadcast(state, "ETA_UPDATED");
            }
        }
    }

    /** Comment frames surface dead connections so they get removed. */
    @Scheduled(fixedRate = 15_000)
    public void heartbeat() {
        subscribers.forEach((orderId, list) -> list.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException e) {
                remove(orderId, emitter);
            }
        }));
    }

    private void broadcast(EtaService.State state, String type) {
        Payload payload = payload(state);
        subscribers.getOrDefault(state.orderId(), List.of())
                .forEach(emitter -> send(state.orderId(), emitter, type, payload));
    }

    private Payload payload(EtaService.State state) {
        Rider rider = state.riderId() == null ? null : new Rider(state.riderId(),
                state.fix() == null ? null : state.fix().lat(), state.fix() == null ? null : state.fix().lng());
        return new Payload(state.orderId(), state.status(), rider, state.eta().minutes(), Instant.now());
    }

    private void send(UUID orderId, SseEmitter emitter, String type, Payload payload) {
        try {
            emitter.send(SseEmitter.event().name(type).data(payload));
        } catch (IOException | IllegalStateException e) {
            remove(orderId, emitter);
        }
    }

    private void remove(UUID orderId, SseEmitter emitter) {
        subscribers.computeIfPresent(orderId, (k, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }
}

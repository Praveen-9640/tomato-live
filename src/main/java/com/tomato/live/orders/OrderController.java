package com.tomato.live.orders;

import com.tomato.live.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    public record StatusRequest(@NotNull OrderStatus status) {
    }

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    @Operation(summary = "Create an order (201), or return the original for a repeated Idempotency-Key (200)")
    ResponseEntity<OrderView> create(@AuthenticationPrincipal AuthUser user,
                                     @RequestHeader("Idempotency-Key") String key,
                                     @Valid @RequestBody CreateOrderRequest request) {
        OrderService.Created created = orders.create(user, key, request);
        return ResponseEntity.status(created.isNew() ? 201 : 200).body(created.order());
    }

    @GetMapping("/{id}")
    OrderView get(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        return orders.get(user, id);
    }

    @GetMapping
    List<OrderView> list(@AuthenticationPrincipal AuthUser user, @RequestParam(defaultValue = "20") int limit) {
        return orders.list(user, Math.max(1, Math.min(limit, 100)));
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Move an order through its state machine; illegal moves return 409")
    OrderView status(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                     @Valid @RequestBody StatusRequest request) {
        return orders.transition(user, id, request.status());
    }
}

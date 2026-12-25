package com.tomato.live.tracking;

import com.tomato.live.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class TrackingController {
    private final TrackingService tracking;

    public TrackingController(TrackingService tracking) {
        this.tracking = tracking;
    }

    @GetMapping("/api/orders/{id}/track")
    @Operation(summary = "text/event-stream of ORDER_STATUS_CHANGED, RIDER_ASSIGNED, RIDER_LOCATION_UPDATED, "
            + "ETA_UPDATED and ORDER_DELIVERED")
    SseEmitter track(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        return tracking.subscribe(user, id);
    }
}

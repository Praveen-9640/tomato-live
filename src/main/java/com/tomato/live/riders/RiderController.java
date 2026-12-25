package com.tomato.live.riders;

import com.tomato.live.common.ApiException;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/riders/{id}")
public class RiderController {
    public record LocationRequest(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                                  @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    public record RiderStatus(UUID id, boolean online, Instant lastSeenAt, Double lat, Double lng) {
    }

    private final RiderLocationService locations;

    public RiderController(RiderLocationService locations) {
        this.locations = locations;
    }

    @PostMapping("/location")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void location(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                  @Valid @RequestBody LocationRequest request) {
        if (user.role() != Role.RIDER || !user.id().equals(id)) {
            throw ApiException.forbidden();
        }
        locations.record(id, request.lat(), request.lng());
    }

    @GetMapping
    RiderStatus status(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        if (!user.isAdmin() && !user.id().equals(id)) {
            throw ApiException.forbidden();
        }
        return locations.latest(id)
                .map(f -> new RiderStatus(id, f.online(), f.lastSeenAt(), f.lat(), f.lng()))
                .orElse(new RiderStatus(id, false, null, null, null));
    }
}

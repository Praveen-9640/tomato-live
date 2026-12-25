package com.tomato.live.support;

import com.tomato.live.riders.RiderLocationService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class RiderLocationTool {
    private final RiderLocationService locations;

    public RiderLocationTool(RiderLocationService locations) {
        this.locations = locations;
    }

    public Optional<RiderLocationService.RiderFix> latest(UUID riderId) {
        return locations.latest(riderId);
    }
}

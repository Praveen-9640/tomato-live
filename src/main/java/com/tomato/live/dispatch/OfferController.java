package com.tomato.live.dispatch;

import com.tomato.live.common.ApiException;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/riders/{id}/offers")
public class OfferController {
    private final DispatchService dispatch;

    public OfferController(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @GetMapping
    Map<String, List<DispatchService.Offer>> offers(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id) {
        if (!user.isAdmin()) {
            requireSelf(user, id);
        }
        return Map.of("offers", dispatch.openOffers(id));
    }

    @PostMapping("/{offerId}/accept")
    Map<String, Object> accept(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                               @PathVariable UUID offerId) {
        requireSelf(user, id);
        DispatchService.Offer offer = dispatch.accept(id, offerId);
        return Map.of("offer_id", offer.offer_id(), "order_id", offer.order_id(), "status", "ACCEPTED");
    }

    @PostMapping("/{offerId}/reject")
    Map<String, Object> reject(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                               @PathVariable UUID offerId) {
        requireSelf(user, id);
        dispatch.reject(id, offerId);
        return Map.of("offer_id", offerId, "status", "REJECTED");
    }

    private void requireSelf(AuthUser user, UUID riderId) {
        if (user.role() != Role.RIDER || !user.id().equals(riderId)) {
            throw ApiException.forbidden();
        }
    }
}

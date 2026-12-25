package com.tomato.live.orders;

import java.util.UUID;

/** Published inside a transaction; listeners run after commit. */
public record OrderChanged(UUID orderId, String eventType) {
}

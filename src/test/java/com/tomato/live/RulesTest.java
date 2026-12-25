package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;

import com.tomato.live.common.Geo;
import com.tomato.live.orders.OrderStateMachine;
import com.tomato.live.orders.OrderStatus;
import com.tomato.live.payments.WebhookSignature;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class RulesTest {
    @Test
    void stateMachine() {
        assertThat(OrderStateMachine.canTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED)).isTrue();
        assertThat(OrderStateMachine.canTransition(OrderStatus.PICKED_UP, OrderStatus.CANCELLED)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.PLACED, OrderStatus.READY)).isFalse();
    }

    @Test
    void signature() {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = "t=1000,v1=" + HexFormat.of().formatHex(WebhookSignature.sign("s", "1000", body));
        assertThat(WebhookSignature.verify(header, body, "s", 1000, 300)).isEqualTo(WebhookSignature.Result.VALID);
        assertThat(WebhookSignature.verify(header, body, "s", 2000, 300)).isEqualTo(WebhookSignature.Result.STALE);
        assertThat(WebhookSignature.verify(header, body, "x", 1000, 300))
                .isEqualTo(WebhookSignature.Result.MISMATCH);
        assertThat(WebhookSignature.verify("junk", body, "s", 1000, 300))
                .isEqualTo(WebhookSignature.Result.MALFORMED);
    }

    @Test
    void eta() {
        var a = new Geo.Point(16.5, 80.6);
        var b = new Geo.Point(16.509, 80.6); // about 1 km north
        assertThat(Geo.haversineKm(a, b)).isBetween(0.99, 1.01);
        assertThat(Geo.etaMinutes(25, 1.3, a, b)).isEqualTo(4);
    }
}

package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tomato.live.common.ApiException;
import com.tomato.live.orders.OrderStatus;
import com.tomato.live.payments.WebhookSignature;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class ApiIT extends IntegrationTestBase {

    private ResultActions webhook(UUID order, String eventId, String amount, String secret) throws Exception {
        String body = "{\"id\":\"%s\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":%s}}"
                .formatted(eventId, order, amount);
        String t = Long.toString(Instant.now().getEpochSecond());
        String v1 = HexFormat.of().formatHex(
                WebhookSignature.sign(secret, t, body.getBytes(StandardCharsets.UTF_8)));
        return mvc.perform(post("/api/payments/webhook").contentType(MediaType.APPLICATION_JSON)
                .header("X-Signature", "t=" + t + ",v1=" + v1).content(body));
    }

    @Test
    void webhookVerifiesSignatureAmountAndReplay() throws Exception {
        UUID order = placedOrder(user(Role.CUSTOMER, HOME, null), restaurant());
        webhook(order, "evt_1", "250.00", "wrong").andExpect(status().isUnauthorized());
        webhook(order, "evt_1", "1.00", "test-webhook-secret-only_r2_test").andExpect(status().isBadRequest());
        webhook(order, "evt_1", "250.00", "test-webhook-secret-only_r2_test").andExpect(status().isOk());
        webhook(order, "evt_1", "250.00", "test-webhook-secret-only_r2_test").andExpect(status().isConflict());
        webhook(order, "evt_2", "250.00", "test-webhook-secret-only_r2_test").andExpect(status().isConflict());
        assertThat(count("SELECT count(*) FROM payments")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM orders WHERE status = 'ACCEPTED'")).isEqualTo(1);
    }

    @Test
    void duplicateOrderCreationYieldsOneOrder() throws Exception {
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        AuthUser restaurant = restaurant();
        race(IntStream.range(0, 6).<Callable<?>>mapToObj(
                i -> () -> orders.create(customer, "same-key", request(restaurant, 1))).toList());
        assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM order_items")).isEqualTo(1);
        assertThatThrownBy(() -> orders.create(customer, "same-key", request(restaurant, 2)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void illegalTransitionsAndForeignAccessAreRejected() throws Exception {
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        AuthUser restaurant = restaurant();
        UUID order = placedOrder(customer, restaurant);
        assertThatThrownBy(() -> orders.transition(restaurant, order, OrderStatus.ACCEPTED))
                .hasMessageContaining("Payment");
        mvc.perform(post("/api/orders/{id}/status", order).header("Authorization", bearer(restaurant))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/orders/{id}/status", order).header("Authorization", bearer(restaurant))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"READY\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/orders/{id}", order).header("Authorization", bearer(user(Role.CUSTOMER, HOME, null))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/orders/{id}", order)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/stats").header("Authorization", bearer(customer)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/stats").header("Authorization", bearer(user(Role.ADMIN, null, null))))
                .andExpect(status().isOk());
    }

    @Test
    void trackingStreamIsPrivate() throws Exception {
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        UUID order = placedOrder(customer, restaurant());
        mvc.perform(get("/api/orders/{id}/track", order).header("Authorization", bearer(customer)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted());
        mvc.perform(get("/api/orders/{id}/track", order)
                        .header("Authorization", bearer(user(Role.CUSTOMER, HOME, null))))
                .andExpect(status().isForbidden());
    }

    @Test
    void supportAnswersFromRecords() throws Exception {
        AuthUser customer = user(Role.CUSTOMER, HOME, null);
        UUID order = placedOrder(customer, restaurant());
        mvc.perform(post("/api/support/ask").header("Authorization", bearer(customer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"order_id\":\"%s\",\"question\":\"When will my order arrive?\"}".formatted(order)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("PLACED"),
                        org.hamcrest.Matchers.containsString("cannot be determined"))));
    }

    @Test
    void evalHooksKeepTheirContract() throws Exception {
        mvc.perform(post("/api/eval/actors").contentType(MediaType.APPLICATION_JSON).content("""
                        {"riders":2,"restaurants":1,"customers":1,"near":{"lat":16.5,"lng":80.6},"rider_capacity":2}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riders.length()").value(2))
                .andExpect(jsonPath("$.riders[0].capacity").value(2))
                .andExpect(jsonPath("$.restaurants[0].token").isNotEmpty())
                .andExpect(jsonPath("$.customers[0].capacity").doesNotExist());
        AuthUser rider = rider(0.001, 2);
        mvc.perform(get("/api/riders/{id}/offers", rider.id()).header("Authorization", bearer(rider)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.offers").isArray());
    }
}

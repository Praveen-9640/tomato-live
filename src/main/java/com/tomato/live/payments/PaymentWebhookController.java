package com.tomato.live.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.config.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentWebhookController {
    private final PaymentService payments;
    private final AppProperties props;
    private final ObjectMapper mapper;

    public PaymentWebhookController(PaymentService payments, AppProperties props, ObjectMapper mapper) {
        this.payments = payments;
        this.props = props;
        this.mapper = mapper;
    }

    @PostMapping("/api/payments/webhook")
    @Operation(summary = "Signed payment webhook; replays return 409",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json", examples = @ExampleObject(value = """
                    {"id":"evt_123","type":"payment.succeeded",
                     "data":{"order_id":"00000000-0000-0000-0000-000000000000","amount":250.00}}"""))))
    Map<String, Object> webhook(@RequestHeader(value = "X-Signature", required = false) String signature,
                                @RequestBody byte[] body) {
        WebhookSignature.Result result = WebhookSignature.verify(signature, body, props.webhookSecret(),
                Instant.now().getEpochSecond(), props.webhookToleranceSeconds());
        if (result != WebhookSignature.Result.VALID) {
            throw ApiException.unauthorized("Webhook signature rejected: " + result);
        }
        String eventId;
        String type;
        UUID orderId;
        JsonNode data;
        try {
            JsonNode event = mapper.readTree(body);
            eventId = event.path("id").asText("");
            type = event.path("type").asText("");
            data = event.path("data");
            orderId = type.startsWith("payment.") ? UUID.fromString(data.path("order_id").asText("")) : null;
        } catch (IOException | IllegalArgumentException e) {
            throw ApiException.badRequest("Malformed event");
        }
        if (eventId.isBlank() || eventId.length() > 100 || type.isBlank() || type.length() > 60) {
            throw ApiException.badRequest("Event id and type are required");
        }
        return payments.process(eventId, type, orderId,
                data.path("amount").isNumber() ? data.path("amount").decimalValue() : null);
    }
}

package com.tomato.live.support;

import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.support.composer", havingValue = "deterministic", matchIfMissing = true)
public class DeterministicComposer implements AnswerComposer {

    @Override
    public String compose(Intent intent, SupportFacts facts) {
        if (intent == Intent.UNSUPPORTED) {
            return "I can answer where your order is, why it is late, when it will arrive, "
                    + "or what is happening with the delivery.";
        }
        var order = facts.order();
        StringBuilder text = new StringBuilder("Your order from ").append(order.restaurant())
                .append(" has status ").append(order.status()).append(" and payment status ")
                .append(order.paymentStatus()).append('.');
        if (order.status().equals("DELIVERED") || order.status().equals("CANCELLED")) {
            if (intent == Intent.LATE) {
                delays(text, facts);
            }
            return text.toString();
        }
        text.append(order.riderId() == null ? " No rider is assigned yet." : " Rider " + order.riderName()
                + " is assigned.");
        if (intent == Intent.WHERE || intent == Intent.STATUS) {
            var rider = facts.rider();
            if (rider == null) {
                text.append(" The rider location cannot be determined.");
            } else {
                long age = Duration.between(rider.lastSeenAt(), order.now()).toSeconds();
                text.append(String.format(Locale.ROOT, " Last reported rider position: %.5f, %.5f (%d seconds ago%s).",
                        rider.lat(), rider.lng(), Math.max(0, age), rider.online() ? "" : ", out of date"));
            }
        }
        if (intent == Intent.LATE) {
            delays(text, facts);
        }
        if (facts.eta() != null) {
            text.append(facts.eta().minutes() == null
                    ? " An arrival time cannot be determined because " + facts.eta().basis() + "."
                    : " Estimated arrival in about " + facts.eta().minutes() + " minutes, based on distance.");
        }
        return text.toString();
    }

    private void delays(StringBuilder text, SupportFacts facts) {
        for (var category : facts.delays()) {
            String sentence = switch (category) {
                case PAYMENT_DELAY -> " Payment confirmation took, or is taking, more than 5 minutes.";
                case RESTAURANT_PREPARATION_DELAY -> " Restaurant preparation exceeded 20 minutes.";
                case RIDER_UNAVAILABLE -> " Finding a rider took, or is taking, more than 2 minutes.";
                case LOCATION_STALE -> " The rider has not reported a recent location.";
                case RIDER_MOVING_SLOWLY -> " The rider's recent location updates show slow movement.";
                case UNKNOWN -> " The recorded data does not show a cause of delay.";
            };
            text.append(sentence);
        }
    }
}

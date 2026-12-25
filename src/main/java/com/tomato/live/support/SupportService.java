package com.tomato.live.support;

import com.tomato.live.common.ApiException;
import com.tomato.live.riders.RiderLocationService.RiderFix;
import com.tomato.live.security.AuthUser;
import com.tomato.live.tracking.EtaService.Eta;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class SupportService {
    public record Answer(UUID order_id, Intent intent, String answer, List<DelayClassifier.Category> delay_categories,
                         List<String> tools_used) {
    }

    private final OrderLookupTool orderTool;
    private final RiderLocationTool locationTool;
    private final ETACalculationTool etaTool;
    private final DelayAnalysisTool delayTool;
    private final AnswerComposer composer;

    public SupportService(OrderLookupTool orderTool, RiderLocationTool locationTool, ETACalculationTool etaTool,
                          DelayAnalysisTool delayTool, AnswerComposer composer) {
        this.orderTool = orderTool;
        this.locationTool = locationTool;
        this.etaTool = etaTool;
        this.delayTool = delayTool;
        this.composer = composer;
    }

    public Answer ask(AuthUser user, UUID orderId, String question) {
        OrderLookupTool.OrderFacts order = orderTool.lookup(orderId);
        if (!user.isAdmin() && !user.id().equals(order.customerId())) {
            throw ApiException.forbidden();
        }
        List<String> used = new ArrayList<>(List.of("OrderLookupTool"));
        Intent intent = Intent.of(question);
        RiderFix fix = null;
        Eta eta = null;
        List<DelayClassifier.Category> delays = List.of();
        if (intent != Intent.UNSUPPORTED) {
            if (order.riderId() != null) {
                fix = locationTool.latest(order.riderId()).orElse(null);
                used.add("RiderLocationTool");
            }
            if (!order.status().equals("DELIVERED") && !order.status().equals("CANCELLED")) {
                eta = etaTool.calculate(orderId);
                used.add("ETACalculationTool");
            }
            if (intent == Intent.LATE) {
                delays = delayTool.analyze(order, fix);
                used.add("DelayAnalysisTool");
            }
        }
        String text = composer.compose(intent, new SupportFacts(order, fix, eta, delays));
        return new Answer(orderId, intent, text, delays, used);
    }
}

package com.tomato.live.support;

import com.tomato.live.riders.RiderLocationService.RiderFix;
import com.tomato.live.tracking.EtaService.Eta;
import java.util.List;

/** Only what the tools returned; fields are null when the tool was not needed or found nothing. */
public record SupportFacts(OrderLookupTool.OrderFacts order, RiderFix rider, Eta eta,
                           List<DelayClassifier.Category> delays) {
}

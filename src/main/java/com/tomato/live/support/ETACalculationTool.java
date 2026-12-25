package com.tomato.live.support;

import com.tomato.live.tracking.EtaService;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class ETACalculationTool {
    private final EtaService etas;

    public ETACalculationTool(EtaService etas) {
        this.etas = etas;
    }

    public EtaService.Eta calculate(UUID orderId) {
        return etas.state(orderId).eta();
    }
}

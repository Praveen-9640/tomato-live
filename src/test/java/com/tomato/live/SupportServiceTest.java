package com.tomato.live;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tomato.live.common.ApiException;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.Role;
import com.tomato.live.support.AnswerComposer;
import com.tomato.live.support.DelayAnalysisTool;
import com.tomato.live.support.ETACalculationTool;
import com.tomato.live.support.OrderLookupTool;
import com.tomato.live.support.RiderLocationTool;
import com.tomato.live.support.SupportService;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SupportServiceTest {
    @Test
    void anotherCustomersOrderIsRefusedBeforeAnyOtherTool() {
        OrderLookupTool lookup = mock(OrderLookupTool.class);
        RiderLocationTool location = mock(RiderLocationTool.class);
        UUID order = UUID.randomUUID();
        when(lookup.lookup(order)).thenReturn(new OrderLookupTool.OrderFacts(order, UUID.randomUUID(), "READY",
                "PAID", "R", null, null, null, null, null, null, null, null, null, null, null));
        SupportService service = new SupportService(lookup, location, mock(ETACalculationTool.class),
                mock(DelayAnalysisTool.class), mock(AnswerComposer.class));
        assertThatThrownBy(() -> service.ask(new AuthUser(UUID.randomUUID(), Role.CUSTOMER), order, "Where?"))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(location);
    }
}

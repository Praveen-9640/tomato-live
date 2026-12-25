package com.tomato.live.support;

import com.tomato.live.security.AuthUser;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SupportController {
    public record Question(@NotNull UUID order_id,
                           @NotBlank @Size(max = 500) @Schema(example = "Where is my order?") String question) {
    }

    private final SupportService support;

    public SupportController(SupportService support) {
        this.support = support;
    }

    @PostMapping("/api/support/ask")
    SupportService.Answer ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody Question request) {
        return support.ask(user, request.order_id(), request.question());
    }
}

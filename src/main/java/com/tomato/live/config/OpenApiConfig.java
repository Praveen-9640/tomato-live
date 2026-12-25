package com.tomato.live.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    private static final String DESCRIPTION = """
            Send `Authorization: Bearer <token>` on every endpoint except register, login, the payment webhook and the eval hooks.

            Errors: `{"timestamp","status","error","message","path","details":[]}` with 400, 401, 403, 404, 409, 429 or 500.

            SSE: `curl -N -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/orders/{id}/track`

            Webhook: `X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>`

            Eval hooks exist only when `EVAL_ENDPOINTS_ENABLED=true`.
            """;

    @Bean
    OpenAPI openApi() {
        return new OpenAPI()
                .info(new Info().title("Tomato Live").version("1.0").description(DESCRIPTION))
                .components(new Components().addSecuritySchemes("bearer",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer"));
    }
}

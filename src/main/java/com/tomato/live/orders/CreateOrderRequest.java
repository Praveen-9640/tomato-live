package com.tomato.live.orders;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Any client-supplied total or price is ignored. */
public record CreateOrderRequest(
        @NotNull @JsonAlias("restaurantId") UUID restaurant_id,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Line> items,
        @Valid Location delivery) {

    public record Line(@JsonAlias("menuItemId") UUID menu_item_id,
                       @Size(max = 120) @Schema(example = "Biryani") String name,
                       @NotNull @Min(1) @Max(50) Integer quantity) {
    }

    public record Location(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                           @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }
}

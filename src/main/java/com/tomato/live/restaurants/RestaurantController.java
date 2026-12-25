package com.tomato.live.restaurants;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Db;
import com.tomato.live.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/restaurants/{id}")
public class RestaurantController {
    public record MenuItemRequest(@NotBlank @Size(max = 120) String name,
                                  @NotNull @DecimalMin("0.01") @Digits(integer = 8, fraction = 2) BigDecimal price) {
    }

    public record MenuItem(UUID id, String name, BigDecimal price, boolean available) {
    }

    public record Availability(@NotNull Boolean open) {
    }

    private final JdbcClient jdbc;

    public RestaurantController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/menu")
    List<MenuItem> menu(@PathVariable UUID id) {
        return jdbc.sql("SELECT id, name, price, available FROM menu_items WHERE restaurant_id = :id ORDER BY name")
                .param("id", id)
                .query((rs, n) -> new MenuItem(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getBigDecimal("price"), rs.getBoolean("available")))
                .list();
    }

    @PostMapping("/menu")
    @ResponseStatus(HttpStatus.CREATED)
    MenuItem addItem(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                     @Valid @RequestBody MenuItemRequest request) {
        requireOwner(user, id);
        UUID itemId = jdbc.sql("""
                INSERT INTO menu_items (restaurant_id, name, price) VALUES (:r, :name, :price) RETURNING id""")
                .param("r", id).param("name", request.name().trim()).param("price", request.price())
                .query(Db.UUID_COLUMN).single();
        return new MenuItem(itemId, request.name().trim(), request.price(), true);
    }

    @PostMapping("/availability")
    Availability availability(@AuthenticationPrincipal AuthUser user, @PathVariable UUID id,
                              @Valid @RequestBody Availability request) {
        requireOwner(user, id);
        jdbc.sql("UPDATE restaurants SET is_open = :open WHERE id = :id")
                .param("open", request.open()).param("id", id).update();
        return request;
    }

    private void requireOwner(AuthUser user, UUID restaurantId) {
        if (!user.isAdmin() && !user.id().equals(restaurantId)) {
            throw ApiException.forbidden();
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM restaurants WHERE id = :id)")
                .param("id", restaurantId).query(Boolean.class).single();
        if (!exists) {
            throw ApiException.notFound("Restaurant");
        }
    }
}

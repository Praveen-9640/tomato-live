package com.tomato.live.evaluation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tomato.live.common.Geo.Point;
import com.tomato.live.riders.RiderLocationService;
import com.tomato.live.security.JwtService;
import com.tomato.live.security.Role;
import com.tomato.live.users.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "app.eval-enabled", havingValue = "true")
public class EvalController {
    public record Near(@NotNull @DecimalMin("-89") @DecimalMax("89") Double lat,
                       @NotNull @DecimalMin("-179") @DecimalMax("179") Double lng) {
    }

    public record ActorsRequest(@NotNull @Min(0) @Max(1000) Integer riders,
                                @NotNull @Min(0) @Max(1000) Integer restaurants,
                                @NotNull @Min(0) @Max(1000) Integer customers,
                                @NotNull @Valid Near near,
                                @Min(1) @Max(10) Integer rider_capacity) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Actor(UUID id, String token, Integer capacity) {
    }

    public record Actors(List<Actor> riders, List<Actor> restaurants, List<Actor> customers) {
    }

    private final AccountService accounts;
    private final RiderLocationService locations;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private final JdbcClient jdbc;

    public EvalController(AccountService accounts, RiderLocationService locations, JwtService jwt,
                          PasswordEncoder encoder, JdbcClient jdbc) {
        this.accounts = accounts;
        this.locations = locations;
        this.jwt = jwt;
        this.encoder = encoder;
        this.jdbc = jdbc;
    }

    @PostMapping("/api/eval/actors")
    @Transactional
    public Actors actors(@Valid @RequestBody ActorsRequest request) {
        // One random, unrecorded password: eval actors authenticate only with the returned tokens.
        String hash = encoder.encode(UUID.randomUUID().toString());
        int capacity = request.rider_capacity() == null ? 2 : request.rider_capacity();
        List<Actor> riders = new ArrayList<>();
        for (int i = 0; i < request.riders(); i++) {
            Point at = jitter(request.near(), 0.008);
            UUID id = create(hash, Role.RIDER, "Rider " + (i + 1), null, capacity);
            locations.record(id, at.lat(), at.lng());
            riders.add(new Actor(id, jwt.issue(id, Role.RIDER), capacity));
        }
        List<Actor> restaurants = new ArrayList<>();
        for (int i = 0; i < request.restaurants(); i++) {
            UUID id = create(hash, Role.RESTAURANT, "Restaurant " + (i + 1), jitter(request.near(), 0.004), null);
            menu(id, "Biryani", "250.00");
            menu(id, "Dosa", "80.00");
            menu(id, "Meals", "150.00");
            restaurants.add(new Actor(id, jwt.issue(id, Role.RESTAURANT), null));
        }
        List<Actor> customers = new ArrayList<>();
        for (int i = 0; i < request.customers(); i++) {
            UUID id = create(hash, Role.CUSTOMER, "Customer " + (i + 1), jitter(request.near(), 0.015), null);
            customers.add(new Actor(id, jwt.issue(id, Role.CUSTOMER), null));
        }
        return new Actors(riders, restaurants, customers);
    }

    private UUID create(String hash, Role role, String name, Point at, Integer capacity) {
        return accounts.create("eval-" + UUID.randomUUID() + "@eval.local", hash, name, role, at, capacity);
    }

    private void menu(UUID restaurantId, String name, String price) {
        jdbc.sql("INSERT INTO menu_items (restaurant_id, name, price) VALUES (:r, :n, :p)")
                .param("r", restaurantId).param("n", name).param("p", new BigDecimal(price)).update();
    }

    private Point jitter(Near near, double degrees) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return new Point(near.lat() + random.nextDouble(-degrees, degrees),
                near.lng() + random.nextDouble(-degrees, degrees));
    }
}

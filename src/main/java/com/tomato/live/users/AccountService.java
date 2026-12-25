package com.tomato.live.users;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Geo.Point;
import com.tomato.live.security.Role;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final UserRepository users;
    private final JdbcClient jdbc;

    public AccountService(UserRepository users, JdbcClient jdbc) {
        this.users = users;
        this.jdbc = jdbc;
    }

    /** Creates the account and its role profile. */
    @Transactional
    public UUID create(String email, String passwordHash, String name, Role role, Point location, Integer capacity) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (users.existsByEmail(normalized)) {
            throw ApiException.conflict("EMAIL_TAKEN", "Email is already registered");
        }
        UUID id = UUID.randomUUID();
        users.saveAndFlush(new UserAccount(id, normalized, passwordHash, name, role));
        switch (role) {
            case CUSTOMER -> {
                jdbc.sql("INSERT INTO customers (id) VALUES (:id)").param("id", id).update();
                if (location != null) {
                    jdbc.sql("""
                            UPDATE customers SET location = ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography
                            WHERE id = :id""")
                            .param("lng", location.lng()).param("lat", location.lat()).param("id", id).update();
                }
            }
            case RESTAURANT -> {
                if (location == null) {
                    throw ApiException.badRequest("lat and lng are required for restaurants");
                }
                jdbc.sql("""
                        INSERT INTO restaurants (id, location)
                        VALUES (:id, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography)""")
                        .param("id", id).param("lng", location.lng()).param("lat", location.lat()).update();
            }
            case RIDER -> jdbc.sql("INSERT INTO riders (id, capacity) VALUES (:id, :capacity)")
                    .param("id", id).param("capacity", capacity == null ? 2 : capacity).update();
            case ADMIN -> { }
        }
        return id;
    }
}

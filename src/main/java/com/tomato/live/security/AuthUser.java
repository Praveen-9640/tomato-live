package com.tomato.live.security;

import java.util.UUID;

public record AuthUser(UUID id, Role role) {
    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}

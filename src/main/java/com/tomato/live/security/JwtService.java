package com.tomato.live.security;

import com.tomato.live.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;
    private final AppProperties props;

    public JwtService(AppProperties props) {
        this.props = props;
        this.key = Keys.hmacShaKeyFor(props.jwtSecret().getBytes(StandardCharsets.UTF_8));
    }

    public String issue(UUID id, Role role) {
        Instant now = Instant.now();
        return Jwts.builder().subject(id.toString()).claim("role", role.name())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(props.jwtExpiration())))
                .signWith(key).compact();
    }

    /** Throws JwtException or IllegalArgumentException for an invalid or expired token. */
    public AuthUser parse(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new AuthUser(UUID.fromString(claims.getSubject()), Role.valueOf(claims.get("role", String.class)));
    }
}

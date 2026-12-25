package com.tomato.live.auth;

import com.tomato.live.common.ApiException;
import com.tomato.live.common.Geo.Point;
import com.tomato.live.security.AuthUser;
import com.tomato.live.security.JwtService;
import com.tomato.live.security.Role;
import com.tomato.live.users.AccountService;
import com.tomato.live.users.UserAccount;
import com.tomato.live.users.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record RegisterRequest(@NotBlank @Email @Size(max = 200) String email,
                                  @NotBlank @Size(min = 8, max = 72) String password,
                                  @NotBlank @Size(max = 120) String name,
                                  @NotNull Role role,
                                  @DecimalMin("-90") @DecimalMax("90") Double lat,
                                  @DecimalMin("-180") @DecimalMax("180") Double lng,
                                  @Min(1) @Max(10) Integer capacity) {
    }

    public record LoginRequest(@NotBlank String email, @NotBlank @Size(max = 72) String password) {
    }

    public record TokenResponse(UUID id, Role role, String token) {
    }

    public record MeResponse(UUID id, String email, String name, Role role) {
    }

    private final AccountService accounts;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthController(AccountService accounts, UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.accounts = accounts;
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    TokenResponse register(@Valid @RequestBody RegisterRequest request) {
        if (request.role() == Role.ADMIN) {
            throw ApiException.forbidden();
        }
        Point location = request.lat() == null || request.lng() == null
                ? null : new Point(request.lat(), request.lng());
        UUID id = accounts.create(request.email(), encoder.encode(request.password()), request.name(),
                request.role(), location, request.capacity());
        return new TokenResponse(id, request.role(), jwt.issue(id, request.role()));
    }

    @PostMapping("/login")
    TokenResponse login(@Valid @RequestBody LoginRequest request) {
        UserAccount user = users.findByEmail(request.email().trim().toLowerCase(Locale.ROOT))
                .filter(u -> encoder.matches(request.password(), u.getPasswordHash()))
                .orElseThrow(() -> ApiException.unauthorized("Invalid email or password"));
        return new TokenResponse(user.getId(), user.getRole(), jwt.issue(user.getId(), user.getRole()));
    }

    @GetMapping("/me")
    MeResponse me(@AuthenticationPrincipal AuthUser principal) {
        UserAccount user = users.findById(principal.id())
                .orElseThrow(() -> ApiException.unauthorized("Account no longer exists"));
        return new MeResponse(user.getId(), user.getEmail(), user.getName(), user.getRole());
    }
}

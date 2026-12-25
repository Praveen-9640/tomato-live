package com.tomato.live.users;

import com.tomato.live.config.AppProperties;
import com.tomato.live.security.Role;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Admins cannot self-register; the first one comes from ADMIN_EMAIL and ADMIN_PASSWORD. */
@Component
public class AdminBootstrap implements ApplicationRunner {
    private final AppProperties props;
    private final UserRepository users;
    private final AccountService accounts;
    private final PasswordEncoder encoder;

    public AdminBootstrap(AppProperties props, UserRepository users, AccountService accounts,
                          PasswordEncoder encoder) {
        this.props = props;
        this.users = users;
        this.accounts = accounts;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        String email = props.adminEmail();
        String password = props.adminPassword();
        if (email == null || email.isBlank() || password == null || password.length() < 12
                || users.existsByEmail(email.trim().toLowerCase(Locale.ROOT))) {
            return;
        }
        accounts.create(email, encoder.encode(password), "Administrator", Role.ADMIN, null, null);
    }
}

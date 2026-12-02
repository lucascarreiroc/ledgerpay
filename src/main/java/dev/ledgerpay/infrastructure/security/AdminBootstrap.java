package dev.ledgerpay.infrastructure.security;

import dev.ledgerpay.application.AuthService;
import dev.ledgerpay.domain.Role;
import dev.ledgerpay.persistence.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Creates the first administrator from environment variables, if configured and not yet present. */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AuthService authService;
    private final UserRepository users;
    private final String email;
    private final String password;

    public AdminBootstrap(AuthService authService, UserRepository users,
                          @Value("${ledgerpay.admin.email:}") String email,
                          @Value("${ledgerpay.admin.password:}") String password) {
        this.authService = authService;
        this.users = users;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (StringUtils.hasText(email) && StringUtils.hasText(password) && !users.existsByEmail(email.toLowerCase())) {
            authService.register(email, password, Role.ADMIN);
            log.info("Bootstrap administrator {} created", email);
        }
    }
}

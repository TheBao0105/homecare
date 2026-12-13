package com.homcare.homcare.account;

import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
class AdminBootstrap implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(AdminBootstrap.class);
    private final AccountService accounts;
    private final Validator validator;
    private final String email;
    private final String password;

    AdminBootstrap(AccountService accounts, Validator validator,
                   @Value("${HOMECARE_ADMIN_EMAIL:}") String email,
                   @Value("${HOMECARE_ADMIN_PASSWORD:}") String password) {
        this.accounts = accounts;
        this.validator = validator;
        this.email = email;
        this.password = password;
    }

    @Override
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            return;
        }
        if (accounts.hasAdmin()) {
            LOG.info("An administrator already exists. Skipping administrator setup.");
            return;
        }
        var input = new Registration(email.strip(), password, "Quản trị HomeCare", null);
        if (!validator.validate(input).isEmpty()) {
            throw new IllegalStateException("Configure both HOMECARE_ADMIN_EMAIL and a valid HOMECARE_ADMIN_PASSWORD.");
        }
        try {
            accounts.create(input.email(), input.password(), input.fullName(), null, AccountService.Role.ADMIN);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() != HttpStatus.CONFLICT) {
                throw exception;
            }
            throw new IllegalStateException("Bootstrap email already belongs to another account.", exception);
        }
    }
}

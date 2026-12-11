package com.homcare.homcare.account;

import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class AdminBootstrap implements ApplicationRunner {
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
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            return;
        }
        var input = new AccountController.Registration(email.strip(), password, "Quản trị HomeCare", null);
        if (!validator.validate(input).isEmpty()) {
            throw new IllegalStateException("Configure both HOMECARE_ADMIN_EMAIL and a valid HOMECARE_ADMIN_PASSWORD.");
        }
        try {
            accounts.create(input.email(), input.password(), input.fullName(), null, AccountService.Role.ADMIN);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() != HttpStatus.CONFLICT) {
                throw exception;
            }
            if (accounts.get(input.email()).role() != AccountService.Role.ADMIN) {
                throw new IllegalStateException("Bootstrap email already belongs to a non-administrator.");
            }
        }
    }
}

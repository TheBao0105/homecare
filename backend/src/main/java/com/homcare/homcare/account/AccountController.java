package com.homcare.homcare.account;

import java.security.Principal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
class AccountController {
    record Registration(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 10, max = 72) String password,
            @NotBlank @Size(max = 120) String fullName,
            @Pattern(regexp = "(?:[+0-9][0-9 .()-]{6,19})?") String phone) {}

    record Profile(@NotBlank @Size(max = 120) String fullName,
                   @Pattern(regexp = "(?:[+0-9][0-9 .()-]{6,19})?") String phone) {}

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/api/auth/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void csrf(CsrfToken token) {
        token.getToken();
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    AccountService.Account register(@Valid @RequestBody Registration input) {
        return accounts.create(input.email(), input.password(), input.fullName(), input.phone(),
                AccountService.Role.CUSTOMER);
    }

    @GetMapping("/api/auth/me")
    AccountService.Account me(Principal principal) {
        return accounts.get(principal.getName());
    }

    @PutMapping("/api/account/profile")
    AccountService.Account update(Principal principal, @Valid @RequestBody Profile input) {
        return accounts.update(principal.getName(), input.fullName(), input.phone());
    }

    @GetMapping("/api/admin/technicians")
    List<AccountService.Account> technicians() {
        return accounts.technicians();
    }

    @PostMapping("/api/admin/technicians")
    @ResponseStatus(HttpStatus.CREATED)
    AccountService.Account createTechnician(@Valid @RequestBody Registration input) {
        return accounts.create(input.email(), input.password(), input.fullName(), input.phone(),
                AccountService.Role.TECHNICIAN);
    }
}

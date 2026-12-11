package com.homcare.homcare.account;

import java.security.Principal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/account")
class AccountController {
    record Profile(@NotBlank @Size(max = 120) String fullName,
                   @Pattern(regexp = "(?:[+0-9][0-9 .()-]{6,19})?") String phone) {}

    private final AccountService accounts;

    AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PutMapping("/profile")
    AccountService.Account update(Principal principal, @Valid @RequestBody Profile input) {
        return accounts.update(principal.getName(), input.fullName(), input.phone());
    }
}

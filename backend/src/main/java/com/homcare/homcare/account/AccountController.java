package com.homcare.homcare.account;

import java.security.Principal;
import java.util.List;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/account")
class AccountController {
    record Profile(@NotBlank @Size(max = 120) String fullName,
                   @Pattern(regexp = "(?:[+0-9][0-9 .()-]{6,19})?") String phone) {}

    record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
                          @NotBlank @Size(min = 10, max = 72) String newPassword) {}

    private final AccountService accounts;

    private final TechnicianService team;

    AccountController(AccountService accounts, TechnicianService team) {
        this.team = team;
        this.accounts = accounts;
    }

    @GetMapping("/assignments")
    List<TechnicianService.Assignment> assignments(@AuthenticationPrincipal AccountService.Login technician) {
        return team.assignments(technician.accountId());
    }

    @PutMapping("/profile")
    AccountService.Account update(Principal principal, @Valid @RequestBody Profile input) {
        return accounts.update(principal.getName(), input.fullName(), input.phone());
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal AccountService.Login login,
                        @Valid @RequestBody PasswordChange input, HttpServletRequest request) throws ServletException {
        accounts.changePassword(login, input.currentPassword(), input.newPassword());
        request.logout();
    }
}

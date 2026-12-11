package com.homcare.homcare.account;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/technicians")
class AdminTechnicianController {
    private final AccountService accounts;

    AdminTechnicianController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    List<AccountService.Account> technicians() {
        return accounts.technicians();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AccountService.Account createTechnician(@Valid @RequestBody Registration input) {
        return accounts.create(input.email(), input.password(), input.fullName(), input.phone(),
                AccountService.Role.TECHNICIAN);
    }
}

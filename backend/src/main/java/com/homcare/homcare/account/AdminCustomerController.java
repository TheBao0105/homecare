package com.homcare.homcare.account;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/customers")
class AdminCustomerController {
    record Status(@NotNull Boolean enabled) {}

    private final CustomerAdminService customers;

    AdminCustomerController(CustomerAdminService customers) {
        this.customers = customers;
    }

    @GetMapping
    CustomerAdminService.Page list(@RequestParam(defaultValue = "") @Size(max = 254) String q,
                                   @RequestParam(required = false) Boolean enabled,
                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        return customers.list(q, enabled, page, size);
    }

    @PutMapping("/{id}/status")
    CustomerAdminService.Customer update(@PathVariable UUID id, @Valid @RequestBody Status status) {
        return customers.setEnabled(id, status.enabled());
    }
}

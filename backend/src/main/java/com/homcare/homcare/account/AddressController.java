package com.homcare.homcare.account;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/account/addresses")
class AddressController {
    private final com.homcare.homcare.catalog.CatalogService catalog;
    private final AccountService accounts;
    private final AddressService addresses;

    AddressController(AccountService accounts, AddressService addresses, com.homcare.homcare.catalog.CatalogService catalog) {
        this.catalog = catalog;
        this.accounts = accounts;
        this.addresses = addresses;
    }

    @GetMapping
    List<AddressService.Address> list(Principal principal) {
        return addresses.list(accounts.get(principal.getName()).id());
    }

    @GetMapping("/areas")
    List<com.homcare.homcare.catalog.CatalogService.Area> availableAddressAreas() {
        return catalog.areas(true);
    }

    @GetMapping("/{id}")
    AddressService.Address address(Principal principal, @PathVariable UUID id) {
        return addresses.get(accounts.get(principal.getName()).id(), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AddressService.Address create(Principal principal, @Valid @RequestBody AddressInput input) {
        return addresses.save(accounts.get(principal.getName()).id(), null, input);
    }

    @PutMapping("/{id}")
    AddressService.Address update(Principal principal, @PathVariable UUID id, @Valid @RequestBody AddressInput input) {
        return addresses.save(accounts.get(principal.getName()).id(), id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(Principal principal, @PathVariable UUID id) {
        addresses.archive(accounts.get(principal.getName()).id(), id);
    }
}

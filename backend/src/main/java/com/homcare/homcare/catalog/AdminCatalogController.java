package com.homcare.homcare.catalog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin")
class AdminCatalogController {
    record AreaInput(@NotBlank @Size(max = 120) String name, @NotNull Boolean active) {}

    private final CatalogService catalog;

    AdminCatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/services")
    List<CatalogService.Offering> services() {
        return catalog.list(null, null, true);
    }

    @PostMapping("/services")
    @ResponseStatus(HttpStatus.CREATED)
    CatalogService.Offering createService(@Valid @RequestBody ServiceInput input) {
        return catalog.save(null, input);
    }

    @PutMapping("/services/{id}")
    CatalogService.Offering updateService(@PathVariable UUID id, @Valid @RequestBody ServiceInput input) {
        return catalog.save(id, input);
    }

    @GetMapping("/areas")
    List<CatalogService.Area> areas() {
        return catalog.areas(true);
    }

    @PostMapping("/areas")
    @ResponseStatus(HttpStatus.CREATED)
    CatalogService.Area createArea(@Valid @RequestBody AreaInput input) {
        return catalog.saveArea(null, input.name(), input.active());
    }

    @PutMapping("/areas/{id}")
    CatalogService.Area updateArea(@PathVariable UUID id, @Valid @RequestBody AreaInput input) {
        return catalog.saveArea(id, input.name(), input.active());
    }
}

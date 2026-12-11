package com.homcare.homcare.catalog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
class CatalogController {
    record AreaInput(@NotBlank @Size(max = 120) String name, @NotNull Boolean active) {}

    record ServiceInput(@NotBlank @Size(max = 32) String categoryCode,
                        @NotBlank @Size(max = 120) String name,
                        @NotBlank @Size(max = 1500) String description,
                        @NotNull @Min(0) @Max(1000000000) Long priceVnd,
                        @NotNull @Min(15) @Max(480) Integer durationMinutes,
                        @NotNull Boolean active) {}

    private final CatalogService catalog;

    CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/api/categories")
    List<CatalogService.Category> categories() {
        return catalog.categories();
    }

    @GetMapping("/api/areas")
    List<CatalogService.Area> areas() {
        return catalog.areas(false);
    }

    @GetMapping("/api/services")
    List<CatalogService.Offering> services(@RequestParam(required = false) @Size(max = 32) String category,
                                          @RequestParam(required = false) @Size(max = 100) String q) {
        return catalog.list(category, q, false);
    }

    @GetMapping("/api/services/{id}")
    CatalogService.Offering service(@PathVariable UUID id) {
        return catalog.activeOffering(id);
    }

    @GetMapping("/api/admin/services")
    List<CatalogService.Offering> adminServices() {
        return catalog.list(null, null, true);
    }

    @PostMapping("/api/admin/services")
    @ResponseStatus(HttpStatus.CREATED)
    CatalogService.Offering createService(@Valid @RequestBody ServiceInput input) {
        return catalog.save(null, input);
    }

    @PutMapping("/api/admin/services/{id}")
    CatalogService.Offering updateService(@PathVariable UUID id, @Valid @RequestBody ServiceInput input) {
        return catalog.save(id, input);
    }

    @GetMapping("/api/admin/areas")
    List<CatalogService.Area> adminAreas() {
        return catalog.areas(true);
    }

    @PostMapping("/api/admin/areas")
    @ResponseStatus(HttpStatus.CREATED)
    CatalogService.Area createArea(@Valid @RequestBody AreaInput input) {
        return catalog.saveArea(null, input.name(), input.active());
    }

    @PutMapping("/api/admin/areas/{id}")
    CatalogService.Area updateArea(@PathVariable UUID id, @Valid @RequestBody AreaInput input) {
        return catalog.saveArea(id, input.name(), input.active());
    }
}

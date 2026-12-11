package com.homcare.homcare.catalog;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class CatalogController {
    private final CatalogService catalog;

    CatalogController(CatalogService catalog) {
        this.catalog = catalog;
    }

    @GetMapping("/categories")
    List<CatalogService.Category> categories() {
        return catalog.categories();
    }

    @GetMapping("/areas")
    List<CatalogService.Area> areas() {
        return catalog.areas(false);
    }

    @GetMapping("/services")
    List<CatalogService.Offering> services(@RequestParam(required = false) @Size(max = 32) String category,
                                          @RequestParam(required = false) @Size(max = 100) String q) {
        return catalog.list(category, q, false);
    }

    @GetMapping("/services/{id}")
    CatalogService.Offering service(@PathVariable UUID id) {
        return catalog.activeOffering(id);
    }
}

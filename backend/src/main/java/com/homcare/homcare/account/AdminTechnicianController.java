package com.homcare.homcare.account;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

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
    private final TechnicianService team;

    AdminTechnicianController(TechnicianService team) {
        this.team = team;
    }

    @GetMapping
    List<TechnicianService.Summary> technicians(@RequestParam(defaultValue = "") String q,
                                                @RequestParam(required = false) Boolean accepting) {
        return team.list(q, accepting);
    }

    @GetMapping("/{id}")
    TechnicianService.Detail technician(@PathVariable UUID id) {
        return team.detail(id.toString());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    TechnicianService.Summary createTechnician(@Valid @RequestBody TechnicianService.Input input) {
        return team.create(input).profile();
    }

    @PutMapping("/{id}")
    TechnicianService.Detail update(@PathVariable UUID id, @Valid @RequestBody TechnicianService.Input input) {
        return team.update(id.toString(), input);
    }
}

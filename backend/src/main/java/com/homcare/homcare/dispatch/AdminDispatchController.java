package com.homcare.homcare.dispatch;

import java.time.LocalDate;

import com.homcare.homcare.account.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Dispatch board. Spring Security limits /api/admin/** to the ADMIN role. */
@RestController
@RequestMapping("/api/admin/dispatch/bookings")
class AdminDispatchController {
    record Assign(@NotBlank @Size(max = 36) String technicianId) {}

    record Reassign(@NotBlank @Size(max = 36) String technicianId, @NotBlank @Size(max = 500) String reason) {}

    record Transition(@NotNull BookingStatus status, @Size(max = 500) String reason) {}

    record Collect(@Min(1) @Max(1_000_000_000) Long amountVnd) {}

    private final DispatchService dispatch;

    AdminDispatchController(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @GetMapping
    DispatchService.Page list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                              @RequestParam(required = false) String areaId,
                              @RequestParam(required = false) BookingStatus status,
                              @RequestParam(defaultValue = "false") boolean needsDispatch,
                              @RequestParam(defaultValue = "0") int page,
                              @RequestParam(defaultValue = "20") int size) {
        return dispatch.list(date, areaId, status, needsDispatch, page, size);
    }

    @GetMapping("/{id}")
    DispatchService.Detail detail(@PathVariable String id) {
        return dispatch.detail(id);
    }

    @PostMapping("/{id}/assign")
    DispatchService.Detail assign(@AuthenticationPrincipal AccountService.Login admin, @PathVariable String id,
                                  @Valid @RequestBody Assign input) {
        dispatch.assign(id, input.technicianId(), dispatch.actor(admin.accountId()));
        return dispatch.detail(id);
    }

    @PostMapping("/{id}/reassign")
    DispatchService.Detail reassign(@AuthenticationPrincipal AccountService.Login admin, @PathVariable String id,
                                    @Valid @RequestBody Reassign input) {
        dispatch.reassign(id, input.technicianId(), input.reason(), dispatch.actor(admin.accountId()));
        return dispatch.detail(id);
    }

    @PostMapping("/{id}/status")
    DispatchService.Detail status(@AuthenticationPrincipal AccountService.Login admin, @PathVariable String id,
                                  @Valid @RequestBody Transition input) {
        dispatch.advance(id, input.status(), input.reason(), dispatch.actor(admin.accountId()));
        return dispatch.detail(id);
    }

    @PostMapping("/{id}/payment")
    DispatchService.Detail collect(@AuthenticationPrincipal AccountService.Login admin, @PathVariable String id,
                                   @Valid @RequestBody(required = false) Collect input) {
        dispatch.recordPayment(id, input == null ? null : input.amountVnd(), dispatch.actor(admin.accountId()));
        return dispatch.detail(id);
    }
}

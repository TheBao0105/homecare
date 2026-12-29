package com.homcare.homcare.booking;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import com.homcare.homcare.booking.BookingStore.Page;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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

/** Điều phối (ADMIN): /api/admin/bookings. Màn hình điều phối của TV3 gọi các API này. */
@RestController
@RequestMapping("/api/admin/bookings")
class DispatchController {
    private final DispatchService dispatch;

    DispatchController(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @GetMapping
    Page<Booking> list(@RequestParam(required = false) BookingStatus status,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       @RequestParam(required = false) UUID areaId,
                       @RequestParam(defaultValue = "") @Size(max = 120) String q,
                       @RequestParam(defaultValue = "0") @Min(0) int page,
                       @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return dispatch.page(status, date, areaId == null ? null : areaId.toString(), q, page, size);
    }

    @GetMapping("/{id}")
    Detail detail(@PathVariable UUID id) {
        return dispatch.detail(id.toString());
    }

    @GetMapping("/{id}/candidates")
    List<DispatchService.Candidate> candidates(@PathVariable UUID id) {
        return dispatch.candidates(id.toString());
    }

    @PostMapping("/{id}/assign")
    Detail assign(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                  @Valid @RequestBody DispatchService.AssignRequest request) {
        return dispatch.assign(Actor.of(login), id.toString(), request.technicianId().toString());
    }

    @PostMapping("/{id}/reassign")
    Detail reassign(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                    @Valid @RequestBody DispatchService.ReassignRequest request) {
        return dispatch.reassign(Actor.of(login), id.toString(), request.technicianId().toString(),
                request.reason());
    }

    @PostMapping("/{id}/cancel")
    Detail cancel(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                  @Valid @RequestBody DispatchService.CancelRequest request) {
        return dispatch.cancel(Actor.of(login), id.toString(), request.reason());
    }
}

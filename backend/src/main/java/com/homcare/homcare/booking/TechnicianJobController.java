package com.homcare.homcare.booking;

import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Kỹ thuật viên: /api/technician/jobs. */
@RestController
@RequestMapping("/api/technician/jobs")
class TechnicianJobController {
    private final TechnicianJobService jobs;

    TechnicianJobController(TechnicianJobService jobs) {
        this.jobs = jobs;
    }

    /** scope=active: đơn đã xác nhận và đang làm. scope=done: 50 đơn hoàn thành gần nhất. */
    @GetMapping
    List<Booking> list(@AuthenticationPrincipal AccountService.Login login,
                       @RequestParam(defaultValue = "active") String scope) {
        return jobs.jobs(Actor.of(login), "done".equals(scope));
    }

    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return jobs.detail(Actor.of(login), id.toString());
    }

    @PostMapping("/{id}/start")
    Detail start(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return jobs.start(Actor.of(login), id.toString());
    }

    @PostMapping("/{id}/complete")
    Detail complete(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                    @Valid @RequestBody TechnicianJobService.CompleteRequest request) {
        return jobs.complete(Actor.of(login), id.toString(), request.resultNote());
    }
}

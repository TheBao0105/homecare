package com.homcare.homcare.dispatch;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.catalog.BookingSelectionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FieldBookingController {
    record Create(@NotNull UUID serviceId, @NotNull UUID addressId, @NotNull @Min(0) Integer revision,
                  @NotNull LocalDateTime startsAt, @Size(max = 500) String note) {}

    record Reason(@Size(max = 500) String reason) {}

    record Note(@Size(max = 500) String note) {}

    record Created(String id) {}

    private final FieldBookingService service;

    FieldBookingController(FieldBookingService service) {
        this.service = service;
    }

    @PostMapping("/api/account/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@AuthenticationPrincipal AccountService.Login customer, @Valid @RequestBody Create input) {
        var choice = new BookingSelectionService.Selection(input.serviceId(), input.addressId(), input.revision());
        return new Created(service.create(customer.accountId(), choice, input.startsAt(), input.note()));
    }

    @PostMapping("/api/account/orders/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal AccountService.Login customer, @PathVariable String id,
                @Valid @RequestBody(required = false) Reason input) {
        service.cancelByCustomer(customer.accountId(), id, input == null ? null : input.reason());
    }

    @GetMapping("/api/account/jobs")
    List<Bookings.Booking> jobs(@AuthenticationPrincipal AccountService.Login technician) {
        return service.jobs(technician.accountId());
    }

    @PostMapping("/api/account/jobs/{id}/start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void start(@AuthenticationPrincipal AccountService.Login technician, @PathVariable String id) {
        service.work(technician.accountId(), id, BookingStatus.IN_PROGRESS, null);
    }

    @PostMapping("/api/account/jobs/{id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@AuthenticationPrincipal AccountService.Login technician, @PathVariable String id,
                  @Valid @RequestBody(required = false) Note input) {
        service.work(technician.accountId(), id, BookingStatus.COMPLETED, input == null ? null : input.note());
    }
}

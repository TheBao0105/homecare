package com.homcare.homcare.booking;

import java.util.List;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.dispatch.Bookings;
import jakarta.validation.Valid;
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
    record Note(@Size(max = 500) String note) {}

    record Created(String id) {}

    private final CustomerBookingService customers;
    private final TechnicianJobService workers;
    private final Bookings bookings;

    FieldBookingController(CustomerBookingService customers, TechnicianJobService workers, Bookings bookings) {
        this.customers = customers;
        this.workers = workers;
        this.bookings = bookings;
    }

    @PostMapping("/api/account/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    Created create(@AuthenticationPrincipal AccountService.Login customer, @Valid @RequestBody CustomerBookingService.CreateRequest input) {
        return new Created(customers.create(Actor.of(customer), input).booking().id());
    }

    @PostMapping("/api/account/orders/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal AccountService.Login customer, @PathVariable String id,
                @Valid @RequestBody(required = false) CustomerBookingService.CancelRequest input) {
        customers.cancel(Actor.of(customer), id, input);
    }

    @GetMapping("/api/account/jobs")
    List<Bookings.Booking> jobs(@AuthenticationPrincipal AccountService.Login technician) {
        return bookings.jobs(technician.accountId());
    }

    @PostMapping("/api/account/jobs/{id}/start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void start(@AuthenticationPrincipal AccountService.Login technician, @PathVariable String id) {
        workers.start(Actor.of(technician), id);
    }

    @PostMapping("/api/account/jobs/{id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@AuthenticationPrincipal AccountService.Login technician, @PathVariable String id,
                  @Valid @RequestBody(required = false) Note input) {
        workers.complete(Actor.of(technician), id, input == null || input.note() == null ? "" : input.note());
    }
}

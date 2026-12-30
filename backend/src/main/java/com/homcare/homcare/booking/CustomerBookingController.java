package com.homcare.homcare.booking;

import java.time.LocalDate;
import java.util.UUID;

import com.homcare.homcare.account.AccountService;
import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import com.homcare.homcare.booking.BookingStore.Page;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/bookings")
class CustomerBookingController {
    private final CustomerBookingService bookings;
    private final BookingPolicy policy;

    private final AvailabilityService availability;

    CustomerBookingController(CustomerBookingService bookings, BookingPolicy policy, AvailabilityService availability) {
        this.availability = availability;
        this.bookings = bookings;
        this.policy = policy;
    }

    /** Quy tắc giờ đặt để màn hình chọn giờ hiển thị đúng khung cho phép. */
    @GetMapping("/rules")
    BookingPolicy.Rules rules() {
        return policy.rules();
    }

    @GetMapping("/availability")
    AvailabilityService.Day available(@AuthenticationPrincipal AccountService.Login login,
                                      @RequestParam UUID serviceId, @RequestParam UUID addressId,
                                      @RequestParam LocalDate date) {
        return availability.available(login.accountId(), serviceId, addressId, date);
    }

    @GetMapping("/{id}/availability")
    AvailabilityService.Day available(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                                      @RequestParam LocalDate date,
                                      @RequestParam(defaultValue = "RESCHEDULE") AvailabilityService.Purpose purpose) {
        return availability.available(login.accountId(), id.toString(), purpose, date);
    }

    @PostMapping("/{id}/reschedule")
    Detail reschedule(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                      @Valid @RequestBody CustomerBookingService.RescheduleRequest request) {
        return bookings.reschedule(Actor.of(login), id.toString(), request);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Detail create(@AuthenticationPrincipal AccountService.Login login,
                  @Valid @RequestBody CustomerBookingService.CreateRequest request) {
        return bookings.create(Actor.of(login), request);
    }

    @GetMapping
    Page<Booking> list(@AuthenticationPrincipal AccountService.Login login,
                       @RequestParam(required = false) BookingStatus status,
                       @RequestParam(defaultValue = "0") @Min(0) int page,
                       @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        return bookings.page(Actor.of(login), status, page, size);
    }

    @GetMapping("/{id}")
    Detail detail(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        return bookings.detail(Actor.of(login), id.toString());
    }

    @PostMapping("/{id}/cash-request")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void requestCash(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id) {
        bookings.requestCash(login.accountId(), id.toString());
    }

    @PostMapping("/{id}/cancel")
    Detail cancel(@AuthenticationPrincipal AccountService.Login login, @PathVariable UUID id,
                  @Valid @RequestBody(required = false) CustomerBookingService.CancelRequest request) {
        return bookings.cancel(Actor.of(login), id.toString(), request);
    }
}

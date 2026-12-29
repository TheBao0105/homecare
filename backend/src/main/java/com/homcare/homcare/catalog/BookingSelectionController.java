package com.homcare.homcare.catalog;

import com.homcare.homcare.account.AddressService;
import org.springframework.beans.factory.annotation.Value;
import com.homcare.homcare.account.AccountService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
class BookingSelectionController {
    record Confirmed(CatalogService.Offering service, AddressService.Address address, String bookingPath) {}
    private final String bookingPath;
    private final BookingSelectionService selections;
    BookingSelectionController(BookingSelectionService selections,
                               @Value("${HOMECARE_BOOKING_PATH:/lich-hen/moi}") String bookingPath) {
        if (!bookingPath.isEmpty() && !bookingPath.matches("/[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*")) {
            throw new IllegalArgumentException("HOMECARE_BOOKING_PATH phải là đường dẫn nội bộ.");
        }
        this.bookingPath = bookingPath;
        this.selections = selections;
    }

    @PostMapping("/api/account/booking-selection")
    Confirmed select(@AuthenticationPrincipal AccountService.Login customer,
                     @Valid @RequestBody BookingSelectionService.Selection choice) {
        var result = selections.verify(customer.accountId(), choice);
        return new Confirmed(result.service(), result.address(), bookingPath);
    }
}

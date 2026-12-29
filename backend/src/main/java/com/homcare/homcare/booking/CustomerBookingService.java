package com.homcare.homcare.booking;

import java.time.LocalDateTime;
import java.util.UUID;

import com.homcare.homcare.booking.BookingStore.Booking;
import com.homcare.homcare.booking.BookingStore.Detail;
import com.homcare.homcare.booking.BookingStore.Page;
import com.homcare.homcare.catalog.BookingSelectionService;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Luồng của khách: tạo đơn, xem lịch sử, xem chi tiết và hủy khi đủ điều kiện. */
@Service
class CustomerBookingService {
    record CreateRequest(@NotNull UUID serviceId, @NotNull UUID addressId, @NotNull @Min(0) Integer revision,
                         @NotNull LocalDateTime startsAt, @Size(max = 500) String note) {}

    record CancelRequest(@Size(max = 500) String reason) {}

    private final BookingSelectionService selections;
    private final BookingStore store;
    private final BookingPolicy policy;

    CustomerBookingService(BookingSelectionService selections, BookingStore store, BookingPolicy policy) {
        this.selections = selections;
        this.store = store;
        this.policy = policy;
    }

    @Transactional
    public Detail create(Actor customer, CreateRequest request) {
        // TV1 kiểm tra lại dịch vụ còn nhận đặt, đúng phiên bản giá và địa chỉ thuộc khách, nằm trong vùng phục vụ.
        var handoff = selections.verify(customer.id(), new BookingSelectionService.Selection(
                request.serviceId(), request.addressId(), request.revision()));
        var service = handoff.service();
        var address = handoff.address();
        LocalDateTime start = request.startsAt();
        LocalDateTime end = policy.checkRequestedSlot(start, service.durationMinutes());
        if (store.customerHasOverlap(customer.id(), address.id(), start, end)) {
            throw BookingStore.conflict("DUPLICATE_BOOKING",
                    "Bạn đã có lịch hẹn trùng khung giờ tại địa chỉ này.");
        }
        String note = request.note() == null ? "" : request.note().strip();
        String id = store.insert(new BookingStore.NewBooking(customer.id(), service.id(), service.name(),
                service.categoryCode(), service.unit(), service.priceVnd(), service.durationMinutes(),
                address.id(), address.label(), address.streetAddress(), address.areaId(), address.areaName(),
                start, end, note), customer);
        return detail(store.require(id, b -> true));
    }

    @Transactional(readOnly = true)
    public Page<Booking> page(Actor customer, BookingStatus status, int page, int size) {
        return store.customerPage(customer.id(), status, page, size);
    }

    @Transactional(readOnly = true)
    public Detail detail(Actor customer, String id) {
        return detail(store.require(id, b -> b.ownedBy(customer.id())));
    }

    @Transactional
    public Detail cancel(Actor customer, String id, CancelRequest request) {
        Booking booking = store.lock(id, b -> b.ownedBy(customer.id()));
        if (!booking.status().open() || booking.status() == BookingStatus.IN_PROGRESS) {
            throw BookingStore.conflict("INVALID_TRANSITION", "Đơn đang ở trạng thái "
                    + BookingStore.label(booking.status()) + " nên không thể hủy.");
        }
        if (!policy.customerMayCancel(booking.status(), booking.startsAt())) {
            throw BookingStore.conflict("CANCEL_TOO_LATE", policy.cancelRuleText());
        }
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "Khách hàng hủy đơn" : request.reason().strip();
        store.releaseCalendar(booking.id());
        store.transition(booking, BookingStatus.CANCELLED, "CANCELLED", customer, null, reason);
        return detail(store.require(id, b -> true));
    }

    private Detail detail(Booking booking) {
        return new Detail(booking, store.history(booking.id()),
                policy.customerMayCancel(booking.status(), booking.startsAt()));
    }
}

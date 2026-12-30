package com.homcare.homcare.booking;

import java.time.LocalDateTime;
import java.util.List;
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
                         @NotNull LocalDateTime startsAt, @Size(max = 500) String note,
                         @Size(max = 5) List<@NotNull UUID> attachmentIds) {}

    record RescheduleRequest(@NotNull LocalDateTime startsAt, @NotNull @Min(0) Integer expectedRevision,
                             @Size(max = 500) String reason) {}

    record CancelRequest(@Size(max = 500) String reason) {}

    private final BookingSelectionService selections;
    private final BookingStore store;
    private final BookingPolicy policy;
    private final AvailabilityService availability;
    private final AutoAssignment assignment;
    private final PhotoService photos;

    CustomerBookingService(BookingSelectionService selections, BookingStore store, BookingPolicy policy,
                           AvailabilityService availability, AutoAssignment assignment, PhotoService photos) {
        this.availability = availability;
        this.assignment = assignment;
        this.photos = photos;
        this.selections = selections;
        this.store = store;
        this.policy = policy;
    }

    @Transactional
    public Detail create(Actor customer, CreateRequest request) {
        availability.lockAddress(customer.id(), request.addressId().toString());
        var handoff = selections.verify(customer.id(), new BookingSelectionService.Selection(
                request.serviceId(), request.addressId(), request.revision()));
        var service = handoff.service();
        var address = handoff.address();
        LocalDateTime start = request.startsAt();
        LocalDateTime end = availability.verify(customer.id(), address.id(), service.durationMinutes(), start, null);
        String note = request.note() == null ? "" : request.note().strip();
        String id = assignment.create(new BookingStore.NewBooking(customer.id(), service.id(), service.name(),
                service.categoryCode(), service.unit(), service.priceVnd(), service.durationMinutes(),
                address.id(), address.label(), address.streetAddress(), address.areaId(), address.areaName(),
                start, end, note, service.requiresQuote() ? "SURVEY" : "STANDARD",
                service.repairMinutes(), service.requiresPhotos()), customer);
        photos.attach(customer.id(), request.attachmentIds(), id, null);
        return detail(customer, id);
    }

    @Transactional
    public void requestCash(String customerId, String id) {
        var booking = store.lockCurrent(id, b -> b.ownedBy(customerId));
        if (booking.status() == BookingStatus.CANCELLED || !"UNPAID".equals(booking.paymentStatus())
                || booking.priceVnd() <= 0) {
            throw BookingStore.conflict("NOT_PAYABLE", "Đơn này không còn khoản cần thanh toán.");
        }
        if (!booking.cashRequested()) store.requestCash(booking);
    }

    @Transactional
    public Detail reschedule(Actor customer, String id, RescheduleRequest request) {
        var original = store.require(id, b -> b.ownedBy(customer.id()));
        availability.lockAddress(customer.id(), original.addressId());
        var b = store.lock(id, existing -> existing.ownedBy(customer.id()));
        // lock() increments the persisted revision once. Compare against what the customer saw.
        if (b.revision() - 1 != request.expectedRevision()) {
            throw BookingStore.conflict("STALE_BOOKING", "Đơn đã thay đổi. Vui lòng xem lại trước khi đổi giờ.");
        }
        availability.requireChangeable(b);
        if (request.startsAt().equals(b.startsAt())) {
            throw BookingStore.conflict("SAME_SLOT", "Hãy chọn giờ khác với giờ hẹn hiện tại.");
        }
        var end = availability.verify(customer.id(), b.addressId(), b.durationMinutes(), request.startsAt(), b);
        var updated = store.reschedule(b, request.startsAt(), end, request.reason());
        if (updated.status() == BookingStatus.PENDING) assignment.reservePending(updated, customer);
        return detail(customer, id);
    }

    /** A follow-up uses the original address and trade, never a price or service supplied by the customer. */
    String followUp(Actor customer, Booking original, LocalDateTime start, String kind, long price, String note) {
        boolean repair = "REPAIR".equals(kind);
        int minutes = repair ? original.repairMinutes() : original.durationMinutes();
        availability.lockAddress(customer.id(), original.addressId());
        var end = availability.verify(customer.id(), original.addressId(), minutes, start, null);
        String name = (repair ? "Sửa chữa · " : "Bảo hành · ") + original.serviceName();
        return assignment.create(new BookingStore.NewBooking(customer.id(), original.serviceId(),
                name.substring(0, Math.min(120, name.length())), original.categoryCode(), original.unit(), price,
                minutes, original.addressId(), original.addressLabel(), original.streetAddress(),
                original.areaId(), original.areaName(), start, end, note, kind, minutes, original.requiresPhotos()), customer);
    }

    @Transactional(readOnly = true)
    public Page<Booking> page(Actor customer, BookingStatus status, int page, int size) {
        return store.customerPage(customer.id(), status, page, size);
    }

    @Transactional(readOnly = true)
    public Detail detail(Actor customer, String id) {
        return store.detail(store.require(id, b -> b.ownedBy(customer.id())));
    }

    @Transactional
    public Detail cancel(Actor customer, String id, CancelRequest request) {
        Booking booking = store.lock(id, b -> b.ownedBy(customer.id()));
        booking.requireCancellable();
        if (!policy.customerMayCancel(booking.status(), booking.startsAt())) {
            throw BookingStore.conflict("CANCEL_TOO_LATE", policy.cancelRuleText());
        }
        String reason = request == null || request.reason() == null || request.reason().isBlank()
                ? "Khách hàng hủy đơn" : request.reason().strip();
        store.transition(booking, BookingStatus.CANCELLED, customer, null, reason);
        return detail(customer, id);
    }
}

package com.homcare.homcare.booking;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Quy tắc thời gian của đơn. Giá trị mặc định nằm trong booking.properties. */
@Component
public class BookingPolicy {
    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final int leadMinutes;
    private final int horizonDays;
    private final LocalTime openTime;
    private final LocalTime closeTime;
    private final int slotMinutes;
    private final int cancelCutoffMinutes;
    private final int startEarlyMinutes;

    BookingPolicy(@Value("${homecare.booking.lead-minutes:120}") int leadMinutes,
                  @Value("${homecare.booking.horizon-days:60}") int horizonDays,
                  @Value("${homecare.booking.open-time:07:00}") String openTime,
                  @Value("${homecare.booking.close-time:21:00}") String closeTime,
                  @Value("${homecare.booking.slot-minutes:15}") int slotMinutes,
                  @Value("${homecare.booking.cancel-cutoff-minutes:120}") int cancelCutoffMinutes,
                  @Value("${homecare.booking.start-early-minutes:60}") int startEarlyMinutes) {
        this.openTime = LocalTime.parse(openTime.strip());
        this.closeTime = LocalTime.parse(closeTime.strip());
        if (slotMinutes <= 0 || 60 % slotMinutes != 0 || !this.openTime.isBefore(this.closeTime)) {
            throw new IllegalArgumentException("Cấu hình giờ đặt lịch không hợp lệ.");
        }
        this.leadMinutes = leadMinutes;
        this.horizonDays = horizonDays;
        this.slotMinutes = slotMinutes;
        this.cancelCutoffMinutes = cancelCutoffMinutes;
        this.startEarlyMinutes = startEarlyMinutes;
    }

    public record Rules(int leadMinutes, int horizonDays, LocalTime openTime, LocalTime closeTime,
                        int slotMinutes, int cancelCutoffMinutes) {}

    public Rules rules() {
        return new Rules(leadMinutes, horizonDays, openTime, closeTime, slotMinutes, cancelCutoffMinutes);
    }

    public LocalDateTime now() {
        return LocalDateTime.now(ZONE);
    }

    /** Kiểm tra giờ khách chọn và trả về giờ kết thúc tính từ thời lượng dịch vụ. */
    public LocalDateTime checkRequestedSlot(LocalDateTime start, int durationMinutes) {
        if (start.getSecond() != 0 || start.getNano() != 0 || start.getMinute() % slotMinutes != 0) {
            throw invalid("Giờ hẹn phải chọn theo bước " + slotMinutes + " phút.");
        }
        LocalDateTime now = now();
        if (start.isBefore(now.plusMinutes(leadMinutes))) {
            throw invalid("Vui lòng đặt lịch trước giờ hẹn ít nhất " + describe(leadMinutes) + ".");
        }
        if (start.toLocalDate().isAfter(now.toLocalDate().plusDays(horizonDays))) {
            throw invalid("Chỉ nhận đặt lịch trong vòng " + horizonDays + " ngày tới.");
        }
        LocalDateTime end = start.plusMinutes(durationMinutes);
        if (start.toLocalTime().isBefore(openTime) || end.isAfter(start.toLocalDate().atTime(closeTime))) {
            throw invalid("Công việc phải bắt đầu và kết thúc trong khung " + openTime + "–" + closeTime + ".");
        }
        return end;
    }

    public boolean customerMayCancel(BookingStatus status, LocalDateTime start) {
        return status == BookingStatus.PENDING
                || status == BookingStatus.CONFIRMED && !now().plusMinutes(cancelCutoffMinutes).isAfter(start);
    }

    public String cancelRuleText() {
        return "Đơn đã xác nhận chỉ được tự hủy trước giờ hẹn ít nhất " + describe(cancelCutoffMinutes)
                + ". Vui lòng liên hệ HomeCare để được hỗ trợ.";
    }

    public boolean technicianMayStart(LocalDateTime start) {
        return !now().isBefore(start.minusMinutes(startEarlyMinutes));
    }

    public int startEarlyMinutes() {
        return startEarlyMinutes;
    }

    static String describe(int minutes) {
        if (minutes % 60 == 0) return minutes / 60 + " giờ";
        return minutes + " phút";
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}

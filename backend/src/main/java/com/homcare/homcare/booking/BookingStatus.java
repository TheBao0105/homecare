package com.homcare.homcare.booking;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Vòng đời đơn: PENDING → CONFIRMED → IN_PROGRESS → COMPLETED, cùng nhánh CANCELLED.
 * Mọi thay đổi trạng thái đi qua BookingStore.transition để luôn có lịch sử.
 */
public enum BookingStatus {
    PENDING("Chờ xác nhận"),
    CONFIRMED("Đã xác nhận"),
    IN_PROGRESS("Đang thực hiện"),
    COMPLETED("Hoàn thành"),
    CANCELLED("Đã hủy");

    // Dùng bảng tra thay cho switch để không sinh lớp phụ BookingStatus$1/BookingStore$1 khi biên dịch.
    private static final Map<BookingStatus, Set<BookingStatus>> NEXT = new EnumMap<>(BookingStatus.class);

    static {
        NEXT.put(PENDING, EnumSet.of(CONFIRMED, CANCELLED));
        NEXT.put(CONFIRMED, EnumSet.of(IN_PROGRESS, CANCELLED));
        NEXT.put(IN_PROGRESS, EnumSet.of(COMPLETED));
        NEXT.put(COMPLETED, EnumSet.noneOf(BookingStatus.class));
        NEXT.put(CANCELLED, EnumSet.noneOf(BookingStatus.class));
    }

    private final String label;

    BookingStatus(String label) {
        this.label = label;
    }

    /** Tên trạng thái tiếng Việt dùng trong thông báo lỗi. */
    public String label() {
        return label;
    }

    public boolean canMoveTo(BookingStatus target) {
        return NEXT.get(this).contains(target);
    }

    /** Trạng thái còn giữ chỗ trong lịch thợ hoặc còn cần xử lý. */
    public boolean open() {
        return this == PENDING || this == CONFIRMED || this == IN_PROGRESS;
    }
}

package com.homcare.homcare.booking;

/**
 * Vòng đời đơn: PENDING → CONFIRMED → IN_PROGRESS → COMPLETED, cùng nhánh CANCELLED.
 * Mọi thay đổi trạng thái đi qua BookingStore.transition để luôn có lịch sử.
 */
public enum BookingStatus {
    PENDING("Chờ xác nhận", "CREATED"),
    CONFIRMED("Đã xác nhận", "ASSIGNED"),
    IN_PROGRESS("Đang thực hiện", "STARTED"),
    COMPLETED("Hoàn thành", "COMPLETED"),
    CANCELLED("Đã hủy", "CANCELLED");

    private final String label;
    private final String action;

    BookingStatus(String label, String action) {
        this.label = label;
        this.action = action;
    }

    String label() {
        return label;
    }

    String action() {
        return action;
    }

    boolean canMoveTo(BookingStatus target) {
        return switch (this) {
            case PENDING -> target == CONFIRMED || target == CANCELLED;
            case CONFIRMED -> target == IN_PROGRESS || target == CANCELLED;
            case IN_PROGRESS -> target == COMPLETED;
            case COMPLETED, CANCELLED -> false;
        };
    }
}

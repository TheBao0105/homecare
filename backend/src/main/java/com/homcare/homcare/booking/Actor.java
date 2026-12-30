package com.homcare.homcare.booking;

import com.homcare.homcare.account.AccountService;

/** Người thực hiện thao tác, lấy từ phiên đăng nhập đã xác thực. */
record Actor(String id, AccountService.Role role, boolean automatic) {
    Actor(String id, AccountService.Role role) {
        this(id, role, false);
    }

    boolean canView(BookingStore.Booking booking) {
        return switch (role) {
            case ADMIN -> true;
            case CUSTOMER -> booking.ownedBy(id);
            case TECHNICIAN -> booking.assignedTo(id);
        };
    }

    static Actor of(AccountService.Login login) {
        AccountService.Role role = login.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> AccountService.Role.valueOf(a.substring(5)))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Phiên đăng nhập không có vai trò."));
        return new Actor(login.accountId(), role);
    }
}

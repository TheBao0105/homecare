package com.homcare.homcare.booking;

import com.homcare.homcare.account.AccountService;

/** Người thực hiện thao tác, lấy từ phiên đăng nhập đã xác thực. */
record Actor(String id, AccountService.Role role) {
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

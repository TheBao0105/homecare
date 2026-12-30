package com.homcare.homcare.dispatch;

import java.util.List;

import com.homcare.homcare.account.AccountService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Customer-facing follow-up: results of their own orders and a single review per completed order. */
@RestController
@RequestMapping("/api/account/orders")
class AccountOrderController {
    record ReviewInput(@com.fasterxml.jackson.annotation.JsonProperty(required = true) @Min(1) @Max(5) int rating,
                       @Size(max = 1000) String comment) {}

    private final OrderService orders;
    private final JdbcClient db;

    AccountOrderController(OrderService orders, JdbcClient db) {
        this.orders = orders;
        this.db = db;
    }

    @GetMapping
    List<OrderService.Order> mine(@AuthenticationPrincipal AccountService.Login customer,
                                  @RequestParam(required = false) String bookingId) {
        return orders.list(customer.accountId(), bookingId);
    }

    @PostMapping("/{id}/review")
    @ResponseStatus(HttpStatus.CREATED)
    void review(@AuthenticationPrincipal AccountService.Login customer, @PathVariable String id,
                @Valid @RequestBody ReviewInput input) {
        String name = db.sql("SELECT full_name FROM hc_accounts WHERE id=?").param(customer.accountId())
                .query(String.class).optional().orElse("Khách hàng");
        orders.review(customer.accountId(), name, id, input.rating(), input.comment());
    }
}

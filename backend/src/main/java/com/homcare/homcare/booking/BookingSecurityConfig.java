package com.homcare.homcare.booking;

import java.io.IOException;

import com.homcare.homcare.account.AccountService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Chuỗi bảo mật riêng cho API đặt lịch, chạy trước chuỗi chung của TV1 nên không cần sửa SecurityConfig.
 * Phiên đăng nhập, cookie CSRF và mã lỗi 401/403 dùng chung quy ước với chuỗi của TV1.
 */
@Configuration(proxyBeanMethods = false)
class BookingSecurityConfig {
    private static final String CUSTOMER = "/api/bookings";
    private static final String TECHNICIAN = "/api/technician/jobs";
    private static final String DISPATCH = "/api/admin/bookings";

    @Bean
    @Order(1)
    SecurityFilterChain bookingFilterChain(HttpSecurity http, AccountService accounts) throws Exception {
        return http
                .securityMatcher(CUSTOMER, CUSTOMER + "/**", TECHNICIAN, TECHNICIAN + "/**", DISPATCH, DISPATCH + "/**")
                .csrf(csrf -> csrf.spa())
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new SessionCheck(accounts), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(CUSTOMER, CUSTOMER + "/**").hasRole("CUSTOMER")
                        .requestMatchers(TECHNICIAN, TECHNICIAN + "/**").hasRole("TECHNICIAN")
                        .requestMatchers(DISPATCH, DISPATCH + "/**").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> response.setStatus(401))
                        .accessDeniedHandler((request, response, failure) -> response.setStatus(403)))
                .build();
    }

    /** Giống AccountStatusFilter của TV1: hủy phiên khi tài khoản bị khóa, đổi vai trò hoặc đổi session_version. */
    static final class SessionCheck extends OncePerRequestFilter {
        private final AccountService accounts;

        SessionCheck(AccountService accounts) {
            this.accounts = accounts;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AccountService.Login login
                    && !accounts.validSession(login)) {
                var session = request.getSession(false);
                if (session != null) session.invalidate();
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            chain.doFilter(request, response);
        }
    }
}

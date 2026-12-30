package com.homcare.homcare.security;

import com.homcare.homcare.account.AccountService;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration
class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, AccountService accounts) throws Exception {
        return http
                .userDetailsService(accounts)
                .csrf(csrf -> csrf.spa().ignoringRequestMatchers("/api/sepay/webhook"))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new AccountStatusFilter(accounts), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/sepay/webhook").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf", "/api/services",
                                "/api/services/*", "/api/categories", "/api/areas").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/account/password").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/account/profile").hasAnyRole("ADMIN", "CUSTOMER", "TECHNICIAN")
                        .requestMatchers(HttpMethod.GET, "/api/account/notifications", "/api/account/attachments/*",
                                "/api/ws/booking-completions")
                            .hasAnyRole("CUSTOMER", "TECHNICIAN", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/account/notifications/*/read")
                            .hasAnyRole("CUSTOMER", "TECHNICIAN", "ADMIN")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/bookings", "/api/bookings/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/technician/jobs", "/api/technician/jobs/**").hasRole("TECHNICIAN")
                        .requestMatchers("/api/account/addresses", "/api/account/addresses/**").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.POST, "/api/account/booking-selection").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/account/assignments").hasRole("TECHNICIAN")
                        .requestMatchers(HttpMethod.GET, "/api/account/orders").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/ws/payments/*").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.POST, "/api/account/bookings", "/api/account/orders/*/cancel").hasRole("CUSTOMER")
                        .requestMatchers(HttpMethod.GET, "/api/account/jobs").hasRole("TECHNICIAN")
                        .requestMatchers(HttpMethod.POST, "/api/account/jobs/*/start", "/api/account/jobs/*/complete").hasRole("TECHNICIAN")
                        .requestMatchers(HttpMethod.POST, "/api/account/orders/*/review", "/api/account/orders/*/sepay")
                            .hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> response.setStatus(401))
                        .accessDeniedHandler((request, response, failure) -> response.setStatus(403)))
                .formLogin(form -> form
                        .loginPage("/api/auth/login")
                        .loginProcessingUrl("/api/auth/login")
                        .usernameParameter("email")
                        .successHandler((request, response, authentication) -> {
                            accounts.clearLoginFailures((AccountService.Login) authentication.getPrincipal());
                            response.setStatus(204);
                        })
                        .failureHandler((request, response, failure) -> {
                            if (failure instanceof BadCredentialsException) {
                                accounts.recordLoginFailure(request.getParameter("email"));
                            }
                            response.setStatus(401);
                        }))
                .logout(logout -> logout.logoutUrl("/api/auth/logout")
                        .deleteCookies("JSESSIONID")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
                .build();
    }
}

package com.example.demo.config;

import com.example.demo.controller.MainController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Configuration
public class SecurityConfig {

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Enforces server-side OTP verification before Spring Security processes POST /login.
     * Prevents bypassing the OTP modal by submitting /login directly or with a blank code.
     */
    private OncePerRequestFilter adminLoginOtpFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request,
                                            HttpServletResponse response,
                                            FilterChain filterChain) throws ServletException, IOException {
                String reqPath = request.getServletPath();
                if (reqPath == null || reqPath.isEmpty()) {
                    reqPath = request.getRequestURI();
                }
                if ("POST".equalsIgnoreCase(request.getMethod()) && "/login".equals(reqPath)) {
                    String emailParam = request.getParameter("email");
                    String normalizedEmail = emailParam != null ? emailParam.trim().toLowerCase() : "";
                    HttpSession session = request.getSession(false);

                    boolean verified = false;
                    if (session != null && !normalizedEmail.isEmpty()) {
                        Object verifiedEmail = session.getAttribute(MainController.SESSION_OTP_VERIFIED_EMAIL);
                        Object verifiedAt    = session.getAttribute(MainController.SESSION_OTP_VERIFIED_AT);
                        // Single-use consumption on login attempt
                        session.removeAttribute(MainController.SESSION_OTP_VERIFIED_EMAIL);
                        session.removeAttribute(MainController.SESSION_OTP_VERIFIED_AT);

                        if (verifiedEmail instanceof String ve && verifiedAt instanceof Long va) {
                            long age = System.currentTimeMillis() - va;
                            verified = ve.equalsIgnoreCase(normalizedEmail)
                                    && age >= 0
                                    && age <= MainController.OTP_VERIFIED_WINDOW_MS;
                        }
                    }

                    if (!verified) {
                        response.sendRedirect(request.getContextPath() + "/login?otpRequired");
                        return;
                    }
                }
                filterChain.doFilter(request, response);
            }
        };
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .addFilterBefore(adminLoginOtpFilter(), UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/landing-page", "/login", "/images/**", "/icons/**", "/css/**", "/js/**", "/uploads/**",
                "/media/announcement/**",
                "/check-admin-email", "/send-otp", "/verify-otp",
                "/api/forgot-password/**",
                "/resident-login", "/resident-logout", "/resident-check-status",
                "/resident-register", "/api/resident/**", "/resident/**").permitAll()
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("email")
                .defaultSuccessUrl("/home", true)
                .permitAll()
            )
            .logout(logout -> logout
                .logoutSuccessUrl("/landing-page?loggedout")
                .permitAll()
            )
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives("default-src 'self'; "
                        + "style-src 'self' 'unsafe-inline' https:; "
                        + "script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval' https:; "
                        + "worker-src 'self' blob: https:; "
                        + "img-src 'self' data: blob: https:; "
                        + "font-src 'self' data: https:; "
                        + "connect-src 'self' https: data: blob:"))
                .referrerPolicy(ref -> ref
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicyHeader(p -> p
                    .policy("camera=(), microphone=(), geolocation=(self)"))
            );

        return http.build();
    }
}
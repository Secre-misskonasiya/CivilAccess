package com.example.demo.config; // ← adjust if needed

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

import com.example.demo.model.ResidentUser;
import com.example.demo.repository.ResidentUserRepository;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

@Configuration
@EnableWebSecurity
public class ResidentSecurityConfig {

    @Autowired
    private ResidentUserRepository residentUserRepository;

    private static final long VERIFICATION_REFRESH_MS = 15_000L;

    private boolean isRestrictedForUnverified(String uri) {
        if (uri == null) return false;
        return uri.equals("/resident/safety-reports")
                || uri.startsWith("/resident/safety-reports/")
                || uri.equals("/resident/my-requests")
                || uri.startsWith("/resident/documents/")
                || uri.startsWith("/resident/reservations/")
                || uri.startsWith("/resident/rentals/")
                || uri.equals("/resident/contact")
                || uri.startsWith("/resident/contact/")
                || uri.startsWith("/api/resident/contact-requests");
    }

    private boolean isResidentVerified(HttpSession session) {
        if (session == null) return false;
        if ("ADMIN_AS_RESIDENT".equals(session.getAttribute("userType"))
                || session.getAttribute("adminAsResidentId") != null) {
            session.setAttribute("residentVerified", true);
            return true;
        }
        Object residentIdObj = session.getAttribute("residentId");
        Object statusObj = session.getAttribute("residentStatus");
        Object checkedAtObj = session.getAttribute("residentStatusCheckedAt");
        long now = System.currentTimeMillis();
        boolean needsRefresh = (statusObj == null)
                || !(checkedAtObj instanceof Long)
                || (now - (Long) checkedAtObj) >= VERIFICATION_REFRESH_MS;

        if (needsRefresh && residentIdObj != null) {
            try {
                Optional<ResidentUser> opt = residentUserRepository.findById(UUID.fromString(residentIdObj.toString()));
                if (opt.isPresent()) {
                    statusObj = opt.get().getAccount_status();
                    session.setAttribute("residentStatus", statusObj);
                    session.setAttribute("resident", opt.get());
                }
            } catch (IllegalArgumentException ignored) {
                // Non-UUID session ID; fall back to existing session attribute
            }
            session.setAttribute("residentStatusCheckedAt", now);
        }

        boolean verified = statusObj != null && "VERIFIED".equalsIgnoreCase(statusObj.toString().trim());
        session.setAttribute("residentVerified", verified);
        return verified;
    }

    // ─────────────────────────────────────────────────────────
    // Spring Security chain — keeps Spring out of resident routes
    // ─────────────────────────────────────────────────────────
    @Bean
    @Order(1)
    public SecurityFilterChain residentSecurityFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher(
                "/resident-login",
                "/resident-logout",
                "/resident-check-status",
                "/resident-register",
                "/api/resident/**",
                "/resident/**",
                "/resident-home/**",
                "/resident-profile/**"
            )
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            .formLogin(form -> form.disable())
            .logout(logout -> logout.disable())
            .httpBasic(basic -> basic.disable())
            .csrf(csrf -> csrf.ignoringRequestMatchers(
                "/resident-login",
                "/resident/register",      // ← add this
                "/resident-check-status",
                "/api/resident/**",
                "/resident/documents/submit",
                "/resident/reservations/submit",
                "/resident/rentals/submit"
            ));

        return http.build();
    }


    @Bean
    @Order(0)   // <-- highest precedence, runs before the resident chain
    public SecurityFilterChain staticResourcesChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/css/**", "/js/**", "/images/**", "/icons/**", "/uploads/**", "/webjars/**")
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
            // no authentication, no CSRF needed for static content; allow browser HTTP caching
            .csrf(csrf -> csrf.disable())
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .headers(headers -> headers.cacheControl(cache -> cache.disable()));

        return http.build();
    }
    // ─────────────────────────────────────────────────────────
    // Session guard filter — replaces the interceptor + WebMvcConfigurer
    //
    // Protects resident pages that require a logged-in session.
    // Registered as a plain servlet Filter so no WebMvcConfigurer needed.
    // ─────────────────────────────────────────────────────────
    @Bean
    public FilterRegistrationBean<Filter> residentSessionFilter() {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();

        registration.setFilter(new Filter() {
            @Override
            public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
                    throws IOException, ServletException {

                HttpServletRequest  request  = (HttpServletRequest)  req;
                HttpServletResponse response = (HttpServletResponse) res;

                String uri = request.getRequestURI();
                // Keep resident forgot-password API publicly accessible
                if (uri != null && uri.startsWith("/api/resident/forgot-password/")) {
                    chain.doFilter(req, res);
                    return;
                }

                HttpSession session = request.getSession(false);
                boolean loggedIn   = session != null
                        && (session.getAttribute("residentId") != null
                            || session.getAttribute("adminAsResidentId") != null);

                if (!loggedIn) {
                    if (uri != null && (uri.startsWith("/api/resident/") || uri.contains("/api/"))) {
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        response.setContentType("application/json");
                        response.getWriter().write("{\"error\":\"Unauthorized\"}");
                    } else {
                        response.sendRedirect(request.getContextPath() + "/resident-login");
                    }
                    return;
                }

                // Enforce account verification restrictions (mirrors Mobile CustomSidebar rules)
                boolean verified = isResidentVerified(session);
                if (!verified && isRestrictedForUnverified(uri)) {
                    String accept = request.getHeader("Accept");
                    boolean wantsJson = (uri != null && (uri.startsWith("/api/resident/") || uri.contains("/api/")))
                            || (accept != null && accept.contains("application/json"))
                            || "POST".equalsIgnoreCase(request.getMethod());
                    if (wantsJson) {
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        response.setContentType("application/json;charset=UTF-8");
                        response.getWriter().write("{\"error\":\"Account verification required. Please wait for Barangay San Sebastian staff to verify your account before using this service.\"}");
                    } else {
                        response.sendRedirect(request.getContextPath() + "/resident/announcements?verificationRequired=true");
                    }
                    return;
                }

                chain.doFilter(req, res);
            }
        });

        // ── Paths that require a resident session ──
        registration.addUrlPatterns(
            "/resident/announcements",
            "/resident/announcements/*",
            "/resident/my-requests",
            "/resident/documents/*",
            "/resident/reservations/*",
            "/resident/rentals/*",
            "/resident/contact",
            "/resident/contact/*",
            "/resident/emergency-alerts",
            "/resident/emergency-alerts/*",
            "/resident/facilities",
            "/resident/facilities/*",
            "/resident/profile/*",
            "/resident/settings/*",
            "/resident-home/*",
            "/resident-profile/*",
            "/resident/safety-reports",
            "/resident/safety-reports/*",
            "/api/resident/*"
        );

        registration.setName("residentSessionFilter");
        registration.setOrder(1);
        return registration;
    }
}
package com.example.demo.config; // ← adjust if needed

import java.io.IOException;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;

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
package com.example.demo.interceptor;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.example.demo.model.AdminUser;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.SystemSettingsService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class PermissionInterceptor implements HandlerInterceptor {

    @Autowired private SystemSettingsService settingsService;
    @Autowired private AdminUserServices adminUserService;

    // Maps URL route prefix → section name (must match saved perm.<ROLE>.<SECTION> keys)
    private static final Map<String, String> PREFIX_TO_SECTION = new LinkedHashMap<>();
    static {
        PREFIX_TO_SECTION.put("/requests-blotter",  "Blotter");
        PREFIX_TO_SECTION.put("/requests-document", "Documents");
        PREFIX_TO_SECTION.put("/program-planner",   "Program_Planner");
        PREFIX_TO_SECTION.put("/program-calendar",  "Program_Planner");
        PREFIX_TO_SECTION.put("/api/calendar",      "Program_Planner");
        PREFIX_TO_SECTION.put("/system-settings",   "System_Settings");
        PREFIX_TO_SECTION.put("/api/settings",      "System_Settings");
        PREFIX_TO_SECTION.put("/sos-monitoring",    "SoS_Monitoring");
        PREFIX_TO_SECTION.put("/safety-reports",    "Safety_Reports");
        PREFIX_TO_SECTION.put("/announcements",     "Announcements");
        PREFIX_TO_SECTION.put("/accounts",          "Accounts");
        PREFIX_TO_SECTION.put("/account",           "Accounts");
        PREFIX_TO_SECTION.put("/home",              "Dashboard");
    }

    private String resolveSection(String path) {
        if (path == null) return null;
        for (Map.Entry<String, String> entry : PREFIX_TO_SECTION.entrySet()) {
            String prefix = entry.getKey();
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return entry.getValue();
            }
        }
        return null;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        Principal principal = request.getUserPrincipal();
        if (principal == null) return true; // not logged in, let Spring Security handle it

        String path = request.getRequestURI();
        String section = resolveSection(path);
        if (section == null) return true; // not a restricted page

        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null) return true;

        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            if (path.startsWith("/api/") || path.contains("/api/")) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Account archived");
            } else {
                response.sendRedirect("/logout");
            }
            return false;
        }

        String rawRole = admin.getRole();
        if (rawRole == null || rawRole.isBlank()) {
            response.sendRedirect("/user-profile");
            return false;
        }

        // ADMIN always has full access
        if ("ADMIN".equalsIgnoreCase(rawRole)) return true;

        String normalizedRole = rawRole.trim().toUpperCase().replace(" ", "-");
        String key = "perm." + normalizedRole + "." + section;
        String allowed = settingsService.get(key, "true");

        if (!"true".equals(allowed)) {
            if (path.startsWith("/api/") || path.contains("/api/")) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Access denied");
            } else if ("/home".equals(path)) {
                // Avoid infinite /home -> /home redirect loop when Dashboard is disabled
                response.sendRedirect("/user-profile");
            } else {
                response.sendRedirect("/home");
            }
            return false;
        }

        return true;
    }
}
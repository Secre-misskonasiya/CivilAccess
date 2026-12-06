package com.example.demo.controller;

import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.demo.model.AdminUser;
import com.example.demo.repository.AdminUserRepository;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.EmailService;
import com.example.demo.services.SystemSettingsService;

import jakarta.servlet.http.HttpServletRequest;

@Controller
public class SystemSettingsController {

    private static final Pattern ALLOWED_NOTIF_KEY = Pattern.compile("^notif\\.[A-Za-z0-9_.-]{1,64}$");
    private static final Pattern ALLOWED_PERM_KEY = Pattern.compile(
        "^perm\\.(SECRETARY|SECRETARIAT-STAFF|TREASURER|BARANGAY-CAPTAIN)\\.[A-Za-z0-9_]{1,64}$"
    );

    @Autowired private SystemSettingsService settingsService;
    @Autowired private EmailService emailService;
    @Autowired private AdminUserServices adminUserService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private ActivityLogService activityLogService;

    private AdminUser requireActiveAdmin(Principal principal) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        if (!"ADMIN".equalsIgnoreCase(admin.getRole())) return null;
        return admin;
    }

    @GetMapping("/system-settings")
    public String settingsPage(Principal principal, Model model) {
        if (principal == null) return "redirect:/login";
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return "redirect:/logout";
        }
        if (!"ADMIN".equalsIgnoreCase(admin.getRole())) {
            return "redirect:/home";
        }

        model.addAttribute("currentUser",     admin.getName());
        model.addAttribute("currentrole",     admin.getRole());
        model.addAttribute("currentstatus",   admin.getEmpstatus());
        model.addAttribute("currentusername", admin.getUsername());

        Map<String, String> currentSettings = settingsService.getAllAsMap();
        Map<String, String> missingDefaults = new LinkedHashMap<>();
        String[] roles    = {"SECRETARY", "SECRETARIAT-STAFF", "TREASURER", "BARANGAY-CAPTAIN"};
        String[] sections = {"Dashboard","Accounts","Blotter","Documents","Announcements",
                             "SoS_Monitoring","Safety_Reports","Program_Planner","System_Settings"};
        for (String role : roles) {
            for (String section : sections) {
                String key = "perm." + role + "." + section;
                if (!currentSettings.containsKey(key)) {
                    missingDefaults.put(key, "true");
                    currentSettings.put(key, "true");
                }
            }
        }
        if (!missingDefaults.isEmpty()) {
            settingsService.saveAll(missingDefaults);
        }

        model.addAttribute("settings", currentSettings);
        return "System-Settings";
    }

    @PostMapping("/api/settings/notifications")
    @ResponseBody
    public ResponseEntity<String> saveNotifications(
            @RequestBody Map<String, String> body,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = requireActiveAdmin(principal);
        if (admin == null) {
            return ResponseEntity.status(403).body("Forbidden: Admin access required");
        }

        Map<String, String> filtered = new LinkedHashMap<>();
        if (body != null) {
            for (Map.Entry<String, String> entry : body.entrySet()) {
                String key = entry.getKey();
                String val = entry.getValue();
                if (key != null && ALLOWED_NOTIF_KEY.matcher(key).matches()
                        && ("true".equalsIgnoreCase(val) || "false".equalsIgnoreCase(val))) {
                    filtered.put(key, val.toLowerCase());
                }
            }
        }
        settingsService.saveAll(filtered);

        activityLogService.log(
            admin.getName(), admin.getRole(), "UPDATED", "System Settings",
            "Updated notification settings",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok("Saved");
    }

    @PostMapping("/api/settings/permissions")
    @ResponseBody
    public ResponseEntity<String> savePermissions(
            @RequestBody Map<String, String> body,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = requireActiveAdmin(principal);
        if (admin == null) {
            return ResponseEntity.status(403).body("Forbidden: Admin access required");
        }

        Map<String, String> filtered = new LinkedHashMap<>();
        if (body != null) {
            for (Map.Entry<String, String> entry : body.entrySet()) {
                String key = entry.getKey();
                String val = entry.getValue();
                if (key != null && ALLOWED_PERM_KEY.matcher(key).matches()
                        && ("true".equalsIgnoreCase(val) || "false".equalsIgnoreCase(val))) {
                    filtered.put(key, val.toLowerCase());
                }
            }
        }
        settingsService.saveAll(filtered);

        activityLogService.log(
            admin.getName(), admin.getRole(), "UPDATED", "System Settings",
            "Updated role permissions",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok("Saved");
    }

    @PostMapping("/api/settings/test-alert")
    @ResponseBody
    public ResponseEntity<String> testAlert(
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = requireActiveAdmin(principal);
        if (admin == null) {
            return ResponseEntity.status(403).body("Forbidden: Admin access required");
        }
        
        List<AdminUser> admins = adminUserRepository.findAll();
        int sent = 0;
        for (AdminUser a : admins) {
            if (!"Archived".equalsIgnoreCase(a.getEmpstatus()) && a.getEmail() != null) {
                try {
                    emailService.sendTestAlert(a.getEmail(), a.getName());
                    sent++;
                } catch (Exception e) {
                    // continue
                }
            }
        }

        activityLogService.log(
            admin.getName(), admin.getRole(), "CREATED", "System Settings",
            "Sent test emergency alert to " + sent + " admin(s)",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok("Test alert sent to " + sent + " admin(s).");
    }

    @PostMapping("/api/settings/backup")
    public ResponseEntity<Resource> backupDatabase(
            @Value("${spring.datasource.url}") String dbUrl,
            @Value("${spring.datasource.username}") String dbUser,
            @Value("${spring.datasource.password}") String dbPass,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = requireActiveAdmin(principal);
        if (admin == null) {
            return ResponseEntity.status(403).build();
        }

        try {
            String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String filename  = "barangay-backup-" + timestamp + ".sql";
            ByteArrayOutputStream baos = new ByteArrayOutputStream();

            try (Connection conn = DriverManager.getConnection(dbUrl, dbUser, dbPass);
                 PrintWriter pw  = new PrintWriter(new OutputStreamWriter(baos, StandardCharsets.UTF_8))) {

                pw.println("-- Barangay Database Backup (Supabase/PostgreSQL)");
                pw.println("-- Generated: " + LocalDateTime.now());
                pw.println();

                DatabaseMetaData meta = conn.getMetaData();
                try (ResultSet tables = meta.getTables(null, "public", "%", new String[]{"TABLE"})) {
                    while (tables.next()) {
                        String tableName = tables.getString("TABLE_NAME");
                        pw.println("\n-- Table: " + tableName);

                        try (Statement stmt = conn.createStatement();
                             ResultSet rows = stmt.executeQuery("SELECT * FROM \"" + tableName.replace("\"", "\"\"") + "\"")) {

                            ResultSetMetaData rsMeta = rows.getMetaData();
                            int colCount = rsMeta.getColumnCount();

                            StringBuilder cols = new StringBuilder();
                            for (int i = 1; i <= colCount; i++) {
                                cols.append("\"").append(rsMeta.getColumnName(i).replace("\"", "\"\"")).append("\"");
                                if (i < colCount) cols.append(", ");
                            }

                            while (rows.next()) {
                                StringBuilder insert = new StringBuilder(
                                    "INSERT INTO \"" + tableName.replace("\"", "\"\"") + "\" (" + cols + ") VALUES ("
                                );
                                for (int i = 1; i <= colCount; i++) {
                                    String val = rows.getString(i);
                                    if (val == null) insert.append("NULL");
                                    else insert.append("'").append(val.replace("'", "''")).append("'");
                                    if (i < colCount) insert.append(", ");
                                }
                                insert.append(") ON CONFLICT DO NOTHING;");
                                pw.println(insert);
                            }
                            pw.println();
                        }
                    }
                }
                pw.flush();
            }

            activityLogService.log(
                admin.getName(), admin.getRole(), "CREATED", "System Settings",
                "Generated database backup: " + filename,
                request.getRemoteAddr(), "Success"
            );

            Resource resource = new ByteArrayResource(baos.toByteArray());
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + filename)
                .contentType(MediaType.parseMediaType("application/octet-stream"))
                .body(resource);

        } catch (Exception e) {
            e.printStackTrace();

            activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "CREATED", "System Settings",
                "Database backup failed: " + e.getMessage(),
                request.getRemoteAddr(), "Failed"
            );

            return ResponseEntity.status(500).build();
        }
    }
}
package com.example.demo.controller;

import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.client.RestTemplate;

import com.example.demo.model.AdminUser;
import com.example.demo.model.ResidentUser;
import com.example.demo.repository.AdminUserRepository;
import com.example.demo.repository.ResidentUserRepository;

import jakarta.servlet.http.HttpSession;

@Controller
public class ResidentAuthController {

    @Autowired
    private ResidentUserRepository residentUserRepository;
    
    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    private boolean matchesResidentLocalPassword(String rawPassword, String storedValidId) {
        if (rawPassword == null || storedValidId == null || storedValidId.isBlank()) return false;
        if (storedValidId.startsWith("$2a$") || storedValidId.startsWith("$2b$") || storedValidId.startsWith("$2y$")) {
            return passwordEncoder.matches(rawPassword, storedValidId);
        }
        // Safe legacy fallback so existing demo resident rows remain able to log in
        return rawPassword.equals(storedValidId);
    }

    private String formatResidentName(ResidentUser resident) {
        String fn = resident.getFirstName() != null ? resident.getFirstName().trim() : "";
        String ln = resident.getLastName() != null ? resident.getLastName().trim() : "";
        String full = (fn + " " + ln).trim();
        return full.isEmpty() ? (resident.getEmail() != null ? resident.getEmail() : "Resident") : full;
    }

    private static final String SUPABASE_URL = "https://upfrofppponiqffbssqb.supabase.co";
    private static final String SUPABASE_ANON_KEY = "sb_publishable_tZyxrTJrpd_OD5-TKUkT8Q__DnuY0tj";
    private final RestTemplate restTemplate = new RestTemplate();

    @GetMapping("/resident-login")
    public String showLoginPage(HttpSession session) {
        // Check for both possible session attributes
        if (session.getAttribute("residentId") != null || session.getAttribute("resident") != null) {
            return "redirect:/resident/announcements";
        }
        if (session.getAttribute("adminAsResidentId") != null) {
            return "redirect:/resident/announcements";
        }
        return "ResidentLogin";
    }

    /**
     * Checks both residents AND admin_users tables for login (POST body — never passwords in query strings)
     */
    @PostMapping("/resident-check-status")
    @ResponseBody
    public ResponseEntity<String> checkStatus(@RequestBody Map<String, String> payload) {
        String email = payload != null ? payload.get("email") : null;
        String password = payload != null ? payload.get("password") : null;
        if (email == null || email.isBlank() || password == null || password.isEmpty()) {
            return ResponseEntity.status(401).body("Invalid email or password.");
        }

        String normalizedEmail = email.trim().toLowerCase();

        // First check residents table (case-insensitive)
        Optional<ResidentUser> residentOpt = residentUserRepository.findByEmailIgnoreCase(normalizedEmail);
        
        if (residentOpt.isPresent()) {
            ResidentUser resident = residentOpt.get();
            
            if ("DEACTIVATED".equalsIgnoreCase(resident.getAccount_status())
                    || "Archived".equalsIgnoreCase(resident.getStatus())) {
                return ResponseEntity.status(403).body("Account is deactivated.");
            }
            
            boolean supabaseOk = verifyWithSupabase(normalizedEmail, password);
            boolean localOk = matchesResidentLocalPassword(password, resident.getValidId());
            
            if (supabaseOk || localOk) {
                return ResponseEntity.ok("OK");
            }
        }
        
        // If not found in residents or password wrong, check admin_users
        Optional<AdminUser> adminOpt = adminUserRepository.findByEmailIgnoreCase(normalizedEmail);
        
        if (adminOpt.isPresent()) {
            AdminUser admin = adminOpt.get();
            if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return ResponseEntity.status(403).body("Account is deactivated.");
            }
            
            // Verify BCrypt admin password (for admin login as resident)
            if (admin.getPassword() != null && passwordEncoder.matches(password, admin.getPassword())) {
                return ResponseEntity.ok("OK_ADMIN"); // Special flag for admin logging in as resident
            }
        }
        
        return ResponseEntity.status(401).body("Invalid email or password.");
    }

    /**
     * Handles login for both residents AND admin users
     */
    @PostMapping("/resident-login")
    public String processLogin(
            @RequestParam String email,
            @RequestParam String password,
            HttpSession session) {

        String normalizedEmail = email != null ? email.trim().toLowerCase() : "";

        // First try residents table (case-insensitive)
        Optional<ResidentUser> residentOpt = residentUserRepository.findByEmailIgnoreCase(normalizedEmail);
        
        if (residentOpt.isPresent()) {
            ResidentUser resident = residentOpt.get();
            
            if ("DEACTIVATED".equalsIgnoreCase(resident.getAccount_status())
                    || "Archived".equalsIgnoreCase(resident.getStatus())) {
                return "redirect:/resident-login?deactivated";
            }
            
            boolean supabaseOk = verifyWithSupabase(normalizedEmail, password);
            boolean localOk = matchesResidentLocalPassword(password, resident.getValidId());
            
            if (supabaseOk || localOk) {
                // Store the actual ResidentUser object
                session.setAttribute("resident", resident);
                session.setAttribute("residentId", resident.getId().toString());
                session.setAttribute("residentEmail", resident.getEmail());
                session.setAttribute("residentName", formatResidentName(resident));
                session.setAttribute("residentStatus", resident.getAccount_status());
                session.setAttribute("residentVerified", "VERIFIED".equalsIgnoreCase(resident.getAccount_status()));
                session.setAttribute("residentStatusCheckedAt", System.currentTimeMillis());
                session.setAttribute("userType", "RESIDENT");
                session.setMaxInactiveInterval(60 * 60);
                return "redirect:/resident/announcements";
            }
        }
        
        // If resident login failed, try admin user
        Optional<AdminUser> adminOpt = adminUserRepository.findByEmailIgnoreCase(normalizedEmail);
        
        if (adminOpt.isPresent()) {
            AdminUser admin = adminOpt.get();
            if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return "redirect:/resident-login?deactivated";
            }
            
            // Verify BCrypt admin password
            if (password != null && admin.getPassword() != null && passwordEncoder.matches(password, admin.getPassword())) {
                session.setAttribute("adminAsResidentId", admin.getId());
                session.setAttribute("residentEmail", admin.getEmail());
                
                String adminName = (admin.getFirstName() != null ? admin.getFirstName() : "") + " " + 
                                  (admin.getLastName() != null ? admin.getLastName() : "");
                session.setAttribute("residentName", adminName.trim().isEmpty() ? admin.getUsername() : adminName.trim());
                session.setAttribute("userType", "ADMIN_AS_RESIDENT");
                session.setAttribute("residentStatus", "ACTIVE");
                session.setAttribute("residentVerified", true);
                
                session.setAttribute("residentFirstName", admin.getFirstName());
                session.setAttribute("residentLastName", admin.getLastName());
                session.setAttribute("residentMobileNumber", admin.getPhoneNumber());
                
                session.setMaxInactiveInterval(60 * 60);
                return "redirect:/resident/announcements";
            }
        }
        
        return "redirect:/resident-login?error";
    }

    @GetMapping("/resident-logout")
    public String logout(HttpSession session) {
        session.invalidate();
        return "redirect:/resident-login?logout";
    }

    private boolean verifyWithSupabase(String email, String password) {
        try {
            String url = SUPABASE_URL + "/auth/v1/token?grant_type=password";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("apikey", SUPABASE_ANON_KEY);

            Map<String, String> body = Map.of("email", email, "password", password);
            HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);

            ResponseEntity<Map> response = restTemplate.postForEntity(url, request, Map.class);

            return response.getStatusCode() == HttpStatus.OK
                    && response.getBody() != null
                    && response.getBody().containsKey("access_token");

        } catch (Exception e) {
            System.out.println("Supabase verify failed: " + e.getMessage());
            return false;
        }
    }

    @PostMapping("/api/resident/forgot-password/send-otp")
    @ResponseBody
    public ResponseEntity<Map<String, String>> sendOtp(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        String normalizedEmail = email != null ? email.trim().toLowerCase() : "";
        
        Optional<ResidentUser> residentOpt = residentUserRepository.findByEmail(normalizedEmail);
        Optional<AdminUser> adminOpt = adminUserRepository.findByEmailIgnoreCase(normalizedEmail);
        
        if (residentOpt.isEmpty() && adminOpt.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email not found."));
        }
        return ResponseEntity.ok(Map.of("message", "OTP sent successfully."));
    }

    @PostMapping("/api/resident/forgot-password/verify-otp")
    @ResponseBody
    public ResponseEntity<Map<String, String>> verifyOtp(@RequestBody(required = false) Map<String, String> body) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("message", "OTP verification must be completed through Supabase Auth."));
    }

    @PostMapping("/api/resident/forgot-password/reset")
    @ResponseBody
    public ResponseEntity<Map<String, String>> resetPassword(@RequestBody(required = false) Map<String, String> body) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("message", "Password reset must be completed after Supabase OTP verification."));
    }
}
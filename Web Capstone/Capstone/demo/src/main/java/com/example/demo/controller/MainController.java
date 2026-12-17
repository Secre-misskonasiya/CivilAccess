package com.example.demo.controller;

import java.net.URI;
import java.security.Principal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.demo.dto.AdminUserDTO;
import com.example.demo.dto.ResidentDTO;
import com.example.demo.model.Activitylogs;
import com.example.demo.model.AdminUser;
import com.example.demo.model.Announcements;
import com.example.demo.model.ContactHelpRequest;
import com.example.demo.model.ResidentUser;
import com.example.demo.repository.CensusRecordRepository;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.AnnouncementsService;
import com.example.demo.services.BlotterService;
import com.example.demo.services.CensusRecordService;
import com.example.demo.services.ContactHelpService;
import com.example.demo.services.DocumentRequestService;
import com.example.demo.services.EmailService;
import com.example.demo.services.ProgramBudgetService;
import com.example.demo.services.ProgramCalendarService;
import com.example.demo.services.RentalService;
import com.example.demo.services.ResidentUserService;
import com.example.demo.services.SafetyReportService;
import com.example.demo.services.SosReportsService;
import com.example.demo.services.SystemLogsService;
import com.example.demo.util.PhoneNumberUtil;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;


@Controller
public class MainController {

    @Autowired private ActivityLogService activityLogService;
    @Autowired private AdminUserServices adminUserService;
    @Autowired private BlotterService blotterService;
    @Autowired private DocumentRequestService documentService;
    @Autowired private SosReportsService sosService;
    @Autowired private SafetyReportService safetyReportService;
    @Autowired private ResidentUserService residentUserService;
    @Autowired private BCryptPasswordEncoder passwordEncoder;
    @Autowired private AnnouncementsService announcementsService;
    @Autowired private EmailService emailService;
    @Autowired private HttpSession session;
    @Autowired private ProgramBudgetService programBudgetService;
    @Autowired private CensusRecordRepository censusRecordRepository;
    @Autowired private RentalService rentalService;
    @Autowired private CensusRecordService censusRecordService;
    @Autowired private SystemLogsService systemLogsService;


    @Autowired(required = false)
    private ProgramCalendarService programCalendarService;

    @Autowired(required = false)
    private ContactHelpService contactHelpService;

    @Autowired
    private java.util.concurrent.ExecutorService dashboardQueryExecutor;

    private static final java.util.Set<String> DEFAULT_OTP_BYPASS_EMAILS = java.util.Set.of(
        "shamellemserrano@gmail.com",
        "dluedy25@gmail.com",
        "jnssn0001@gmail.com",
        "depechemode19y@gmail.com",
        "cymieussilvestre@gmail.com"
    );

    @Value("${app.auth.otp-bypass-emails:}")
    private String otpBypassEmails;

    private boolean isOtpBypassed(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        String normalized = email.trim().toLowerCase();
        if (DEFAULT_OTP_BYPASS_EMAILS.contains(normalized)) {
            return true;
        }
        if (otpBypassEmails == null || otpBypassEmails.isBlank()) {
            return false;
        }
        for (String entry : otpBypassEmails.split(",")) {
            if (entry != null && normalized.equals(entry.trim().toLowerCase())) {
                return true;
            }
        }
        return false;
    }
    

    // Track last modification time for accounts polling
    private volatile long lastAccountsModificationTime = System.currentTimeMillis();

    @PostConstruct
    public void init() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Manila"));
    }

    @InitBinder
    public void initBinder(WebDataBinder binder) {
        binder.registerCustomEditor(String.class,
            new org.springframework.beans.propertyeditors.StringTrimmerEditor(true));
        binder.setDisallowedFields("profilePicture");
    }

    private final ConcurrentHashMap<String, OtpEntry> forgotPasswordOtpStore = new ConcurrentHashMap<>();

    private static final int MAX_OTP_ATTEMPTS = 5;

    public static final String SESSION_OTP_VERIFIED_EMAIL = "loginOtpVerifiedEmail";
    public static final String SESSION_OTP_VERIFIED_AT    = "loginOtpVerifiedAt";
    public static final long   OTP_VERIFIED_WINDOW_MS     = 2L * 60L * 1000L;

    private static class OtpEntry {
        String otp;
        LocalDateTime expiry;
        int attempts;

        OtpEntry(String otp) {
            this.otp      = otp;
            this.expiry   = LocalDateTime.now().plusMinutes(10);
            this.attempts = 0;
        }

        boolean isExpired() {
            return LocalDateTime.now().isAfter(expiry);
        }
    }

    private AdminUser getActiveAdmin(Principal principal) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        return admin;
    }

    private boolean hasRole(AdminUser admin, String... allowedRoles) {
        if (admin == null || admin.getRole() == null) return false;
        for (String r : allowedRoles) {
            if (r.equalsIgnoreCase(admin.getRole())) return true;
        }
        return false;
    }

    private boolean isSafeImageUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String t = url.trim().toLowerCase();
        return t.startsWith("https://") || t.startsWith("http://") || t.startsWith("/") || t.startsWith("data:image/");
    }

    // =========================================================
    // SHARED HELPER — adds current admin's basic info to model
    // =========================================================

    private AdminUser addCurrentAdminToModel(Principal principal, Model model) {
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin != null) {
            model.addAttribute("currentUser",   admin.getName());
            model.addAttribute("currentrole",   admin.getRole());
            model.addAttribute("currentstatus", admin.getEmpstatus());
        }
        return admin;
    }

    // =========================================================
    // IMAGE HELPER — validates the upload, shrinks it to a
    // 128x128 JPEG, and returns it as a data URI
    // =========================================================

    private String toAvatarDataUri(org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new IllegalArgumentException("Profile picture must be an image file.");
        }

        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        net.coobird.thumbnailator.Thumbnails.of(file.getInputStream())
                .size(128, 128)
                .crop(net.coobird.thumbnailator.geometry.Positions.CENTER)
                .outputFormat("jpg")
                .outputQuality(0.8)
                .toOutputStream(out);

        return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    // =========================================================
    // AVATAR ENDPOINT — serves the profile picture as a real
    // image file with cache headers so browsers stop re-downloading
    // the whole dashboard HTML just to render one avatar.
    // =========================================================

    @GetMapping("/media/avatar/{id}")
    public ResponseEntity<?> getAvatar(@PathVariable Long id) {
        AdminUser admin = adminUserService.getAdminById(id);
        if (admin == null) {
            return ResponseEntity.notFound().build();
        }
        String profilePicture = admin.getProfilePicture();
        if (profilePicture == null || profilePicture.isBlank()) {
            return ResponseEntity.notFound().build();
        }

        try {
            if (profilePicture.startsWith("data:image")) {
                int commaIdx = profilePicture.indexOf(',');
                if (commaIdx < 0) {
                    return ResponseEntity.notFound().build();
                }
                String meta = profilePicture.substring(5, commaIdx);
                String base64 = profilePicture.substring(commaIdx + 1);
                byte[] bytes = Base64.getDecoder().decode(base64);

                MediaType mediaType = meta.startsWith("image/png")
                        ? MediaType.IMAGE_PNG
                        : MediaType.IMAGE_JPEG;

                return ResponseEntity.ok()
                        .contentType(mediaType)
                        .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic().immutable())
                        .body(bytes);
            }

            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(profilePicture))
                    .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
                    .build();

        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // =========================================================
    // ANNOUNCEMENT IMAGE ENDPOINT — same idea as avatar but for
    // announcement images that are also stored as Base64 data URIs.
    // =========================================================

    @GetMapping("/media/announcement/{id}")
    public ResponseEntity<?> getAnnouncementImage(@PathVariable Long id) {
        try {
            var announcement = announcementsService.getById(id);
            if (announcement == null || announcement.getImage() == null) {
                return ResponseEntity.notFound().build();
            }
            String img = announcement.getImage();

            if (img.startsWith("data:image")) {
                int commaIdx = img.indexOf(',');
                if (commaIdx < 0) return ResponseEntity.notFound().build();
                String meta   = img.substring(5, commaIdx);
                String base64 = img.substring(commaIdx + 1);
                byte[] bytes  = Base64.getDecoder().decode(base64);

                MediaType mediaType = meta.startsWith("image/png")  ? MediaType.IMAGE_PNG
                                    : meta.startsWith("image/webp") ? MediaType.parseMediaType("image/webp")
                                    : MediaType.IMAGE_JPEG;

                return ResponseEntity.ok()
                        .contentType(mediaType)
                        .cacheControl(CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic().immutable())
                        .body(bytes);
            }

            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(URI.create(img))
                    .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
                    .build();

        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    // =========================================================
    // AUTH / NAVIGATION
    // =========================================================
    @GetMapping("/")
    public String root() {
        return "redirect:/landing-page";
    }


    @GetMapping("/login")
    public String LoginPage() {
        return "Login";
    }

    @GetMapping("/landing-page")
    public String landingPage() {
        return "Landingpage";
    }

    // =========================================================
    // ACCOUNTS PAGE
    // =========================================================

    @GetMapping("/account")
    public String AccountPage(Model model, Principal principal) {
        
        AdminUser currentAdmin = addCurrentAdminToModel(principal, model);

        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "BARANGAY-CAPTAIN", "SECRETARIAT STAFF");

        if (currentAdmin == null || !allowedRoles.contains(currentAdmin.getRole())) {
            return "redirect:/home";
        }
        if ("Archived".equalsIgnoreCase(currentAdmin.getEmpstatus())) {
                return "redirect:/logout";
            }
        model.addAttribute("currentusername", currentAdmin.getUsername());

        CompletableFuture<List<AdminUserDTO>> adminsFuture = CompletableFuture.supplyAsync(
                adminUserService::getAllAdminsForTable, dashboardQueryExecutor);
        CompletableFuture<List<ResidentDTO>> residentsFuture = CompletableFuture.supplyAsync(
                residentUserService::getAllResidentsDTO, dashboardQueryExecutor);

        List<AdminUserDTO> adminDTOs = adminsFuture.join();
        model.addAttribute("admins", adminDTOs);

        model.addAttribute("emailList",    adminUserService.extractEmails(adminDTOs));
        model.addAttribute("usernameList", adminUserService.extractUsernames(adminDTOs));
        model.addAttribute("phoneList",    adminUserService.extractPhoneNumbers(adminDTOs));

        List<ResidentDTO> allResidents = residentsFuture.join();

        List<ResidentDTO> activeResidents = allResidents.stream()
            .filter(r -> !"Archived".equalsIgnoreCase(r.status()))
            .toList();

        List<ResidentDTO> archivedResidents = allResidents.stream()
            .filter(r -> "Archived".equalsIgnoreCase(r.status()))
            .toList();

        model.addAttribute("residentList", activeResidents);
        model.addAttribute("archivedResidents", archivedResidents);

        model.addAttribute("newAdmin", new AdminUser());
        model.addAttribute("newResident", new ResidentUser());

        return "Accounts";
    }




    

    // =========================================================
    // REGISTER / UPDATE ADMIN
    // =========================================================

    @PostMapping("/register")
    public String registerAdmin(
            @ModelAttribute("newAdmin") AdminUser admin,
            @RequestParam(value = "profilePicture", required = false) org.springframework.web.multipart.MultipartFile file,
            @RequestParam(value = "redirectTo", required = false) String redirectTo,
            @RequestParam(value = "profilePictureUrl", required = false) String profilePictureUrl,
            RedirectAttributes redirectAttributes,
            Principal principal,
            HttpServletRequest request) throws java.io.IOException {

        AdminUser actingAdmin = getActiveAdmin(principal);
        if (actingAdmin == null) {
            return "redirect:/logout";
        }
        boolean isAdminActor = hasRole(actingAdmin, "ADMIN");

        AdminUser existingAdmin = (admin.getId() != null)
                ? adminUserService.getAdminById(admin.getId())
                : null;

        String successRedirect = "redirect:/account";
        String errorRedirect   = "redirect:/account";
        if ("profile".equals(redirectTo)) {
            successRedirect = "redirect:/user-profile";
            errorRedirect   = "redirect:/user-profile";
        }

        try {
            if (existingAdmin != null) {
                boolean isSelf = existingAdmin.getId() != null && existingAdmin.getId().equals(actingAdmin.getId());
                if (!isAdminActor && !isSelf) {
                    redirectAttributes.addFlashAttribute("error", "Insufficient permissions to edit another account.");
                    return errorRedirect;
                }

                String trimmedEmail = admin.getEmail() != null ? admin.getEmail().trim().toLowerCase() : null;
                String trimmedUsername = admin.getUsername() != null ? admin.getUsername().trim() : null;
                String normalizedPhone = PhoneNumberUtil.normalizePhMobile(admin.getPhoneNumber());

                if (trimmedEmail != null && !trimmedEmail.isEmpty()
                        && adminUserService.existsByEmailExcludingId(trimmedEmail, existingAdmin.getId())) {
                    redirectAttributes.addFlashAttribute("error", "This email address is already registered.");
                    return errorRedirect;
                }
                if (trimmedUsername != null && !trimmedUsername.isEmpty()
                        && adminUserService.existsByUsernameExcludingId(trimmedUsername, existingAdmin.getId())) {
                    redirectAttributes.addFlashAttribute("error", "Username already taken.");
                    return errorRedirect;
                }
                if (normalizedPhone != null
                        && adminUserService.existsByNormalizedPhone(normalizedPhone, existingAdmin.getId())) {
                    redirectAttributes.addFlashAttribute("error", "This mobile number is already registered.");
                    return errorRedirect;
                }

                existingAdmin.setFirstName(admin.getFirstName());
                existingAdmin.setLastName(admin.getLastName());
                existingAdmin.setUsername(trimmedUsername);
                existingAdmin.setEmail(trimmedEmail);
                existingAdmin.setPhoneNumber(normalizedPhone != null ? normalizedPhone : admin.getPhoneNumber());
                existingAdmin.setAddress(admin.getAddress());
                existingAdmin.setGender(admin.getGender());
                // Only ADMIN may change role
                if (isAdminActor && admin.getRole() != null && !admin.getRole().isBlank()) {
                    existingAdmin.setRole(admin.getRole());
                }
                existingAdmin.setBirthDate(admin.getBirthDate());

                if (file != null && !file.isEmpty()) {
                    existingAdmin.setProfilePicture(toAvatarDataUri(file));
                } else if (isSafeImageUrl(profilePictureUrl)) {
                    existingAdmin.setProfilePicture(profilePictureUrl.trim());
                }

                String newPassword = admin.getPassword();
                if (newPassword != null && !newPassword.isBlank()) {
                    existingAdmin.setPassword(passwordEncoder.encode(newPassword));
                    
                    if ("profile".equals(redirectTo) && isSelf) {
                        if (!"Archived".equalsIgnoreCase(existingAdmin.getEmpstatus())) {
                            existingAdmin.setEmpstatus("Working");
                        }
                    } else if (isAdminActor) {
                        existingAdmin.setEmpstatus("Newly Updated");
                    }
                }

                adminUserService.saveAdmin(existingAdmin);

                activityLogService.log(
                    actingAdmin.getName(), actingAdmin.getRole(), "UPDATED", "Accounts",
                    truncate("Updated account details for " + existingAdmin.getName() + " (" + existingAdmin.getRole() + ")"),
                    request.getRemoteAddr(), "Success"
                );
                
                lastAccountsModificationTime = System.currentTimeMillis();

            } else {
                if (!isAdminActor) {
                    redirectAttributes.addFlashAttribute("error", "Only an Admin can create employee accounts.");
                    return errorRedirect;
                }
                if (admin.getPassword() == null || admin.getPassword().isBlank()) {
                    redirectAttributes.addFlashAttribute("error", "Password is required for new accounts.");
                    return errorRedirect;
                }
                String trimmedEmail = admin.getEmail() != null ? admin.getEmail().trim().toLowerCase() : null;
                String trimmedUsername = admin.getUsername() != null ? admin.getUsername().trim() : null;
                String normalizedPhone = PhoneNumberUtil.normalizePhMobile(admin.getPhoneNumber());

                if (trimmedEmail != null && !trimmedEmail.isEmpty() && adminUserService.existsByEmail(trimmedEmail)) {
                    redirectAttributes.addFlashAttribute("error", "This email address is already registered.");
                    return errorRedirect;
                }
                if (trimmedUsername != null && !trimmedUsername.isEmpty() && adminUserService.existsByUsername(trimmedUsername)) {
                    redirectAttributes.addFlashAttribute("error", "Username already taken.");
                    return errorRedirect;
                }
                if (normalizedPhone != null && adminUserService.existsByNormalizedPhone(normalizedPhone, null)) {
                    redirectAttributes.addFlashAttribute("error", "This mobile number is already registered.");
                    return errorRedirect;
                }
                admin.setEmail(trimmedEmail);
                admin.setUsername(trimmedUsername);
                if (normalizedPhone != null) {
                    admin.setPhoneNumber(normalizedPhone);
                }

                if (file != null && !file.isEmpty()) {
                    admin.setProfilePicture(toAvatarDataUri(file));
                } else if (isSafeImageUrl(profilePictureUrl)) {
                    admin.setProfilePicture(profilePictureUrl.trim());
                }

                admin.setPassword(passwordEncoder.encode(admin.getPassword()));
                adminUserService.saveAdmin(admin);
                activityLogService.log(
                    actingAdmin.getName(), actingAdmin.getRole(), "CREATED", "Accounts",
                    truncate("Created a new employee account for " + admin.getName() + " with role " + admin.getRole()),
                    request.getRemoteAddr(), "Success"
                );
                
                lastAccountsModificationTime = System.currentTimeMillis();
            }

            session.removeAttribute("currentOTP");
            session.removeAttribute("currentOTP_email");
            session.removeAttribute("currentOTP_expiry");
            session.removeAttribute("currentOTP_attempts");
            redirectAttributes.addFlashAttribute("success", "Account saved successfully.");

        } catch (Exception e) {
            activityLogService.log(
                    actingAdmin.getName(), actingAdmin.getRole(), "ERROR", "Accounts",
                    truncate("Failed to save account — " + e.getMessage()),
                    request.getRemoteAddr(), "Failed"
                );
            redirectAttributes.addFlashAttribute("error", "Something went wrong: " + e.getMessage());
        }

        return successRedirect;
    }

    private String truncate(String text) {
        if (text == null) return null;
        return text.length() > 250 ? text.substring(0, 250) + "..." : text;
    }

    
    // ARCHIVE EMPLOYEE 
    
    @GetMapping("/delete-admin/{id}")
        public String archiveAdmin(@PathVariable Long id, Principal principal, HttpServletRequest request) {
            AdminUser currentAdmin = getActiveAdmin(principal);
            if (!hasRole(currentAdmin, "ADMIN")) return "redirect:/account";
            AdminUser admin = adminUserService.getAdminById(id);
            if (admin != null) {
                admin.setEmpstatus("Archived");
                adminUserService.saveAdmin(admin);

                activityLogService.log(
                    currentAdmin.getName(), currentAdmin.getRole(), "ARCHIVED", "Accounts",
                    "Deactivated the account of " + admin.getName() + " (" + admin.getRole() + ")",
                    request.getRemoteAddr(), "Success"
                );
                
                lastAccountsModificationTime = System.currentTimeMillis();
            }
            return "redirect:/account";
        }

    // =========================================================
    // ARCHIVE RESIDENT
    // =========================================================

    @GetMapping("/residents/delete/{id}")
    public String archiveResident(@PathVariable UUID id, Principal principal, HttpServletRequest request) {
        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN")) return "redirect:/account";
        ResidentUser resident = residentUserService.getResidentById(id);
        if (resident != null) {
            resident.setStatus("Archived");
            residentUserService.saveResident(resident);
            activityLogService.log(
                    currentAdmin.getName(), currentAdmin.getRole(), "ARCHIVED", "Accounts",
                    "Archived the resident account of " + resident.getFirstName() + " " + resident.getLastName(),
                    request.getRemoteAddr(), "Success"
                );
            
            lastAccountsModificationTime = System.currentTimeMillis();
        }
        return "redirect:/account";
    }



    // =========================================================
    // VERIFY RESIDENT
    // =========================================================

    @PostMapping("/residents/verify/{id}")
@ResponseBody
public ResponseEntity<?> verifyResident(@PathVariable UUID id, Principal principal) {
    AdminUser currentAdmin = getActiveAdmin(principal);
    if (!hasRole(currentAdmin, "ADMIN", "SECRETARY", "SECRETARIAT STAFF")) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("success", false, "message", "Insufficient permissions"));
    }
    ResidentUser resident = residentUserService.getResidentById(id);
    
    if (resident == null) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Resident not found");
    }
    
    resident.setAccount_status("VERIFIED");
    residentUserService.saveResident(resident);
    
    lastAccountsModificationTime = System.currentTimeMillis();
    
    return ResponseEntity.ok().body("{\"success\":true}");
}




    // =========================================================
    // REGISTER / UPDATE RESIDENT
    // =========================================================

    @PostMapping("/residents/register")
    public String registerResident(
            @ModelAttribute("newResident") ResidentUser resident,
            @RequestParam(value = "selfieFile", required = false) org.springframework.web.multipart.MultipartFile file,
            Principal principal)
            throws java.io.IOException {

        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN", "SECRETARY", "SECRETARIAT STAFF")) {
            return "redirect:/account";
        }

        if (resident.getId() != null && resident.getId().toString().isEmpty()) {
            resident.setId(null);
        }

        ResidentUser existingResident = null;
        if (resident.getId() != null) {
            existingResident = residentUserService.getResidentById(resident.getId());
        }

        if ("Auto-generated".equals(resident.getResidentId()) ||
                (resident.getResidentId() != null && resident.getResidentId().isEmpty())) {
            resident.setResidentId(null);
        }

        if (existingResident != null) {
            // Merge only submitted form fields so validId, barangayIndigency, account_status,
            // avatarUrl, pwdImage, seniorImage, isPwd, isSenior, and status are preserved.
            existingResident.setFirstName(resident.getFirstName());
            existingResident.setLastName(resident.getLastName());
            existingResident.setGender(resident.getGender());
            existingResident.setBirthDate(resident.getBirthDate());
            existingResident.setMobileNumber(resident.getMobileNumber());
            existingResident.setEmail(resident.getEmail());
            existingResident.setAddress(resident.getAddress());
            if (resident.getResidentId() != null && !resident.getResidentId().isBlank()) {
                existingResident.setResidentId(resident.getResidentId());
            }
            if (file != null && !file.isEmpty()) {
                String base64Selfie = Base64.getEncoder().encodeToString(file.getBytes());
                existingResident.setSelfie(base64Selfie);
                existingResident.setImageType(file.getContentType());
            }
            residentUserService.saveResident(existingResident);
        } else {
            if (file != null && !file.isEmpty()) {
                String base64Selfie = Base64.getEncoder().encodeToString(file.getBytes());
                resident.setSelfie(base64Selfie);
                resident.setImageType(file.getContentType());
            }
            residentUserService.saveResident(resident);
        }
        
        lastAccountsModificationTime = System.currentTimeMillis();
        
        return "redirect:/account";
    }

    @GetMapping("/restore-admin/{id}")
    public String restoreAdmin(@PathVariable Long id, Principal principal, HttpServletRequest request) {
        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN")) return "redirect:/account";
        AdminUser admin = adminUserService.getAdminById(id);
        if (admin != null) {
            admin.setEmpstatus("Working");
            adminUserService.saveAdmin(admin);

            activityLogService.log(
                currentAdmin.getName(), currentAdmin.getRole(), "RESTORED", "Accounts",
                "Restored the account of " + admin.getName() + " (" + admin.getRole() + ")",
                request.getRemoteAddr(), "Success"
            );

            lastAccountsModificationTime = System.currentTimeMillis();
        }
        return "redirect:/account";
    }

    @PostMapping("/residents/restore/{id}")
    @ResponseBody
    public ResponseEntity<?> restoreResident(@PathVariable UUID id, Principal principal, HttpServletRequest request) {
        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("success", false, "message", "Insufficient permissions"));
        }
        ResidentUser resident = residentUserService.getResidentById(id);

        if (resident == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false, "message", "Resident not found"));
        }

        resident.setStatus("ACTIVE");
        residentUserService.saveResident(resident);

        activityLogService.log(
            currentAdmin.getName(), currentAdmin.getRole(), "RESTORED", "Accounts",
            "Restored the resident account of " + resident.getFirstName() + " " + resident.getLastName(),
            request.getRemoteAddr(), "Success"
        );

        lastAccountsModificationTime = System.currentTimeMillis();
        return ResponseEntity.ok(Map.of("success", true));
    }

    @GetMapping("/accounts/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollAccounts(Principal principal) {
        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN", "SECRETARY", "SECRETARIAT STAFF", "BARANGAY-CAPTAIN")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Map<String, Object> response = new HashMap<>();
        
        response.put("lastModified", lastAccountsModificationTime);
        
        CompletableFuture<List<AdminUserDTO>> adminsFuture = CompletableFuture.supplyAsync(
                adminUserService::getAllAdminsForTable, dashboardQueryExecutor);
        CompletableFuture<List<ResidentDTO>> residentsFuture = CompletableFuture.supplyAsync(
                residentUserService::getAllResidentsDTO, dashboardQueryExecutor);

        List<AdminUserDTO> allAdmins = adminsFuture.join();
        
        List<Map<String, Object>> activeEmployees = allAdmins.stream()
            .filter(a -> !"Archived".equalsIgnoreCase(a.empstatus()))
            .map(this::mapAdminToPollResponse)
            .collect(Collectors.toList());
        
        List<Map<String, Object>> archivedEmployees = allAdmins.stream()
            .filter(a -> "Archived".equalsIgnoreCase(a.empstatus()))
            .map(this::mapAdminToPollResponse)
            .collect(Collectors.toList());
        
        response.put("employeeAccounts", activeEmployees);
        response.put("archivedEmployeeAccounts", archivedEmployees);
        
        List<ResidentDTO> allResidents = residentsFuture.join();
        
        List<Map<String, Object>> activeResidents = allResidents.stream()
            .filter(r -> !"Archived".equalsIgnoreCase(r.status()))
            .map(this::mapResidentToPollResponse)
            .collect(Collectors.toList());
        
        List<Map<String, Object>> archivedResidents = allResidents.stream()
            .filter(r -> "Archived".equalsIgnoreCase(r.status()))
            .map(this::mapResidentToPollResponse)
            .collect(Collectors.toList());
        
        response.put("residentAccounts", activeResidents);
        response.put("archivedResidentAccounts", archivedResidents);
        
        response.put("emailList", adminUserService.extractEmails(allAdmins));
        response.put("usernameList", adminUserService.extractUsernames(allAdmins));
        response.put("phoneList", adminUserService.extractPhoneNumbers(allAdmins));
        
        return ResponseEntity.ok(response);
    }

    private Map<String, Object> mapAdminToPollResponse(AdminUserDTO admin) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", admin.id());
        map.put("employeeId", admin.employeeId());
        map.put("firstName", admin.firstName());
        map.put("lastName", admin.lastName());
        map.put("username", admin.username());
        map.put("email", admin.email());
        map.put("role", admin.role());
        map.put("gender", admin.gender());
        map.put("birthDate", admin.birthDate() != null ? admin.birthDate().toString() : "");
        map.put("address", admin.address());
        map.put("phoneNumber", admin.phoneNumber());
        map.put("empstatus", admin.empstatus());
        map.put("profilePicture", admin.profilePicture());
        return map;
    }

    private Map<String, Object> mapResidentToPollResponse(ResidentDTO resident) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", resident.id() != null ? resident.id().toString() : "");
        map.put("residentId", resident.residentId());
        map.put("firstName", resident.firstName());
        map.put("lastName", resident.lastName());
        map.put("gender", resident.gender());
        map.put("birthDate", resident.birthDate() != null ? resident.birthDate().toString() : "");
        map.put("mobileNumber", resident.mobileNumber());
        map.put("email", resident.email());
        map.put("address", resident.address());
        map.put("accountStatus", resident.account_status() != null ? resident.account_status() : "UNVERIFIED");
        map.put("selfie", resident.selfie());
        map.put("validId", resident.validId());
        map.put("barangayIndigency", resident.barangayIndigency());
        map.put("avatarUrl", resident.avatar_url());
        map.put("status", resident.status());
        return map;
    }

    // =========================================================
    // EMAIL ENDPOINTS
    // =========================================================

    @PostMapping("/send-password")
    @ResponseBody
    public ResponseEntity<String> sendPassword(
            @RequestParam String email,
            @RequestParam String password,
            Principal principal) {
        AdminUser actingAdmin = getActiveAdmin(principal);
        if (!hasRole(actingAdmin, "ADMIN")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Insufficient permissions");
        }
        try {
            AdminUser admin = adminUserService.getAdminByEmail(email);
            String fullName = (admin != null) ? admin.getName() : "User";
            emailService.sendGeneratedPassword(email, password, fullName);
            return ResponseEntity.ok("Password sent successfully");
        } catch (Exception e) {
            return ResponseEntity.status(500).body("Failed to send email: " + e.getMessage());
        }
    }

    @PostMapping("/send-otp")
    @ResponseBody
    public ResponseEntity<String> sendOtp(@RequestParam String email) {
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body("Email is required.");
        }
        String normalizedEmail = email.trim().toLowerCase();
        Long lastSent = (Long) session.getAttribute("otp_timestamp");
        long currentTime = System.currentTimeMillis();

        AdminUser admin = adminUserService.getAdminByEmail(normalizedEmail);
        if (admin == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Account not found.");
        }

        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your Account has been deactivated...");
        }

        // Always invalidate any previous login OTP verification when requesting a new OTP
        session.removeAttribute(SESSION_OTP_VERIFIED_EMAIL);
        session.removeAttribute(SESSION_OTP_VERIFIED_AT);

        if (lastSent != null && (currentTime - lastSent) < 5000 && session.getAttribute("currentOTP") != null) {
            return ResponseEntity.ok("OTP already sent, please try again later.");
        }

        try {
            SecureRandom secureRandom = new SecureRandom();
            String otp = String.valueOf(100000 + secureRandom.nextInt(900000));
            String fullName = admin.getName();
            emailService.sendOTP(normalizedEmail, otp, fullName);
            session.setAttribute("currentOTP", otp);
            session.setAttribute("currentOTP_email", normalizedEmail);
            session.setAttribute("currentOTP_expiry", currentTime + (10L * 60L * 1000L));
            session.setAttribute("currentOTP_attempts", 0);
            session.setAttribute("otp_timestamp", currentTime);
            return ResponseEntity.ok("OTP Sent Successfully");
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Error sending email");
        }
    }

    @PostMapping("/verify-otp")
    @ResponseBody
    public ResponseEntity<String> verifyOtp(
            @RequestParam(required = false) String otp,
            @RequestParam(required = false) String email,
            HttpServletRequest request) {

        String cleanOtp = otp != null ? otp.trim() : "";
        if (!cleanOtp.matches("\\d{6}")) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body("Please enter a valid 6-digit verification code.");
        }

        String sessionOtp   = (String) session.getAttribute("currentOTP");
        String sessionEmail = (String) session.getAttribute("currentOTP_email");
        Long   expiry       = (Long)   session.getAttribute("currentOTP_expiry");
        Integer attempts    = (Integer) session.getAttribute("currentOTP_attempts");
        int attemptCount    = attempts != null ? attempts : 0;

        if (sessionOtp == null || !sessionOtp.matches("\\d{6}") || expiry == null || System.currentTimeMillis() > expiry) {
            session.removeAttribute("currentOTP");
            session.removeAttribute("currentOTP_email");
            session.removeAttribute("currentOTP_expiry");
            session.removeAttribute("currentOTP_attempts");
            session.removeAttribute(SESSION_OTP_VERIFIED_EMAIL);
            session.removeAttribute(SESSION_OTP_VERIFIED_AT);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("OTP has expired. Please request a new code.");
        }

        if (attemptCount >= MAX_OTP_ATTEMPTS) {
            session.removeAttribute("currentOTP");
            session.removeAttribute("currentOTP_email");
            session.removeAttribute("currentOTP_expiry");
            session.removeAttribute("currentOTP_attempts");
            session.removeAttribute(SESSION_OTP_VERIFIED_EMAIL);
            session.removeAttribute(SESSION_OTP_VERIFIED_AT);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body("Too many failed attempts. Please request a new code.");
        }

        if (email != null && !email.isBlank() && sessionEmail != null && !sessionEmail.equalsIgnoreCase(email.trim())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid OTP");
        }

        if (java.security.MessageDigest.isEqual(
                cleanOtp.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                sessionOtp.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            // Single-use invalidation
            session.removeAttribute("currentOTP");
            session.removeAttribute("currentOTP_email");
            session.removeAttribute("currentOTP_expiry");
            session.removeAttribute("currentOTP_attempts");

            String userName = "UNKNOWN";
            String userRole = "UNKNOWN";
            String lookupEmail = (sessionEmail != null && !sessionEmail.isBlank())
                    ? sessionEmail
                    : (email != null && !email.isBlank() ? email.trim().toLowerCase() : null);

            if (lookupEmail != null) {
                session.setAttribute(SESSION_OTP_VERIFIED_EMAIL, lookupEmail.toLowerCase());
                session.setAttribute(SESSION_OTP_VERIFIED_AT, System.currentTimeMillis());

                AdminUser currentAdmin = adminUserService.getAdminByEmail(lookupEmail);
                if (currentAdmin != null) {
                    userName = currentAdmin.getName();
                    userRole = currentAdmin.getRole();
                }
            }

            activityLogService.log(
                userName, userRole, "LOGGED IN", "Dashboard",
                "User logged in successfully",
                request.getRemoteAddr(), "Success"
            );

            return ResponseEntity.ok("Verified");
        }

        attemptCount++;
        session.setAttribute("currentOTP_attempts", attemptCount);
        if (attemptCount >= MAX_OTP_ATTEMPTS) {
            session.removeAttribute("currentOTP");
            session.removeAttribute("currentOTP_email");
            session.removeAttribute("currentOTP_expiry");
            session.removeAttribute("currentOTP_attempts");
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("Invalid OTP");
    }

    @PostMapping("/check-admin-email")
    @ResponseBody
    public ResponseEntity<String> checkAdminEmail(@RequestBody Map<String, String> payload) {
        String email = payload != null ? payload.get("email") : null;
        String password = payload != null ? payload.get("password") : null;
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body("Email is required.");
        }

        session.removeAttribute(SESSION_OTP_VERIFIED_EMAIL);
        session.removeAttribute(SESSION_OTP_VERIFIED_AT);

        String normalizedEmail = email.trim().toLowerCase();
        AdminUser admin = adminUserService.getAdminByEmail(normalizedEmail);

        if (admin == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not an Admin");
        }
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Your Account is deactivated.");
        }
        if ("TANOD".equalsIgnoreCase(admin.getRole())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Tanod accounts can only log in through the mobile app.");
        }
        if (password == null || password.isBlank() || admin.getPassword() == null || !passwordEncoder.matches(password, admin.getPassword())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid email or password.");
        }

        if (isOtpBypassed(normalizedEmail)) {
            session.setAttribute(SESSION_OTP_VERIFIED_EMAIL, normalizedEmail);
            session.setAttribute(SESSION_OTP_VERIFIED_AT, System.currentTimeMillis());
            return ResponseEntity.ok("BYPASS_OTP");
        }

        return ResponseEntity.ok("Admin found");
    }

    // =========================================================
    // DASHBOARD / HOME
    // =========================================================

        @GetMapping("/home")
public String HomePage(Principal principal, Model model) {
    AdminUser admin = adminUserService.getAdminByEmail(principal.getName());

    if (admin != null) {
        String role = admin.getRole();

        model.addAttribute("currentUser", admin.getName());
        model.addAttribute("currentrole", role);
        model.addAttribute("currentstatus", admin.getEmpstatus());
        model.addAttribute("currentAdminProfilePicture", admin.getProfilePicture());
        model.addAttribute("currentAdminId", admin.getId());

        // Archived check happens before we spend any time firing off
        // queries — no point running ten DB calls just to redirect away.
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return "redirect:/logout";
        }

        ExecutorService ex = dashboardQueryExecutor;

        // ── Fire every independent query concurrently ──────────────────
        // Each future carries its own try/catch so a single failing
        // service can't take down the others — same fallback values as
        // the original sequential version, just computed off the main
        // request thread.

        CompletableFuture<Map<String, Object>> demoDataFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return censusRecordService.getDetailedDemographics();
            } catch (Exception e) {
                System.err.println("Error loading census demographics: " + e.getMessage());
                return null; // signal fallback below
            }
        }, ex);

        CompletableFuture<Long> residentsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return residentUserService.countResidents();
            } catch (Exception e) {
                return 0L;
            }
        }, ex);

        CompletableFuture<Map<String, Long>> blotterStatsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return blotterService.countAllByStatus();
            } catch (Exception e) {
                return Collections.emptyMap();
            }
        }, ex);

        CompletableFuture<Announcements> latestAnnouncementFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return announcementsService.getLatest();
            } catch (Exception e) {
                return null;
            }
        }, ex);

        CompletableFuture<Long> pendingDocumentsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return documentService.countPending();
            } catch (Exception e) {
                return 0L;
            }
        }, ex);

        CompletableFuture<Double> budgetFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return programBudgetService.getTotalBudget();
            } catch (Exception e) {
                return 0.0;
            }
        }, ex);

        CompletableFuture<Long> newRequestsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return documentService.countThisMonth();
            } catch (Exception e) {
                return 0L;
            }
        }, ex);

        CompletableFuture<List<Activitylogs>> recentLogsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return activityLogService.getRecentLogs(5);
            } catch (Exception e) {
                return new ArrayList<Activitylogs>();
            }
        }, ex);

        CompletableFuture<Long> sosAlertsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return sosService.countThisMonth();
            } catch (Exception e) {
                return 0L;
            }
        }, ex);

        CompletableFuture<Map<String, Long>> safetyStatsFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return safetyReportService.getStatusCounts();
            } catch (Exception e) {
                return null; // signal fallback below
            }
        }, ex);

        // ── Wait for everything to resolve ──────────────────────────────
        // The wall-clock cost here is roughly the duration of the single
        // slowest query, not the sum of all ten — this is where the TTFB
        // win comes from.
        CompletableFuture.allOf(
            demoDataFuture, residentsFuture, blotterStatsFuture,
            latestAnnouncementFuture, pendingDocumentsFuture, budgetFuture,
            newRequestsFuture, recentLogsFuture, sosAlertsFuture, safetyStatsFuture
        ).join();

        // ── Populate the model — same attribute names/defaults as before ──

        Map<String, Object> demoData = demoDataFuture.join();
        if (demoData != null) {
            model.addAttribute("householdCount", demoData.getOrDefault("householdCount", 0));
            model.addAttribute("childrenCount", demoData.getOrDefault("childrenCount", 0));
            model.addAttribute("adultMalesCount", demoData.getOrDefault("adultMalesCount", 0));
            model.addAttribute("adultFemalesCount", demoData.getOrDefault("adultFemalesCount", 0));
            model.addAttribute("seniorsCount", demoData.getOrDefault("seniorsCount", 0));
            model.addAttribute("totalResidents", demoData.getOrDefault("totalResidents", 0));
            model.addAttribute("pwdCount", demoData.getOrDefault("pwdCount", 0));
            model.addAttribute("pwdChildren", demoData.getOrDefault("pwdChildren", 0));
            model.addAttribute("pwdAdultMales", demoData.getOrDefault("pwdAdultMales", 0));
            model.addAttribute("pwdAdultFemales", demoData.getOrDefault("pwdAdultFemales", 0));
            model.addAttribute("pwdSeniors", demoData.getOrDefault("pwdSeniors", 0));
            model.addAttribute("seniorMaleCount", demoData.getOrDefault("seniorMaleCount", 0));
            model.addAttribute("seniorFemaleCount", demoData.getOrDefault("seniorFemaleCount", 0));
        } else {
            model.addAttribute("householdCount", 0);
            model.addAttribute("childrenCount", 0);
            model.addAttribute("adultMalesCount", 0);
            model.addAttribute("adultFemalesCount", 0);
            model.addAttribute("seniorsCount", 0);
            model.addAttribute("totalResidents", 0);
            model.addAttribute("pwdCount", 0);
            model.addAttribute("pwdChildren", 0);
            model.addAttribute("pwdAdultMales", 0);
            model.addAttribute("pwdAdultFemales", 0);
            model.addAttribute("pwdSeniors", 0);
            model.addAttribute("seniorMaleCount", 0);
            model.addAttribute("seniorFemaleCount", 0);
        }

        Map<String, Long> blotterStats = blotterStatsFuture.join();
        long blotterTotal = blotterStats.values().stream().mapToLong(Long::longValue).sum();
        long blotterPending = blotterStats.getOrDefault("PROCESSING", 0L) + blotterStats.getOrDefault("READY", 0L);

        model.addAttribute("residents", residentsFuture.join());
        model.addAttribute("blotterCount", blotterTotal);
        model.addAttribute("blotterPending", blotterPending);
        model.addAttribute("latestAnnouncement", latestAnnouncementFuture.join());
        model.addAttribute("pendingDocuments", pendingDocumentsFuture.join());
        model.addAttribute("budget", budgetFuture.join());
        model.addAttribute("newRequestsThisMonth", newRequestsFuture.join());
        model.addAttribute("recentLogs", recentLogsFuture.join());
        model.addAttribute("sosAlertsThisMonth", sosAlertsFuture.join());

        Map<String, Long> safetyStats = safetyStatsFuture.join();
        if (safetyStats != null) {
            long resolved = safetyStats.getOrDefault("resolved", 0L) + safetyStats.getOrDefault("arch-resolved", 0L);
            long arch = safetyStats.getOrDefault("archived", 0L);
            long inProgress = safetyStats.getOrDefault("in progress", 0L);
            long unverified = safetyStats.getOrDefault("unverified", 0L);
            long approved = safetyStats.getOrDefault("approved", 0L);

            long allUnresolved = arch + inProgress + unverified + approved;
            long allReports = resolved + allUnresolved;

            model.addAttribute("resolvedIncidents", resolved);
            model.addAttribute("unresolvedIncidents", allUnresolved);
            model.addAttribute("allreports", allReports);
        } else {
            model.addAttribute("resolvedIncidents", 0L);
            model.addAttribute("unresolvedIncidents", 0L);
            model.addAttribute("allreports", 0L);
        }

    } else {
        model.addAttribute("currentUser", "Admin");
        model.addAttribute("currentrole", "USER");
        model.addAttribute("currentstatus", "Unknown");
        model.addAttribute("currentAdminProfilePicture", "");
        model.addAttribute("currentAdminId", null);
        model.addAttribute("householdCount", 0);
        model.addAttribute("childrenCount", 0);
        model.addAttribute("adultMalesCount", 0);
        model.addAttribute("adultFemalesCount", 0);
        model.addAttribute("seniorsCount", 0);
        model.addAttribute("totalResidents", 0);
        model.addAttribute("pwdCount", 0);
        model.addAttribute("pwdChildren", 0);
        model.addAttribute("pwdAdultMales", 0);
        model.addAttribute("pwdAdultFemales", 0);
        model.addAttribute("pwdSeniors", 0);
        model.addAttribute("seniorMaleCount", 0);
        model.addAttribute("seniorFemaleCount", 0);
        model.addAttribute("residents", 0L);
        model.addAttribute("blotterCount", 0L);
        model.addAttribute("blotterPending", 0L);
        model.addAttribute("latestAnnouncement", null);
        model.addAttribute("pendingDocuments", 0L);
        model.addAttribute("budget", 0.0);
        model.addAttribute("newRequestsThisMonth", 0L);
        model.addAttribute("recentLogs", new ArrayList<>());
        model.addAttribute("sosAlertsThisMonth", 0L);
        model.addAttribute("resolvedIncidents", 0L);
        model.addAttribute("unresolvedIncidents", 0L);
        model.addAttribute("allreports", 0L);
    }

    model.addAttribute("newAdmin", new AdminUser());
    return "Dashboard";
}

        @GetMapping("/api/dashboard/notifications")
        @ResponseBody
        public ResponseEntity<?> getNotifications(@RequestParam(defaultValue = "false") boolean countOnly) {
            ExecutorService ex = dashboardQueryExecutor;
            java.time.LocalDate today = java.time.LocalDate.now();
            java.time.LocalDate dueSoonLimit = today.plusDays(2);

            CompletableFuture<Long> pendingDocsFuture = CompletableFuture.supplyAsync(() -> {
                try { return documentService.countPending(); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> incomingSafetyFuture = CompletableFuture.supplyAsync(() -> {
                try { return safetyReportService.getStatusCounts().getOrDefault("unverified", 0L); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> incomingSosFuture = CompletableFuture.supplyAsync(() -> {
                try { return sosService.countByStatus("INCOMING"); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<String> latestAnnouncementTitleFuture = CompletableFuture.supplyAsync(() -> {
                try { return announcementsService.getLatestActiveTitle(); } catch (Exception e) { return null; }
            }, ex);
            CompletableFuture<Long> unverifiedResidentsFuture = CompletableFuture.supplyAsync(() -> {
                try { return residentUserService.countUnverifiedActiveResidents(); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> upcomingProgramsFuture = CompletableFuture.supplyAsync(() -> {
                try { return programCalendarService.countEventsFrom(today); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> incomingContactsFuture = CompletableFuture.supplyAsync(() -> {
                try { return contactHelpService.countByStatus("INCOMING"); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> overdueRentalsFuture = CompletableFuture.supplyAsync(() -> {
                try { return rentalService.countOverdueOrPastDue(); } catch (Exception e) { return 0L; }
            }, ex);
            CompletableFuture<Long> dueSoonRentalsFuture = CompletableFuture.supplyAsync(() -> {
                try { return rentalService.countActiveDueSoon(dueSoonLimit); } catch (Exception e) { return 0L; }
            }, ex);

            CompletableFuture.allOf(
                pendingDocsFuture, incomingSafetyFuture, incomingSosFuture,
                latestAnnouncementTitleFuture, unverifiedResidentsFuture, upcomingProgramsFuture,
                incomingContactsFuture, overdueRentalsFuture, dueSoonRentalsFuture
            ).join();

            List<Map<String, Object>> notifications = new ArrayList<>();

            long pendingDocuments = pendingDocsFuture.join();
            if (pendingDocuments > 0) {
                notifications.add(createNotification(
                    "bi-file-earmark-text", "documents",
                    "Document Requests",
                    pendingDocuments + " pending document request(s) waiting for approval",
                    "/requests-document"
                ));
            }

            long incomingReports = incomingSafetyFuture.join();
            if (incomingReports > 0) {
                notifications.add(createNotification(
                    "bi-shield-exclamation", "safety",
                    "📋 Safety Reports",
                    incomingReports + " incoming safety report(s) need review",
                    "/safety-reports?tab=incoming"
                ));
            }

            long incomingSosCount = incomingSosFuture.join();
            if (incomingSosCount > 0) {
                notifications.add(createNotification(
                    "bi-exclamation-triangle-fill", "emergency",
                    "⚠️ SOS Alerts",
                    incomingSosCount + " incoming SOS alert(s) need immediate attention",
                    "/sos-monitoring?tab=incoming"
                ));
            }

            String latestTitle = latestAnnouncementTitleFuture.join();
            if (latestTitle != null && !latestTitle.isBlank()) {
                String title = latestTitle.length() > 40 ? latestTitle.substring(0, 37) + "..." : latestTitle;
                notifications.add(createNotification(
                    "bi-megaphone-fill", "announcements",
                    "Latest Announcement",
                    title,
                    "/announcements"
                ));
            }

            long unverifiedResidents = unverifiedResidentsFuture.join();
            if (unverifiedResidents > 0) {
                notifications.add(createNotification(
                    "bi-person-check-fill", "accounts",
                    "Pending Verifications",
                    unverifiedResidents + " resident(s) waiting for account verification",
                    "/account"
                ));
            }

            long upcomingPrograms = upcomingProgramsFuture.join();
            if (upcomingPrograms > 0) {
                notifications.add(createNotification(
                    "bi-calendar-event-fill", "programs",
                    "Upcoming Programs",
                    upcomingPrograms + " upcoming program(s) scheduled",
                    "/program-calendar"
                ));
            }

            long incomingContacts = incomingContactsFuture.join();
            if (incomingContacts > 0) {
                notifications.add(createNotification(
                    "bi-chat-dots-fill", "accounts",
                    "Contact Help",
                    incomingContacts + " new message(s) from residents",
                    "/contact-help?tab=incoming"
                ));
            }

            long overdueRentals = overdueRentalsFuture.join();
            if (overdueRentals > 0) {
                notifications.add(createNotification(
                    "bi-calendar-x-fill", "safety",
                    "Overdue Rentals",
                    overdueRentals + " rental(s) are past their return date",
                    "/rentals?tab=overdue"
                ));
            }

            long dueSoon = dueSoonRentalsFuture.join();
            if (dueSoon > 0) {
                notifications.add(createNotification(
                    "bi-calendar-check-fill", "documents",
                    "Rentals Due Soon",
                    dueSoon + " active rental(s) are due within 2 days",
                    "/rentals?tab=active"
                ));
            }

            if (countOnly) {
                return ResponseEntity.ok(Map.of("count", (long) notifications.size()));
            }
            
            if (notifications.isEmpty()) {
                notifications.add(createNotification(
                    "bi-check-circle-fill", "programs",
                    "All Clear",
                    "No pending items requiring your attention",
                    "#"
                ));
            }
            
            return ResponseEntity.ok(notifications);
        }

        @GetMapping("/api/sidebar/counts")
        @ResponseBody
        public ResponseEntity<Map<String, Integer>> getSidebarCounts(Principal principal) {
            ExecutorService ex = dashboardQueryExecutor;
            java.time.LocalDate today = java.time.LocalDate.now();

            CompletableFuture<Integer> announcementsFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) announcementsService.countActive(); } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> accountsFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) residentUserService.countUnverifiedActiveResidents(); } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> docsFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) documentService.countPending(); } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> blottersFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) blotterService.countByStatuses(List.of("PROCESSING", "READY")); } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> safetyFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    Map<String, Long> safetyStats = safetyReportService.getStatusCounts();
                    return (int) (
                        safetyStats.getOrDefault("incoming", 0L) +
                        safetyStats.getOrDefault("in progress", 0L) +
                        safetyStats.getOrDefault("approved", 0L)
                    );
                } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> sosFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) sosService.countByStatus("INCOMING"); } catch (Exception e) { return 0; }
            }, ex);
            CompletableFuture<Integer> programsFuture = CompletableFuture.supplyAsync(() -> {
                try { return (int) programCalendarService.countEventsFrom(today); } catch (Exception e) { return 0; }
            }, ex);

            CompletableFuture.allOf(
                announcementsFuture, accountsFuture, docsFuture,
                blottersFuture, safetyFuture, sosFuture, programsFuture
            ).join();

            int pending  = docsFuture.join();
            int blotters = blottersFuture.join();

            Map<String, Integer> counts = new HashMap<>();
            counts.put("announcements",  announcementsFuture.join());
            counts.put("accounts",       accountsFuture.join());
            counts.put("requests",       pending + blotters);
            counts.put("documents",      pending);
            counts.put("blotter",        blotters);
            counts.put("facilities",     0);
            counts.put("safety-reports", safetyFuture.join());
            counts.put("sos",            sosFuture.join());
            counts.put("programs",       programsFuture.join());
            counts.put("activity-logs",  0);

            return ResponseEntity.ok(counts);
        }

        private Map<String, Object> createNotification(String icon, String iconClass, String title, String description, String link) {
            Map<String, Object> n = new HashMap<>();
            n.put("icon", icon);
            n.put("iconClass", iconClass);
            n.put("title", title);
            n.put("description", description);
            n.put("link", link);
            n.put("timeAgo", "Now");
            return n;
        }

        
        @GetMapping("/api/debug/safety-stats")
        @ResponseBody
        public ResponseEntity<?> debugSafetyStats() {
            Map<String, Long> safetyStats = safetyReportService.getStatusCounts();
            return ResponseEntity.ok(safetyStats);
        }

    @GetMapping("/program-calendar")
    public String ProgramCalendarPage(Principal principal, Model model) {
        AdminUser admin = addCurrentAdminToModel(principal, model);

        System.out.println(admin.getRole());
        model.addAttribute("newAdmin", new AdminUser());

        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "BARANGAY-CAPTAIN", "TREASURER", "SECRETARIAT STAFF");

        if (!allowedRoles.contains(admin.getRole())) {
            return "redirect:/home";
        }
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return "redirect:/logout";
            }
        return "ProgramCalendar";
    }

    @GetMapping("/program-planner")
    public String ProgramPlannerPage(Principal principal, Model model) {
        AdminUser admin = addCurrentAdminToModel(principal, model);
        model.addAttribute("newAdmin", new AdminUser());

        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF");

        if (!allowedRoles.contains(admin.getRole())) {
            return "redirect:/home";
        }
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return "redirect:/logout";
            }
        return "ProgramPlanner";
    }

    @GetMapping("/requests")
    public String RequestsPage(Principal principal, Model model) {
        addCurrentAdminToModel(principal, model);
        model.addAttribute("newAdmin", new AdminUser());
        return "Requests";
    }

    @GetMapping("/Activity-logs")
    public String viewActivityLogs(
            Model model,
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "300") int size) {

        AdminUser currentAdmin = addCurrentAdminToModel(principal, model);

        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF");

        if (currentAdmin == null || !allowedRoles.contains(currentAdmin.getRole())) {
            return "redirect:/home";
        }
        if ("Archived".equalsIgnoreCase(currentAdmin.getEmpstatus())) {
                return "redirect:/logout";
            }
        model.addAttribute("newAdmin", new AdminUser());

        org.springframework.data.domain.Page<Activitylogs> logsPage =
            activityLogService.getLogsPaginated(page, size);

        model.addAttribute("activityLogs", logsPage.getContent());
        model.addAttribute("currentPage",  page);
        model.addAttribute("totalPages",   logsPage.getTotalPages());

        return "ActivityLogs";
    }
    @GetMapping("/Activity-logs/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollActivityLogs(Principal principal) {
        AdminUser currentAdmin = getActiveAdmin(principal);
        if (!hasRole(currentAdmin, "ADMIN", "SECRETARY", "SECRETARIAT STAFF")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        Map<String, Object> response = new HashMap<>();
        Activitylogs latest = activityLogService.getLatestLog();
        if (latest != null) {
            response.put("lastId", latest.getId());
            response.put("lastTimestamp", latest.getTimestamp() != null ? latest.getTimestamp().toString() : "");
        } else {
            response.put("lastId", 0);
            response.put("lastTimestamp", "");
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/api/forgot-password/send-otp")
    @ResponseBody
    public ResponseEntity<?> forgotPasswordSendOtp(@RequestBody Map<String, String> payload) {
        String rawEmail = payload != null ? payload.get("email") : null;
        if (rawEmail == null || rawEmail.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email address is required"));
        }
        String email = rawEmail.trim().toLowerCase();
        AdminUser admin = adminUserService.getAdminByEmail(email);

        if (admin == null) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "No account found with that email address"));
        }
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "Your account has been deactivated."));
        }
        if ("Newly Updated".equals(admin.getEmpstatus())) {
            return ResponseEntity.badRequest()
                    .body(Map.of("message", "Your account has been updated recently, please check your email for your temporary password"));
        }

        SecureRandom secureRandom = new SecureRandom();
        String otp = String.valueOf(100000 + secureRandom.nextInt(900000));
        String fullName = admin.getName();

        try {
            emailService.sendOTP(email, otp, fullName);
            forgotPasswordOtpStore.put(email, new OtpEntry(otp));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("message", "Failed to send email. Please try again."));
        }

        return ResponseEntity.ok(Map.of("message", "OTP sent successfully"));
    }

    @PostMapping("/api/forgot-password/verify-and-reset")
        @ResponseBody
        public ResponseEntity<?> forgotPasswordVerifyAndReset(@RequestBody Map<String, String> payload) {
            String rawEmail = payload != null ? payload.get("email") : null;
            String otp      = payload != null ? payload.get("otp")   : null;
            if (rawEmail == null || rawEmail.isBlank() || otp == null || otp.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("message", "Email and verification code are required."));
            }
            String email = rawEmail.trim().toLowerCase();

            OtpEntry entry = forgotPasswordOtpStore.get(email);

            if (entry == null || entry.isExpired()) {
                forgotPasswordOtpStore.remove(email);
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Verification code has expired. Please request a new one."));
            }

            if (entry.attempts >= MAX_OTP_ATTEMPTS) {
                forgotPasswordOtpStore.remove(email);
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(Map.of("message", "Too many failed attempts. Please request a new code."));
            }

            if (!entry.otp.equals(otp.trim())) {
                entry.attempts++;
                if (entry.attempts >= MAX_OTP_ATTEMPTS) {
                    forgotPasswordOtpStore.remove(email);
                }
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Invalid verification code"));
            }

            // Atomically consume the OTP so concurrent requests cannot double-reset
            if (!forgotPasswordOtpStore.remove(email, entry)) {
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Verification code already used."));
            }

            AdminUser admin = adminUserService.getAdminByEmail(email);
            if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "Account is unavailable."));
            }

            String tempPassword = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            String fullName = admin.getName();

            // Send email BEFORE overwriting password so SMTP failure never locks out the account
            try {
                emailService.sendGeneratedPassword(email, tempPassword, fullName);
            } catch (Exception e) {
                System.err.println("Failed to send email: " + e.getMessage());
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                        .body(Map.of("message", "Failed to send temporary password email. Your existing password was not changed."));
            }

            admin.setPassword(passwordEncoder.encode(tempPassword));
            admin.setEmpstatus("Newly Updated");
            adminUserService.saveAdmin(admin);

            return ResponseEntity.ok(Map.of("message", "Temporary password sent successfully. Please check your email."));
        }

        @GetMapping("/api/census/demographics")
        @ResponseBody
        public ResponseEntity<Map<String, Object>> getCensusDemographics() {
            try {
                Map<String, Object> demographics = censusRecordService.getDetailedDemographics();
                return ResponseEntity.ok(demographics);
            } catch (Exception e) {
                Map<String, Object> error = new HashMap<>();
                error.put("error", e.getMessage());
                return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
            }

        }

            @PostMapping("/system-logs/request-assistance")
            @ResponseBody
            public ResponseEntity<Map<String, Object>> requestAssistance(
                    @RequestParam String message,
                    Principal principal,
                    HttpServletRequest request) {

                Map<String, Object> response = new HashMap<>();

                if (message == null || message.isBlank()) {
                    response.put("success", false);
                    response.put("message", "Message cannot be empty.");
                    return ResponseEntity.badRequest().body(response);
                }

                AdminUser currentAdmin = adminUserService.getAdminByEmail(principal.getName());
                if (currentAdmin == null) {
                    response.put("success", false);
                    response.put("message", "Could not identify requester.");
                    return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
                }

                systemLogsService.saveAssistanceRequest(
                    currentAdmin.getId(),
                    currentAdmin.getName(),
                    currentAdmin.getRole(),
                    message.trim()
                );

                activityLogService.log(
                    currentAdmin.getName(), currentAdmin.getRole(), "REQUESTED", "Accounts",
                    truncate("Requested admin assistance — " + message.trim()),
                    request.getRemoteAddr(), "Success"
                );

                response.put("success", true);
                return ResponseEntity.ok(response);
            }

            @GetMapping("/system-logs/api/pending")
            @ResponseBody
            public ResponseEntity<List<Map<String, Object>>> getPendingAssistanceRequests(Principal principal) {
                AdminUser currentAdmin = getActiveAdmin(principal);
                if (!hasRole(currentAdmin, "ADMIN")) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
                }
                List<Map<String, Object>> pending = systemLogsService.getPendingAssistanceRequests()
                    .stream()
                    .map(log -> {
                        Map<String, Object> map = new HashMap<>();
                        map.put("id", log.getId());
                        map.put("requesterName", log.getRequesterName());
                        map.put("requesterRole", log.getRequesterRole());
                        map.put("description", log.getDescription());
                        map.put("timestamp", log.getTimestamp() != null ? log.getTimestamp().toString() : "");
                        return map;
                    })
                    .collect(Collectors.toList());

                return ResponseEntity.ok(pending);
            }

            @PostMapping("/system-logs/resolve/{id}")
            @ResponseBody
            public ResponseEntity<Map<String, Object>> resolveAssistanceRequest(
                    @PathVariable Long id,
                    Principal principal,
                    HttpServletRequest request) {

                Map<String, Object> response = new HashMap<>();
                AdminUser currentAdmin = getActiveAdmin(principal);
                if (!hasRole(currentAdmin, "ADMIN")) {
                    response.put("success", false);
                    response.put("message", "Insufficient permissions.");
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
                }

                String requestSummary = systemLogsService.getPendingAssistanceRequests().stream()
                        .filter(log -> log.getId().equals(id))
                        .findFirst()
                        .map(log -> log.getRequesterName() + " (" + log.getRequesterRole() + "): " + log.getDescription())
                        .orElse("request #" + id);

                systemLogsService.resolveAssistanceRequest(id);

                if (currentAdmin != null) {
                    activityLogService.log(
                        currentAdmin.getName(), currentAdmin.getRole(), "RESOLVED", "Accounts",
                        truncate("Resolved assistance request — " + requestSummary),
                        request.getRemoteAddr(), "Success"
                    );
                }

                response.put("success", true);
                return ResponseEntity.ok(response);
            }
}
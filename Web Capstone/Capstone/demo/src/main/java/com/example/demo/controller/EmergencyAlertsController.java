package com.example.demo.controller;

import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.demo.model.AdminUser;
import com.example.demo.model.EmergencyAlerts;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.EmergencyAlertService;
import com.example.demo.services.ExpoPushService;

import jakarta.servlet.http.HttpServletRequest;

@Controller
@RequestMapping("/emergency-alerts")
public class EmergencyAlertsController {

    @Autowired private EmergencyAlertService emergencyAlertService;
    @Autowired private AdminUserServices adminUserService;
    @Autowired private ActivityLogService activityLogService;
    @Autowired private ExpoPushService expoPushService;

    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF", "BARANGAY-CAPTAIN");
    private static final Set<String> MANAGE_ROLES  = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF");

    private AdminUser getAuthorizedUser(Principal principal, Set<String> roles) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        String role = admin.getRole() != null ? admin.getRole().toUpperCase() : "";
        return roles.contains(role) ? admin : null;
    }

    @GetMapping
    public String viewEmergencyAlerts(
            @RequestParam(defaultValue = "create") String tab,
            Principal principal,
            Model model) {

        if (principal == null) return "redirect:/login";
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return "redirect:/logout";
        }
        String role = admin.getRole() != null ? admin.getRole().toUpperCase() : "";
        if (!ALLOWED_ROLES.contains(role)) {
            return "redirect:/home";
        }

        model.addAttribute("newAdmin",     new AdminUser());
        model.addAttribute("currentUser",  admin.getName());
        model.addAttribute("currentrole",  admin.getRole());

        List<EmergencyAlerts> all = emergencyAlertService.getAllAlerts();

        model.addAttribute("currentAlerts", all.stream()
                .filter(a -> !a.isArchived())
                .sorted(java.util.Comparator.comparing(EmergencyAlerts::getDateCreated,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .collect(Collectors.toList()));

        model.addAttribute("archivedAlerts", all.stream()
                .filter(EmergencyAlerts::isArchived)
                .sorted(java.util.Comparator.comparing(EmergencyAlerts::getDateCreated,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .collect(Collectors.toList()));

        model.addAttribute("currentTab", tab);
        return "EmergencyAlerts";
    }
    @GetMapping("/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Long>> pollAlerts(Principal principal) {
        if (getAuthorizedUser(principal, ALLOWED_ROLES) == null) return ResponseEntity.status(403).build();
        return ResponseEntity.ok(emergencyAlertService.countByArchivedState());
    }

    @GetMapping("/api/active-evacuations")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> getActiveEvacuations(Principal principal) {
        if (getAuthorizedUser(principal, ALLOWED_ROLES) == null) return ResponseEntity.status(403).build();
        List<Map<String, Object>> evacuations = emergencyAlertService.getAllAlerts().stream()
                .filter(a -> !a.isArchived()
                        && a.getType() != null
                        && a.getType().toLowerCase().contains("evac"))
                .sorted(java.util.Comparator.comparing(EmergencyAlerts::getDateCreated,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())))
                .map(a -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", a.getId());
                    m.put("title", a.getTitle());
                    m.put("message", a.getMessage());
                    m.put("location", a.getLocation());
                    m.put("type", a.getType());
                    m.put("priority", a.getPriority());
                    m.put("dateCreated", a.getDateCreated() != null ? a.getDateCreated().toString() : null);
                    m.put("latitude", a.getLatitude());
                    m.put("longitude", a.getLongitude());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(evacuations);
    }
    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getAlert(@PathVariable UUID id, Principal principal) {
        if (getAuthorizedUser(principal, ALLOWED_ROLES) == null) return ResponseEntity.status(403).build();
        EmergencyAlerts a = emergencyAlertService.getAlertById(id);
        if (a == null) return ResponseEntity.notFound().build();

        Map<String, Object> response = new HashMap<>();
        response.put("id",            a.getId());
        response.put("title",         a.getTitle()         != null ? a.getTitle()         : "N/A");
        response.put("message",       a.getMessage()       != null ? a.getMessage()       : "N/A");
        response.put("location",      a.getLocation()      != null ? a.getLocation()      : "N/A");
        response.put("type",          a.getType()          != null ? a.getType()          : "N/A");
        response.put("priority",      a.getPriority()      != null ? a.getPriority()      : "N/A");
        response.put("status",        a.getStatus()        != null ? a.getStatus()        : "N/A");
        response.put("dateCreated",   a.getDateCreated()   != null ? a.getDateCreated().toString() : null);
        response.put("archived",      a.isArchived());
        response.put("createdByName", a.getCreatedByName() != null ? a.getCreatedByName() : "N/A");
        response.put("createdByRole", a.getCreatedByRole() != null ? a.getCreatedByRole() : "N/A");
        response.put("latitude",      a.getLatitude());
        response.put("longitude",     a.getLongitude());

        return ResponseEntity.ok(response);
    }

    @PostMapping("/create")
    @ResponseBody
    public ResponseEntity<?> createAlert(
            @RequestBody EmergencyAlerts alert,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedUser(principal, MANAGE_ROLES);
        if (admin == null) return ResponseEntity.status(403).body(Map.of("error", "Insufficient permissions"));

        alert.setStatus("ACTIVE");
        alert.assignCreator(admin);

        EmergencyAlerts saved = emergencyAlertService.saveAlert(alert);

        // Dispatch mobile Expo push notifications asynchronously to all registered devices
        try {
            expoPushService.sendEmergencyAlertPush(saved);
        } catch (Exception pushErr) {
            System.err.println("Non-fatal Expo push dispatch error: " + pushErr.getMessage());
        }

        activityLogService.log(
            admin.getName(), admin.getRole(), "CREATED", "Emergency Alerts",
            truncate("Issued a new emergency alert: \"" + saved.getTitle() + "\""
                + (saved.getType() != null ? " (" + saved.getType() + ")" : "")),
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(Map.of("message", "Alert created successfully", "id", saved.getId()));
    }

    @PutMapping("/{id}/archive")
    @ResponseBody
    public ResponseEntity<?> archiveAlert(
            @PathVariable UUID id,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedUser(principal, MANAGE_ROLES);
        if (admin == null) return ResponseEntity.status(403).body(Map.of("error", "Insufficient permissions"));

        EmergencyAlerts a = emergencyAlertService.getAlertById(id);
        if (a == null) return ResponseEntity.notFound().build();

        a.setArchived(true);
        a.setStatus("ARCHIVED");
        emergencyAlertService.saveAlert(a);

        activityLogService.log(
            admin.getName(), admin.getRole(), "ARCHIVED", "Emergency Alerts",
            truncate("Archived the emergency alert: \"" + a.getTitle() + "\""),
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(Map.of("message", "Alert archived successfully"));
    }

    @DeleteMapping("/{id}")
    @ResponseBody
    public ResponseEntity<?> deleteAlert(
            @PathVariable UUID id,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedUser(principal, MANAGE_ROLES);
        if (admin == null) return ResponseEntity.status(403).body(Map.of("error", "Insufficient permissions"));

        EmergencyAlerts a = emergencyAlertService.getAlertById(id);
        if (a == null) return ResponseEntity.notFound().build();

        activityLogService.log(
            admin.getName(), admin.getRole(), "DELETED", "Emergency Alerts",
            truncate("Permanently deleted the emergency alert: \"" + a.getTitle() + "\""),
            request.getRemoteAddr(), "Success"
        );


        emergencyAlertService.deleteAlert(id);

        return ResponseEntity.ok(Map.of("message", "Alert deleted successfully"));
    }

    private String truncate(String text) {
        if (text == null) return null;
        return text.length() > 250 ? text.substring(0, 250) + "..." : text;
    }
}
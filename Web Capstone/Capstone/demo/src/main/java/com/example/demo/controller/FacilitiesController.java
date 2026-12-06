package com.example.demo.controller;

import java.security.Principal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import com.example.demo.model.Facilities;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.FacilitiesService;

import jakarta.servlet.http.HttpServletRequest;

@Controller
@RequestMapping("/facilities")
public class FacilitiesController {

    @Autowired
    private FacilitiesService facilitiesService;

    @Autowired
    private AdminUserServices adminUserService;

    @Autowired
    private ActivityLogService activityLogService;

    @GetMapping
    public String viewFacilities(
            @RequestParam(defaultValue = "police") String tab,
            Principal principal,
            Model model) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
                if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                return "redirect:/logout";
            }
        model.addAttribute("newAdmin", new AdminUser());
        model.addAttribute("currentUser", admin.getName());
        model.addAttribute("currentrole", admin.getRole());
        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "BARANGAY-CAPTAIN", "SECRETARIAT STAFF");
        if (!allowedRoles.contains(admin.getRole())) return "redirect:/home";

        List<Facilities> allFacilities = facilitiesService.getAllFacilities();

        model.addAttribute("policeFacilities",    allFacilities.stream().filter(f -> "POLICE".equals(f.getFacilityType())).collect(Collectors.toList()));
        model.addAttribute("fireFacilities",      allFacilities.stream().filter(f -> "FIRE".equals(f.getFacilityType())).collect(Collectors.toList()));
        model.addAttribute("hospitalFacilities",  allFacilities.stream().filter(f -> "HOSPITAL".equals(f.getFacilityType())).collect(Collectors.toList()));
        model.addAttribute("emergencyFacilities", allFacilities.stream().filter(f -> "EMERGENCY".equals(f.getFacilityType())).collect(Collectors.toList()));
        model.addAttribute("currentTab", tab);

        return "Facilities";
    }

    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "SECRETARY", "BARANGAY-CAPTAIN", "SECRETARIAT STAFF");
    private static final Set<String> MANAGE_ROLES  = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF");

    private AdminUser getAuthorizedUser(Principal principal, Set<String> roles) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        String role = admin.getRole() != null ? admin.getRole().toUpperCase() : "";
        return roles.contains(role) ? admin : null;
    }

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getFacility(@PathVariable Long id, Principal principal) {
        if (getAuthorizedUser(principal, ALLOWED_ROLES) == null) return ResponseEntity.status(403).build();
        Facilities facility = facilitiesService.getFacilityById(id);
        if (facility == null) {
            return ResponseEntity.notFound().build();
        }

        Map<String, Object> response = new HashMap<>();
        response.put("id", facility.getId());
        response.put("facilityName",   facility.getFacilityName()   != null ? facility.getFacilityName()   : "N/A");
        response.put("facilityType",   facility.getFacilityType()   != null ? facility.getFacilityType()   : "N/A");
        response.put("contactNumber",  facility.getContactNumber()  != null ? facility.getContactNumber()  : "N/A");
        response.put("email",          facility.getEmail()          != null ? facility.getEmail()          : "N/A");
        response.put("address",        facility.getAddress()        != null ? facility.getAddress()        : "N/A");
        response.put("status",         facility.getStatus()         != null ? facility.getStatus()         : "N/A");
        response.put("latitude",       facility.getLatitude());
        response.put("longitude",      facility.getLongitude());
        response.put("createdAt",      facility.getCreatedAt()      != null ? facility.getCreatedAt().toString() : null);
        response.put("updatedAt",      facility.getUpdatedAt()      != null ? facility.getUpdatedAt().toString() : null);

        return ResponseEntity.ok(response);
    }

    @PostMapping("/add")
    @ResponseBody
    public ResponseEntity<?> addFacility(
            @RequestBody Facilities facility,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedUser(principal, MANAGE_ROLES);
        if (admin == null) return ResponseEntity.status(403).body(Map.of("message", "Insufficient permissions"));

        Facilities saved = facilitiesService.saveFacility(facility);
        String typeLabel = saved.getFacilityType() != null ? saved.getFacilityType().toLowerCase() : "general";

        activityLogService.log(
            admin.getName(), admin.getRole(), "CREATED", "Facilities",
            "Added a new " + typeLabel + " facility: \"" + saved.getFacilityName() + "\"",
            request.getRemoteAddr(), "Success"
        );

        Map<String, Object> response = new HashMap<>();
        response.put("message", "Facility added successfully");
        response.put("id", saved.getId());
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}")
    @ResponseBody
    public ResponseEntity<?> updateFacility(
            @PathVariable Long id,
            @RequestBody Facilities facility,
            Principal principal,
            HttpServletRequest request) {
        AdminUser admin = getAuthorizedUser(principal, MANAGE_ROLES);
        if (admin == null) return ResponseEntity.status(403).body(Map.of("message", "Insufficient permissions"));

        Facilities existing = facilitiesService.getFacilityById(id);
        if (existing == null) {
            activityLogService.log(
                    admin.getName(), admin.getRole(), "UPDATED", "Facilities",
                    "Tried to edit facility #" + id + " but it was not found",
                    request.getRemoteAddr(), "Failed"
                );
            return ResponseEntity.notFound().build();
        }

        existing.setFacilityName(facility.getFacilityName());
        existing.setFacilityType(facility.getFacilityType());
        existing.setContactNumber(facility.getContactNumber());
        existing.setEmail(facility.getEmail());
        existing.setAddress(facility.getAddress());
        if (facility.getStatus() != null && !facility.getStatus().isBlank()) {
            existing.setStatus(facility.getStatus());
        }
        if (facility.getLatitude() != null) {
            existing.setLatitude(facility.getLatitude());
        }
        if (facility.getLongitude() != null) {
            existing.setLongitude(facility.getLongitude());
        }

        facilitiesService.saveFacility(existing);

        activityLogService.log(
            admin.getName(), admin.getRole(), "UPDATED", "Facilities",
            "Updated facility details for \"" + existing.getFacilityName() + "\"",
            request.getRemoteAddr(), "Success"
        );

        Map<String, String> response = new HashMap<>();
        response.put("message", "Facility updated successfully");
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/{id}")
    @ResponseBody
    public ResponseEntity<?> deleteFacility(
            @PathVariable Long id,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedUser(principal, Set.of("ADMIN"));
        if (admin == null) {
            return ResponseEntity.status(403).body(Map.of("message", "Only Admin can delete facilities"));
        }

        Facilities existing = facilitiesService.getFacilityById(id);
        if (existing == null) {
            activityLogService.log(
                    admin.getName(), admin.getRole(), "DELETED", "Facilities",
                    "Tried to delete facility #" + id + " but it was not found",
                    request.getRemoteAddr(), "Failed"
                );
            return ResponseEntity.notFound().build();
        }

        String facilityName = existing.getFacilityName();
        facilitiesService.deleteFacility(id);

        activityLogService.log(
            admin.getName(), admin.getRole(), "DELETED", "Facilities",
            "Removed the facility: \"" + facilityName + "\"",
            request.getRemoteAddr(), "Success"
        );

        Map<String, String> response = new HashMap<>();
        response.put("message", "Facility deleted successfully");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollFacilities(Principal principal) {
        if (getAuthorizedUser(principal, ALLOWED_ROLES) == null) return ResponseEntity.status(403).build();
        Map<String, Long> grouped = facilitiesService.countAllByFacilityType();
        Map<String, Object> response = new HashMap<>();
        response.put("police",    grouped.getOrDefault("POLICE", 0L));
        response.put("fire",      grouped.getOrDefault("FIRE", 0L));
        response.put("hospital",  grouped.getOrDefault("HOSPITAL", 0L));
        response.put("emergency", grouped.getOrDefault("EMERGENCY", 0L));
        return ResponseEntity.ok(response);
    }
}
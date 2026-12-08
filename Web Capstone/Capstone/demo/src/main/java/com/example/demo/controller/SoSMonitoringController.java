package com.example.demo.controller;

import com.example.demo.model.AdminUser;
import com.example.demo.model.SosReports;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.SosReportsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Controller
@RequestMapping("/sos-monitoring")
public class SoSMonitoringController {

    @Autowired
    private SosReportsService sosReportsService;

    @Autowired
    private AdminUserServices adminUserService;

    @Autowired
    private ActivityLogService activityLogService;

    @Autowired
    @Qualifier("dashboardQueryExecutor")
    private Executor queryExecutor;

    private static final ZoneId MANILA_ZONE = ZoneId.of("Asia/Manila");

    /**
     * sos_reports.date_reported / date_resolved are stored as UTC timestamp without time zone
     * in Supabase PostgreSQL. Convert from UTC to Asia/Manila (+08:00) for API responses.
     */
    private String formatManilaIso(LocalDateTime dt) {
        return dt != null
                ? dt.atZone(ZoneOffset.UTC).withZoneSameInstant(MANILA_ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                : null;
    }

    @GetMapping
    public String viewSosMonitoring(
            @RequestParam(defaultValue = "incoming") String tab,
            @RequestParam(defaultValue = "0") int page,
            Principal principal,
            Model model) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);

        String name = admin.getName();
        String role = admin.getRole();

        // Check if archived employee
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return "redirect:/logout";
        }

        // REDIRECT TREASURER - no access to SOS Monitoring
        if ("TREASURER".equalsIgnoreCase(role)) {
            return "redirect:/home"; // Change to your desired redirect URL
        }

        // Allowed roles: ADMIN, SECRETARY, SECRETARIAT STAFF, BARANGAY-CAPTAIN
        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF", "BARANGAY-CAPTAIN");
        if (!allowedRoles.contains(role)) {
            return "redirect:/home";
        }

        model.addAttribute("newAdmin", new AdminUser());
        model.addAttribute("currentUser", name);
        model.addAttribute("currentrole", role);
        
        // Add role-based flags for the view
        model.addAttribute("canManage", canManageReports(role));
        model.addAttribute("isCaptain", "BARANGAY-CAPTAIN".equalsIgnoreCase(role));

        int pageSize = 10;

        String activeStatus = switch (tab) {
            case "processing" -> "PROCESSING";
            case "resolved"   -> "RESOLVED";
            case "archive"    -> "ARCHIVED";
            case "cancelled"  -> "CANCELLED";
            default           -> "INCOMING";
        };

        // Sort by dateReported DESC, then by id DESC (newest first)
        Pageable pageable = PageRequest.of(page, pageSize, Sort.by(Sort.Direction.DESC, "dateReported", "id"));

        // Run grouped counts and current tab page in parallel (2 lightweight queries instead of 6 full scans)
        CompletableFuture<Map<String, Long>> countsFuture = CompletableFuture.supplyAsync(
                () -> sosReportsService.countAllByStatus(), queryExecutor);
        CompletableFuture<Page<SosReports>> pageFuture = CompletableFuture.supplyAsync(
                () -> sosReportsService.getReportsByStatus(activeStatus, pageable), queryExecutor);

        Map<String, Long> statusCounts = countsFuture.join();
        Page<SosReports> activePage = pageFuture.join();

        model.addAttribute("incomingCount",   statusCounts.getOrDefault("INCOMING", 0L));
        model.addAttribute("processingCount", statusCounts.getOrDefault("PROCESSING", 0L));
        model.addAttribute("resolvedCount",   statusCounts.getOrDefault("RESOLVED", 0L));
        model.addAttribute("archivedCount",   statusCounts.getOrDefault("ARCHIVED", 0L));
        model.addAttribute("cancelledCount",  statusCounts.getOrDefault("CANCELLED", 0L));

        switch (tab) {
            case "processing":
                model.addAttribute("processingReports", activePage.getContent());
                model.addAttribute("processingCurrentPage", activePage.getNumber());
                model.addAttribute("processingTotalPages", activePage.getTotalPages());
                break;
            case "resolved":
                model.addAttribute("resolvedReports", activePage.getContent());
                model.addAttribute("resolvedCurrentPage", activePage.getNumber());
                model.addAttribute("resolvedTotalPages", activePage.getTotalPages());
                break;
            case "archive":
                model.addAttribute("archivedReports", activePage.getContent());
                model.addAttribute("archivedCurrentPage", activePage.getNumber());
                model.addAttribute("archivedTotalPages", activePage.getTotalPages());
                break;
            case "cancelled":
                model.addAttribute("cancelledReports", activePage.getContent());
                model.addAttribute("cancelledCurrentPage", activePage.getNumber());
                model.addAttribute("cancelledTotalPages", activePage.getTotalPages());
                break;
            default: // incoming
                model.addAttribute("incomingReports", activePage.getContent());
                model.addAttribute("incomingCurrentPage", activePage.getNumber());
                model.addAttribute("incomingTotalPages", activePage.getTotalPages());
                break;
        }

        model.addAttribute("currentTab", tab);
        return "SoS";
    }

    /**
     * Polling endpoint for INCOMING alerts (sorted newest first)
     */
    @GetMapping("/api/incoming")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getIncomingAlerts(
            @RequestParam(required = false, defaultValue = "0") Long lastId,
            Principal principal) {

        // Check role - TREASURER has no access
        if (!hasAccess(principal)) {
            return ResponseEntity.status(403).build();
        }

        List<SosReports> incoming = sosReportsService.getReportsByStatusList("INCOMING");

        List<Map<String, Object>> allReports = new ArrayList<>();
        List<Map<String, Object>> newSos = new ArrayList<>();

        for (SosReports report : incoming) {
            Map<String, Object> item = buildReportMap(report);
            allReports.add(item);
            if (report.getId() != null && report.getId() > lastId) {
                newSos.add(item);
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("reports", allReports);
        response.put("newSos", newSos);
        response.put("count", allReports.size());

        return ResponseEntity.ok(response);
    }

    /**
     * Polling endpoint for PROCESSING alerts (sorted newest first)
     */
    @GetMapping("/api/processing")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getProcessingAlerts(
            @RequestParam(required = false, defaultValue = "0") Long lastId,
            Principal principal) {

        // Check role - TREASURER has no access
        if (!hasAccess(principal)) {
            return ResponseEntity.status(403).build();
        }

        List<SosReports> processing = sosReportsService.getReportsByStatusList("PROCESSING");

        List<Map<String, Object>> allReports = new ArrayList<>();
        List<Map<String, Object>> newProcessing = new ArrayList<>();

        for (SosReports report : processing) {
            Map<String, Object> item = buildReportMap(report);
            allReports.add(item);
            if (report.getId() != null && report.getId() > lastId) {
                newProcessing.add(item);
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("reports", allReports);
        response.put("newProcessing", newProcessing);
        response.put("count", allReports.size());

        return ResponseEntity.ok(response);
    }

    /**
     * Polling endpoint for CANCELLED alerts (sorted newest first)
     */
    @GetMapping("/api/cancelled")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getCancelledAlerts(
            @RequestParam(required = false, defaultValue = "0") Long lastId,
            Principal principal) {

        // Check role - TREASURER has no access
        if (!hasAccess(principal)) {
            return ResponseEntity.status(403).build();
        }

        List<SosReports> cancelled = sosReportsService.getReportsByStatusList("CANCELLED");

        List<Map<String, Object>> allReports = new ArrayList<>();
        List<Map<String, Object>> newCancelled = new ArrayList<>();

        for (SosReports report : cancelled) {
            Map<String, Object> item = buildReportMap(report);
            allReports.add(item);
            if (report.getId() != null && report.getId() > lastId) {
                newCancelled.add(item);
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("reports", allReports);
        response.put("newCancelled", newCancelled);
        response.put("count", allReports.size());

        return ResponseEntity.ok(response);
    }

    /**
     * Helper method to build report map - INCLUDES LATITUDE AND LONGITUDE
     */
    private Map<String, Object> buildReportMap(SosReports report) {
        Map<String, Object> item = new HashMap<>();
        item.put("id",            report.getId());
        item.put("reporterName",  report.getReporterName()  != null ? report.getReporterName()  : "Unknown");
        item.put("phoneNumber",   report.getPhoneNumber()   != null ? report.getPhoneNumber()   : "N/A");
        item.put("sosType",       report.getSosType()       != null ? report.getSosType()       : "General");
        item.put("location",      report.getLocation()      != null ? report.getLocation()      : "N/A");
        item.put("status",        report.getStatus()        != null ? report.getStatus()        : "N/A");
        item.put("responderName", report.getResponderName() != null ? report.getResponderName() : null);
        item.put("dateReported",  formatManilaIso(report.getDateReported()));
        item.put("dateResolved",  formatManilaIso(report.getDateResolved()));
        item.put("latitude",      report.getLatitude());
        item.put("longitude",     report.getLongitude());
        return item;
    }

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getReport(@PathVariable Long id, Principal principal) {
        // Check role - TREASURER has no access
        if (!hasAccess(principal)) {
            return ResponseEntity.status(403).build();
        }

        SosReports report = sosReportsService.getReportById(id);
        if (report == null) return ResponseEntity.notFound().build();

        Map<String, Object> response = new HashMap<>();
        response.put("id",            report.getId());
        response.put("reporterName",  report.getReporterName()  != null ? report.getReporterName()  : "N/A");
        response.put("phoneNumber",   report.getPhoneNumber()   != null ? report.getPhoneNumber()   : "N/A");
        response.put("sosType",       report.getSosType()       != null ? report.getSosType()       : "N/A");
        response.put("description",   report.getDescription()   != null ? report.getDescription()   : "No description");
        response.put("location",      report.getLocation()      != null ? report.getLocation()      : "N/A");
        response.put("status",        report.getStatus()        != null ? report.getStatus()        : "N/A");
        response.put("responderName", report.getResponderName() != null ? report.getResponderName() : "Not assigned");
        response.put("dateReported",  formatManilaIso(report.getDateReported()));
        response.put("dateResolved",  formatManilaIso(report.getDateResolved()));
        response.put("latitude",      report.getLatitude());
        response.put("longitude",     report.getLongitude());

        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/status")
    @ResponseBody
    public ResponseEntity<?> updateStatus(
            @PathVariable Long id,
            @RequestParam String status,
            @RequestParam(required = false) String responderName,
            Principal principal,
            HttpServletRequest request) {

        // Check role - only ADMIN, SECRETARY, SECRETARIAT STAFF can manage
        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String role = admin.getRole();

        if (!canManageReports(role)) {
            return ResponseEntity.status(403).body(Map.of("error", "Insufficient permissions"));
        }

        SosReports report = sosReportsService.getReportById(id);
        if (report == null) {
            activityLogService.log(
                principal.getName(), role, "UPDATED", "SOS Monitoring",
                "Tried to update SOS report #" + id + " but it was not found",
                request.getRemoteAddr(), "Failed"
            );
            return ResponseEntity.notFound().build();
        }

        // Set the new status
        report.setStatus(status);

        // Set timestamps and responder based on status
        switch (status) {
            case "PROCESSING" -> {
                if (responderName != null && !responderName.isEmpty()) {
                    report.setResponderName(responderName);
                }
            }
            case "RESOLVED" -> {
                report.setDateResolved(LocalDateTime.now(ZoneOffset.UTC));
            }
        }

        // Save the report
        sosReportsService.saveReport(report);

        String sosActionLabel = switch (status) {
            case "PROCESSING" -> "Dispatched a responder"
                + (responderName != null && !responderName.isEmpty() ? ": " + responderName : "");
            case "RESOLVED"   -> "Marked the SOS alert as resolved";
            case "CANCELLED"  -> "Cancelled the SOS alert";
            case "ARCHIVED"   -> "Archived the SOS alert";
            default           -> "Updated status to " + status;
        };

        activityLogService.log(
            principal.getName(), role, "UPDATED", "SOS Monitoring",
            "SOS from " + report.getReporterName() + " — " + sosActionLabel,
            request.getRemoteAddr(), "Success"
        );

        Map<String, String> response = new HashMap<>();
        response.put("message", "Status updated successfully");
        return ResponseEntity.ok(response);
    }

    // Helper method to check if user has access (not TREASURER)
    private boolean hasAccess(Principal principal) {
        if (principal == null) return false;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null) return false;
        String role = admin.getRole();
        return !"TREASURER".equalsIgnoreCase(role);
    }

    // Helper method to check if role can manage reports
    private boolean canManageReports(String role) {
        return "ADMIN".equalsIgnoreCase(role) || 
               "SECRETARY".equalsIgnoreCase(role) || 
               "SECRETARIAT STAFF".equalsIgnoreCase(role);
    }
}
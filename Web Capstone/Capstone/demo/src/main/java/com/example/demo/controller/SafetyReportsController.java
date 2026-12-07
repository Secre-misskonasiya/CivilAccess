
package com.example.demo.controller;

import java.security.Principal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.example.demo.model.AdminUser;
import com.example.demo.model.SafetyReports;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.SafetyReportService;

import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

@Controller
@RequestMapping("/safety-reports")
public class SafetyReportsController {

    @Autowired
    private SafetyReportService safetyReportService;

    @Autowired
    private AdminUserServices adminUserService;

    @Autowired
    private ActivityLogService activityLogService;

    @Autowired
    private com.example.demo.repository.ResidentUserRepository residentUserRepository;

    @Autowired
    @Qualifier("dashboardQueryExecutor")
    private Executor queryExecutor;

    @GetMapping
    public String viewSafetyReports(
            @RequestParam(defaultValue = "incoming") String tab,
            Principal principal,
            Model model) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);

        String name = admin.getName();
        String role = admin.getRole();

        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
            return "redirect:/logout";
        }

        // Redirect TREASURER to dashboard.
        if ("TREASURER".equalsIgnoreCase(role)) {
            return "redirect:/home";
        }

        model.addAttribute("newAdmin", new AdminUser());
        model.addAttribute("currentUser", name);
        model.addAttribute("currentrole", role);

        List<SafetyReports> allReports = safetyReportService.getAllReportSummaries();

        // INCOMING
        List<SafetyReports> incomingReports = allReports.stream()
                .filter(r -> "INCOMING".equalsIgnoreCase(r.getStatus()))
                .sorted(Comparator
                        .comparing(
                                SafetyReports::getDateSubmitted,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(
                                Comparator.comparing(
                                        SafetyReports::getId,
                                        Comparator.reverseOrder())))
                .collect(Collectors.toList());

        // APPROVED
        List<SafetyReports> approvedReports = allReports.stream()
                .filter(r -> "APPROVED".equalsIgnoreCase(r.getStatus()))
                .sorted(Comparator
                        .comparing(
                                SafetyReports::getDateSubmitted,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(
                                Comparator.comparing(
                                        SafetyReports::getId,
                                        Comparator.reverseOrder())))
                .collect(Collectors.toList());

        // IN PROGRESS
        List<SafetyReports> inProgressReports = allReports.stream()
                .filter(r -> "IN_PROGRESS".equalsIgnoreCase(r.getStatus())
                        || "INPROGRESS".equalsIgnoreCase(r.getStatus()))
                .sorted(Comparator
                        .comparing(
                                SafetyReports::getDateSubmitted,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(
                                Comparator.comparing(
                                        SafetyReports::getId,
                                        Comparator.reverseOrder())))
                .collect(Collectors.toList());

        // RESOLVED
        List<SafetyReports> resolvedReports = allReports.stream()
                .filter(r -> "RESOLVED".equalsIgnoreCase(r.getStatus()))
                .sorted((a, b) -> {
                    LocalDateTime aDate = a.getDateHandled();
                    LocalDateTime bDate = b.getDateHandled();

                    if (aDate == null && bDate == null) return 0;
                    if (aDate == null) return 1;
                    if (bDate == null) return -1;

                    return bDate.compareTo(aDate);
                })
                .collect(Collectors.toList());

        // CANCELLED & REJECTED
        List<SafetyReports> cancelledRejectedReports = allReports.stream()
                .filter(r -> "REJECTED".equalsIgnoreCase(r.getStatus())
                        || "CANCELLED".equalsIgnoreCase(r.getStatus()))
                .sorted((a, b) -> {
                    LocalDateTime aDate = a.getDateHandled();
                    LocalDateTime bDate = b.getDateHandled();

                    if (aDate == null && bDate == null) return 0;
                    if (aDate == null) return 1;
                    if (bDate == null) return -1;

                    return bDate.compareTo(aDate);
                })
                .collect(Collectors.toList());

        model.addAttribute("incomingReports", incomingReports);
        model.addAttribute("approvedReports", approvedReports);
        model.addAttribute("inProgressReports", inProgressReports);
        model.addAttribute("resolvedReports", resolvedReports);
        model.addAttribute("cancelledRejectedReports", cancelledRejectedReports);

        model.addAttribute("incomingCount", incomingReports.size());
        model.addAttribute("approvedCount", approvedReports.size());
        model.addAttribute("inProgressCount", inProgressReports.size());
        model.addAttribute("resolvedCount", resolvedReports.size());
        model.addAttribute("cancelledRejectedCount", cancelledRejectedReports.size());

        model.addAttribute("currentTab", tab);

        return "SafetyReports";
    }

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getReport(
            @PathVariable Long id,
            Principal principal) {

        SafetyReports report = safetyReportService.getReportById(id);

        if (report == null) {
            return ResponseEntity.notFound().build();
        }

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);

        if ("TREASURER".equalsIgnoreCase(admin.getRole())) {
            return ResponseEntity.status(403).build();
        }

        Map<String, Object> response = new HashMap<>();

        response.put("id", report.getId());
        response.put("title", report.getTitle() != null ? report.getTitle() : "N/A");
        response.put("location", report.getLocation() != null ? report.getLocation() : "N/A");
        response.put("description", report.getDescription() != null ? report.getDescription() : "N/A");
        response.put("type", report.getType() != null ? report.getType() : "Safety");
        String effectivePriority = report.getPriorityLevel() != null ? report.getPriorityLevel() : report.getPriority();
        response.put("priority", effectivePriority != null ? effectivePriority : "N/A");
        response.put("priorityLevel", report.getPriorityLevel());
        response.put("riskPeopleScore", report.getRiskPeopleScore());
        response.put("riskAssetsScore", report.getRiskAssetsScore());
        response.put("riskCommunityScore", report.getRiskCommunityScore());
        response.put("riskLikelihoodScore", report.getRiskLikelihoodScore());
        response.put("riskTotalScore", report.getRiskTotalScore());
        response.put("lifeSafetyOverride", Integer.valueOf(5).equals(report.getRiskPeopleScore()));

        // FIXED: Use getUserId(), matching SafetyReports.java.
        response.put(
                "reporterId",
                report.getUserId() != null
                        ? report.getUserId().toString()
                        : null);

        response.put("reporterName", report.getReporterName() != null ? report.getReporterName() : "N/A");
        response.put("reporterContact", report.getReporterContact() != null ? report.getReporterContact() : "N/A");
        response.put("dateSubmitted", report.getDateSubmitted() != null ? report.getDateSubmitted().toString() : null);
        response.put("status", report.getStatus() != null ? report.getStatus() : "N/A");
        response.put("handledByName", report.getHandledByName() != null ? report.getHandledByName() : "N/A");
        response.put("handledByRole", report.getHandledByRole() != null ? report.getHandledByRole() : "N/A");
        response.put("dateHandled", report.getDateHandled() != null ? report.getDateHandled().toString() : null);
        response.put("handlerRemarks", report.getHandlerRemarks() != null ? report.getHandlerRemarks() : "N/A");
        response.put("resolvedBy", report.getResolvedBy());
        response.put("resolutionActions", report.getResolutionActions());
        response.put("resolutionResponseTime", report.getResolutionResponseTime());
        response.put("resolutionNotes", report.getResolutionNotes());
        response.put("latitude", report.getLatitude());
        response.put("longitude", report.getLongitude());
        response.put("imageUrl", report.getImageUrl());
        response.put("timeSubmitted", report.getTimeSubmitted() != null ? report.getTimeSubmitted().toString() : null);

        // Resolve the reporter's actual resident account so the modal badge reflects
        // the real verification state (not just membership in the Senior/PWD list).
        boolean reporterFound = false;
        boolean reporterVerified = false;
        boolean reporterSenior = false;
        boolean reporterPwd = false;
        if (report.getUserId() != null) {
            com.example.demo.model.ResidentUser reporter =
                    residentUserRepository.findById(report.getUserId()).orElse(null);
            if (reporter != null) {
                reporterFound = true;
                reporterVerified = "VERIFIED".equalsIgnoreCase(reporter.getAccount_status());
                if (reporterVerified) {
                    reporterSenior = Boolean.TRUE.equals(reporter.isSenior());
                    reporterPwd = Boolean.TRUE.equals(reporter.isPwd());
                }
            }
        }
        response.put("reporterFound", reporterFound);
        response.put("reporterVerified", reporterVerified);
        response.put("reporterIsSenior", reporterSenior);
        response.put("reporterIsPwd", reporterPwd);

        return ResponseEntity.ok(response);
    }

    @GetMapping("/api/all")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> getAllReportsForMap(
            Principal principal) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);

        if ("TREASURER".equalsIgnoreCase(admin.getRole())) {
            return ResponseEntity.status(403).build();
        }

        List<Object[]> mapRows = safetyReportService.getMapPointsWithoutImage();

        List<Map<String, Object>> result = mapRows.stream()
                .map(r -> {
                    Map<String, Object> m = new HashMap<>();

                    m.put("id", r[0]);
                    m.put("title", r[1] != null ? r[1] : "Untitled");
                    m.put("location", r[2] != null ? r[2] : "No location");
                    m.put("type", r[3] != null ? r[3] : "Safety");
                    m.put("priority", r[4] != null ? r[4] : "LOW");
                    m.put("status", r[5] != null ? r[5] : "INCOMING");
                    m.put("reporterName", r[6] != null ? r[6] : "N/A");
                    m.put("dateSubmitted", r[7] != null ? r[7].toString() : null);
                    m.put("description", r[8] != null ? r[8] : "");
                    m.put("latitude", r[9]);
                    m.put("longitude", r[10]);

                    return m;
                })
                .collect(Collectors.toList());

        return ResponseEntity.ok(result);
    }

    @GetMapping("/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollReports(
            @RequestParam Long lastId,
            Principal principal) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);

        if ("TREASURER".equalsIgnoreCase(admin.getRole())) {
            return ResponseEntity.status(403).build();
        }

        CompletableFuture<Map<String, Long>> countsFuture = CompletableFuture.supplyAsync(
                safetyReportService::getStatusCounts, queryExecutor);
        CompletableFuture<List<Object[]>> newRowsFuture = CompletableFuture.supplyAsync(
                () -> safetyReportService.getNewIncomingSummariesAfter(lastId), queryExecutor);

        Map<String, Long> rawCounts = countsFuture.join();
        List<Object[]> newRows = newRowsFuture.join();

        Map<String, Long> counts = new HashMap<>();
        counts.put("incoming", rawCounts.getOrDefault("incoming", 0L));
        counts.put("approved", rawCounts.getOrDefault("approved", 0L));
        counts.put("inprogress",
                rawCounts.getOrDefault("in_progress", 0L) + rawCounts.getOrDefault("inprogress", 0L));
        counts.put("resolved", rawCounts.getOrDefault("resolved", 0L));
        counts.put("cancelled_rejected",
                rawCounts.getOrDefault("rejected", 0L) + rawCounts.getOrDefault("cancelled", 0L));

        List<Map<String, Object>> reportList = newRows.stream()
                .map(r -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", r[0]);
                    m.put("title", r[1]);
                    return m;
                })
                .collect(Collectors.toList());

        Map<String, Object> result = new HashMap<>();
        result.put("newReports", reportList);
        result.put("counts", counts);

        return ResponseEntity.ok(result);
    }

    @PostMapping("/{id}/resolution")
    @ResponseBody
    public ResponseEntity<?> saveResolution(
            @PathVariable Long id,
            @RequestBody Map<String, String> resolutionData,
            Principal principal,
            HttpServletRequest request) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String role = admin.getRole();

        if (!canManageReports(role)) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Insufficient permissions"));
        }

        SafetyReports report = safetyReportService.getReportById(id);

        if (report == null) {
            return ResponseEntity.notFound().build();
        }

        String responseTime = calculateResponseTime(report);

        report.setResolutionActions(resolutionData.getOrDefault("actions", ""));
        report.setResolutionResponseTime(responseTime);
        report.setResolutionNotes(resolutionData.getOrDefault("notes", ""));

        safetyReportService.saveReport(report);

        activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "RESOLVED",
                "Safety Reports",
                "Resolved the safety report: \"" + report.getTitle()
                        + "\" and submitted resolution details",
                request.getRemoteAddr(),
                "Success");

        Map<String, String> response = new HashMap<>();
        response.put("message", "Resolution saved successfully");

        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/status")
    @ResponseBody
    public ResponseEntity<?> updateStatus(
            @PathVariable Long id,
            @RequestParam String status,
            Principal principal,
            HttpServletRequest request) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String role = admin.getRole();

        if (!canManageReports(role)) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Insufficient permissions"));
        }

        SafetyReports report = safetyReportService.getReportById(id);

        if (report == null) {
            activityLogService.log(
                    admin.getName(),
                    admin.getRole(),
                    "UPDATED",
                    "Safety Reports",
                    "Tried to update status of safety report #" + id
                            + " but it was not found",
                    request.getRemoteAddr(),
                    "Failed");

            return ResponseEntity.notFound().build();
        }

        report.setStatus(status);
        report.setDateHandled(LocalDateTime.now());
        report.setHandledByName(admin.getName());
        report.setHandledByRole(admin.getRole());

        if ("REJECTED".equals(status)
                || "CANCELLED".equals(status)
                || "RESOLVED".equals(status)) {
            report.setResolvedBy(admin.getName());
        }

        safetyReportService.saveReport(report);

        String actionLabel = switch (status) {
            case "APPROVED" -> "Approved the report and assigned a handler";
            case "IN_PROGRESS" -> "Moved the report to In Progress";
            case "RESOLVED" -> "Marked the report as resolved";
            case "REJECTED" -> "Rejected the incoming report";
            case "CANCELLED" -> "Cancelled the report";
            default -> "Updated the report status to " + status;
        };

        activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "UPDATED",
                "Safety Reports",
                "\"" + report.getTitle() + "\" — " + actionLabel,
                request.getRemoteAddr(),
                "Success");

        Map<String, String> response = new HashMap<>();
        response.put("message", "Status updated successfully");

        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/priority")
    @ResponseBody
    public ResponseEntity<?> updatePriority(
            @PathVariable Long id,
            @RequestParam String priority,
            Principal principal,
            HttpServletRequest request) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String role = admin.getRole();

        if (!canManageReports(role)) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Insufficient permissions"));
        }

        SafetyReports report = safetyReportService.getReportById(id);

        if (report == null) {
            return ResponseEntity.notFound().build();
        }

        report.setPriority(priority);
        safetyReportService.saveReport(report);

        activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "UPDATED",
                "Safety Reports",
                "Updated priority to " + priority
                        + " for report: \"" + report.getTitle() + "\"",
                request.getRemoteAddr(),
                "Success");

        Map<String, String> response = new HashMap<>();
        response.put("message", "Priority updated successfully");

        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/approve-with-risk")
    @ResponseBody
    public ResponseEntity<?> approveWithRiskMatrix(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        String role = admin.getRole();
        if (!canManageReports(role)) {
            return ResponseEntity.status(403).body(Map.of("error", "Insufficient permissions"));
        }

        SafetyReports report = safetyReportService.getReportById(id);
        if (report == null) {
            return ResponseEntity.notFound().build();
        }

        Integer people = parseScore(body.get("peopleScore"));
        Integer assets = parseScore(body.get("assetsScore"));
        Integer community = parseScore(body.get("communityScore"));
        Integer likelihood = parseScore(body.get("likelihoodScore"));

        if (people == null || assets == null || community == null || likelihood == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "All 4 Risk Matrix scores (people, assets, community, likelihood) must be integers from 1 to 5."));
        }

        int highestSeverity = Math.max(people, Math.max(assets, community));
        int totalScore = likelihood * highestSeverity;
        boolean lifeSafetyOverride = (people == 5);

        String priority;
        if (lifeSafetyOverride || totalScore >= 16) {
            priority = "CRITICAL";
        } else if (totalScore >= 10) {
            priority = "HIGH";
        } else if (totalScore >= 5) {
            priority = "MEDIUM";
        } else {
            priority = "LOW";
        }

        report.setRiskPeopleScore(people);
        report.setRiskAssetsScore(assets);
        report.setRiskCommunityScore(community);
        report.setRiskLikelihoodScore(likelihood);
        report.setRiskTotalScore(totalScore);
        report.setPriorityLevel(priority);
        report.setPriority(priority);
        report.setStatus("APPROVED");
        report.setDateHandled(LocalDateTime.now());
        report.setHandledByName(admin.getName());
        report.setHandledByRole(admin.getRole());

        safetyReportService.saveReport(report);

        activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "APPROVED",
                "Safety Reports",
                "\"" + report.getTitle() + "\" — Approved with 5x5 Risk Matrix ("
                        + totalScore + "/25 → " + priority
                        + (lifeSafetyOverride ? ", Life-Safety Override" : "") + ")",
                request.getRemoteAddr(),
                "Success");

        Map<String, Object> response = new HashMap<>();
        response.put("message", "Report approved with risk assessment matrix");
        response.put("priority", priority);
        response.put("riskTotalScore", totalScore);
        response.put("highestSeverity", highestSeverity);
        response.put("lifeSafetyOverride", lifeSafetyOverride);
        return ResponseEntity.ok(response);
    }

    private Integer parseScore(Object raw) {
        if (raw == null) return null;
        try {
            int val = (raw instanceof Number n) ? n.intValue() : Integer.parseInt(String.valueOf(raw).trim());
            return (val >= 1 && val <= 5) ? val : null;
        } catch (Exception e) {
            return null;
        }
    }

    @PostMapping("/{id}/remarks")
    @ResponseBody
    public ResponseEntity<?> addRemarks(
            @PathVariable Long id,
            @RequestParam String remarks,
            Principal principal,
            HttpServletRequest request) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String role = admin.getRole();

        if (!canManageReports(role)) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Insufficient permissions"));
        }

        SafetyReports report = safetyReportService.getReportById(id);

        if (report == null) {
            activityLogService.log(
                    admin.getName(),
                    admin.getRole(),
                    "UPDATED",
                    "Safety Reports",
                    "Tried to add remarks to safety report #" + id
                            + " but it was not found",
                    request.getRemoteAddr(),
                    "Failed");

            return ResponseEntity.notFound().build();
        }

        report.setHandlerRemarks(remarks);
        safetyReportService.saveReport(report);

        activityLogService.log(
                admin.getName(),
                admin.getRole(),
                "UPDATED",
                "Safety Reports",
                "Added handler remarks to the report: \"" + report.getTitle() + "\"",
                request.getRemoteAddr(),
                "Success");

        Map<String, String> response = new HashMap<>();
        response.put("message", "Remarks added successfully");

        return ResponseEntity.ok(response);
    }

    // Check whether the role can manage reports.
    private boolean canManageReports(String role) {
        return "ADMIN".equalsIgnoreCase(role)
                || "SECRETARY".equalsIgnoreCase(role)
                || "SECRETARIAT STAFF".equalsIgnoreCase(role);
    }

    private String calculateResponseTime(SafetyReports report) {

        LocalDateTime approvedTime = report.getDateHandled();
        LocalDateTime resolvedTime = LocalDateTime.now();

        if (approvedTime == null) {
            return "N/A";
        }

        Duration duration = Duration.between(approvedTime, resolvedTime);

        long hours = duration.toHours();
        long minutes = duration.toMinutesPart();
        long days = duration.toDays();

        if (days > 0) {
            return days + " day(s)";
        } else if (hours > 0) {
            return hours + " hour(s) and " + minutes + " minute(s)";
        } else {
            return minutes + " minute(s)";
        }
    }
}

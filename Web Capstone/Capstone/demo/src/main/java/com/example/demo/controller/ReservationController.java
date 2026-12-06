package com.example.demo.controller;

import com.example.demo.model.AdminUser;
import com.example.demo.model.Reservation;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.ReservationService;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/reservations")
public class ReservationController {

    private final ReservationService reservationService;
    private final AdminUserServices adminUserService;

    public ReservationController(ReservationService reservationService, AdminUserServices adminUserService) {
        this.reservationService = reservationService;
        this.adminUserService = adminUserService;
    }

    @GetMapping
    public String reservationsPage(@RequestParam(defaultValue = "incoming") String tab, Model model, Principal principal) {
        // Get current authenticated user - EXACTLY like BlotterController
        if (principal != null) {
            String username = principal.getName();
            AdminUser admin = adminUserService.getAdminByEmail(username);
            if (admin != null) {
                model.addAttribute("currentUser", admin.getName());
                model.addAttribute("currentrole", admin.getRole());
                model.addAttribute("currentstatus", "ACTIVE");
                model.addAttribute("accountStatus", admin.getEmpstatus());
            } else {
                model.addAttribute("currentUser", username);
                model.addAttribute("currentrole", "USER");
                model.addAttribute("currentstatus", "ACTIVE");
            }
        } else {
            model.addAttribute("currentUser", "Guest");
            model.addAttribute("currentrole", "USER");
            model.addAttribute("currentstatus", "ACTIVE");
        }

        // Pass the current tab to the view for highlighting
        model.addAttribute("currentTab", tab);
        
        // Pass counts for badges using a single GROUP BY query
        Map<String, Integer> grouped = reservationService.countAllByStatus();
        model.addAttribute("incomingCount",   grouped.getOrDefault("INCOMING", 0));
        model.addAttribute("approvedCount",   grouped.getOrDefault("APPROVED", 0));
        model.addAttribute("inProgressCount", grouped.getOrDefault("IN_PROGRESS", 0));
        model.addAttribute("resolvedCount",   grouped.getOrDefault("RESOLVED", 0));
        model.addAttribute("archivedCount",   grouped.getOrDefault("ARCHIVED", 0));
        
        return "reservations";
    }

    // Helper method to sort reservations by newest first (by createdAt)
    private List<Reservation> sortByNewest(List<Reservation> reservations) {
        return reservations.stream()
                .sorted(Comparator.comparing(Reservation::getCreatedAt).reversed())
                .collect(Collectors.toList());
    }

    // API endpoints for each status tab - WITH SORTING
    @GetMapping("/api/incoming")
    @ResponseBody
    public ResponseEntity<List<Reservation>> getIncomingReservations() {
        return ResponseEntity.ok(sortByNewest(reservationService.getIncomingReservations()));
    }

    @GetMapping("/api/approved")
    @ResponseBody
    public ResponseEntity<List<Reservation>> getApprovedReservations() {
        return ResponseEntity.ok(sortByNewest(reservationService.getApprovedReservations()));
    }

    @GetMapping("/api/inprogress")
    @ResponseBody
    public ResponseEntity<List<Reservation>> getInProgressReservations() {
        return ResponseEntity.ok(sortByNewest(reservationService.getInProgressReservations()));
    }

    @GetMapping("/api/resolved")
    @ResponseBody
    public ResponseEntity<List<Reservation>> getResolvedReservations() {
        return ResponseEntity.ok(sortByNewest(reservationService.getResolvedReservations()));
    }

    @GetMapping("/api/archive")
    @ResponseBody
    public ResponseEntity<List<Reservation>> getArchivedReservations() {
        return ResponseEntity.ok(sortByNewest(reservationService.getArchivedReservations()));
    }

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Reservation> getReservation(@PathVariable Long id) {
        return reservationService.getReservationById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/create")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> createReservation(@RequestBody Reservation reservation) {
        try {
            reservation.setStatus("INCOMING");
            Reservation created = reservationService.createReservation(reservation);
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("reservation", created);
            return ResponseEntity.ok(response);
        } catch (IllegalStateException e) {
            Map<String, Object> response = new HashMap<>();
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        } catch (IllegalArgumentException e) {
            Map<String, Object> response = new HashMap<>();
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    @PutMapping("/{id}/status")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateStatus(@PathVariable Long id, @RequestParam String status, Principal principal) {
        try {
            String processedBy = getCurrentUserName(principal);
            reservationService.updateStatus(id, status, processedBy);
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            Map<String, Object> response = new HashMap<>();
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    @GetMapping("/api/counts")
    @ResponseBody
    public ResponseEntity<Map<String, Integer>> getCounts() {
        Map<String, Integer> grouped = reservationService.countAllByStatus();
        Map<String, Integer> counts = new HashMap<>();
        counts.put("incoming",   grouped.getOrDefault("INCOMING", 0));
        counts.put("approved",   grouped.getOrDefault("APPROVED", 0));
        counts.put("inprogress", grouped.getOrDefault("IN_PROGRESS", 0));
        counts.put("resolved",   grouped.getOrDefault("RESOLVED", 0));
        counts.put("archive",    grouped.getOrDefault("ARCHIVED", 0));
        return ResponseEntity.ok(counts);
    }

    @GetMapping("/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollUpdates() {
        List<Reservation> all = reservationService.getAllReservationsOrdered();
        List<Reservation> incoming   = new ArrayList<>();
        List<Reservation> approved   = new ArrayList<>();
        List<Reservation> inprogress = new ArrayList<>();
        List<Reservation> resolved   = new ArrayList<>();
        List<Reservation> archive    = new ArrayList<>();

        for (Reservation r : all) {
            String st = r.getStatus();
            if ("INCOMING".equals(st)) incoming.add(r);
            else if ("APPROVED".equals(st)) approved.add(r);
            else if ("IN_PROGRESS".equals(st)) inprogress.add(r);
            else if ("RESOLVED".equals(st)) resolved.add(r);
            else if ("ARCHIVED".equals(st)) archive.add(r);
        }

        Map<String, Object> response = new HashMap<>();
        response.put("incoming",   incoming);
        response.put("approved",   approved);
        response.put("inprogress", inprogress);
        response.put("resolved",   resolved);
        response.put("archive",    archive);

        Map<String, Integer> counts = new HashMap<>();
        counts.put("incoming",   incoming.size());
        counts.put("approved",   approved.size());
        counts.put("inprogress", inprogress.size());
        counts.put("resolved",   resolved.size());
        counts.put("archive",    archive.size());
        response.put("counts", counts);

        return ResponseEntity.ok(response);
    }

    private String getCurrentUserName(Principal principal) {
        if (principal != null) {
            AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
            if (admin != null) return admin.getName();
            return principal.getName();
        }
        return "System";
    }
}
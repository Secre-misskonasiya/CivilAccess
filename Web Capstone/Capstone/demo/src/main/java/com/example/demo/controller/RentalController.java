package com.example.demo.controller;

import com.example.demo.model.AdminUser;
import com.example.demo.model.Rental;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.RentalService;
import org.springframework.beans.factory.annotation.Qualifier;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/rentals")
public class RentalController {

    private final RentalService rentalService;
    private final AdminUserServices adminUserService;
    private final Executor queryExecutor;

    public RentalController(RentalService rentalService,
                            AdminUserServices adminUserService,
                            @Qualifier("dashboardQueryExecutor") Executor queryExecutor) {
        this.rentalService = rentalService;
        this.adminUserService = adminUserService;
        this.queryExecutor = queryExecutor;
    }

    @GetMapping
    public String rentalsPage(@RequestParam(defaultValue = "incoming") String tab,
                            Model model, Principal principal) {
        if (principal != null) {
            AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
            if (admin != null) {
                model.addAttribute("currentUser",   admin.getName());
                model.addAttribute("currentrole",   admin.getRole());
                model.addAttribute("accountStatus", admin.getEmpstatus());
            } else {
                model.addAttribute("currentUser", principal.getName());
                model.addAttribute("currentrole", "USER");
            }
        } else {
            model.addAttribute("currentUser", "Guest");
            model.addAttribute("currentrole", "USER");
        }

        model.addAttribute("currentTab", tab);
        rentalService.updateOverdueStatusIfStale();

        // Single query partitioned in memory instead of 3 UPDATEs + 5 SELECTs
        List<Rental> all = rentalService.getAllRentalsOrdered();
        List<Rental> incoming = new ArrayList<>();
        List<Rental> active   = new ArrayList<>();
        List<Rental> overdue  = new ArrayList<>();
        List<Rental> returned = new ArrayList<>();
        List<Rental> archived = new ArrayList<>();

        for (Rental r : all) {
            String st = r.getStatus();
            if ("INCOMING".equals(st)) incoming.add(r);
            else if ("ACTIVE".equals(st)) active.add(r);
            else if ("OVERDUE".equals(st)) overdue.add(r);
            else if ("RETURNED".equals(st)) returned.add(r);
            else if ("ARCHIVE".equals(st)) archived.add(r);
        }

        model.addAttribute("incomingRentals", incoming);
        model.addAttribute("activeRentals",   active);
        model.addAttribute("overdueRentals",  overdue);
        model.addAttribute("returnedRentals", returned);
        model.addAttribute("archivedRentals", archived);

        model.addAttribute("incomingCount", incoming.size());
        model.addAttribute("activeCount",   active.size());
        model.addAttribute("overdueCount",  overdue.size());
        model.addAttribute("returnedCount", returned.size());
        model.addAttribute("archiveCount",  archived.size());

        return "rentals";
    }

    // Helper method to sort rentals by newest first (by createdAt)
    private List<Rental> sortByNewest(List<Rental> rentals) {
        if (rentals == null || rentals.isEmpty()) {
            return rentals;
        }
        return rentals.stream()
                .sorted(Comparator.comparing(Rental::getCreatedAt).reversed())
                .collect(Collectors.toList());
    }

    // API endpoints for each status tab - WITH SORTING
    @GetMapping("/api/incoming")
    @ResponseBody
    public ResponseEntity<List<Rental>> getIncomingRentals() {
        return ResponseEntity.ok(sortByNewest(rentalService.getIncomingRentals()));
    }

    @GetMapping("/api/active")
    @ResponseBody
    public ResponseEntity<List<Rental>> getActiveRentals() {
        rentalService.updateOverdueStatusIfStale();
        return ResponseEntity.ok(sortByNewest(rentalService.getActiveRentals()));
    }
    
    @GetMapping("/api/overdue")
    @ResponseBody
    public ResponseEntity<List<Rental>> getOverdueRentals() {
        rentalService.updateOverdueStatusIfStale();
        return ResponseEntity.ok(sortByNewest(rentalService.getOverdueRentals()));
    }

    @GetMapping("/api/returned")
    @ResponseBody
    public ResponseEntity<List<Rental>> getReturnedRentals() {
        return ResponseEntity.ok(sortByNewest(rentalService.getReturnedRentals()));
    }

    @GetMapping("/api/archive")
    @ResponseBody
    public ResponseEntity<List<Rental>> getArchivedRentals() {
        return ResponseEntity.ok(sortByNewest(rentalService.getArchivedRentals()));
    }

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Rental> getRental(@PathVariable Long id) {
        return rentalService.getRentalById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/create")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> createRental(@RequestBody Rental rental) {
        try {
            rental.setStatus("INCOMING");
            Rental created = rentalService.createRental(rental);
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("rental", created);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            Map<String, Object> response = new HashMap<>();
            response.put("success", false);
            response.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(response);
        }
    }

    @PutMapping("/{id}/approve")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> approveRental(@PathVariable Long id) {
        try {
            rentalService.approveRental(id);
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

    @PutMapping("/{id}/return")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> returnRental(@PathVariable Long id, Principal principal) {
        try {
            String processedBy = getCurrentUserName(principal);
            rentalService.returnRental(id, processedBy);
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

    @PutMapping("/{id}/archive")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> archiveRental(@PathVariable Long id, Principal principal) {
        try {
            String processedBy = getCurrentUserName(principal);
            rentalService.archiveRental(id, processedBy);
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
        rentalService.updateOverdueStatusIfStale();
        Map<String, Integer> grouped = rentalService.countAllByStatus();
        Map<String, Integer> counts = new HashMap<>();
        counts.put("incoming", grouped.getOrDefault("INCOMING", 0));
        counts.put("active",   grouped.getOrDefault("ACTIVE", 0));
        counts.put("overdue",  grouped.getOrDefault("OVERDUE", 0));
        counts.put("returned", grouped.getOrDefault("RETURNED", 0));
        counts.put("archive",  grouped.getOrDefault("ARCHIVE", 0));
        return ResponseEntity.ok(counts);
    }

    @GetMapping("/api/poll")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pollUpdates(
            @RequestParam(defaultValue = "incoming") String tab) {
        rentalService.updateOverdueStatusIfStale();

        String normalizedTab = tab != null ? tab.toLowerCase() : "incoming";
        CompletableFuture<Map<String, Integer>> countsFuture = CompletableFuture.supplyAsync(
                rentalService::countAllByStatus, queryExecutor);
        CompletableFuture<List<Rental>> tabFuture = CompletableFuture.supplyAsync(() -> switch (normalizedTab) {
            case "active"   -> rentalService.getActiveRentals();
            case "overdue"  -> rentalService.getOverdueRentals();
            case "returned" -> rentalService.getReturnedRentals();
            case "archive"  -> rentalService.getArchivedRentals();
            default         -> rentalService.getIncomingRentals();
        }, queryExecutor);

        Map<String, Integer> grouped = countsFuture.join();
        List<Rental> tabList = sortByNewest(tabFuture.join());

        Map<String, Object> response = new HashMap<>();
        switch (normalizedTab) {
            case "incoming" -> response.put("incoming", tabList);
            case "active"   -> response.put("active",   tabList);
            case "overdue"  -> response.put("overdue",  tabList);
            case "returned" -> response.put("returned", tabList);
            case "archive"  -> response.put("archive",  tabList);
        }

        Map<String, Integer> counts = new HashMap<>();
        counts.put("incoming", grouped.getOrDefault("INCOMING", 0));
        counts.put("active",   grouped.getOrDefault("ACTIVE", 0));
        counts.put("overdue",  grouped.getOrDefault("OVERDUE", 0));
        counts.put("returned", grouped.getOrDefault("RETURNED", 0));
        counts.put("archive",  grouped.getOrDefault("ARCHIVE", 0));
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
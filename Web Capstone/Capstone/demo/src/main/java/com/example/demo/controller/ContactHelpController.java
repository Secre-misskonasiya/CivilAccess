package com.example.demo.controller;

import java.security.Principal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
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
import com.example.demo.model.ContactHelpRequest;
import com.example.demo.model.ContactMessage;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.ContactHelpService;
import com.example.demo.services.ContactMessageService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import jakarta.servlet.http.HttpServletRequest;

@Controller
@RequestMapping("/contact-help")
public class ContactHelpController {

    @Autowired private ContactHelpService service;
    @Autowired private AdminUserServices adminUserService;
    @Autowired private ContactMessageService messageService;
    @Autowired private ActivityLogService activityLogService;

    @PersistenceContext
    private EntityManager entityManager;

    // ── GET: main view ─────────────────────────────────────────────────────────

    @GetMapping
    public String viewContactHelp(
            @RequestParam(defaultValue = "incoming") String tab,
            @RequestParam(defaultValue = "0") int page,
            Principal principal,
            Model model) {

        String username = principal.getName();
        AdminUser admin = adminUserService.getAdminByEmail(username);
        String name = admin.getName();
        String role = admin.getRole();
        if ("Archived".equalsIgnoreCase(admin.getEmpstatus())) {
                        return "redirect:/logout";
                    }
        model.addAttribute("newAdmin", new AdminUser());
        model.addAttribute("currentUser", name);
        model.addAttribute("currentrole", role);

        Set<String> allowedRoles = Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF", "BARANGAY-CAPTAIN");
        if (!allowedRoles.contains(role)) return "redirect:/home";

        // Fetch all requests once and partition in memory instead of 6 separate DB scans
        List<ContactHelpRequest> allRequests = service.getAllRequests();
        List<ContactHelpRequest> allIncoming = new ArrayList<>();
        List<ContactHelpRequest> allResolved = new ArrayList<>();
        List<ContactHelpRequest> allArchived = new ArrayList<>();
        for (ContactHelpRequest r : allRequests) {
            String st = r.getStatus();
            if ("INCOMING".equals(st)) allIncoming.add(r);
            else if ("RESOLVED".equals(st)) allResolved.add(r);
            else if ("ARCHIVED".equals(st)) allArchived.add(r);
        }

        model.addAttribute("incomingCount", (long) allIncoming.size());
        model.addAttribute("resolvedCount", (long) allResolved.size());
        model.addAttribute("archivedCount", (long) allArchived.size());

        // Single batch query for latest resident message times instead of N+1 queries
        List<Long> viewedIncomingIds = allIncoming.stream()
                .filter(r -> r.getAdminLastViewedAt() != null)
                .map(ContactHelpRequest::getId)
                .toList();
        Map<Long, LocalDateTime> latestResidentMsgMap = messageService.getLatestResidentMessageTimes(viewedIncomingIds);

        Map<Long, Boolean> unreadStatusMap = new HashMap<>();

        for (ContactHelpRequest req : allIncoming) {
            unreadStatusMap.put(req.getId(), hasUnreadMessages(req, latestResidentMsgMap));
        }
        for (ContactHelpRequest req : allResolved) {
            unreadStatusMap.put(req.getId(), false);
        }
        for (ContactHelpRequest req : allArchived) {
            unreadStatusMap.put(req.getId(), false);
        }

        // Sort incoming: unread first, then newest first by createdAt
        allIncoming.sort((a, b) -> {
            boolean aUnread = unreadStatusMap.get(a.getId());
            boolean bUnread = unreadStatusMap.get(b.getId());
            if (aUnread && !bUnread) return -1;
            if (!aUnread && bUnread) return 1;
            if (a.getCreatedAt() == null && b.getCreatedAt() == null) return 0;
            if (a.getCreatedAt() == null) return 1;
            if (b.getCreatedAt() == null) return -1;
            return b.getCreatedAt().compareTo(a.getCreatedAt());
        });

        // Sort resolved by resolvedAt (newest first), fallback to createdAt
        allResolved.sort((a, b) -> {
            LocalDateTime aDate = a.getResolvedAt() != null ? a.getResolvedAt() : a.getCreatedAt();
            LocalDateTime bDate = b.getResolvedAt() != null ? b.getResolvedAt() : b.getCreatedAt();
            if (aDate == null && bDate == null) return 0;
            if (aDate == null) return 1;
            if (bDate == null) return -1;
            return bDate.compareTo(aDate);
        });

        // Sort archived by resolvedAt (newest first), fallback to createdAt
        allArchived.sort((a, b) -> {
            LocalDateTime aDate = a.getResolvedAt() != null ? a.getResolvedAt() : a.getCreatedAt();
            LocalDateTime bDate = b.getResolvedAt() != null ? b.getResolvedAt() : b.getCreatedAt();
            if (aDate == null && bDate == null) return 0;
            if (aDate == null) return 1;
            if (bDate == null) return -1;
            return bDate.compareTo(aDate);
        });

        model.addAttribute("unreadStatus",      unreadStatusMap);
        model.addAttribute("incomingRequests",  allIncoming);
        model.addAttribute("resolvedRequests",  allResolved);
        model.addAttribute("archivedRequests",  allArchived);

        model.addAttribute("incomingCurrentPage", 0);
        model.addAttribute("incomingTotalPages",  1);
        model.addAttribute("resolvedCurrentPage", 0);
        model.addAttribute("resolvedTotalPages",  1);
        model.addAttribute("archivedCurrentPage", 0);
        model.addAttribute("archivedTotalPages",  1);

        model.addAttribute("currentTab", tab);

        return "Contact";
    }

    // ── GET: single request ────────────────────────────────────────────────────

    @GetMapping("/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getRequest(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        ContactHelpRequest request = service.getRequestById(id);
        if (request == null) return ResponseEntity.notFound().build();

        Map<String, Object> response = new HashMap<>();
        response.put("id",          request.getId());
        response.put("name",        nvl(request.getName(),        "N/A"));
        response.put("email",       nvl(request.getEmail(),       "N/A"));
        response.put("phoneNumber", nvl(request.getPhoneNumber(), "N/A"));
        response.put("message",     nvl(request.getMessage(),     "No message"));
        response.put("status",      nvl(request.getStatus(),      "N/A"));
        response.put("type",        nvl(request.getType(),        "General Inquiry"));
        response.put("createdAt",   request.getCreatedAt()  != null ? request.getCreatedAt().toString()  : null);
        response.put("resolvedAt",  request.getResolvedAt() != null ? request.getResolvedAt().toString() : null);
        response.put("resolvedBy",  nvl(request.getResolvedBy(),  null));

        return ResponseEntity.ok(response);
    }
    @GetMapping("/api/counts")
    @ResponseBody
    public ResponseEntity<Map<String, Long>> getCounts(Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        Map<String, Long> grouped = service.countAllByStatus();
        Map<String, Long> counts = new HashMap<>();
        counts.put("incoming", grouped.getOrDefault("INCOMING", 0L));
        counts.put("resolved", grouped.getOrDefault("RESOLVED", 0L));
        counts.put("archived", grouped.getOrDefault("ARCHIVED", 0L));
        return ResponseEntity.ok(counts);
    }

    @GetMapping("/api/unread-summary")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getUnreadSummary(Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        List<ContactHelpRequest> incoming = service.getRequestsByStatus("INCOMING");
        List<Long> viewedIds = incoming.stream()
                .filter(r -> r.getAdminLastViewedAt() != null)
                .map(ContactHelpRequest::getId)
                .toList();
        Map<Long, LocalDateTime> latestMap = messageService.getLatestResidentMessageTimes(viewedIds);

        List<Long> unreadIds = new ArrayList<>();
        List<Long> newMessageIds = new ArrayList<>();
        for (ContactHelpRequest req : incoming) {
            if (hasUnreadMessages(req, latestMap)) {
                unreadIds.add(req.getId());
            }
            LocalDateTime lastViewed = req.getAdminLastViewedAt();
            if (lastViewed != null) {
                LocalDateTime latestMsg = latestMap.get(req.getId());
                if (latestMsg != null && latestMsg.isAfter(lastViewed)) {
                    newMessageIds.add(req.getId());
                }
            }
        }
        Map<String, Object> result = new HashMap<>();
        result.put("unreadIds", unreadIds);
        result.put("newMessageIds", newMessageIds);
        return ResponseEntity.ok(result);
    }
    // ── GET: resident avatar ───────────────────────────────────────────────────

    @GetMapping("/{id}/resident-avatar")
    @ResponseBody
    public ResponseEntity<Map<String, String>> getResidentAvatar(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        Map<String, String> response = new HashMap<>();

        try {
            ContactHelpRequest request = service.getRequestById(id);
            if (request == null) {
                response.put("avatar_url", "");
                response.put("error", "Request not found");
                return ResponseEntity.ok(response);
            }

            String email = request.getEmail();
            if (email == null || email.isEmpty()) {
                response.put("avatar_url", "");
                response.put("error", "No email");
                return ResponseEntity.ok(response);
            }

            List<?> results = entityManager.createQuery(
                    "SELECT r.avatarUrl FROM ResidentUser r WHERE LOWER(r.email) = LOWER(:email)")
                    .setParameter("email", email)
                    .setMaxResults(1)
                    .getResultList();

            String avatarUrl = (!results.isEmpty() && results.get(0) != null)
                    ? results.get(0).toString()
                    : "";

            response.put("avatar_url", avatarUrl);
            if (avatarUrl.isEmpty()) {
                response.put("error", "No avatar found");
            }
            return ResponseEntity.ok(response);

        } catch (Exception e) {
            response.put("avatar_url", "");
            response.put("error", e.getMessage());
            return ResponseEntity.ok(response);
        }
    }

    // ── POST: mark as read ─────────────────────────────────────────────────────

    @PostMapping("/{id}/mark-read")
    @ResponseBody
    public ResponseEntity<?> markAsRead(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        ContactHelpRequest request = service.getRequestById(id);
        if (request == null) return ResponseEntity.notFound().build();

        request.setAdminLastViewedAt(LocalDateTime.now());
        service.saveRequest(request);

        return ResponseEntity.ok(Map.of("message", "Marked as read"));
    }

    // ── PUT: update status (with activity logging) ─────────────────────────────

    @PutMapping("/{id}/status")
    @ResponseBody
    public ResponseEntity<?> updateStatus(
            @PathVariable Long id,
            @RequestParam String status,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedManager(principal);
        if (admin == null) return ResponseEntity.status(403).body("Insufficient permissions");

        String normalizedStatus = status != null ? status.trim().toUpperCase() : "";
        if (!java.util.Set.of("INCOMING", "RESOLVED", "ARCHIVED").contains(normalizedStatus)) {
            return ResponseEntity.badRequest().body("Invalid status");
        }

        if ("ARCHIVED".equalsIgnoreCase(normalizedStatus) && !"ADMIN".equalsIgnoreCase(admin.getRole())) {
            return ResponseEntity.status(403).body("Only Admin can archive requests");
        }

        ContactHelpRequest req = service.getRequestById(id);
        if (req == null) return ResponseEntity.notFound().build();

        req.setStatus(normalizedStatus);
        if ("RESOLVED".equals(normalizedStatus) && req.getResolvedAt() == null) {
            req.setResolvedAt(LocalDateTime.now());
            req.setResolvedBy(admin.getName());
        }
        service.saveRequest(req);
        
        String action = "RESOLVED".equals(normalizedStatus) ? "RESOLVED" : "UPDATED";
            String description = "RESOLVED".equals(normalizedStatus)
                ? truncate("Marked the contact request from " + nvl(req.getName(), "Unknown") + " as resolved")
                : truncate("Updated the contact request from " + nvl(req.getName(), "Unknown") + " to " + normalizedStatus);

            activityLogService.log(
                admin.getName(), admin.getRole(), action, "Contact Help",
                description, request.getRemoteAddr(), "Success"
            );

        return ResponseEntity.ok(Map.of("message", "Status updated successfully"));
    }

    // ── POST: send message (with activity logging) ─────────────────────────────

    @PostMapping("/{id}/messages")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> sendMessage(
            @PathVariable Long id,
            @RequestBody Map<String, String> payload,
            Principal principal,
            HttpServletRequest request) {

        AdminUser admin = getAuthorizedManager(principal);
        if (admin == null) return ResponseEntity.status(403).build();

        ContactHelpRequest req = service.getRequestById(id);
        if (req == null) return ResponseEntity.notFound().build();

        String messageText = payload.get("message");
        if (messageText == null || messageText.isBlank()) return ResponseEntity.badRequest().build();

        ContactMessage saved = messageService.saveMessage(id, messageText, "ADMIN", admin.getName());

        activityLogService.log(
            admin.getName(), admin.getRole(), "REPLIED", "Contact Help",
            truncate("Sent a reply to " + nvl(req.getName(), "Unknown") + " on their contact request"),
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(messageToMap(saved));
    }

    // ── GET: messages list ─────────────────────────────────────────────────────

    @GetMapping("/{id}/messages")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> getMessages(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        ContactHelpRequest request = service.getRequestById(id);
        if (request == null) return ResponseEntity.notFound().build();

        List<Map<String, Object>> messages = messageService
                .getMessagesByRequestId(id)
                .stream()
                .map(this::messageToMap)
                .collect(Collectors.toList());

        return ResponseEntity.ok(messages);
    }

    // ── GET: count by tab ──────────────────────────────────────────────────────

    @GetMapping("/api/count")
    @ResponseBody
    public ResponseEntity<Map<String, Long>> getCount(@RequestParam String tab, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        long count = switch (tab) {
            case "incoming" -> service.countByStatus("INCOMING");
            case "resolved" -> service.countByStatus("RESOLVED");
            case "archive"  -> service.countByStatus("ARCHIVED");
            default         -> 0L;
        };
        return ResponseEntity.ok(Map.of("count", count));
    }

    // ── GET: incoming requests (API) ───────────────────────────────────────────

    @GetMapping("/api/incoming-requests")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> getIncomingRequests(Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        List<ContactHelpRequest> incoming = service.getRequestsByStatus("INCOMING");

        List<Map<String, Object>> result = incoming.stream().map(req -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id",          req.getId());
            m.put("name",        nvl(req.getName(),        "Unknown"));
            m.put("email",       nvl(req.getEmail(),       ""));
            m.put("phoneNumber", nvl(req.getPhoneNumber(), "N/A"));
            m.put("type",        nvl(req.getType(),        "General Inquiry"));
            m.put("message",     nvl(req.getMessage(),     "No message provided"));
            m.put("status",      nvl(req.getStatus(),      "INCOMING"));
            m.put("createdAt",   req.getCreatedAt() != null ? req.getCreatedAt().toString() : null);
            return m;
        }).collect(Collectors.toList());

        return ResponseEntity.ok(result);
    }

    // ── GET: unread status ─────────────────────────────────────────────────────

    @GetMapping("/{id}/unread-status")
    @ResponseBody
    public ResponseEntity<Map<String, Boolean>> getUnreadStatus(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        ContactHelpRequest request = service.getRequestById(id);
        if (request == null) return ResponseEntity.notFound().build();

        return ResponseEntity.ok(Map.of("hasUnread", hasUnreadMessages(request)));
    }

    // ── GET: check new messages ────────────────────────────────────────────────

    @GetMapping("/{id}/check-new-messages")
    @ResponseBody
    public ResponseEntity<Map<String, Boolean>> checkNewMessages(@PathVariable Long id, Principal principal) {
        if (getAuthorizedStaff(principal) == null) return ResponseEntity.status(403).build();
        ContactHelpRequest request = service.getRequestById(id);
        if (request == null) return ResponseEntity.notFound().build();

        LocalDateTime lastViewed = request.getAdminLastViewedAt();

        if (lastViewed == null) {
            return ResponseEntity.ok(Map.of("hasNewResidentMessage", false));
        }

        boolean hasNewResidentMessage = messageService.hasResidentMessageAfter(id, lastViewed);
        return ResponseEntity.ok(Map.of("hasNewResidentMessage", hasNewResidentMessage));
    }

    // ── helpers ────────────────────────────────────────────────────────────────

    private AdminUser getAuthorizedStaff(Principal principal) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        String role = admin.getRole() != null ? admin.getRole().toUpperCase() : "";
        if (!java.util.Set.of("ADMIN", "SECRETARY", "SECRETARIAT STAFF", "BARANGAY-CAPTAIN").contains(role)) {
            return null;
        }
        return admin;
    }

    private AdminUser getAuthorizedManager(Principal principal) {
        AdminUser admin = getAuthorizedStaff(principal);
        if (admin == null) return null;
        if ("BARANGAY-CAPTAIN".equalsIgnoreCase(admin.getRole())) return null;
        return admin;
    }

    private boolean hasUnreadMessages(ContactHelpRequest req) {
        LocalDateTime lastViewed = req.getAdminLastViewedAt();
        if (lastViewed == null) return true;
        if (messageService.hasResidentMessageAfter(req.getId(), lastViewed)) return true;
        return req.getCreatedAt() != null && req.getCreatedAt().isAfter(lastViewed);
    }

    private boolean hasUnreadMessages(ContactHelpRequest req, Map<Long, LocalDateTime> latestResidentMsgMap) {
        LocalDateTime lastViewed = req.getAdminLastViewedAt();
        if (lastViewed == null) return true;
        LocalDateTime latest = latestResidentMsgMap.get(req.getId());
        if (latest == null) latest = req.getCreatedAt();
        return latest != null && latest.isAfter(lastViewed);
    }

    private String nvl(String value, String fallback) {
        return value != null ? value : fallback;
    }

    private String truncate(String text) {
        if (text == null) return null;
        return text.length() > 250 ? text.substring(0, 250) + "..." : text;
    }

    private Map<String, Object> messageToMap(ContactMessage msg) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM dd, yyyy hh:mm a");
        Map<String, Object> m = new HashMap<>();
        m.put("id",           msg.getId());
        m.put("message",      msg.getMessage());
        m.put("senderType",   msg.getSenderType());
        m.put("senderName",   msg.getSenderName());
        m.put("createdAt",    msg.getCreatedAt() != null ? msg.getCreatedAt().format(fmt) : "");
        m.put("rawCreatedAt", msg.getCreatedAt() != null ? msg.getCreatedAt().toString()  : "");
        return m;
    }
}
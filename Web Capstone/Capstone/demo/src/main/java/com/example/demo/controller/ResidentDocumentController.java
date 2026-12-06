package com.example.demo.controller;

import com.example.demo.model.DocumentRequest;
import com.example.demo.model.Reservation;
import com.example.demo.model.Rental;
import com.example.demo.model.ResidentUser;
import com.example.demo.repository.DocumentRequestRepository;
import com.example.demo.repository.ReservationRepository;
import com.example.demo.repository.RentalRepository;
import com.example.demo.repository.ResidentUserRepository;
import com.example.demo.services.DocumentRequestService;
import com.example.demo.services.ReservationService;
import com.example.demo.services.RentalService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/resident")
public class ResidentDocumentController {

    private static final Path DOCUMENT_UPLOAD_DIR = Paths.get("uploads", "documents").toAbsolutePath().normalize();
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".jpg", ".jpeg", ".png", ".gif", ".webp", ".pdf");

    @Autowired
    private DocumentRequestRepository documentRequestRepository;

    @Autowired
    private DocumentRequestService documentRequestService;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private RentalRepository rentalRepository;

    @Autowired
    private RentalService rentalService;

    @Autowired
    private ResidentUserRepository residentUserRepository;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("dashboardQueryExecutor")
    private java.util.concurrent.Executor queryExecutor;

    // ==================== SESSION HELPERS ====================

    private String getSessionUserId(HttpSession session) {
        if (session == null) return null;
        Object residentId = session.getAttribute("residentId");
        if (residentId != null && !residentId.toString().isBlank()) return residentId.toString();
        Object adminId = session.getAttribute("adminAsResidentId");
        if (adminId != null && !adminId.toString().isBlank()) return "ADMIN_" + adminId.toString();
        return null;
    }

    private Optional<ResidentUser> resolveSessionResident(HttpSession session) {
        if (session == null) return Optional.empty();
        Object residentId = session.getAttribute("residentId");
        if (residentId == null) return Optional.empty();
        try {
            return residentUserRepository.findById(UUID.fromString(residentId.toString()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private String resolveSessionFullName(HttpSession session) {
        if (session != null) {
            Object sessionResident = session.getAttribute("resident");
            if (sessionResident instanceof ResidentUser r) {
                String fn = r.getFirstName() != null ? r.getFirstName().trim() : "";
                String ln = r.getLastName() != null ? r.getLastName().trim() : "";
                String combined = (fn + " " + ln).trim();
                if (!combined.isEmpty()) return combined;
            }
            Object sessionName = session.getAttribute("residentName");
            if (sessionName != null && !sessionName.toString().isBlank()) {
                return sessionName.toString().trim();
            }
        }
        Optional<ResidentUser> residentOpt = resolveSessionResident(session);
        if (residentOpt.isPresent()) {
            ResidentUser r = residentOpt.get();
            String fn = r.getFirstName() != null ? r.getFirstName().trim() : "";
            String ln = r.getLastName() != null ? r.getLastName().trim() : "";
            String combined = (fn + " " + ln).trim();
            if (!combined.isEmpty()) return combined;
        }
        return "";
    }

    private String saveUploadedFile(MultipartFile file, String prefix) throws IOException {
        if (file == null || file.isEmpty()) return null;
        Files.createDirectories(DOCUMENT_UPLOAD_DIR);

        String originalName = file.getOriginalFilename();
        String ext = ".bin";
        if (originalName != null) {
            int dot = originalName.lastIndexOf('.');
            if (dot >= 0) {
                String candidate = originalName.substring(dot).toLowerCase().replaceAll("[^a-z0-9.]", "");
                if (ALLOWED_EXTENSIONS.contains(candidate)) {
                    ext = candidate;
                }
            }
        }
        String fileName = prefix + "_" + UUID.randomUUID() + ext;
        Path target = DOCUMENT_UPLOAD_DIR.resolve(fileName).normalize();
        if (!target.startsWith(DOCUMENT_UPLOAD_DIR)) {
            throw new IOException("Invalid upload path");
        }
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return "/uploads/documents/" + fileName;
    }

    // ==================== DOCUMENT REQUESTS ====================

    @GetMapping("/documents/new")
    public String showDocumentForm(HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        Optional<ResidentUser> resident = resolveSessionResident(session);
        if (resident.isPresent()) {
            ResidentUser r = resident.get();
            String fn = r.getFirstName() != null ? r.getFirstName().trim() : "";
            String ln = r.getLastName() != null ? r.getLastName().trim() : "";
            String combined = (fn + " " + ln).trim();
            model.addAttribute("fullName", combined.isEmpty() ? resolveSessionFullName(session) : combined);
            model.addAttribute("contactNumber", r.getMobileNumber());
            model.addAttribute("address", r.getAddress());
            model.addAttribute("birthdate", r.getBirthDate());
            model.addAttribute("gender", r.getGender());
        } else {
            model.addAttribute("fullName", resolveSessionFullName(session));
            model.addAttribute("contactNumber", session.getAttribute("residentMobileNumber"));
        }

        model.addAttribute("documentTypes", new String[]{
            "Barangay Clearance", "Barangay Indigency", "Barangay ID"
        });

        return "ResidentDocumentRequest";
    }

    @PostMapping("/documents/submit")
    @ResponseBody
    public String submitDocument(
            @RequestParam("documentType") String documentType,
            @RequestParam("purpose") String purpose,
            @RequestParam(value = "validId", required = false) MultipartFile validId,
            @RequestParam(value = "proofResidency", required = false) MultipartFile proofResidency,
            @RequestParam(value = "twox2Image", required = false) MultipartFile twox2Image,
            @RequestParam(value = "emergencyName", required = false) String emergencyName,
            @RequestParam(value = "emergencyAddress", required = false) String emergencyAddress,
            @RequestParam(value = "emergencyContact", required = false) String emergencyContact,
            HttpSession session) {

        String uid = getSessionUserId(session);
        if (uid == null) return "error: not logged in";

        try {
            Optional<ResidentUser> residentOpt = resolveSessionResident(session);
            String fullName = resolveSessionFullName(session);
            if (fullName.isEmpty()) return "error: resident profile not found";

            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

            DocumentRequest request = new DocumentRequest();
            request.setResidentId(uid);
            request.setFullName(fullName);
            if (residentOpt.isPresent()) {
                ResidentUser r = residentOpt.get();
                request.setContactNumber(r.getMobileNumber());
                request.setAddress(r.getAddress());
                if (r.getGender() != null) request.setDocGender(r.getGender());
                if (r.getBirthDate() != null) request.setBirthdate(r.getBirthDate().toString());
            } else {
                Object phone = session.getAttribute("residentMobileNumber");
                if (phone != null) request.setContactNumber(phone.toString());
            }

            request.setDocumentType(documentType);
            request.setPurposeOfRequest(purpose);
            request.setRequestType("Document Request");
            request.setStatus("INCOMING");
            request.setDateSubmitted(now);
            request.setCreatedAt(now);
            request.setDateProcessed(now);

            if ("Barangay ID".equals(documentType)) {
                request.setEmergencyName(emergencyName);
                request.setEmergencyAddress(emergencyAddress);
                request.setEmergencyContact(emergencyContact);
            }

            String validIdPath = saveUploadedFile(validId, "valid_id");
            if (validIdPath != null) request.setValidIdUrl(validIdPath);

            String proofPath = saveUploadedFile(proofResidency, "proof");
            if (proofPath != null) request.setResidencyProofUrl(proofPath);

            String photoPath = saveUploadedFile(twox2Image, "2x2");
            if (photoPath != null) request.setPhoto2x2Url(photoPath);

            documentRequestRepository.save(request);
            return "success";

        } catch (IOException e) {
            return "error: failed to store uploaded file";
        } catch (IllegalArgumentException e) {
            return "error: invalid request";
        }
    }

    @GetMapping("/my-requests")
    public String showMyRequests(HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        final String residentFullName = resolveSessionFullName(session);

        java.util.concurrent.CompletableFuture<java.util.List<DocumentRequest>> docsFuture =
                java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> documentRequestRepository.findByResidentIdOrderByDateSubmittedDesc(uid), queryExecutor);

        java.util.concurrent.CompletableFuture<java.util.List<Reservation>> resFuture = residentFullName.isEmpty()
                ? java.util.concurrent.CompletableFuture.completedFuture(java.util.List.of())
                : java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> reservationRepository.findByFullNameIgnoreCaseOrderByCreatedAtDesc(residentFullName), queryExecutor);

        java.util.concurrent.CompletableFuture<java.util.List<Rental>> rentFuture = residentFullName.isEmpty()
                ? java.util.concurrent.CompletableFuture.completedFuture(java.util.List.of())
                : java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> rentalRepository.findByRenterNameIgnoreCaseOrderByCreatedAtDesc(residentFullName), queryExecutor);

        java.util.concurrent.CompletableFuture.allOf(docsFuture, resFuture, rentFuture).join();

        var documents = docsFuture.join();
        var reservations = resFuture.join();
        var rentals = rentFuture.join();

        long pendingCount = documents.stream()
                .filter(d -> d.getStatus() == null
                        || (!"RESOLVED".equalsIgnoreCase(d.getStatus()) && !"ARCHIVED".equalsIgnoreCase(d.getStatus())))
                .count();

        model.addAttribute("documents", documents);
        model.addAttribute("reservations", reservations);
        model.addAttribute("rentals", rentals);
        model.addAttribute("pendingCount", pendingCount);

        return "ResidentDocument";
    }

    @GetMapping("/documents/{id}")
    public String viewDocumentDetails(@PathVariable Long id, HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        try {
            DocumentRequest request = documentRequestService.getById(id);
            if (request.getResidentId() == null || !request.getResidentId().equals(uid)) {
                return "redirect:/resident/my-requests";
            }
            model.addAttribute("request", request);
            model.addAttribute("type", "document");
            return "resident/request-details";
        } catch (RuntimeException e) {
            return "redirect:/resident/my-requests";
        }
    }

    // ==================== RESERVATIONS ====================

    @GetMapping("/reservations/new")
    public String showReservationForm(HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        model.addAttribute("fullName", resolveSessionFullName(session));

        model.addAttribute("courts", new String[]{
            "Barangay Covered Court", "Multi-Purpose Hall",
            "Open Basketball Court", "Barangay Session Hall"
        });
        return "ResidentReservationRequest";
    }

    @PostMapping("/reservations/submit")
    @ResponseBody
    public String submitReservation(
            @RequestParam(value = "fullName", required = false) String fullName,
            @RequestParam("court") String court,
            @RequestParam("date") String date,
            @RequestParam("timeFrom") String timeFrom,
            @RequestParam("timeTo") String timeTo,
            @RequestParam("purpose") String purpose,
            HttpSession session) {

        String uid = getSessionUserId(session);
        if (uid == null) return "error: not logged in";

        String sessionFullName = resolveSessionFullName(session);
        if (sessionFullName.isEmpty()) return "error: unable to determine resident identity";

        try {
            Reservation reservation = new Reservation();
            // Always bind reservation to authenticated session identity (never trust spoofed fullName)
            reservation.setFullName(sessionFullName);
            reservation.setCourt(court);
            reservation.setDate(LocalDate.parse(date));
            reservation.setTimeFrom(timeFrom);
            reservation.setTimeTo(timeTo);
            reservation.setPurpose(purpose);
            reservationService.createReservation(reservation);
            return "success";
        } catch (IllegalStateException | IllegalArgumentException e) {
            return "error: " + e.getMessage();
        } catch (Exception e) {
            return "error: Failed to create reservation";
        }
    }

    @GetMapping("/reservations/{id}")
    public String viewReservationDetails(@PathVariable Long id, HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        String residentFullName = resolveSessionFullName(session);
        if (residentFullName.isEmpty()) return "redirect:/resident/my-requests";

        var reservationOpt = reservationService.getReservationById(id);
        if (reservationOpt.isEmpty()) return "redirect:/resident/my-requests";

        Reservation reservation = reservationOpt.get();
        if (reservation.getFullName() == null || !reservation.getFullName().equalsIgnoreCase(residentFullName)) {
            return "redirect:/resident/my-requests";
        }

        model.addAttribute("request", reservation);
        model.addAttribute("type", "reservation");
        return "resident/request-details";
    }

    // ==================== RENTALS ====================

    @GetMapping("/rentals/new")
    public String showRentalForm(HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        model.addAttribute("renterName", resolveSessionFullName(session));

        model.addAttribute("equipment", new String[]{"Chair", "Canopy Tent", "Sound System", "Table"});
        model.addAttribute("equipmentPrices", new int[]{15, 250, 500, 25});

        return "ResidentRentalRequest";
    }

    @PostMapping("/rentals/submit")
    @ResponseBody
    public String submitRental(
            @RequestParam(value = "renterName", required = false) String renterName,
            @RequestParam("equipmentType") String equipmentType,
            @RequestParam("quantity") int quantity,
            @RequestParam("rentalDate") String rentalDate,
            @RequestParam("expectedReturnDate") String expectedReturnDate,
            @RequestParam(value = "totalPrice", required = false) Double totalPrice,
            HttpSession session) {

        String uid = getSessionUserId(session);
        if (uid == null) return "error: not logged in";

        String sessionFullName = resolveSessionFullName(session);
        if (sessionFullName.isEmpty()) return "error: unable to determine resident identity";

        try {
            Rental rental = new Rental();
            // Always derive renter identity from session and compute totalPrice server-side
            rental.setRenterName(sessionFullName);
            rental.setEquipmentType(equipmentType);
            rental.setQuantity(quantity);
            rental.setRentalDate(LocalDate.parse(rentalDate));
            rental.setExpectedReturnDate(LocalDate.parse(expectedReturnDate));
            rental.calculateTotalPrice();
            rentalService.createRental(rental);
            return "success";
        } catch (IllegalArgumentException e) {
            return "error: " + e.getMessage();
        } catch (Exception e) {
            return "error: Failed to create rental request";
        }
    }

    @GetMapping("/rentals/{id}")
    public String viewRentalDetails(@PathVariable Long id, HttpSession session, Model model) {
        String uid = getSessionUserId(session);
        if (uid == null) return "redirect:/resident-login";

        String residentFullName = resolveSessionFullName(session);
        if (residentFullName.isEmpty()) return "redirect:/resident/my-requests";

        var rentalOpt = rentalService.getRentalById(id);
        if (rentalOpt.isEmpty()) return "redirect:/resident/my-requests";

        Rental rental = rentalOpt.get();
        if (rental.getRenterName() == null || !rental.getRenterName().equalsIgnoreCase(residentFullName)) {
            return "redirect:/resident/my-requests";
        }

        model.addAttribute("request", rental);
        model.addAttribute("type", "rental");
        return "resident/request-details";
    }
}
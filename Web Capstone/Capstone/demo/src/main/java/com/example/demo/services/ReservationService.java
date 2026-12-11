package com.example.demo.services;

import com.example.demo.model.Reservation;
import com.example.demo.repository.ReservationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ReservationService {

    private static final ZoneId MANILA_ZONE = ZoneId.of("Asia/Manila");

    @Autowired
    private ReservationRepository reservationRepository;

    public List<Reservation> getAllReservationsOrdered() {
        return reservationRepository.findAllByOrderByCreatedAtDesc();
    }

    public Map<String, Integer> countAllByStatus() {
        Map<String, Integer> counts = new HashMap<>();
        for (Object[] row : reservationRepository.countGroupedByStatus()) {
            if (row[0] != null && row[1] != null) {
                counts.put(row[0].toString(), ((Number) row[1]).intValue());
            }
        }
        return counts;
    }

    // New status-based methods for the tabs
    public List<Reservation> getIncomingReservations() {
        return reservationRepository.findByStatusOrderByCreatedAtDesc("INCOMING");
    }

    public List<Reservation> getApprovedReservations() {
        return reservationRepository.findByStatusOrderByCreatedAtDesc("APPROVED");
    }

    public List<Reservation> getInProgressReservations() {
        return reservationRepository.findByStatusOrderByCreatedAtDesc("IN_PROGRESS");
    }

    public List<Reservation> getResolvedReservations() {
        return reservationRepository.findByStatusOrderByCreatedAtDesc("RESOLVED");
    }

    public List<Reservation> getArchivedReservations() {
        return reservationRepository.findByStatusOrderByCreatedAtDesc("ARCHIVED");
    }

    // Legacy methods for backward compatibility
    public List<Reservation> getPendingReservations() {
        return getIncomingReservations();
    }

    public List<Reservation> getConfirmedReservations() {
        return getApprovedReservations();
    }

    public List<Reservation> getCancelledReservations() {
        return getArchivedReservations();
    }

    public Optional<Reservation> getReservationById(Long id) {
        return reservationRepository.findById(id);
    }

    @Transactional
    public Reservation createReservation(Reservation reservation) {
        // Validation
        if (reservation.getFullName() == null || reservation.getFullName().trim().isEmpty()) {
            throw new IllegalArgumentException("Full name is required");
        }
        if (reservation.getCourt() == null || reservation.getCourt().trim().isEmpty()) {
            throw new IllegalArgumentException("Court selection is required");
        }
        if (reservation.getDate() == null) {
            throw new IllegalArgumentException("Reservation date is required");
        }
        if (reservation.getDate().isBefore(LocalDate.now(MANILA_ZONE))) {
            throw new IllegalArgumentException("Reservation date cannot be in the past");
        }
        if (reservation.getTimeFrom() == null || reservation.getTimeFrom().trim().isEmpty()) {
            throw new IllegalArgumentException("Start time is required");
        }
        if (reservation.getTimeTo() == null || reservation.getTimeTo().trim().isEmpty()) {
            throw new IllegalArgumentException("End time is required");
        }
        String timeFrom = reservation.getTimeFrom().trim();
        String timeTo = reservation.getTimeTo().trim();
        reservation.setTimeFrom(timeFrom);
        reservation.setTimeTo(timeTo);
        try {
            if (!LocalTime.parse(timeFrom).isBefore(LocalTime.parse(timeTo))) {
                throw new IllegalArgumentException("End time must be after start time");
            }
        } catch (DateTimeParseException e) {
            if (timeFrom.compareTo(timeTo) >= 0) {
                throw new IllegalArgumentException("End time must be after start time");
            }
        }
        // Check for overlapping conflicts
        if (reservationRepository.existsConflict(reservation.getCourt(), reservation.getDate(), timeFrom, timeTo)) {
            throw new IllegalStateException("This time slot overlaps with an existing booking for the selected court. Please choose another time.");
        }

        // Set default status if not set
        if (reservation.getStatus() == null) {
            reservation.setStatus("INCOMING");
        }
        
        return reservationRepository.save(reservation);
    }

    @Transactional
    public Reservation updateStatus(Long id, String status, String processedBy) {
        Reservation reservation = reservationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Reservation not found"));
        reservation.setStatus(status);
        if (status.equals("RESOLVED") || status.equals("ARCHIVED")) {
            reservation.setProcessedBy(processedBy);
        }
        return reservationRepository.save(reservation);
    }

    @Transactional
    public Reservation confirmReservation(Long id, String processedBy) {
        return updateStatus(id, "APPROVED", processedBy);
    }

    @Transactional
    public Reservation cancelReservation(Long id, String processedBy) {
        return updateStatus(id, "ARCHIVED", processedBy);
    }
}
package com.example.demo.services;

import com.example.demo.dto.ResidentDTO;
import com.example.demo.model.ResidentUser;
import com.example.demo.repository.ResidentUserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.lang.NonNull;

@Service
public class ResidentUserService {

    @Autowired
    private ResidentUserRepository repository;

    public ResidentUser getResidentById(@NonNull UUID id) {
        return repository.findById(id).orElse(null);
    }

    public long countUnverifiedActiveResidents() {
        return repository.countUnverifiedActiveResidents();
    }

    public ResidentUser saveResident(ResidentUser resident) {
        if (resident.getId() == null && (resident.getResidentId() == null ||
            resident.getResidentId().trim().isEmpty() ||
            resident.getResidentId().equals("Auto-generated"))) {
            resident.setResidentId(generateNextResidentId());
        }
        if (resident.getStatus() == null || resident.getStatus().trim().isEmpty()) {
            resident.setStatus("Active");
        }
        return repository.save(resident);
    }

    private String generateNextResidentId() {
        int year = java.time.Year.now().getValue();
        String prefix = "RES-" + year + "-";
        List<String> existingIds = repository.findResidentIdsByYearPrefix(prefix);
        return computeNextResidentId(year, existingIds);
    }

    /**
     * Computes the next sequential RES-YYYY-XXXX ID starting from 0001.
     * Ignores legacy random 4-digit IDs (>= 1000) when finding the current low sequence
     * while guaranteeing no collision with any existing ID.
     */
    public static String computeNextResidentId(int year, List<String> existingIds) {
        String prefix = "RES-" + year + "-";
        java.util.Set<Integer> used = new java.util.HashSet<>();
        int maxLow = 0;

        if (existingIds != null) {
            for (String id : existingIds) {
                if (id == null || !id.startsWith(prefix)) continue;
                String suffix = id.substring(prefix.length());
                if (!suffix.matches("\\d+")) continue;
                try {
                    int num = Integer.parseInt(suffix);
                    if (num > 0) {
                        used.add(num);
                        if (num < 1000 && num > maxLow) {
                            maxLow = num;
                        }
                    }
                } catch (NumberFormatException ignored) {
                    // skip non-numeric suffixes
                }
            }
        }

        int nextSeq = maxLow + 1;
        while (used.contains(nextSeq)) {
            nextSeq++;
        }
        return prefix + String.format("%04d", nextSeq);
    }

    /**
     * Masks validId in admin UI/API responses whenever it stores a BCrypt hash or
     * plaintext password instead of an uploaded ID document URL/filename.
     */
    public static String sanitizeValidIdForDisplay(String validId) {
        if (validId == null || validId.isBlank()) return null;
        String trimmed = validId.trim();
        if (trimmed.startsWith("$2a$") || trimmed.startsWith("$2b$") || trimmed.startsWith("$2y$")) {
            return null;
        }
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("/") || lower.startsWith("data:image/")
                || lower.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp|pdf)$")) {
            return trimmed;
        }
        return null;
    }

    public List<ResidentDTO> getAllResidentsDTO() {
        return repository.findAllSortedByNewest().stream()
            .map(resident -> new ResidentDTO(
                resident.getId(),
                resident.getResidentId(),
                resident.getFirstName(),
                resident.getLastName(),
                resident.getGender(),
                resident.getBirthDate(),
                resident.getMobileNumber(),
                resident.getEmail(),
                resident.getAddress(),
                resident.getStatus(),
                resident.getSelfie(),
                sanitizeValidIdForDisplay(resident.getValidId()),
                resident.getBarangayIndigency(),
                resident.getAccount_status(),
                resident.getAvatarUrl(),
                resident.getPwdImage(),
                resident.getSeniorImage(),
                Boolean.TRUE.equals(resident.isPwd()),      // null-safe
                Boolean.TRUE.equals(resident.isSenior())    // null-safe
            ))
            .collect(Collectors.toList());
    }

    public List<ResidentUser> getAllResidents() {
        return repository.findAllSortedByNewest();
    }

    public void deleteResident(@NonNull UUID id) {
        repository.deleteById(id);
    }

    public long countResidents() {
        return repository.countActiveResidents();
    }

    public List<ResidentUser> getResidentsByStatus(String status) {
        return repository.findByStatusSorted(status);
    }
}
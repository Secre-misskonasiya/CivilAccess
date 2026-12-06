package com.example.demo.services;

import com.example.demo.model.SafetyReports;
import com.example.demo.repository.SafetyReportRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SafetyReportService {

    @Autowired
    private SafetyReportRepository repository;

    public List<SafetyReports> getAllReports() {
        return repository.findAll();
    }

    /**
     * Lightweight summary list omitting the large incident_image column for table rendering.
     */
    public List<SafetyReports> getAllReportSummaries() {
        List<Object[]> rows = repository.findAllSummariesWithoutImage();
        List<SafetyReports> result = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            SafetyReports s = new SafetyReports();
            s.setId((Long) r[0]);
            s.setTitle((String) r[1]);
            s.setLocation((String) r[2]);
            s.setType((String) r[3]);
            s.setPriority((String) r[4]);
            s.setReporterName((String) r[5]);
            s.setDateSubmitted((LocalDate) r[6]);
            s.setTimeSubmitted((LocalTime) r[7]);
            s.setStatus((String) r[8]);
            s.setHandledByName((String) r[9]);
            s.setDateHandled((LocalDateTime) r[10]);
            s.setResolvedBy((String) r[11]);
            s.setUserId((UUID) r[12]);
            result.add(s);
        }
        return result;
    }

    public List<Object[]> getMapPointsWithoutImage() {
        return repository.findMapPointsWithoutImage();
    }

    public List<Object[]> getNewIncomingSummariesAfter(Long lastId) {
        return repository.findNewIncomingSummariesAfter(lastId != null ? lastId : 0L);
    }

    public List<SafetyReports> getReportsByUserId(UUID userId) {
        return repository.findByUserIdOrderByDateSubmittedDescIdDesc(userId);
    }

    public SafetyReports getReportById(Long id) {
        return repository.findById(id).orElse(null);
    }

    public SafetyReports saveReport(SafetyReports report) {
        return repository.save(report);
    }

    public Map<String, Long> getStatusCounts() {
    Map<String, Long> counts = new HashMap<>();
    for (Object[] row : repository.countGroupedByStatus()) {
        String key = row[0] != null ? row[0].toString().toLowerCase().trim() : "unknown";
        counts.put(key, (Long) row[1]);
    }
    return counts;
    }

    public String generateSafetyReportsSummary() {
    List<SafetyReports> all = repository.findAll();
    if (all.isEmpty()) return "No safety reports on record.";

    long total      = all.size();
    long incoming   = all.stream().filter(r -> "INCOMING".equalsIgnoreCase(r.getStatus())).count();
    long inProgress = all.stream().filter(r -> "IN_PROGRESS".equalsIgnoreCase(r.getStatus())).count();
    long resolved   = all.stream().filter(r -> "RESOLVED".equalsIgnoreCase(r.getStatus())).count();
    long high       = all.stream().filter(r -> "HIGH".equalsIgnoreCase(r.getPriority())).count();
    long medium     = all.stream().filter(r -> "MEDIUM".equalsIgnoreCase(r.getPriority())).count();
    long low        = all.stream().filter(r -> "LOW".equalsIgnoreCase(r.getPriority())).count();

    // Top 3 most common types
    Map<String, Long> typeCounts = all.stream()
        .filter(r -> r.getType() != null)
        .collect(java.util.stream.Collectors.groupingBy(
            SafetyReports::getType, java.util.stream.Collectors.counting()));

    String topTypes = typeCounts.entrySet().stream()
        .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
        .limit(3)
        .map(e -> e.getKey() + " (" + e.getValue() + ")")
        .collect(java.util.stream.Collectors.joining(", "));

    // Top 3 most reported locations
    Map<String, Long> locationCounts = all.stream()
        .filter(r -> r.getLocation() != null)
        .collect(java.util.stream.Collectors.groupingBy(
            SafetyReports::getLocation, java.util.stream.Collectors.counting()));

    String topLocations = locationCounts.entrySet().stream()
        .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
        .limit(3)
        .map(e -> e.getKey() + " (" + e.getValue() + " reports)")
        .collect(java.util.stream.Collectors.joining(", "));

    return String.format(
        "SAFETY REPORTS SUMMARY:\n" +
        "- Total reports: %d\n" +
        "- Incoming: %d | In Progress: %d | Resolved: %d\n" +
        "- Priority: High=%d, Medium=%d, Low=%d\n" +
        "- Most common incident types: %s\n" +
        "- Most reported locations: %s",
        total, incoming, inProgress, resolved,
        high, medium, low,
        topTypes.isEmpty() ? "None" : topTypes,
        topLocations.isEmpty() ? "None" : topLocations
    );
}
}
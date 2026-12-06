package com.example.demo.services;

import com.example.demo.model.SosReports;
import com.example.demo.repository.SosReportsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class SosReportsService {

    @Autowired
    private SosReportsRepository repository;

    public List<SosReports> getAllReports() {
        return repository.findAll();
    }

    public SosReports getReportById(Long id) {
        return repository.findById(id).orElse(null);
    }

    public SosReports saveReport(SosReports report) {
        return repository.save(report);
    }

    public long countByStatus(String status) {
        return repository.countByStatus(status);
    }

    public Map<String, Long> countAllByStatus() {
        Map<String, Long> counts = new HashMap<>();
        for (Object[] row : repository.countGroupedByStatus()) {
            if (row[0] != null && row[1] != null) {
                counts.put(row[0].toString(), ((Number) row[1]).longValue());
            }
        }
        return counts;
    }

    public Page<SosReports> getReportsByStatus(String status, Pageable pageable) {
        return repository.findByStatus(status, pageable);
    }

    /**
     * Returns all SOS reports with the given status, ordered by dateReported descending, then id descending.
     * Used by the real-time polling endpoint.
     */
    public List<SosReports> getReportsByStatusList(String status) {
        return repository.findByStatusOrderByDateReportedDescIdDesc(status);
    }

    public long countThisMonth() {
        LocalDateTime startOfMonth = LocalDateTime.now()
                .withDayOfMonth(1)
                .withHour(0)
                .withMinute(0)
                .withSecond(0)
                .withNano(0);
        return repository.countByDateReportedAfter(startOfMonth);
    }

}
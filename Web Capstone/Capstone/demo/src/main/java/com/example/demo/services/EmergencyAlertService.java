package com.example.demo.services;

import com.example.demo.model.EmergencyAlerts;
import com.example.demo.repository.EmergencyAlertRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.lang.NonNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EmergencyAlertService {

    @Autowired
    private EmergencyAlertRepository repository;

    public List<EmergencyAlerts> getAllAlerts() {
        return repository.findAll();
    }

    public List<EmergencyAlerts> getActiveAlertsOrdered() {
        return repository.findByArchivedFalseOrderByDateCreatedDesc();
    }

    public Map<String, Long> countByArchivedState() {
        long current = 0L;
        long archived = 0L;
        for (Object[] row : repository.countGroupedByArchived()) {
            boolean isArch = Boolean.TRUE.equals(row[0]);
            long cnt = row[1] != null ? ((Number) row[1]).longValue() : 0L;
            if (isArch) archived += cnt;
            else current += cnt;
        }
        Map<String, Long> map = new HashMap<>();
        map.put("current", current);
        map.put("archived", archived);
        return map;
    }

    public EmergencyAlerts getAlertById(@NonNull UUID id) {
        return repository.findById(id).orElse(null);
    }

    public EmergencyAlerts saveAlert(EmergencyAlerts alert) {
        return repository.save(alert);
    }

    public void deleteAlert(UUID id) {
        repository.deleteById(id);
    }
}
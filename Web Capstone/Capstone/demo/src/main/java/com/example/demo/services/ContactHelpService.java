package com.example.demo.services;

import com.example.demo.model.ContactHelpRequest;
import com.example.demo.repository.ContactHelpRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ContactHelpService {

    @Autowired
    private ContactHelpRepository repository;

    public List<ContactHelpRequest> getAllRequests() {
        return repository.findAll();
    }

    public ContactHelpRequest getRequestById(Long id) {
        return repository.findById(id).orElse(null);
    }

    public ContactHelpRequest saveRequest(ContactHelpRequest request) {
        return repository.save(request);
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

    public Page<ContactHelpRequest> getRequestsByStatus(String status, Pageable pageable) {
        return repository.findByStatus(status, pageable);
    }

    public List<ContactHelpRequest> getRequestsByStatus(String status) {
        return repository.findByStatus(status);
    }

    public List<ContactHelpRequest> getRequestsByEmail(String email) {
        return repository.findByEmailIgnoreCaseOrderByCreatedAtDesc(email);
    }
}
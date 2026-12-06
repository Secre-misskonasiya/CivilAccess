package com.example.demo.services;

import com.example.demo.model.BarangayIncome;
import com.example.demo.model.BarangayIncome.IncomeType;
import com.example.demo.model.BarangayIncome.DocumentType;
import com.example.demo.model.DocumentRequest;
import com.example.demo.repository.DocumentRequestRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class DocumentRequestService {

    private final DocumentRequestRepository repository;

    @Autowired
    private BarangayIncomeService barangayIncomeService;

    public DocumentRequestService(DocumentRequestRepository repository) {
        this.repository = repository;
    }

    // ── Auto-income helper ────────────────────────────────────────────────────
    /**
     * Called whenever a document request is marked READY.
     * Records a ₱30 DOCUMENT_FEE income entry linked to the requester and document type.
     */
    private void recordDocumentFeeIncome(DocumentRequest doc) {
        try {
            BarangayIncome income = new BarangayIncome();
            income.setIncomeDate(LocalDate.now());
            income.setIncomeType(IncomeType.DOCUMENT_FEE);
            income.setAmount(30.0);

            String sourceName = (doc.getFullName() != null && !doc.getFullName().isBlank())
                ? doc.getFullName()
                : "Unknown Requester";
            income.setSourceName(sourceName);

            String docTypeStr = (doc.getDocumentType() != null && !doc.getDocumentType().isBlank())
                ? doc.getDocumentType().trim().toUpperCase().replace(" ", "_")
                : "";
            DocumentType documentType;
            try {
                documentType = DocumentType.valueOf(docTypeStr);
            } catch (IllegalArgumentException ex) {
                documentType = DocumentType.OTHER;
            }
            income.setDocumentType(documentType);

            barangayIncomeService.createIncome(income);
        } catch (Exception e) {
            System.err.println("[DocumentRequestService] Failed to record document fee income: " + e.getMessage());
        }
    }

    public List<DocumentRequest> getByStatus(String status) {
        return repository.findByStatusOrderByIdDesc(status);
    }

    public List<DocumentRequest> getByStatuses(Collection<String> statuses) {
        return repository.findByStatusInOrderByIdDesc(statuses);
    }

    public Map<String, Integer> countAllByStatus() {
        Map<String, Integer> counts = new HashMap<>();
        for (Object[] row : repository.countGroupedByStatus()) {
            if (row[0] != null && row[1] != null) {
                counts.put(row[0].toString(), ((Number) row[1]).intValue());
            }
        }
        return counts;
    }

    public List<DocumentRequest> searchRequests(String query) {
        return repository.findByFullNameContainingIgnoreCaseOrDocumentTypeContainingIgnoreCase(query, query);
    }

    @Transactional
    public DocumentRequest updateStatus(Long id, String newStatus, String processedBy) {
        DocumentRequest request = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Request not found: " + id));

        String previousStatus = request.getStatus();
        request.setStatus(newStatus);

        if (processedBy != null && !processedBy.isBlank()) {
            request.setProcessedBy(processedBy);
            request.setDateProcessed(OffsetDateTime.now());
        }

        DocumentRequest saved = repository.save(request);

        // Auto-record ₱30 document fee income only on first transition to READY
        boolean alreadyCredited = "READY".equalsIgnoreCase(previousStatus)
                || "RESOLVED".equalsIgnoreCase(previousStatus);
        if ("READY".equalsIgnoreCase(newStatus) && !alreadyCredited) {
            recordDocumentFeeIncome(saved);
        }

        return saved;
    }

    @Transactional
    public DocumentRequest updateReadiedDocument(Long id, String readiedDocumentUrl, String processedBy) {
        DocumentRequest request = repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Request not found: " + id));

        String previousStatus = request.getStatus();
        request.setReadiedDocumentUrl(readiedDocumentUrl);
        request.setStatus("READY");

        if (processedBy != null && !processedBy.isBlank()) {
            request.setProcessedBy(processedBy);
            request.setDateProcessed(OffsetDateTime.now());
        }

        DocumentRequest saved = repository.save(request);

        // Auto-record ₱30 document fee income only if not already READY/RESOLVED
        boolean alreadyCredited = "READY".equalsIgnoreCase(previousStatus)
                || "RESOLVED".equalsIgnoreCase(previousStatus);
        if (!alreadyCredited) {
            recordDocumentFeeIncome(saved);
        }

        return saved;
    }

    public void archiveRequest(Long id, String processedBy) {
        updateStatus(id, "RESOLVED", processedBy);
    }

    public long countPending() {
        return repository.countByStatusNotIn(List.of("RESOLVED", "ARCHIVED"));
    }

        
    public long countThisMonth() {
        return repository.countThisMonth();
    }
    

    public DocumentRequest getById(Long id) {
        return repository.findById(id)
            .orElseThrow(() -> new RuntimeException("Request not found: " + id));
    }

    public DocumentRequestRepository getRepository() {
        return repository;
    }
}
package com.example.demo.services;

import com.example.demo.model.ContactMessage;
import com.example.demo.repository.ContactMessageRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ContactMessageService {

    @Autowired
    private ContactMessageRepository repository;

    /**
     * Save a new message (sent by admin or resident).
     */
    public ContactMessage saveMessage(Long requestId, String message, String senderType, String senderName) {
        ContactMessage msg = new ContactMessage();
        msg.setRequestId(requestId);
        msg.setMessage(message);
        msg.setSenderType(senderType);
        msg.setSenderName(senderName);
        return repository.save(msg);
    }

    /**
     * Get all messages for a contact help request, oldest first.
     * Used by polling on both web and mobile.
     */
    public List<ContactMessage> getMessagesByRequestId(Long requestId) {
        return repository.findByRequestIdOrderByCreatedAtAsc(requestId);
    }

    /**
     * Batch-fetch the latest RESIDENT message timestamp for a set of request IDs in one query.
     */
    public Map<Long, LocalDateTime> getLatestResidentMessageTimes(Collection<Long> requestIds) {
        if (requestIds == null || requestIds.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, LocalDateTime> latestMap = new HashMap<>();
        for (Object[] row : repository.findLatestResidentMessageTimes(requestIds)) {
            if (row[0] != null && row[1] != null) {
                latestMap.put(((Number) row[0]).longValue(), (LocalDateTime) row[1]);
            }
        }
        return latestMap;
    }

    public boolean hasResidentMessageAfter(Long requestId, LocalDateTime after) {
        if (requestId == null || after == null) return false;
        return repository.existsByRequestIdAndSenderTypeAndCreatedAtAfter(requestId, "RESIDENT", after);
    }
}

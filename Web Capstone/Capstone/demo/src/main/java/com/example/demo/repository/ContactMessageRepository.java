package com.example.demo.repository;

import com.example.demo.model.ContactMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface ContactMessageRepository extends JpaRepository<ContactMessage, Long> {
    // Fetch all messages for a given contact help request, ordered oldest first
    List<ContactMessage> findByRequestIdOrderByCreatedAtAsc(Long requestId);

    @Query("SELECT m.requestId, MAX(m.createdAt) FROM ContactMessage m " +
           "WHERE m.requestId IN :requestIds AND m.senderType = 'RESIDENT' GROUP BY m.requestId")
    List<Object[]> findLatestResidentMessageTimes(@Param("requestIds") Collection<Long> requestIds);

    boolean existsByRequestIdAndSenderTypeAndCreatedAtAfter(Long requestId, String senderType, LocalDateTime after);
}

package com.example.demo.repository;

import com.example.demo.model.EmergencyAlerts;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.UUID;

@Repository
public interface EmergencyAlertRepository extends JpaRepository<EmergencyAlerts, UUID> {

    List<EmergencyAlerts> findByArchivedFalseOrderByDateCreatedDesc();

    @Query("SELECT a.archived, COUNT(a) FROM EmergencyAlerts a GROUP BY a.archived")
    List<Object[]> countGroupedByArchived();
}
package com.example.demo.repository;

import com.example.demo.model.SafetyReports;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface SafetyReportRepository extends JpaRepository<SafetyReports, Long> {

    @Query("SELECT s.status, COUNT(s) FROM SafetyReports s GROUP BY s.status")
    List<Object[]> countGroupedByStatus();

    @Query("SELECT COALESCE(s.type, 'General'), COUNT(s) FROM SafetyReports s " +
           "WHERE UPPER(TRIM(COALESCE(s.status, ''))) NOT IN ('REJECTED', 'CANCELLED') " +
           "GROUP BY s.type ORDER BY COUNT(s) DESC")
    List<Object[]> countActiveGroupedByType();

    @Query("SELECT s.id, s.title, s.location, s.type, s.priority, s.reporterName, " +
           "s.dateSubmitted, s.timeSubmitted, s.status, s.handledByName, s.dateHandled, s.resolvedBy, s.userId " +
           "FROM SafetyReports s")
    List<Object[]> findAllSummariesWithoutImage();

    @Query("SELECT s.id, s.title, s.location, s.type, s.priority, s.status, " +
           "s.reporterName, s.dateSubmitted, s.description, s.latitude, s.longitude " +
           "FROM SafetyReports s WHERE s.latitude IS NOT NULL AND s.longitude IS NOT NULL")
    List<Object[]> findMapPointsWithoutImage();

    @Query("SELECT s.id, s.title FROM SafetyReports s " +
           "WHERE s.id > :lastId AND UPPER(s.status) = 'INCOMING' " +
           "ORDER BY s.dateSubmitted DESC, s.id DESC")
    List<Object[]> findNewIncomingSummariesAfter(@Param("lastId") Long lastId);

    List<SafetyReports> findByUserIdOrderByDateSubmittedDescIdDesc(UUID userId);

    @Query("SELECT s FROM SafetyReports s " +
           "WHERE UPPER(TRIM(COALESCE(s.status, ''))) IN ('VERIFIED', 'RESOLVED', 'ARCHIVED_RESOLVED') " +
           "   OR (:residentId IS NOT NULL AND s.userId = :residentId " +
           "       AND UPPER(TRIM(COALESCE(s.status, ''))) IN ('INCOMING', 'APPROVED', 'IN_PROGRESS')) " +
           "ORDER BY s.dateSubmitted DESC, s.id DESC")
    List<SafetyReports> findVisibleToResident(@Param("residentId") UUID residentId);
}
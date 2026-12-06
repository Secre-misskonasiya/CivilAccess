package com.example.demo.repository;

import com.example.demo.model.Announcements;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface AnnouncementsRepository extends JpaRepository<Announcements, Long> {
    Optional<Announcements> findTopByOrderByDatePostedDesc();
    Optional<Announcements> findTopByStatusNotIgnoreCaseOrderByDatePostedDesc(String status);
    long countByStatusNotIgnoreCase(String status);

    @Query("SELECT a.id, a.title, a.content, a.createdBy, a.priority, a.status, a.datePosted FROM Announcements a")
    List<Object[]> findAllSummariesWithoutImage();

    @Query("SELECT a FROM Announcements a " +
           "WHERE a.status IS NULL OR UPPER(a.status) <> 'ARCHIVED' " +
           "ORDER BY CASE WHEN UPPER(COALESCE(a.priority, '')) = 'HIGH' THEN 0 ELSE 1 END, a.datePosted DESC")
    List<Announcements> findTopActiveOrderByPriorityAndDate(Pageable pageable);

    @Query("SELECT a.title FROM Announcements a " +
           "WHERE a.status IS NULL OR UPPER(a.status) <> 'ARCHIVED' " +
           "ORDER BY CASE WHEN UPPER(COALESCE(a.priority, '')) = 'HIGH' THEN 0 ELSE 1 END, a.datePosted DESC")
    List<String> findLatestActiveTitles(Pageable pageable);

    @Query("SELECT a.id, a.title, a.content, a.createdBy, a.priority, a.status, a.datePosted, " +
           "CASE WHEN a.image LIKE 'http%' THEN a.image " +
           "     WHEN a.image IS NOT NULL AND a.image <> '' THEN 'MEDIA' " +
           "     ELSE NULL END " +
           "FROM Announcements a " +
           "WHERE a.status IS NULL OR UPPER(a.status) <> 'ARCHIVED' " +
           "ORDER BY CASE WHEN UPPER(COALESCE(a.priority, '')) = 'HIGH' THEN 0 ELSE 1 END, a.datePosted DESC")
    List<Object[]> findActiveForResidentFeed();
}
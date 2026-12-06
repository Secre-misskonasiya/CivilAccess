package com.example.demo.repository;

import com.example.demo.model.SosReports;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SosReportsRepository extends JpaRepository<SosReports, Long> {
    long countByDateReportedAfter(LocalDateTime date);
    long countByStatus(String status);
    Page<SosReports> findByStatus(String status, Pageable pageable);
    List<SosReports> findByStatusOrderByDateReportedDescIdDesc(String status);

    @Query("SELECT s.status, COUNT(s) FROM SosReports s GROUP BY s.status")
    List<Object[]> countGroupedByStatus();
}
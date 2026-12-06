package com.example.demo.repository;

import com.example.demo.model.ProgramCalendar;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface ProgramCalendarRepository extends JpaRepository<ProgramCalendar, Long> {
    
    List<ProgramCalendar> findByProgramId(Long programId);

    List<ProgramCalendar> findByEventDateBetweenOrderByEventDateAscStartTimeAsc(LocalDate startDate, LocalDate endDate);

    long countByEventDateGreaterThanEqual(LocalDate date);

    long countByEventDateBetween(LocalDate startDate, LocalDate endDate);

    @Query("SELECT COUNT(p), COALESCE(MAX(p.id), 0) FROM ProgramCalendar p")
    List<Object[]> getPollSummary();
}
package com.example.demo.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.demo.model.ResidentUser;

public interface ResidentUserRepository extends JpaRepository<ResidentUser, UUID> {

    Optional<ResidentUser> findByResidentId(String residentId);

    @Query("SELECT MAX(r.residentId) FROM ResidentUser r WHERE r.residentId LIKE :yearPrefix%")
    String findMaxResidentIdByYear(@Param("yearPrefix") String yearPrefix);

    @Query("SELECT r.residentId FROM ResidentUser r WHERE r.residentId LIKE :yearPrefix%")
    List<String> findResidentIdsByYearPrefix(@Param("yearPrefix") String yearPrefix);

    Optional<ResidentUser> findByEmail(String email);

    Optional<ResidentUser> findByEmailIgnoreCase(String email);

    @Query("SELECT COUNT(r) FROM ResidentUser r WHERE r.status IS NULL OR r.status != 'DEACTIVATED'")
    long countActiveResidents();

    @Query("SELECT COUNT(r) FROM ResidentUser r " +
           "WHERE UPPER(COALESCE(r.account_status, '')) = 'UNVERIFIED' " +
           "AND UPPER(COALESCE(r.status, '')) <> 'ARCHIVED'")
    long countUnverifiedActiveResidents();

    @Query("SELECT r FROM ResidentUser r ORDER BY r.residentId DESC")
    List<ResidentUser> findAllSortedByNewest();

    @Query("SELECT r FROM ResidentUser r WHERE r.status = :status ORDER BY r.residentId DESC")
    List<ResidentUser> findByStatusSorted(@Param("status") String status);
}
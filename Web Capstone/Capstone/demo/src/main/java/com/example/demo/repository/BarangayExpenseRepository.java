package com.example.demo.repository;

import com.example.demo.model.BarangayExpense;
import com.example.demo.model.BarangayExpense.ExpenseType;
import com.example.demo.model.BarangayExpense.FundSource;
import com.example.demo.model.BarangayExpense.ExpenseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface BarangayExpenseRepository extends JpaRepository<BarangayExpense, Long> {

    // Find by expense type
    List<BarangayExpense> findByExpenseType(ExpenseType expenseType);

    // Find by fund source
    List<BarangayExpense> findByFundSource(FundSource fundSource);

    // Find by status (PENDING or APPROVED)
    List<BarangayExpense> findByStatus(ExpenseStatus status);

    // Find by date range
    List<BarangayExpense> findByExpenseDateBetween(LocalDate startDate, LocalDate endDate);

    // Find by program ID
    List<BarangayExpense> findByProgramId(Long programId);

    // Find by created by
    List<BarangayExpense> findByCreatedBy(Long createdBy);

    // Find pending expenses that need approval (ordered by date) — excludes archived
    List<BarangayExpense> findByStatusOrderByExpenseDateDesc(ExpenseStatus status);

    // Find pending expenses excluding archived ones (used for the approval queue)
    @Query("SELECT be FROM BarangayExpense be WHERE be.status = :status AND (be.archived = false OR be.archived IS NULL) ORDER BY be.expenseDate DESC")
    List<BarangayExpense> findActiveByStatusOrderByExpenseDateDesc(@Param("status") ExpenseStatus status);

    // Get total expenses by date range (APPROVED, non-archived only)
    @Query("SELECT COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.expenseDate BETWEEN :startDate AND :endDate AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL)")
    Double getTotalExpensesByDateRange(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    // Get total expenses grouped by type (APPROVED, non-archived only)
    @Query("SELECT be.expenseType, COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.expenseDate BETWEEN :startDate AND :endDate AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL) " +
           "GROUP BY be.expenseType")
    List<Object[]> getExpenseSummaryByType(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    // Get total expenses grouped by fund source (APPROVED, non-archived only)
    @Query("SELECT be.fundSource, COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.expenseDate BETWEEN :startDate AND :endDate AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL) " +
           "GROUP BY be.fundSource")
    List<Object[]> getExpenseSummaryByFundSource(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    // Get monthly expenses for chart (APPROVED, non-archived only, PostgreSQL to_char)
    @Query("SELECT FUNCTION('to_char', be.expenseDate, 'YYYY-MM') as month, COALESCE(SUM(be.amount), 0) " +
           "FROM BarangayExpense be WHERE be.expenseDate BETWEEN :startDate AND :endDate AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL) " +
           "GROUP BY FUNCTION('to_char', be.expenseDate, 'YYYY-MM') ORDER BY month")
    List<Object[]> getMonthlyExpenses(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    // Get total expenses per program (APPROVED, non-archived only)
    @Query("SELECT be.programId, COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.programId IS NOT NULL AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL) " +
           "GROUP BY be.programId")
    List<Object[]> getExpensesPerProgram();

    // Get total pending expenses (not yet approved, non-archived only)
    @Query("SELECT COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.status = 'PENDING' AND (be.archived = false OR be.archived IS NULL)")
    Double getTotalPendingExpenses();

    // Get today's total expenses (APPROVED, non-archived only)
    @Query("SELECT COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE be.expenseDate = CURRENT_DATE AND be.status = 'APPROVED' " +
           "AND (be.archived = false OR be.archived IS NULL)")
    Double getTodayTotalExpenses();

    // Get current month expenses (APPROVED, non-archived only)
    @Query("SELECT COALESCE(SUM(be.amount), 0) FROM BarangayExpense be " +
           "WHERE YEAR(be.expenseDate) = YEAR(CURRENT_DATE) AND MONTH(be.expenseDate) = MONTH(CURRENT_DATE) " +
           "AND be.status = 'APPROVED' AND (be.archived = false OR be.archived IS NULL)")
    Double getCurrentMonthExpenses();

    // Update expense status
    @Modifying
    @Transactional
    @Query("UPDATE BarangayExpense be SET be.status = :status WHERE be.id = :id")
    int updateExpenseStatus(@Param("id") Long id, @Param("status") ExpenseStatus status);

    // Get expenses pending approval older than a given timestamp (non-archived only)
    @Query("SELECT be FROM BarangayExpense be WHERE be.status = 'PENDING' " +
           "AND (be.archived = false OR be.archived IS NULL) AND be.createdAt <= :cutoff")
    List<BarangayExpense> findPendingExpensesOlderThan(@Param("cutoff") LocalDateTime cutoff);

    default List<BarangayExpense> findPendingExpensesOlderThan(LocalDate date) {
        return findPendingExpensesOlderThan(date.atTime(23, 59, 59));
    }

    // ── Archive queries ──────────────────────────────────────────────────────

    // All archived expense records
    List<BarangayExpense> findByArchivedTrue();

    // All active (non-archived) expense records
    List<BarangayExpense> findByArchivedFalseOrArchivedIsNull();
}
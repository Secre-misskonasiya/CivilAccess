package com.example.demo.services;

import com.example.demo.model.ProgramBudget;
import com.example.demo.model.ProgramBudget.BudgetStatus;
import com.example.demo.repository.BarangayExpenseRepository;
import com.example.demo.repository.BarangayIncomeRepository;
import com.example.demo.repository.BudgetAdjustmentLogRepository;
import com.example.demo.repository.ProgramBudgetRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ProgramBudgetService {

    /** Hard ceiling for any manually entered/adjusted budget amount (keeps budgets below ₱1,000,000). */
    public static final double MAX_BUDGET_AMOUNT = 999_999.99;

    /** Throws IllegalArgumentException when a manual budget amount is missing, negative, or above the cap. */
    public static void assertWithinBudgetLimit(Double amount) {
        if (amount == null || amount.isNaN() || amount.isInfinite() || amount < 0) {
            throw new IllegalArgumentException("Invalid budget amount.");
        }
        if (amount > MAX_BUDGET_AMOUNT) {
            throw new IllegalArgumentException("Budget cannot exceed ₱"
                    + String.format("%,.2f", MAX_BUDGET_AMOUNT) + ".");
        }
    }

    @Autowired
    private ProgramBudgetRepository repository;

    @Autowired
    private BarangayExpenseRepository expenseRepository;

    @Autowired
    private BarangayIncomeRepository incomeRepository;

    @Autowired
    private BudgetAdjustmentLogRepository budgetAdjustmentLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private static final double EPSILON = 1e-6;

    public static void assertPositiveAmount(Double amount, String fieldLabel) {
        if (amount == null || amount.isNaN() || amount.isInfinite() || amount <= 0) {
            throw new IllegalArgumentException((fieldLabel != null ? fieldLabel : "Amount") + " must be greater than ₱0.00.");
        }
    }

    public static String formatInsufficientBudgetMessage(double available, double requested) {
        return String.format(
                "Insufficient budget. Available balance is ₱%,.2f; cannot deduct ₱%,.2f.",
                Math.max(0.0, available),
                requested
        );
    }

    // ========== EXISTING METHODS (KEPT) ==========

    public ProgramBudget saveBudgetItem(String jsonPart, Long programId) throws Exception {
        ProgramBudget budget = objectMapper.readValue(jsonPart, ProgramBudget.class);
        budget.setProgramId(programId);
        if (budget.getFiscalYear() == null) {
            budget.setFiscalYear(LocalDate.now().getYear());
        }
        return repository.save(budget);
    }

    public ProgramBudget saveManualEntry(ProgramBudget budget) {
        assertWithinBudgetLimit(budget.getAmount());
        if (budget.getProgramId() == null) {
            budget.setProgramId(1L);
        }
        if (budget.getBudgetItem() == null || budget.getBudgetItem().isEmpty()) {
            budget.setBudgetItem("Manual Budget Update");
        }
        if (budget.getActualSpent() == null) {
            budget.setActualSpent(0.0);
        }
        if (budget.getFiscalYear() == null) {
            budget.setFiscalYear(LocalDate.now().getYear());
        }
        return repository.save(budget);
    }

    @Transactional
    public ProgramBudget updateFirstEntry(Double newAmount) {
        assertWithinBudgetLimit(newAmount);
        ProgramBudget record = repository.findTotalBudgetRecord().orElse(null);
        if (record == null) {
            record = new ProgramBudget();
            record.setProgramId(0L);
            record.setBudgetItem("TOTAL_BUDGET");
            record.setActualSpent(0.0);
            record.setFiscalYear(LocalDate.now().getYear());
        }
        double spent = record.getActualSpent() != null ? record.getActualSpent() : 0.0;
        if (newAmount + EPSILON < spent) {
            throw new IllegalArgumentException(String.format(
                    "Total budget (₱%,.2f) cannot be set below already spent expenses (₱%,.2f).",
                    newAmount, spent));
        }
        record.setAmount(newAmount);
        record.setActualSpent(spent);
        record.setRemainingBudget(Math.max(0.0, newAmount - spent));
        refreshStatus(record);
        return repository.save(record);
    }

    public Double getTotalBudget() {
        return repository.findTotalBudgetRecord()
                .map(b -> b.getAmount() != null ? b.getAmount() : 0.0)
                .orElseGet(() -> {
                    Double sum = repository.getProgramItemsTotalBudget();
                    return sum != null ? sum : 0.0;
                });
    }

    public Double getTotalRemainingBudget() {
        return repository.findTotalBudgetRecord()
                .map(b -> {
                    if (b.getRemainingBudget() != null) return b.getRemainingBudget();
                    double amt = b.getAmount() != null ? b.getAmount() : 0.0;
                    double spent = b.getActualSpent() != null ? b.getActualSpent() : 0.0;
                    return amt - spent;
                })
                .orElseGet(() -> {
                    Double sum = repository.getProgramItemsTotalRemainingBudget();
                    return sum != null ? sum : 0.0;
                });
    }

    public List<ProgramBudget> getAllBudgets() {
        return repository.findAll();
    }

    public List<ProgramBudget> getBudgetsByProgram(Long programId) {
        return repository.findByProgramId(programId);
    }

    public void deleteBudget(Long id) {
        repository.deleteById(id);
    }

    public ProgramBudget getBudgetItemById(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new RuntimeException("Budget item not found with id: " + id));
    }

    @Transactional
    public ProgramBudget updateBudgetItem(Long id, ProgramBudget updatedItem) {
        assertWithinBudgetLimit(updatedItem.getAmount());
        ProgramBudget existing = getBudgetItemById(id);
        double amount = updatedItem.getAmount() != null ? updatedItem.getAmount() : 0.0;
        double spent = existing.getActualSpent() != null ? existing.getActualSpent() : 0.0;
        if (amount + EPSILON < spent) {
            throw new IllegalArgumentException(String.format(
                    "Budget amount (₱%,.2f) cannot be reduced below already spent expenses (₱%,.2f).",
                    amount, spent));
        }
        existing.setBudgetItem(updatedItem.getBudgetItem());
        existing.setAmount(amount);
        if (updatedItem.getFiscalYear() != null) {
            existing.setFiscalYear(updatedItem.getFiscalYear());
        }
        existing.setActualSpent(spent);
        existing.setRemainingBudget(Math.max(0.0, amount - spent));
        refreshStatus(existing);
        return repository.save(existing);
    }

    public List<ProgramBudget> getCurrentYearBudget() {
        return repository.findByFiscalYear(LocalDate.now().getYear());
    }

    public Map<String, Object> getCompleteBudgetSummary() {
        Map<String, Object> summary = new HashMap<>();
        Double actualSpent = repository.findTotalBudgetRecord()
                .map(b -> b.getActualSpent() != null ? b.getActualSpent() : 0.0)
                .orElseGet(() -> {
                    Double sum = repository.getProgramItemsTotalActualSpent();
                    return sum != null ? sum : 0.0;
                });
        summary.put("totalAllocated", getTotalBudget());
        summary.put("totalActualSpent", actualSpent);
        summary.put("totalRemaining", getTotalRemainingBudget());
        return summary;
    }

    // ========== INCOME ↔ BUDGET INTEGRATION ==========

    /**
     * Called when a new income record is saved.
     * Increases the TOTAL_BUDGET amount so the available fund pool grows.
     * If no TOTAL_BUDGET record exists yet, one is created automatically.
     */
    @Transactional
    public void applyIncomeToBudget(Double incomeAmount) {
        if (incomeAmount == null || incomeAmount <= 0) return;

        ProgramBudget record = repository.findTotalBudgetRecord().orElse(null);

        if (record == null) {
            record = new ProgramBudget();
            record.setProgramId(0L);
            record.setBudgetItem("TOTAL_BUDGET");
            record.setAmount(0.0);
            record.setActualSpent(0.0);
            record.setFiscalYear(LocalDate.now().getYear());
        }

        double currentAmount = record.getAmount() != null ? record.getAmount() : 0.0;
        double currentSpent = record.getActualSpent() != null ? record.getActualSpent() : 0.0;
        record.setAmount(currentAmount + incomeAmount);
        record.setActualSpent(currentSpent);
        record.setRemainingBudget(record.getAmount() - currentSpent);
        refreshStatus(record);
        repository.save(record);
    }

    /**
     * Called when an income record is deleted.
     * Reverses the addition from the TOTAL_BUDGET amount.
     */
    @Transactional
    public void reverseIncomeFromBudget(Double incomeAmount) {
        if (incomeAmount == null || incomeAmount <= 0) return;

        ProgramBudget record = repository.findTotalBudgetRecord().orElse(null);
        if (record == null) {
            throw new IllegalArgumentException("Cannot remove this income record because it would result in a negative budget.");
        }
        double currentAmount = record.getAmount() != null ? record.getAmount() : 0.0;
        double currentSpent = record.getActualSpent() != null ? record.getActualSpent() : 0.0;
        double available = currentAmount - currentSpent;
        if (available - incomeAmount < -EPSILON || currentAmount - incomeAmount < currentSpent - EPSILON) {
            throw new IllegalArgumentException("Cannot remove this income record because it would result in a negative budget.");
        }
        double newAmount = Math.max(0.0, currentAmount - incomeAmount);
        record.setAmount(newAmount);
        record.setActualSpent(currentSpent);
        record.setRemainingBudget(Math.max(0.0, newAmount - currentSpent));
        refreshStatus(record);
        repository.save(record);
    }

    // ========== EXPENSE ↔ BUDGET INTEGRATION ==========

    /**
     * Called when an expense is APPROVED.
     * Increases actualSpent on the TOTAL_BUDGET record, reducing remainingBudget.
     * Enforces a hard floor so TOTAL_BUDGET can never go below 0.00.
     */
    @Transactional
    public void applyExpenseToBudget(Long programId, Double expenseAmount) {
        assertPositiveAmount(expenseAmount, "Expense amount");

        ProgramBudget record = repository.findTotalBudgetRecord().orElse(null);
        double available = getTotalRemainingBudget();
        if (record == null || available - expenseAmount < -EPSILON) {
            throw new IllegalArgumentException(formatInsufficientBudgetMessage(available, expenseAmount));
        }

        double currentAmount = record.getAmount() != null ? record.getAmount() : 0.0;
        double currentSpent = record.getActualSpent() != null ? record.getActualSpent() : 0.0;
        double currentAvailable = currentAmount - currentSpent;
        if (currentAvailable - expenseAmount < -EPSILON) {
            throw new IllegalArgumentException(formatInsufficientBudgetMessage(currentAvailable, expenseAmount));
        }
        double newSpent = currentSpent + expenseAmount;
        record.setActualSpent(newSpent);
        record.setRemainingBudget(Math.max(0.0, currentAmount - newSpent));
        refreshStatus(record);
        repository.save(record);
    }

    /**
     * Transactional localhost-only reset: clears all expenses & income,
     * resets TOTAL_BUDGET to 0.00, and clamps any negative program budget rows to 0.00.
     */
    @Transactional
    public void resetAllFinanceData() {
        expenseRepository.deleteAllInBatch();
        incomeRepository.deleteAllInBatch();
        budgetAdjustmentLogRepository.deleteAllInBatch();

        List<ProgramBudget> allBudgets = repository.findAll();
        ProgramBudget totalRow = null;
        int currentYear = LocalDate.now().getYear();

        for (ProgramBudget pb : allBudgets) {
            if (Long.valueOf(0L).equals(pb.getProgramId()) || "TOTAL_BUDGET".equals(pb.getBudgetItem())) {
                totalRow = pb;
            } else {
                boolean changed = false;
                double amt = pb.getAmount() != null ? pb.getAmount() : 0.0;
                if (amt < 0) {
                    amt = 0.0;
                    pb.setAmount(0.0);
                    changed = true;
                }
                if (pb.getActualSpent() == null || pb.getActualSpent() != 0.0) {
                    pb.setActualSpent(0.0);
                    changed = true;
                }
                double rem = pb.getRemainingBudget() != null ? pb.getRemainingBudget() : amt;
                if (rem < 0 || rem != amt) {
                    pb.setRemainingBudget(Math.max(0.0, amt));
                    changed = true;
                }
                if (changed) {
                    refreshStatus(pb);
                    repository.save(pb);
                }
            }
        }

        if (totalRow == null) {
            totalRow = new ProgramBudget();
            totalRow.setProgramId(0L);
            totalRow.setBudgetItem("TOTAL_BUDGET");
        }
        totalRow.setAmount(0.0);
        totalRow.setActualSpent(0.0);
        totalRow.setRemainingBudget(0.0);
        totalRow.setBudgetStatus(BudgetStatus.ON_TRACK);
        totalRow.setFiscalYear(currentYear);
        repository.save(totalRow);
    }

    /**
     * Called when an approved expense is deleted or rejected back to PENDING.
     * Reverses the actualSpent deduction on the TOTAL_BUDGET record.
     */
    @Transactional
    public void reverseExpenseFromBudget(Long programId, Double expenseAmount) {
        if (expenseAmount == null || expenseAmount <= 0) return;

        repository.findTotalBudgetRecord().ifPresent(record -> {
            double currentAmount = record.getAmount() != null ? record.getAmount() : 0.0;
            double currentSpent = record.getActualSpent() != null ? record.getActualSpent() : 0.0;
            double newSpent = Math.max(0, currentSpent - expenseAmount);
            record.setActualSpent(newSpent);
            record.setRemainingBudget(currentAmount - newSpent);
            refreshStatus(record);
            repository.save(record);
        });
    }

    // ---- private helper ----
    private void refreshStatus(ProgramBudget item) {
        double amount = item.getAmount() != null ? item.getAmount() : 0.0;
        double spent = item.getActualSpent() != null ? item.getActualSpent() : 0.0;
        if (spent > amount) {
            item.setBudgetStatus(BudgetStatus.OVER_BUDGET);
        } else if (spent < amount) {
            item.setBudgetStatus(BudgetStatus.UNDER_BUDGET);
        } else {
            item.setBudgetStatus(BudgetStatus.ON_TRACK);
        }
    }
}
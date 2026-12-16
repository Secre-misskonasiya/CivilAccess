package com.example.demo.controller;

import java.security.Principal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.example.demo.model.AdminUser;
import com.example.demo.model.BarangayExpense;
import com.example.demo.model.BarangayIncome;
import com.example.demo.model.BudgetAdjustmentLog;
import com.example.demo.model.ProgramBudget;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.AdminUserServices;
import com.example.demo.services.BarangayExpenseService;
import com.example.demo.services.BarangayIncomeService;
import com.example.demo.services.BudgetAdjustmentLogService;
import com.example.demo.services.ProgramBudgetService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

@Controller
@RequestMapping("/finance")
public class FinancialController {

    @Autowired
    private AdminUserServices adminUserService;

    @Autowired
    private BarangayIncomeService incomeService;

    @Autowired
    private BarangayExpenseService expenseService;

    @Autowired
    private ProgramBudgetService budgetService;

    @Autowired
    private BudgetAdjustmentLogService budgetAdjustmentLogService;

    @Autowired
    private ActivityLogService activityLogService;

    @Autowired
    @Qualifier("dashboardQueryExecutor")
    private Executor queryExecutor;

    private boolean isLocalhostRequest(HttpServletRequest request) {
        if (request == null) return false;
        String serverName = request.getServerName();
        if (serverName == null) return false;
        String host = serverName.trim().toLowerCase();
        boolean localServer = "localhost".equals(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host)
                || "0:0:0:0:0:0:0:1".equals(host);
        if (!localServer) return false;

        // Guard against reverse-proxied production hosts forwarding to localhost
        String forwardedHost = request.getHeader("X-Forwarded-Host");
        if (forwardedHost != null && !forwardedHost.isBlank()) {
            String fHost = forwardedHost.split(",")[0].trim().toLowerCase();
            if (fHost.contains(":") && !fHost.startsWith("[")) {
                fHost = fHost.substring(0, fHost.indexOf(':'));
            }
            if (!("localhost".equals(fHost) || "127.0.0.1".equals(fHost) || "[::1]".equals(fHost))) {
                return false;
            }
        }
        return true;
    }

    // ========== HELPER METHODS ==========

    private LocalDate getAllTimeStartDate() {
        return LocalDate.of(2020, 1, 1);
    }

    private LocalDate validateDate(LocalDate date) {
        if (date == null) {
            return LocalDate.now();
        }
        if (date.getYear() < 1900 || date.getYear() > 2100) {
            System.err.println("WARNING: Invalid date detected: " + date + " - Replacing with current date");
            return LocalDate.now();
        }
        return date;
    }

    private boolean isFutureDate(LocalDate date) {
        return date != null && date.isAfter(LocalDate.now());
    }

    private String generateNextOrNumber() {
        try {
            int currentYear = LocalDate.now().getYear();
            List<BarangayIncome> allIncome = incomeService.getAllIncome();
            int maxNumber = 0;
            for (BarangayIncome inc : allIncome) {
                String or = inc.getOrNumber();
                if (or != null) {
                    String digits = or.replaceAll(".*?(\\d{1,10})$", "$1");
                    try {
                        int num = Integer.parseInt(digits);
                        if (num > maxNumber) maxNumber = num;
                    } catch (NumberFormatException ignored) {}
                }
            }
            return String.format("OR-%d-%05d", currentYear, maxNumber + 1);
        } catch (Exception e) {
            return "OR-" + LocalDate.now().getYear() + "-" + System.currentTimeMillis();
        }
    }

    // ========== MAIN PAGE ==========

    @GetMapping
    public String financePage(Model model, Principal principal, HttpSession session, HttpServletRequest request) {
        AdminUser admin = (principal != null) ? adminUserService.getAdminByEmail(principal.getName()) : null;
        if (isCaptain(principal)) return "redirect:/home";
        model.addAttribute("isLocalhost", isLocalhostRequest(request));
        String role = "GUEST";
        String username = "User";
        Long adminId = 0L;

        if (admin != null) {
            role = admin.getRole() != null ? admin.getRole() : "GUEST";
            username = admin.getName() != null ? admin.getName() : admin.getUsername();
            adminId = admin.getId() != null ? admin.getId() : 0L;
        }

        model.addAttribute("currentAdminNumericId", adminId);
        model.addAttribute("currentrole", role);
        model.addAttribute("currentUser", username);

        LocalDate today = LocalDate.now();
        LocalDate startDate = today.withDayOfMonth(1);
        LocalDate endDate = today;
        LocalDate allTimeStart = getAllTimeStartDate();
        LocalDate allTimeEnd = today;

        // Execute just 4 parallel DB queries instead of 21 sequential round-trips (~2.1s -> ~150ms)
        CompletableFuture<List<BarangayIncome>> allIncomeFuture = CompletableFuture.supplyAsync(() -> {
            try { return incomeService.getAllIncome(); } catch (Exception e) { return Collections.emptyList(); }
        }, queryExecutor);
        CompletableFuture<List<BarangayExpense>> allExpenseFuture = CompletableFuture.supplyAsync(() -> {
            try { return expenseService.getAllExpenses(); } catch (Exception e) { return Collections.emptyList(); }
        }, queryExecutor);
        CompletableFuture<List<ProgramBudget>> allBudgetFuture = CompletableFuture.supplyAsync(() -> {
            try { return budgetService.getAllBudgets(); } catch (Exception e) { return Collections.emptyList(); }
        }, queryExecutor);
        CompletableFuture<List<BudgetAdjustmentLog>> logsFuture = CompletableFuture.supplyAsync(
                this::getBudgetLogs, queryExecutor);

        CompletableFuture.allOf(allIncomeFuture, allExpenseFuture, allBudgetFuture, logsFuture).join();

        List<BarangayIncome> allIncome = allIncomeFuture.join();
        List<BarangayExpense> allExpenses = allExpenseFuture.join();
        List<ProgramBudget> budgetList = allBudgetFuture.join();
        List<BudgetAdjustmentLog> budgetLogs = logsFuture.join();

        List<BarangayIncome> activeIncome = new ArrayList<>();
        List<BarangayIncome> archivedIncome = new ArrayList<>();
        double monthIncome = 0.0;
        double todayIncome = 0.0;
        double documentFeeIncome = 0.0;
        double rentalIncome = 0.0;
        double totalIncomeAll = 0.0;
        Map<String, Double> incomeByType = new HashMap<>();

        for (BarangayIncome inc : allIncome) {
            if (Boolean.TRUE.equals(inc.getArchived())) {
                archivedIncome.add(inc);
                continue;
            }
            activeIncome.add(inc);
            double amt = inc.getAmount() != null ? inc.getAmount() : 0.0;
            LocalDate d = inc.getIncomeDate();
            if (d != null) {
                if (d.equals(today)) {
                    todayIncome += amt;
                }
                if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                    monthIncome += amt;
                    if (inc.getIncomeType() == BarangayIncome.IncomeType.DOCUMENT_FEE) {
                        documentFeeIncome += amt;
                    } else if (inc.getIncomeType() == BarangayIncome.IncomeType.RENTAL) {
                        rentalIncome += amt;
                    }
                    if (inc.getIncomeType() != null) {
                        incomeByType.merge(inc.getIncomeType().getDisplayName(), amt, Double::sum);
                    }
                }
                if (!d.isBefore(allTimeStart) && !d.isAfter(allTimeEnd)) {
                    totalIncomeAll += amt;
                }
            }
        }
        activeIncome.sort(Comparator.comparing(BarangayIncome::getIncomeDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(BarangayIncome::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        archivedIncome.sort(Comparator.comparing(BarangayIncome::getArchivedAt, Comparator.nullsLast(Comparator.reverseOrder())));

        List<BarangayExpense> activeExpenses = new ArrayList<>();
        List<BarangayExpense> archivedExpenses = new ArrayList<>();
        List<BarangayExpense> pendingExpenses = new ArrayList<>();
        double monthExpenses = 0.0;
        double todayExpenses = 0.0;
        double totalExpensesAll = 0.0;
        Map<String, Double> expenseByType = new HashMap<>();

        for (BarangayExpense exp : allExpenses) {
            if (Boolean.TRUE.equals(exp.getArchived())) {
                archivedExpenses.add(exp);
                continue;
            }
            activeExpenses.add(exp);
            if (exp.getStatus() == BarangayExpense.ExpenseStatus.PENDING) {
                pendingExpenses.add(exp);
            } else if (exp.getStatus() == BarangayExpense.ExpenseStatus.APPROVED) {
                double amt = exp.getAmount() != null ? exp.getAmount() : 0.0;
                LocalDate d = exp.getExpenseDate();
                if (d != null) {
                    if (d.equals(today)) {
                        todayExpenses += amt;
                    }
                    if (!d.isBefore(startDate) && !d.isAfter(endDate)) {
                        monthExpenses += amt;
                        if (exp.getExpenseType() != null) {
                            expenseByType.merge(exp.getExpenseType().getDisplayName(), amt, Double::sum);
                        }
                    }
                    if (!d.isBefore(allTimeStart) && !d.isAfter(allTimeEnd)) {
                        totalExpensesAll += amt;
                    }
                }
            }
        }
        activeExpenses.sort(Comparator.comparing(BarangayExpense::getExpenseDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(BarangayExpense::getId, Comparator.nullsLast(Comparator.reverseOrder())));
        pendingExpenses.sort(Comparator.comparing(BarangayExpense::getExpenseDate, Comparator.nullsLast(Comparator.reverseOrder())));
        archivedExpenses.sort(Comparator.comparing(BarangayExpense::getArchivedAt, Comparator.nullsLast(Comparator.reverseOrder())));

        // Derive totalBudget and remainingBudget matching ProgramBudgetService logic
        ProgramBudget totalBudgetRow = null;
        double fallbackTotal = 0.0;
        double fallbackRemaining = 0.0;
        for (ProgramBudget b : budgetList) {
            if (Long.valueOf(0L).equals(b.getProgramId()) || "TOTAL_BUDGET".equals(b.getBudgetItem())) {
                totalBudgetRow = b;
            } else {
                double amt = b.getAmount() != null ? b.getAmount() : 0.0;
                double spent = b.getActualSpent() != null ? b.getActualSpent() : 0.0;
                fallbackTotal += amt;
                fallbackRemaining += (b.getRemainingBudget() != null ? b.getRemainingBudget() : (amt - spent));
            }
        }
        double totalBudget;
        double remainingBudget;
        if (totalBudgetRow != null) {
            double amt = totalBudgetRow.getAmount() != null ? totalBudgetRow.getAmount() : 0.0;
            double spent = totalBudgetRow.getActualSpent() != null ? totalBudgetRow.getActualSpent() : 0.0;
            totalBudget = amt;
            remainingBudget = totalBudgetRow.getRemainingBudget() != null ? totalBudgetRow.getRemainingBudget() : (amt - spent);
        } else {
            totalBudget = fallbackTotal;
            remainingBudget = fallbackRemaining;
        }

        model.addAttribute("monthIncome", monthIncome);
        model.addAttribute("todayIncome", todayIncome);
        model.addAttribute("monthExpenses", monthExpenses);
        model.addAttribute("todayExpenses", todayExpenses);
        model.addAttribute("netSavings", monthIncome - monthExpenses);
        model.addAttribute("totalBudget", totalBudget);
        model.addAttribute("remainingBudget", remainingBudget);
        model.addAttribute("documentFeeIncome", documentFeeIncome);
        model.addAttribute("rentalIncome", rentalIncome);

        model.addAttribute("incomeByType",  incomeByType);
        model.addAttribute("expenseByType", expenseByType);

        model.addAttribute("incomeList",         activeIncome);
        model.addAttribute("expenseList",        activeExpenses);
        model.addAttribute("pendingExpensesList", pendingExpenses);
        model.addAttribute("budgetList",         budgetList);

        model.addAttribute("archivedIncomeList",   archivedIncome);
        model.addAttribute("archivedExpenseList",  archivedExpenses);

        model.addAttribute("totalIncomeAll",   totalIncomeAll);
        model.addAttribute("totalExpensesAll", totalExpensesAll);

        model.addAttribute("budgetLogs", budgetLogs);

        return "Finance";
    }

    // ========== SAFE GETTER METHODS ==========

    private Double getMonthIncome() {
        try { return incomeService.getCurrentMonthIncome(); } catch (Exception e) { return 0.0; }
    }
    private Double getTodayIncome() {
        try { return incomeService.getTodayIncome(); } catch (Exception e) { return 0.0; }
    }
    private Double getTodayExpenses() {
        try { return expenseService.getTodayExpenses(); } catch (Exception e) { return 0.0; }
    }
    private Double getTotalBudget() {
        try { return budgetService.getTotalBudget(); } catch (Exception e) { return 0.0; }
    }
    private Double getTotalRemainingBudget() {
        try { return budgetService.getTotalRemainingBudget(); } catch (Exception e) { return 0.0; }
    }
    private Double getTotalExpensesThisMonth(LocalDate start, LocalDate end) {
        try { return expenseService.getTotalExpenses(start, end); } catch (Exception e) { return 0.0; }
    }
    private Double getDocumentFeeIncome(LocalDate start, LocalDate end) {
        try { return incomeService.getTotalDocumentFeeIncome(start, end); } catch (Exception e) { return 0.0; }
    }
    private Double getRentalIncome(LocalDate start, LocalDate end) {
        try { return incomeService.getTotalRentalIncome(start, end); } catch (Exception e) { return 0.0; }
    }
    private Map<String, Double> getIncomeByType(LocalDate start, LocalDate end) {
        try {
            Map<String, Double> r = incomeService.getIncomeSummary(start, end);
            return r != null ? r : Collections.emptyMap();
        } catch (Exception e) { return Collections.emptyMap(); }
    }
    private Map<String, Double> getExpenseByType(LocalDate start, LocalDate end) {
        try {
            Map<String, Double> r = expenseService.getExpenseSummaryByType(start, end);
            return r != null ? r : Collections.emptyMap();
        } catch (Exception e) { return Collections.emptyMap(); }
    }
    private List<BarangayIncome>  getIncomeList()         { try { return incomeService.getActiveIncome(); }         catch (Exception e) { return Collections.emptyList(); } }
    private List<BarangayExpense> getExpenseList()        { try { return expenseService.getActiveExpenses(); }       catch (Exception e) { return Collections.emptyList(); } }
    private List<BarangayExpense> getPendingExpensesList(){ try { return expenseService.getPendingExpenses(); }  catch (Exception e) { return Collections.emptyList(); } }
    private List<ProgramBudget>   getBudgetList()         { try { return budgetService.getAllBudgets(); }         catch (Exception e) { return Collections.emptyList(); } }
    private List<BarangayIncome>  getArchivedIncomeList()   { try { return incomeService.getArchivedIncome(); }   catch (Exception e) { return Collections.emptyList(); } }
    private List<BarangayExpense> getArchivedExpenseList()  { try { return expenseService.getArchivedExpenses(); } catch (Exception e) { return Collections.emptyList(); } }
    private Double getTotalIncomeAll(LocalDate s, LocalDate e)   { try { return incomeService.getTotalIncome(s, e); }   catch (Exception ex) { return 0.0; } }
    private Double getTotalExpensesAll(LocalDate s, LocalDate e) { try { return expenseService.getTotalExpenses(s, e); } catch (Exception ex) { return 0.0; } }
    private List<BudgetAdjustmentLog> getBudgetLogs() {
        try { return budgetAdjustmentLogService.getRecentLogs(); } catch (Exception e) { return Collections.emptyList(); }
    }

    // ========== INCOME MANAGEMENT ==========

    @PostMapping("/income/save")
    public String saveIncome(@ModelAttribute BarangayIncome income,
                             BindingResult bindingResult,
                             Principal principal,
                             RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to record income.");
            return "redirect:/finance#income";
        }
        if (bindingResult != null && bindingResult.hasFieldErrors("amount")) {
            redirectAttributes.addFlashAttribute("error", "Please enter a valid positive income amount.");
            return "redirect:/finance#income";
        }
        try {
            if (isFutureDate(income.getIncomeDate())) {
                redirectAttributes.addFlashAttribute("error", "Income date cannot be in the future.");
                return "redirect:/finance#income";
            }

            income.setIncomeDate(validateDate(income.getIncomeDate()));

            if (income.getAmount() == null || income.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Amount must be greater than 0");
                return "redirect:/finance#income";
            }
            if (income.getSourceName() == null || income.getSourceName().trim().isEmpty()) {
                redirectAttributes.addFlashAttribute("error", "Source name is required");
                return "redirect:/finance#income";
            }

            income.setOrNumber(generateNextOrNumber());

            // createIncome automatically calls applyIncomeToBudget — budget grows here.
            incomeService.createIncome(income);
            redirectAttributes.addFlashAttribute("success",
                "Income recorded successfully! OR #: " + income.getOrNumber());
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error saving income: " + e.getMessage());
        }
        return "redirect:/finance#income";
    }

    @PostMapping("/income/update")
    public String updateIncome(@ModelAttribute BarangayIncome income,
                               BindingResult bindingResult,
                               Principal principal,
                               RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to update income.");
            return "redirect:/finance#income";
        }
        if (bindingResult != null && bindingResult.hasFieldErrors("amount")) {
            redirectAttributes.addFlashAttribute("error", "Please enter a valid positive income amount.");
            return "redirect:/finance#income";
        }
        try {

            if (isFutureDate(income.getIncomeDate())) {
                redirectAttributes.addFlashAttribute("error", "Income date cannot be in the future.");
                return "redirect:/finance#income";
            }

            income.setIncomeDate(validateDate(income.getIncomeDate()));

            if (income.getAmount() == null || income.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Amount must be greater than 0");
                return "redirect:/finance#income";
            }
            // updateIncome handles budget rebalancing internally.
            incomeService.updateIncome(income.getId(), income);
            redirectAttributes.addFlashAttribute("success", "Income updated successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error updating income: " + e.getMessage());
        }
        return "redirect:/finance#income";
    }

    @GetMapping("/income/delete/{id}")
    public String deleteIncome(@PathVariable Long id, Principal principal, RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to delete income.");
            return "redirect:/finance#income";
        }
        try {
            // deleteIncome reverses the amount from the budget pool automatically.
            incomeService.deleteIncome(id);
            redirectAttributes.addFlashAttribute("success", "Income deleted successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error deleting income: " + e.getMessage());
        }
        return "redirect:/finance#income";
    }

    // ========== EXPENSE MANAGEMENT ==========

    @PostMapping("/expenses/save")
    public String saveExpense(@ModelAttribute BarangayExpense expense,
                              BindingResult bindingResult,
                              Principal principal,
                              RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to record expenses.");
            return "redirect:/finance#expenses";
        }
        if (bindingResult != null && bindingResult.hasFieldErrors("amount")) {
            redirectAttributes.addFlashAttribute("error", "Please enter a valid positive expense amount.");
            return "redirect:/finance#expenses";
        }
        try {

            if (isFutureDate(expense.getExpenseDate())) {
                redirectAttributes.addFlashAttribute("error", "Expense date cannot be in the future.");
                return "redirect:/finance#expenses";
            }

            expense.setExpenseDate(validateDate(expense.getExpenseDate()));

            if (expense.getAmount() == null || expense.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Amount must be greater than 0");
                return "redirect:/finance#expenses";
            }
            if (expense.getDescription() == null || expense.getDescription().trim().isEmpty()) {
                redirectAttributes.addFlashAttribute("error", "Description is required");
                return "redirect:/finance#expenses";
            }
            expenseService.createExpense(expense);
            redirectAttributes.addFlashAttribute("success", "Expense recorded successfully! Status: PENDING");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error saving expense: " + e.getMessage());
        }
        return "redirect:/finance#expenses";
    }

    @PostMapping("/expenses/update")
    public String updateExpense(@ModelAttribute BarangayExpense expense,
                                BindingResult bindingResult,
                                Principal principal,
                                RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to update expenses.");
            return "redirect:/finance#expenses";
        }
        if (bindingResult != null && bindingResult.hasFieldErrors("amount")) {
            redirectAttributes.addFlashAttribute("error", "Please enter a valid positive expense amount.");
            return "redirect:/finance#expenses";
        }
        try {

            if (isFutureDate(expense.getExpenseDate())) {
                redirectAttributes.addFlashAttribute("error", "Expense date cannot be in the future.");
                return "redirect:/finance#expenses";
            }

            expense.setExpenseDate(validateDate(expense.getExpenseDate()));

            if (expense.getAmount() == null || expense.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Amount must be greater than 0");
                return "redirect:/finance#expenses";
            }
            // updateExpense rebalances budget if already APPROVED.
            expenseService.updateExpense(expense.getId(), expense);
            redirectAttributes.addFlashAttribute("success", "Expense updated successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error updating expense: " + e.getMessage());
        }
        return "redirect:/finance#expenses";
    }

    @GetMapping("/expenses/delete/{id}")
    public String deleteExpense(@PathVariable Long id, Principal principal, RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to delete expenses.");
            return "redirect:/finance#expenses";
        }
        try {
            // deleteExpense reverses budget if expense was APPROVED.
            expenseService.deleteExpense(id);
            redirectAttributes.addFlashAttribute("success", "Expense deleted successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error deleting expense: " + e.getMessage());
        }
        return "redirect:/finance#expenses";
    }

    /**
     * Approve an expense.
     * Approver ID is always derived from the authenticated Principal (never trusted from query params).
     */
    @GetMapping("/expenses/approve/{id}")
    public String approveExpense(@PathVariable Long id,
                                 @RequestParam(required = false) Long approvedBy,
                                 Principal principal,
                                 RedirectAttributes redirectAttributes) {
        AdminUser approver = getFinanceManager(principal);
        if (approver == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to approve expenses.");
            return "redirect:/finance#expenses";
        }
        try {
            expenseService.approveExpense(id, approver.getId());
            redirectAttributes.addFlashAttribute("success",
                "Expense approved! Budget has been updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error approving expense: " + e.getMessage());
        }
        return "redirect:/finance#expenses";
    }

    // ========== ROLE HELPERS ==========

    private AdminUser getActiveAdmin(Principal principal) {
        if (principal == null) return null;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        if (admin == null || "Archived".equalsIgnoreCase(admin.getEmpstatus())) return null;
        return admin;
    }

    private AdminUser getFinanceManager(Principal principal) {
        AdminUser admin = getActiveAdmin(principal);
        if (admin == null || admin.getRole() == null) return null;
        String role = admin.getRole().toUpperCase();
        if (!java.util.Set.of("ADMIN", "TREASURER", "SECRETARY", "SECRETARIAT STAFF").contains(role)) {
            return null;
        }
        return admin;
    }

    private boolean isAdmin(Principal principal) {
        AdminUser admin = getActiveAdmin(principal);
        return admin != null && "ADMIN".equalsIgnoreCase(admin.getRole());
    }
    private boolean isCaptain(Principal principal) {
        if (principal == null) return false;
        AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
        return admin != null && "BARANGAY-CAPTAIN".equalsIgnoreCase(admin.getRole());
    }

    @GetMapping("/income/archive/{id}")
    public String archiveIncome(@PathVariable Long id,
                                Principal principal,
                                RedirectAttributes redirectAttributes) {
        if (!isAdmin(principal)) {
            redirectAttributes.addFlashAttribute("error", "Only an Admin can archive records.");
            return "redirect:/finance#income";
        }
        try {
            AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
            incomeService.archiveIncome(id, admin.getId());
            redirectAttributes.addFlashAttribute("success", "Income record archived successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error archiving income: " + e.getMessage());
        }
        return "redirect:/finance#income";
    }

    @GetMapping("/income/unarchive/{id}")
    public String unarchiveIncome(@PathVariable Long id,
                                  Principal principal,
                                  RedirectAttributes redirectAttributes) {
        if (!isAdmin(principal)) {
            redirectAttributes.addFlashAttribute("error", "Only an Admin can restore archived records.");
            return "redirect:/finance#archive";
        }
        try {
            incomeService.unarchiveIncome(id);
            redirectAttributes.addFlashAttribute("success", "Income record restored successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error restoring income: " + e.getMessage());
        }
        return "redirect:/finance#archive";
    }

    @GetMapping("/expenses/archive/{id}")
    public String archiveExpense(@PathVariable Long id,
                                 Principal principal,
                                 RedirectAttributes redirectAttributes) {
        if (!isAdmin(principal)) {
            redirectAttributes.addFlashAttribute("error", "Only an Admin can archive records.");
            return "redirect:/finance#expenses";
        }
        try {
            AdminUser admin = adminUserService.getAdminByEmail(principal.getName());
            expenseService.archiveExpense(id, admin.getId());
            System.out.println("User Role:"+admin.getRole());
            redirectAttributes.addFlashAttribute("success", "Expense record archived successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error archiving expense: " + e.getMessage());
        }
        return "redirect:/finance#expenses";
    }

    @GetMapping("/expenses/unarchive/{id}")
    public String unarchiveExpense(@PathVariable Long id,
                                   Principal principal,
                                   RedirectAttributes redirectAttributes) {
        if (!isAdmin(principal)) {
            redirectAttributes.addFlashAttribute("error", "Only an Admin can restore archived records.");
            return "redirect:/finance#archive";
        }
        try {
            expenseService.unarchiveExpense(id);
            redirectAttributes.addFlashAttribute("success", "Expense record restored successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error restoring expense: " + e.getMessage());
        }
        return "redirect:/finance#archive";
    }

    // ========== BUDGET MANAGEMENT ==========

    @PostMapping("/budget/save")
    public String saveBudget(@ModelAttribute ProgramBudget budget,
                             Principal principal,
                             RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to manage budgets.");
            return "redirect:/finance#budget";
        }
        try {
            if (budget.getAmount() == null || budget.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Budget amount must be greater than 0");
                return "redirect:/finance#budget";
            }
            if (budget.getBudgetItem() == null || budget.getBudgetItem().trim().isEmpty()) {
                redirectAttributes.addFlashAttribute("error", "Budget item name is required");
                return "redirect:/finance#budget";
            }
            budgetService.saveManualEntry(budget);
            redirectAttributes.addFlashAttribute("success", "Budget item saved successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error saving budget: " + e.getMessage());
        }
        return "redirect:/finance#budget";
    }

    @PostMapping("/budget/update")
    public String updateBudget(@ModelAttribute ProgramBudget budget,
                               Principal principal,
                               RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to update budgets.");
            return "redirect:/finance#budget";
        }
        try {
            if (budget.getAmount() == null || budget.getAmount() <= 0) {
                redirectAttributes.addFlashAttribute("error", "Budget amount must be greater than 0");
                return "redirect:/finance#budget";
            }
            budgetService.updateBudgetItem(budget.getId(), budget);
            redirectAttributes.addFlashAttribute("success", "Budget updated successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error updating budget: " + e.getMessage());
        }
        return "redirect:/finance#budget";
    }

    @GetMapping("/budget/delete/{id}")
    public String deleteBudget(@PathVariable Long id, Principal principal, RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to delete budgets.");
            return "redirect:/finance#budget";
        }
        try {
            budgetService.deleteBudget(id);
            redirectAttributes.addFlashAttribute("success", "Budget deleted successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error deleting budget: " + e.getMessage());
        }
        return "redirect:/finance#budget";
    }

    // ========== BUDGET TOTAL UPDATE ==========

    @PostMapping("/budget/update-total")
    public String updateTotalBudget(@RequestParam Double amount,
                                    @RequestParam Double adjustmentAmount,
                                    @RequestParam String adjustmentType,
                                    @RequestParam String reason,
                                    Principal principal,
                                    RedirectAttributes redirectAttributes) {
        if (getFinanceManager(principal) == null) {
            redirectAttributes.addFlashAttribute("error", "Insufficient permissions to adjust the total budget.");
            return "redirect:/finance#budget";
        }
        try {
            if (amount == null || amount < 0) {
                redirectAttributes.addFlashAttribute("error", "Invalid budget amount.");
                return "redirect:/finance#budget";
            }
            if (adjustmentAmount == null || adjustmentAmount <= 0
                    || adjustmentAmount > ProgramBudgetService.MAX_BUDGET_AMOUNT) {
                redirectAttributes.addFlashAttribute("error", "A single budget adjustment must be between ₱0.01 and ₱"
                        + String.format("%,.2f", ProgramBudgetService.MAX_BUDGET_AMOUNT) + ".");
                return "redirect:/finance#budget";
            }
            if (amount > ProgramBudgetService.MAX_BUDGET_AMOUNT) {
                redirectAttributes.addFlashAttribute("error", "Total budget cannot exceed ₱"
                        + String.format("%,.2f", ProgramBudgetService.MAX_BUDGET_AMOUNT) + ".");
                return "redirect:/finance#budget";
            }
            if (reason == null || reason.trim().isEmpty()) {
                redirectAttributes.addFlashAttribute("error", "A reason is required for budget adjustments.");
                return "redirect:/finance#budget";
            }

            List<ProgramBudget> all = budgetService.getAllBudgets();
            ProgramBudget totalBudgetRecord = all.stream()
                .filter(b -> "TOTAL_BUDGET".equals(b.getBudgetItem()))
                .findFirst()
                .orElse(null);

            if (totalBudgetRecord != null) {
                totalBudgetRecord.setAmount(amount);
                budgetService.updateBudgetItem(totalBudgetRecord.getId(), totalBudgetRecord);
            } else {
                ProgramBudget newBudget = new ProgramBudget();
                newBudget.setProgramId(0L);
                newBudget.setBudgetItem("TOTAL_BUDGET");
                newBudget.setAmount(amount);
                budgetService.saveManualEntry(newBudget);
            }

            AdminUser admin = (principal != null) ? adminUserService.getAdminByEmail(principal.getName()) : null;
            BudgetAdjustmentLog.AdjustmentType type = "increase".equalsIgnoreCase(adjustmentType)
                ? BudgetAdjustmentLog.AdjustmentType.INCREASE
                : BudgetAdjustmentLog.AdjustmentType.DECREASE;

            budgetAdjustmentLogService.logAdjustment(
                type,
                adjustmentAmount,
                reason.trim(),
                admin != null ? admin.getId() : 0L,
                admin != null ? (admin.getName() != null ? admin.getName() : admin.getUsername()) : "Unknown"
            );

            redirectAttributes.addFlashAttribute("success", "Budget updated successfully!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error updating budget: " + e.getMessage());
        }
        return "redirect:/finance#budget";
    }

    // ========== CSV EXPORT ENDPOINTS ==========

    @GetMapping("/export/income")
    public void exportIncomeCsv(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            Principal principal,
            jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {

        if (getFinanceManager(principal) == null) {
            response.sendError(jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN, "Insufficient permissions");
            return;
        }

        startDate = validateDate(startDate);
        endDate   = validateDate(endDate);

        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
            "attachment; filename=\"income_" + startDate + "_to_" + endDate + ".csv\"");

        java.io.PrintWriter writer = response.getWriter();
        writer.println("Date,OR Number,Source / Payer,Type,Amount");

        try {
            List<BarangayIncome> list = incomeService.getIncomeByDateRange(startDate, endDate);
            for (BarangayIncome inc : list) {
                if (Boolean.TRUE.equals(inc.getArchived())) continue;
                String date   = inc.getIncomeDate()  != null ? inc.getIncomeDate().toString()         : "";
                String or     = inc.getOrNumber()    != null ? inc.getOrNumber()                      : "";
                String source = inc.getSourceName()  != null ? "\"" + inc.getSourceName().replace("\"","\"\"") + "\"" : "";
                String type   = inc.getIncomeType()  != null ? inc.getIncomeType().toString()         : "";
                String amount = inc.getAmount()      != null ? String.format("%.2f", inc.getAmount()) : "0.00";
                writer.println(date + "," + or + "," + source + "," + type + "," + amount);
            }
        } catch (Exception e) {
            writer.println("Error generating report: " + e.getMessage());
        }
        writer.flush();
    }

    @GetMapping("/export/expenses")
    public void exportExpensesCsv(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            Principal principal,
            jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {

        if (getFinanceManager(principal) == null) {
            response.sendError(jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN, "Insufficient permissions");
            return;
        }

        startDate = validateDate(startDate);
        endDate   = validateDate(endDate);

        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
            "attachment; filename=\"expenses_" + startDate + "_to_" + endDate + ".csv\"");

        java.io.PrintWriter writer = response.getWriter();
        writer.println("Date,Description,Type,Fund Source,Payee,Receipt #,Amount,Status");

        try {
            List<BarangayExpense> list = expenseService.getExpensesByDateRange(startDate, endDate);
            for (BarangayExpense exp : list) {
                if (Boolean.TRUE.equals(exp.getArchived())) continue;
                String date    = exp.getExpenseDate()   != null ? exp.getExpenseDate().toString()           : "";
                String desc    = exp.getDescription()   != null ? "\"" + exp.getDescription().replace("\"","\"\"") + "\"" : "";
                String type    = exp.getExpenseType()   != null ? exp.getExpenseType().toString()           : "";
                String fund    = exp.getFundSource()    != null ? exp.getFundSource().toString()            : "";
                String payee   = exp.getPayee()         != null ? "\"" + exp.getPayee().replace("\"","\"\"") + "\"" : "";
                String receipt = exp.getReceiptNumber() != null ? exp.getReceiptNumber()                    : "";
                String amount  = exp.getAmount()        != null ? String.format("%.2f", exp.getAmount())    : "0.00";
                String status  = exp.getStatus()        != null ? exp.getStatus().toString()                : "";
                writer.println(date + "," + desc + "," + type + "," + fund + "," + payee + "," + receipt + "," + amount + "," + status);
            }
        } catch (Exception e) {
            writer.println("Error generating report: " + e.getMessage());
        }
        writer.flush();
    }

    // ========== PDF DATA API ENDPOINT ==========

    @GetMapping("/reports/pdf-data")
    @ResponseBody
    public Map<String, Object> getReportPdfData(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            Principal principal) {

        Map<String, Object> response = new HashMap<>();
        if (getFinanceManager(principal) == null) {
            response.put("success", false);
            response.put("error", "Insufficient permissions");
            return response;
        }

        try {
            startDate = validateDate(startDate);
            endDate   = validateDate(endDate);
            if (startDate.isAfter(endDate)) {
                LocalDate temp = startDate; startDate = endDate; endDate = temp;
            }

            final LocalDate finalStart = startDate;
            final LocalDate finalEnd   = endDate;
            CompletableFuture<List<BarangayIncome>> incFuture = CompletableFuture.supplyAsync(
                    () -> incomeService.getIncomeByDateRange(finalStart, finalEnd).stream()
                            .filter(i -> !Boolean.TRUE.equals(i.getArchived()))
                            .toList(), queryExecutor);
            CompletableFuture<List<BarangayExpense>> expFuture = CompletableFuture.supplyAsync(
                    () -> expenseService.getExpensesByDateRange(finalStart, finalEnd).stream()
                            .filter(e -> !Boolean.TRUE.equals(e.getArchived()))
                            .toList(), queryExecutor);
            CompletableFuture<List<ProgramBudget>> budFuture = CompletableFuture.supplyAsync(
                    budgetService::getAllBudgets, queryExecutor);

            CompletableFuture.allOf(incFuture, expFuture, budFuture).join();

            List<BarangayIncome>  incomeList  = incFuture.join();
            List<BarangayExpense> expenseList = expFuture.join();
            List<ProgramBudget>   budgetList  = budFuture.join();

            double totalIncome = incomeList.stream()
                    .mapToDouble(i -> i.getAmount() != null ? i.getAmount() : 0.0).sum();
            double totalExpenses = expenseList.stream()
                    .filter(e -> e.getStatus() == BarangayExpense.ExpenseStatus.APPROVED)
                    .mapToDouble(e -> e.getAmount() != null ? e.getAmount() : 0.0).sum();

            ProgramBudget totalBudgetRow = budgetList.stream()
                    .filter(b -> Long.valueOf(0L).equals(b.getProgramId()) || "TOTAL_BUDGET".equals(b.getBudgetItem()))
                    .findFirst().orElse(null);
            double totalBudget;
            double remaining;
            if (totalBudgetRow != null) {
                double amt = totalBudgetRow.getAmount() != null ? totalBudgetRow.getAmount() : 0.0;
                double spent = totalBudgetRow.getActualSpent() != null ? totalBudgetRow.getActualSpent() : 0.0;
                totalBudget = amt;
                remaining = totalBudgetRow.getRemainingBudget() != null ? totalBudgetRow.getRemainingBudget() : (amt - spent);
            } else {
                totalBudget = budgetList.stream().mapToDouble(b -> b.getAmount() != null ? b.getAmount() : 0.0).sum();
                remaining = budgetList.stream().mapToDouble(b -> {
                    double amt = b.getAmount() != null ? b.getAmount() : 0.0;
                    double spent = b.getActualSpent() != null ? b.getActualSpent() : 0.0;
                    return b.getRemainingBudget() != null ? b.getRemainingBudget() : (amt - spent);
                }).sum();
            }

            List<Map<String, Object>> incomeData = new ArrayList<>();
            for (BarangayIncome inc : incomeList) {
                Map<String, Object> item = new HashMap<>();
                item.put("incomeDate",  inc.getIncomeDate()  != null ? inc.getIncomeDate().toString()  : "");
                item.put("orNumber",    inc.getOrNumber()    != null ? inc.getOrNumber()               : "N/A");
                item.put("sourceName",  inc.getSourceName()  != null ? inc.getSourceName()             : "");
                item.put("incomeType",  inc.getIncomeType()  != null ? inc.getIncomeType().toString()  : "DOCUMENT_FEE");
                item.put("amount",      inc.getAmount()      != null ? inc.getAmount()                 : 0);
                incomeData.add(item);
            }

            List<Map<String, Object>> expenseData = new ArrayList<>();
            for (BarangayExpense exp : expenseList) {
                Map<String, Object> item = new HashMap<>();
                item.put("expenseDate",  exp.getExpenseDate()  != null ? exp.getExpenseDate().toString()  : "");
                item.put("description",  exp.getDescription()  != null ? exp.getDescription()             : "");
                item.put("expenseType",  exp.getExpenseType()  != null ? exp.getExpenseType().toString()  : "OTHER");
                item.put("amount",       exp.getAmount()       != null ? exp.getAmount()                  : 0);
                item.put("status",       exp.getStatus()       != null ? exp.getStatus().toString()       : "PENDING");
                expenseData.add(item);
            }

            List<Map<String, Object>> budgetData = new ArrayList<>();
            for (ProgramBudget bud : budgetList) {
                Map<String, Object> item = new HashMap<>();
                item.put("programId",       bud.getProgramId()       != null ? bud.getProgramId()       : 0);
                item.put("budgetItem",      bud.getBudgetItem()      != null ? bud.getBudgetItem()      : "");
                item.put("amount",          bud.getAmount()          != null ? bud.getAmount()          : 0);
                item.put("actualSpent",     bud.getActualSpent()     != null ? bud.getActualSpent()     : 0);
                item.put("remainingBudget", bud.getRemainingBudget() != null ? bud.getRemainingBudget() : 0);
                budgetData.add(item);
            }

            response.put("success",         true);
            response.put("startDate",        startDate.toString());
            response.put("endDate",          endDate.toString());
            response.put("totalIncome",      totalIncome);
            response.put("totalExpenses",    totalExpenses);
            response.put("totalBudget",      totalBudget);
            response.put("remainingBudget",  remaining);
            response.put("netSavings",       totalIncome - totalExpenses);
            response.put("incomeList",       incomeData);
            response.put("expenseList",      expenseData);
            response.put("budgetList",       budgetData);

        } catch (Exception e) {
            e.printStackTrace();
            response.put("success", false);
            response.put("error",   e.getMessage());
        }

        return response;
    }

    // ========== LOCALHOST-ONLY FINANCE RESET ==========

    @PostMapping("/reset")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> resetFinanceData(
            Principal principal,
            HttpServletRequest request) {
        Map<String, Object> body = new HashMap<>();

        if (!isLocalhostRequest(request)) {
            body.put("success", false);
            body.put("error", "Reset Finance Data is restricted to localhost only.");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }

        AdminUser actor = getActiveAdmin(principal);
        if (actor == null || actor.getRole() == null
                || !java.util.Set.of("ADMIN", "TREASURER").contains(actor.getRole().trim().toUpperCase())) {
            body.put("success", false);
            body.put("error", "Only an active Admin or Treasurer can reset finance data.");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }

        try {
            budgetService.resetAllFinanceData();
            String actorName = actor.getName() != null && !actor.getName().isBlank()
                    ? actor.getName()
                    : (actor.getUsername() != null ? actor.getUsername() : actor.getEmail());
            try {
                activityLogService.log(
                        actorName,
                        actor.getRole(),
                        "RESET_FINANCE_DATA",
                        "Finance",
                        "Reset all income and expense records and set total budget to ₱0.00 (localhost)",
                        request.getRemoteAddr(),
                        "SUCCESS"
                );
            } catch (Exception logErr) {
                System.err.println("Warning: could not write finance reset activity log: " + logErr.getMessage());
            }
            body.put("success", true);
            body.put("message", "Finance data has been reset to ₱0.00.");
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            body.put("success", false);
            body.put("error", "Failed to reset finance data: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
        }
    }
}
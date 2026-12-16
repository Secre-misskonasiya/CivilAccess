package com.example.demo;

import com.example.demo.model.AdminUser;
import com.example.demo.model.ResidentUser;
import com.example.demo.repository.AdminUserRepository;
import com.example.demo.repository.BarangayExpenseRepository;
import com.example.demo.repository.BarangayIncomeRepository;
import com.example.demo.repository.ProgramBudgetRepository;
import com.example.demo.repository.ReservationRepository;
import com.example.demo.repository.ResidentUserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(locations = "file:src/main/application.properties")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FeatureVerificationTests {

    @Autowired private MockMvc mockMvc;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private ResidentUserRepository residentUserRepository;
    @Autowired private BarangayIncomeRepository incomeRepository;
    @Autowired private BarangayExpenseRepository expenseRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private ProgramBudgetRepository programBudgetRepository;

    private AdminUser activeAdmin;
    private AdminUser nonAdminStaff;
    private ResidentUser activeResident;

    @BeforeAll
    void loadReadOnlyTestPrincipals() {
        List<AdminUser> allAdmins = adminUserRepository.findAll();
        activeAdmin = allAdmins.stream()
                .filter(a -> "ADMIN".equalsIgnoreCase(a.getRole())
                        && !"Archived".equalsIgnoreCase(a.getEmpstatus())
                        && a.getEmail() != null)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No active ADMIN found in DB"));

        nonAdminStaff = allAdmins.stream()
                .filter(a -> !"ADMIN".equalsIgnoreCase(a.getRole())
                        && !"Archived".equalsIgnoreCase(a.getEmpstatus())
                        && a.getEmail() != null)
                .findFirst()
                .orElse(null);

        List<ResidentUser> allResidents = residentUserRepository.findAll();
        activeResident = allResidents.stream()
                .filter(r -> !"Archived".equalsIgnoreCase(r.getStatus())
                        && r.getEmail() != null
                        && "VERIFIED".equalsIgnoreCase(r.getAccount_status()))
                .findFirst()
                .orElseGet(() -> allResidents.stream()
                        .filter(r -> !"Archived".equalsIgnoreCase(r.getStatus()) && r.getEmail() != null)
                        .findFirst()
                        .orElse(null));
    }

    private MockHttpSession adminSession(AdminUser user) {
        MockHttpSession session = new MockHttpSession();
        String role = user.getRole() != null ? user.getRole().toUpperCase() : "ADMIN";
        var auth = new UsernamePasswordAuthenticationToken(
                user.getEmail(),
                "N/A",
                List.of(new SimpleGrantedAuthority("ROLE_" + role))
        );
        SecurityContext ctx = new SecurityContextImpl(auth);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, ctx);
        return session;
    }

    private MockHttpSession residentSession(ResidentUser r) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("resident", r);
        session.setAttribute("residentId", r.getId().toString());
        String fullName = ((r.getFirstName() != null ? r.getFirstName() : "") + " " +
                (r.getLastName() != null ? r.getLastName() : "")).trim();
        session.setAttribute("residentName", fullName.isEmpty() ? r.getEmail() : fullName);
        session.setAttribute("residentEmail", r.getEmail());
        session.setAttribute("residentFirstName", r.getFirstName());
        session.setAttribute("residentLastName", r.getLastName());
        session.setAttribute("residentMobileNumber", r.getMobileNumber());
        return session;
    }

    @Test
    void testStaticAssetsAndCachingHeaders() throws Exception {
        MvcResult btnCss = mockMvc.perform(get("/css/buttons.css"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(btnCss.getResponse().getContentAsString()).contains("--ca-primary");
        String cacheControl = btnCss.getResponse().getHeader("Cache-Control");
        assertThat(cacheControl).doesNotContain("no-store");

        for (String asset : List.of(
                "/css/sidebar.css", "/css/sidebar2.css", "/css/landing.css",
                "/js/sidebar.js", "/js/notif.js", "/js/sos-global-alert.js")) {
            mockMvc.perform(get(asset)).andExpect(status().isOk());
        }
    }

    @Test
    void testPublicPagesAndButtonsCssIncluded() throws Exception {
        mockMvc.perform(get("/")).andExpect(status().is3xxRedirection());

        for (String path : List.of("/landing-page", "/login", "/resident-login", "/resident/register")) {
            MvcResult res = mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(res.getResponse().getContentAsString())
                    .as("Public page %s should include buttons.css", path)
                    .contains("/css/buttons.css");
        }
    }

    @Test
    void testUnauthenticatedGuards() throws Exception {
        for (String protectedAdmin : List.of(
                "/home", "/account", "/finance", "/Resident-census", "/system-settings",
                "/api/calendar/poll", "/api/dashboard/notifications", "/api/sidebar/counts")) {
            MvcResult res = mockMvc.perform(get(protectedAdmin)).andReturn();
            int code = res.getResponse().getStatus();
            assertThat(code)
                    .as("Unauthenticated %s must redirect or reject (not 200)", protectedAdmin)
                    .isIn(302, 401, 403);
        }

        for (String protectedResident : List.of(
                "/resident/announcements", "/resident/my-requests", "/resident/contact",
                "/resident/emergency-alerts", "/resident/facilities", "/resident/safety-reports")) {
            mockMvc.perform(get(protectedResident)).andExpect(status().is3xxRedirection());
        }

        mockMvc.perform(get("/api/resident/contact-requests")).andExpect(status().isUnauthorized());
    }

    @Test
    void testAllAdminPagesRenderCleanlyWithButtonsCss() throws Exception {
        MockHttpSession session = adminSession(activeAdmin);
        List<String> adminPages = List.of(
                "/home",
                "/account",
                "/Resident-census",
                "/finance",
                "/requests-document",
                "/requests-blotter",
                "/reservations",
                "/rentals",
                "/contact-help",
                "/facilities",
                "/safety-reports",
                "/emergency-alerts",
                "/sos-monitoring",
                "/announcements",
                "/program-calendar",
                "/program-planner",
                "/Activity-logs",
                "/system-settings",
                "/user-profile"
        );

        List<String> failures = new ArrayList<>();
        for (String page : adminPages) {
            try {
                MvcResult res = mockMvc.perform(get(page).session(session)).andReturn();
                int code = res.getResponse().getStatus();
                String body = res.getResponse().getContentAsString();
                if (code != 200) {
                    failures.add(page + " -> HTTP " + code + " (redirect=" + res.getResponse().getRedirectedUrl() + ")");
                } else if (!body.contains("/css/buttons.css")) {
                    failures.add(page + " -> missing /css/buttons.css");
                }
            } catch (Exception ex) {
                failures.add(page + " -> EXCEPTION: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }
        assertThat(failures).as("All 19 admin pages must render 200 with buttons.css").isEmpty();
    }

    @Test
    void testAllAdminApisAndPollEndpoints() throws Exception {
        MockHttpSession session = adminSession(activeAdmin);
        List<String> apis = List.of(
                "/api/dashboard/notifications",
                "/api/dashboard/notifications?countOnly=true",
                "/api/sidebar/counts",
                "/accounts/api/poll",
                "/Activity-logs/api/poll",
                "/announcements/api/poll",
                "/contact-help/api/counts",
                "/contact-help/api/unread-summary",
                "/contact-help/api/incoming-requests",
                "/requests-document/api/poll",
                "/emergency-alerts/api/poll",
                "/facilities/api/poll",
                "/api/calendar/poll",
                "/api/calendar/budget/current",
                "/api/calendar/upcoming?days=7",
                "/api/calendar/month?year=2026&month=12",
                "/rentals/api/counts",
                "/rentals/api/poll?tab=incoming",
                "/reservations/api/counts",
                "/reservations/api/poll",
                "/safety-reports/api/all",
                "/safety-reports/api/poll?lastId=0",
                "/sos-monitoring/api/incoming?lastId=0",
                "/sos-monitoring/api/processing?lastId=0",
                "/finance/reports/pdf-data?startDate=2026-01-01&endDate=2026-12-31",
                "/api/census/demographics"
        );

        List<String> failures = new ArrayList<>();
        for (String api : apis) {
            try {
                MvcResult res = mockMvc.perform(get(api).session(session)).andReturn();
                int code = res.getResponse().getStatus();
                if (code != 200) {
                    failures.add(api + " -> HTTP " + code);
                }
            } catch (Exception ex) {
                failures.add(api + " -> EXCEPTION: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }
        assertThat(failures).as("All 26 admin APIs must return HTTP 200").isEmpty();
    }

    @Test
    void testAllResidentPagesAndApis() throws Exception {
        if (activeResident == null) return;
        MockHttpSession session = residentSession(activeResident);

        List<String> pages = List.of(
                "/resident/announcements",
                "/resident/my-requests",
                "/resident/documents/new",
                "/resident/reservations/new",
                "/resident/rentals/new",
                "/resident/contact",
                "/resident/emergency-alerts",
                "/resident/facilities",
                "/resident/safety-reports"
        );

        List<String> failures = new ArrayList<>();
        for (String page : pages) {
            try {
                MvcResult res = mockMvc.perform(get(page).session(session)).andReturn();
                int code = res.getResponse().getStatus();
                String body = res.getResponse().getContentAsString();
                if (code != 200) {
                    failures.add(page + " -> HTTP " + code + " (redirect=" + res.getResponse().getRedirectedUrl() + ")");
                } else if (!body.contains("/css/buttons.css")) {
                    failures.add(page + " -> missing /css/buttons.css");
                }
            } catch (Exception ex) {
                failures.add(page + " -> EXCEPTION: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }

        // Resident JSON APIs
        for (String api : List.of(
                "/resident/announcements/api/feed",
                "/resident/emergency-alerts/api/feed",
                "/resident/safety-reports/api/feed",
                "/api/resident/contact-requests",
                "/api/resident/me")) {
            try {
                MvcResult res = mockMvc.perform(get(api).session(session)).andReturn();
                int code = res.getResponse().getStatus();
                String body = res.getResponse().getContentAsString();
                if (code != 200) {
                    failures.add(api + " -> HTTP " + code);
                }
                if (api.contains("emergency-alerts") && body.contains("$2a$")) {
                    failures.add(api + " -> LEAKED BCrypt password hash!");
                }
                if (api.contains("announcements") && body.contains("data:image/")) {
                    failures.add(api + " -> still returning raw Base64 image blobs!");
                }
            } catch (Exception ex) {
                failures.add(api + " -> EXCEPTION: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        }

        assertThat(failures).as("All resident pages and APIs must pass").isEmpty();
    }

    @Test
    void testPostgresQueriesAndRbac() throws Exception {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 12, 31);

        // Verify PostgreSQL to_char JPQL & LocalDateTime queries execute without SQL exceptions
        assertThat(incomeRepository.getMonthlyIncome(start, end)).isNotNull();
        assertThat(expenseRepository.getMonthlyExpenses(start, end)).isNotNull();
        assertThat(expenseRepository.findPendingExpensesOlderThan(LocalDateTime.now().minusDays(7))).isNotNull();
        assertThat(reservationRepository.existsConflict("Barangay Covered Court", LocalDate.now().plusYears(5), "09:00", "11:00")).isFalse();
        assertThat(programBudgetRepository.getTotalBudget()).isNotNull();

        // Verify non-ADMIN cannot access ADMIN-only settings endpoints
        if (nonAdminStaff != null) {
            MockHttpSession staffSession = adminSession(nonAdminStaff);
            mockMvc.perform(get("/system-settings").session(staffSession))
                    .andExpect(status().is3xxRedirection());
            mockMvc.perform(post("/api/settings/notifications")
                            .session(staffSession)
                            .contentType("application/json")
                            .content("{\"notif.test\":\"true\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Autowired private com.example.demo.repository.SafetyReportRepository safetyReportRepository;

    @Test
    void testBudgetLimitIsEnforced() throws Exception {
        MockHttpSession session = adminSession(activeAdmin);

        // Above the cap -> rejected before anything is saved
        mockMvc.perform(post("/api/calendar/budget/add")
                        .session(session)
                        .contentType("application/json")
                        .content("{\"programId\":1,\"budgetItem\":\"Too big\",\"amount\":1000000}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/calendar/budget/update")
                        .session(session)
                        .contentType("application/json")
                        .content("{\"amount\":5000000}"))
                .andExpect(status().isBadRequest());

        // Finance total adjustment above the cap -> redirected back with an error flash, nothing saved
        mockMvc.perform(post("/finance/budget/update-total")
                        .session(session)
                        .param("amount", "2500000")
                        .param("adjustmentAmount", "2500000")
                        .param("adjustmentType", "increase")
                        .param("reason", "QA limit check"))
                .andExpect(status().is3xxRedirection());

        assertThat(com.example.demo.services.ProgramBudgetService.MAX_BUDGET_AMOUNT).isLessThan(1_000_000.0);
    }

    @Test
    void testSafetyReportReporterBadgeFields() throws Exception {
        MockHttpSession session = adminSession(activeAdmin);
        var withReporter = safetyReportRepository.findAll().stream()
                .filter(r -> r.getUserId() != null).findFirst().orElse(null);
        if (withReporter == null) return;

        MvcResult res = mockMvc.perform(get("/safety-reports/" + withReporter.getId()).session(session))
                .andExpect(status().isOk()).andReturn();
        String body = res.getResponse().getContentAsString();
        assertThat(body).contains("reporterFound").contains("reporterVerified");

        var resident = residentUserRepository.findById(withReporter.getUserId()).orElse(null);
        if (resident != null) {
            boolean verified = "VERIFIED".equalsIgnoreCase(resident.getAccount_status());
            assertThat(body.contains("\"reporterVerified\":" + verified))
                    .as("reporterVerified must mirror the resident's real account_status").isTrue();
        }
    }

    @Test
    void testOtpVerificationRejectsBlankAndEnforcesLoginGate() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("currentOTP", "654321");
        session.setAttribute("currentOTP_email", activeAdmin.getEmail().toLowerCase());
        session.setAttribute("currentOTP_expiry", System.currentTimeMillis() + 600_000L);
        session.setAttribute("currentOTP_attempts", 0);

        // Blank and malformed OTPs must be rejected with 400
        mockMvc.perform(post("/verify-otp").session(session)
                        .param("otp", "")
                        .param("email", activeAdmin.getEmail()))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/verify-otp").session(session)
                        .param("otp", "   ")
                        .param("email", activeAdmin.getEmail()))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/verify-otp").session(session)
                        .param("otp", "111111")
                        .param("email", activeAdmin.getEmail()))
                .andExpect(status().isBadRequest());

        // Direct POST /login without prior server-side OTP verification must be blocked
        MvcResult blockedLogin = mockMvc.perform(post("/login").session(session)
                        .param("email", activeAdmin.getEmail())
                        .param("password", "anything"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(blockedLogin.getResponse().getRedirectedUrl())
                .as("POST /login without verified OTP must redirect to /login?otpRequired")
                .contains("/login?otpRequired");

        // Resident forgot-password stub endpoint must never blindly return 200 OK on blank OTP
        mockMvc.perform(post("/api/resident/forgot-password/verify-otp")
                        .contentType("application/json")
                        .content("{\"email\":\"test@example.com\",\"otp\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testFinanceGuardsAndLocalhostOnlyReset() throws Exception {
        MockHttpSession session = adminSession(activeAdmin);

        // 1. Non-localhost / reverse-proxied POST /finance/reset MUST be blocked with 403 Forbidden
        mockMvc.perform(post("/finance/reset")
                        .session(session)
                        .header("X-Forwarded-Host", "civilaccess.onrender.com"))
                .andExpect(status().isForbidden());

        // 2. Non-positive expense amount must redirect cleanly with flash error (never 400 Whitelabel)
        MvcResult zeroExpense = mockMvc.perform(post("/finance/expenses/save")
                        .session(session)
                        .param("expenseType", "SUPPLIES")
                        .param("description", "Validation guard check")
                        .param("amount", "-50")
                        .param("expenseDate", java.time.LocalDate.now().toString()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(String.valueOf(zeroExpense.getFlashMap().get("error")))
                .contains("greater than 0");

        // 3. Oversized expense exceeding available budget must be blocked before persisting
        MvcResult overBudget = mockMvc.perform(post("/finance/expenses/save")
                        .session(session)
                        .param("expenseType", "SUPPLIES")
                        .param("description", "Over-budget guard check")
                        .param("amount", "999999999999.99")
                        .param("expenseDate", java.time.LocalDate.now().toString()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        assertThat(String.valueOf(overBudget.getFlashMap().get("error")))
                .contains("Insufficient budget");
    }
}

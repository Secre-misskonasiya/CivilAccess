package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import com.example.demo.controller.ProgramCalendarController;
import com.example.demo.model.ProgramCalendar;
import com.example.demo.repository.SafetyReportRepository;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.CensusRecordService;
import com.example.demo.services.ChatHistoryServiceAI;
import com.example.demo.services.GeminiService;
import com.example.demo.services.ProgramBudgetService;
import com.example.demo.services.ProgramCalendarService;
import com.example.demo.services.SuggestedProgramService;

class ProgramPlannerDetailsTests {

    private ProgramCalendarService calendarService;
    private ProgramBudgetService budgetService;
    private SuggestedProgramService suggestedProgramService;
    private ChatHistoryServiceAI chatHistoryService;
    private GeminiService geminiService;
    private ActivityLogService activityLogService;
    private CensusRecordService censusRecordService;
    private SafetyReportRepository safetyReportRepository;
    private ProgramCalendarController controller;

    @BeforeEach
    void setUp() {
        calendarService = mock(ProgramCalendarService.class);
        budgetService = mock(ProgramBudgetService.class);
        suggestedProgramService = mock(SuggestedProgramService.class);
        chatHistoryService = mock(ChatHistoryServiceAI.class);
        geminiService = mock(GeminiService.class);
        activityLogService = mock(ActivityLogService.class);
        censusRecordService = mock(CensusRecordService.class);
        safetyReportRepository = mock(SafetyReportRepository.class);

        when(budgetService.getTotalRemainingBudget()).thenReturn(50000.0);
        when(censusRecordService.getDemographicSummary())
                .thenReturn("BARANGAY SAN SEBASTIAN COMMUNITY PROFILE: Total Residents: 250 | Senior Citizens: 42 | PWDs: 15");
        when(safetyReportRepository.countActiveGroupedByType())
                .thenReturn(List.of(new Object[]{"Flood", 4L}, new Object[]{"Streetlight", 2L}));
        when(calendarService.getEventsBetween(any(), any())).thenReturn(List.of());
        when(calendarService.getAllEvents()).thenReturn(List.of());

        controller = new ProgramCalendarController(
                calendarService,
                budgetService,
                suggestedProgramService,
                chatHistoryService,
                geminiService,
                activityLogService,
                censusRecordService,
                safetyReportRepository
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void singleProgramWithNestedArraysParsesAllStructuredDetailsAndKeepsChatExplanation() {
        String futureDate = LocalDate.now(ZoneId.of("Asia/Manila")).plusDays(10).toString();
        String geminiReply = """
                Based on Barangay San Sebastian's 4 active flood incident reports and ₱50,000.00 available budget, I recommend a Flood & Drainage Readiness Drive.

                • Focuses on clearing flood-prone street canals ahead of heavy rainfall.
                • Mobilizes barangay tanods and youth volunteers within a lean ₱4,500 budget.

                {"notes":"Flood & Drainage Readiness Drive","title":"Flood & Drainage Readiness Drive","eventDate":"%s","startTime":"08:00","endTime":"11:30","location":"Covered Court","program_budget":4500,"rationale":"Directly addresses the 4 recorded flood reports in Barangay San Sebastian using a low-cost preventive clean-up well within the ₱50,000 available budget.","objectives":["Clear clogged street canals in flood-prone zones","Brief households on evacuation routes"],"targetBeneficiaries":"Flood-prone households and general residents of Barangay San Sebastian","implementationSteps":["Assemble volunteers and tanods at Covered Court at 8:00 AM","Distribute sacks, gloves, and tools by zone","Haul collected silt and conduct short flood-readiness briefing"],"budgetBreakdown":"1. Heavy-duty sacks & gloves: approx. ₱2,000\\n2. Cleaning tools: approx. ₱1,200\\n3. Water & snacks: approx. ₱900\\n4. Contingency: approx. ₱400","expectedImpact":"Reduced street flooding and higher household preparedness across priority zones."}
                """.formatted(futureDate);

        when(geminiService.getAiResponse(anyString())).thenReturn(geminiReply);

        ResponseEntity<?> res = controller.createFromChat("Suggest low-budget safety programs", 1L);
        assertThat(res.getStatusCode().is2xxSuccessful()).isTrue();

        Map<String, Object> body = (Map<String, Object>) res.getBody();
        assertThat(body).isNotNull();
        assertThat(String.valueOf(body.get("message")))
                .contains("4 active flood incident reports")
                .doesNotContain("\"implementationSteps\"");

        // Verify nested arrays inside single JSON object were NOT misdetected as a top-level pendingList
        assertThat(body.get("pendingList")).isNull();
        Map<String, Object> pending = (Map<String, Object>) body.get("pending");
        assertThat(pending).isNotNull();
        assertThat(pending.get("programName")).isEqualTo("Flood & Drainage Readiness Drive");
        assertThat(String.valueOf(pending.get("rationale"))).contains("4 recorded flood reports");
        assertThat((List<String>) pending.get("objectives")).hasSize(2);
        assertThat(String.valueOf(pending.get("targetBeneficiaries"))).contains("Flood-prone households");
        assertThat((List<String>) pending.get("implementationSteps")).hasSize(3);
        assertThat(String.valueOf(pending.get("budgetBreakdown"))).contains("Heavy-duty sacks");
        assertThat(String.valueOf(pending.get("expectedImpact"))).contains("Reduced street flooding");

        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(geminiService).getAiResponse(promptCaptor.capture());
        assertThat(promptCaptor.getValue())
                .contains("Never output a bare plan with only title, date, venue, and budget")
                .contains("Flood: 4 report(s)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void bareJsonTriggersRetryAndPopulatesNonEmptyFallbacksIfStillIncomplete() {
        String futureDate = LocalDate.now(ZoneId.of("Asia/Manila")).plusDays(14).toString();
        String bareReply = "Senior citizen checkup is recommended to serve our 42 senior residents with free blood pressure and wellness screening.\n"
                + "{\"notes\":\"Senior Wellness Screening\",\"eventDate\":\"" + futureDate + "\",\"startTime\":\"09:00\",\"endTime\":\"12:00\",\"location\":\"Barangay Hall\",\"program_budget\":6000}";

        when(geminiService.getAiResponse(anyString())).thenReturn(bareReply);
        when(geminiService.retryWithMandatoryPlanDetails(anyString(), anyString())).thenReturn(bareReply);

        ResponseEntity<?> res = controller.createFromChat("Plan senior wellness event", 1L);
        assertThat(res.getStatusCode().is2xxSuccessful()).isTrue();
        verify(geminiService, times(1)).retryWithMandatoryPlanDetails(anyString(), anyString());

        Map<String, Object> body = (Map<String, Object>) res.getBody();
        Map<String, Object> pending = (Map<String, Object>) body.get("pending");
        assertThat(pending).isNotNull();
        assertThat(String.valueOf(pending.get("rationale"))).isNotBlank();
        assertThat((List<String>) pending.get("objectives")).isNotEmpty();
        assertThat(String.valueOf(pending.get("targetBeneficiaries"))).containsIgnoringCase("Senior");
        assertThat((List<String>) pending.get("implementationSteps")).isNotEmpty();
        assertThat(String.valueOf(pending.get("budgetBreakdown"))).contains("₱");
        assertThat(String.valueOf(pending.get("expectedImpact"))).isNotBlank();
    }

    @Test
    void calendarApprovalPersistsFormattedPlanExplanationIntoEventDescription() {
        String futureDate = LocalDate.now(ZoneId.of("Asia/Manila")).plusDays(5).toString();
        when(calendarService.saveEvent(any(ProgramCalendar.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("notes", "Youth & Senior Wellness Day");
        payload.put("eventDate", futureDate);
        payload.put("startTime", "08:30");
        payload.put("endTime", "11:30");
        payload.put("location", "Barangay Hall");
        payload.put("program_budget", 5500);
        payload.put("rationale", "Addresses preventative wellness needs for 42 seniors and youth residents within budget.");
        payload.put("targetBeneficiaries", "Senior citizens and youth of Barangay San Sebastian");
        payload.put("objectives", List.of("Provide free BP/glucose screening", "Promote intergenerational wellness"));
        payload.put("implementationSteps", List.of("Set up health booths at Barangay Hall", "Conduct screening and wellness talk"));
        payload.put("budgetBreakdown", "1. Medical consumables: approx. ₱3,000\n2. Healthy snacks: approx. ₱2,500");
        payload.put("expectedImpact", "Early detection of hypertension and stronger senior participation.");

        ResponseEntity<?> res = controller.addToCalendar(payload, new MockHttpServletRequest());
        assertThat(res.getStatusCode().is2xxSuccessful()).isTrue();

        ArgumentCaptor<ProgramCalendar> captor = ArgumentCaptor.forClass(ProgramCalendar.class);
        verify(calendarService).saveEvent(captor.capture());

        ProgramCalendar saved = captor.getValue();
        assertThat(saved.getNotes()).isEqualTo("Youth & Senior Wellness Day");
        assertThat(saved.getProgramBudget()).isEqualTo(5500);
        assertThat(saved.getDescription())
                .contains("WHY THIS PLAN (RATIONALE):")
                .contains("TARGET BENEFICIARIES:")
                .contains("OBJECTIVES:")
                .contains("IMPLEMENTATION STEPS / KEY ACTIVITIES:")
                .contains("BUDGET BREAKDOWN:")
                .contains("EXPECTED IMPACT:");
    }

    @Test
    @SuppressWarnings("unchecked")
    void proseBracketsAndSingleDigitTimesDoNotBreakJsonDetectionOrCalendarSync() {
        String futureDate = LocalDate.now(ZoneId.of("Asia/Manila")).plusDays(9).toString();
        // Prose BEFORE has [Shopee: ...], JSON has no internal ']', and trailing prose AFTER has [link removed...]
        String replyWithDisjointBrackets = """
                Recommended feeding and nutrition checkup for children and seniors:
                • Rice (25kg) [Shopee: https://shopee.ph/search?keyword=rice+25kg]

                {"notes":"Community Nutrition Drive","title":"Community Nutrition Drive","eventDate":"%s","startTime":"8:00","endTime":"1:30 PM","location":"Covered Court","program_budget":7500,"rationale":"Supports household nutrition within the barangay's ₱50,000 budget.","objectives":"Distribute hot meals\\nCheck child nutrition","targetBeneficiaries":"Children and senior citizens","implementationSteps":"1. Prepare kitchen setup\\n2. Serve meals and record attendance","budgetBreakdown":"Rice & ingredients: approx. ₱7,500","expectedImpact":"Improved nutrition outreach."}

                Note: [link removed — could not be verified]
                """.formatted(futureDate);

        when(geminiService.getAiResponse(anyString())).thenReturn(replyWithDisjointBrackets);

        ResponseEntity<?> res = controller.createFromChat("Plan nutrition program", 1L);
        assertThat(res.getStatusCode().is2xxSuccessful()).isTrue();

        Map<String, Object> body = (Map<String, Object>) res.getBody();
        Map<String, Object> pending = (Map<String, Object>) body.get("pending");
        assertThat(pending).as("Single JSON object must still be extracted despite surrounding prose brackets").isNotNull();
        assertThat(pending.get("programName")).isEqualTo("Community Nutrition Drive");
        assertThat(pending.get("programTime")).isEqualTo("08:00");
        assertThat(pending.get("programendTime")).isEqualTo("13:30");

        // Also confirm addToCalendar parses single-digit "8:00" and "1:30 PM" cleanly
        when(calendarService.saveEvent(any(ProgramCalendar.class))).thenAnswer(inv -> inv.getArgument(0));
        Map<String, Object> addPayload = new LinkedHashMap<>(pending);
        addPayload.put("startTime", "8:00");
        addPayload.put("endTime", "1:30 PM");

        ResponseEntity<?> addRes = controller.addToCalendar(addPayload, new MockHttpServletRequest());
        assertThat(addRes.getStatusCode().is2xxSuccessful()).isTrue();
        ProgramCalendar saved = (ProgramCalendar) addRes.getBody();
        assertThat(saved).isNotNull();
        assertThat(saved.getStartTime().toString()).isEqualTo("08:00");
        assertThat(saved.getEndTime().toString()).isEqualTo("13:30");
    }
}

package com.example.demo.controller;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.demo.model.ProgramBudget;
import com.example.demo.model.ProgramCalendar;
import com.example.demo.model.SuggestedProgram;
import com.example.demo.repository.SafetyReportRepository;
import com.example.demo.services.ActivityLogService;
import com.example.demo.services.CensusRecordService;
import com.example.demo.services.ChatHistoryServiceAI;
import com.example.demo.services.GeminiService;
import com.example.demo.services.ProgramBudgetService;
import com.example.demo.services.ProgramCalendarService;
import com.example.demo.services.SuggestedProgramService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/calendar")
public class ProgramCalendarController {

    private static final ZoneId MANILA_ZONE = ZoneId.of("Asia/Manila");

    private final ProgramCalendarService calendarService;
    private final ProgramBudgetService budgetService;
    private final SuggestedProgramService suggestedProgramService;
    private final ChatHistoryServiceAI chatHistoryService;
    private final GeminiService geminiService;
    private final ActivityLogService activityLogService;
    private final CensusRecordService censusRecordService;
    private final SafetyReportRepository safetyReportRepository;

    public ProgramCalendarController(ProgramCalendarService calendarService,
                                    ProgramBudgetService budgetService,
                                    SuggestedProgramService suggestedProgramService,
                                    ChatHistoryServiceAI chatHistoryService,
                                    GeminiService geminiService,
                                    ActivityLogService activityLogService,
                                    CensusRecordService censusRecordService,
                                    SafetyReportRepository safetyReportRepository) {
        this.calendarService = calendarService;
        this.budgetService = budgetService;
        this.suggestedProgramService = suggestedProgramService;
        this.chatHistoryService = chatHistoryService;
        this.geminiService = geminiService;
        this.activityLogService = activityLogService;
        this.censusRecordService = censusRecordService;
        this.safetyReportRepository = safetyReportRepository;
    }

    private String getCurrentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null ? auth.getName() : "anonymous";
    }

    // ── Budget Endpoints ──────────────────────────────────────────────────────

    @GetMapping("/budget/current")
    public ResponseEntity<Map<String, Object>> getCurrentBudget() {
        Double total = budgetService.getTotalRemainingBudget();
        Map<String, Object> response = new HashMap<>();
        response.put("totalBudget", total != null ? total : 0.0);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/poll")
    public ResponseEntity<Map<String, Object>> pollCalendar() {
        long[] summary = calendarService.getPollSummary();
        Map<String, Object> response = new HashMap<>();
        response.put("eventCount", (int) summary[0]);
        response.put("lastEventId", summary[1]);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/budget/add")
    public ResponseEntity<?> addManualBudget(
            @RequestBody ProgramBudget budget,
            HttpServletRequest request) {

        if (budget == null || budget.getAmount() == null || budget.getAmount() <= 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Amount must be greater than 0"));
        }
        if (budget.getAmount() > ProgramBudgetService.MAX_BUDGET_AMOUNT) {
            return ResponseEntity.badRequest().body(Map.of("message", "Budget cannot exceed ₱"
                    + String.format("%,.2f", ProgramBudgetService.MAX_BUDGET_AMOUNT) + "."));
        }
        if (budget.getProgramId() == null || budget.getProgramId() < 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Valid programId is required"));
        }

        ProgramBudget saved = budgetService.saveManualEntry(budget);
        Double total = budgetService.getTotalBudget();

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "CREATED", "Program Planner",
            "Added budget entry: " + saved.getBudgetItem() + " (₱" + saved.getAmount() + ")",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(Map.of(
            "id",          saved.getId(),
            "budgetItem",  saved.getBudgetItem(),
            "amount",      saved.getAmount(),
            "totalBudget", total
        ));
    }

    @PutMapping("/budget/update")
    public ResponseEntity<?> updateBudget(
            @RequestBody Map<String, Double> body,
            HttpServletRequest request) {

        Double amount = body.get("amount");
        if (amount == null || amount < 0) {
            return ResponseEntity.badRequest().body(Map.of("message", "Invalid amount"));
        }
        if (amount > ProgramBudgetService.MAX_BUDGET_AMOUNT) {
            return ResponseEntity.badRequest().body(Map.of("message", "Budget cannot exceed ₱"
                    + String.format("%,.2f", ProgramBudgetService.MAX_BUDGET_AMOUNT) + "."));
        }

        ProgramBudget updated = budgetService.updateFirstEntry(amount);
        Double remaining = updated.getRemainingBudget() != null ? updated.getRemainingBudget() : updated.getAmount();

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "UPDATED", "Program Planner",
            "Updated budget to ₱" + amount,
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(Map.of(
            "id",          updated.getId(),
            "budgetItem",  updated.getBudgetItem(),
            "amount",      updated.getAmount(),
            "totalBudget", remaining
        ));
    }

    // ── Upcoming / Month ──────────────────────────────────────────────────────

    @GetMapping("/upcoming")
    public ResponseEntity<List<Map<String, Object>>> getUpcomingPrograms(
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) Long lastId) {

        LocalDate today = LocalDate.now();
        LocalDate untilDate = (days != null)
                ? today.plusDays(days)
                : today.withDayOfMonth(today.lengthOfMonth()); // default: end of current month

        List<Map<String, Object>> upcoming = calendarService.getEventsBetween(today, untilDate)
            .stream()
            .filter(e -> {
                if (e.getEventDate().isEqual(today)) {
                    return e.getStartTime() == null || !e.getStartTime().isBefore(LocalTime.now());
                }
                return true;
            })
            .filter(e -> lastId == null || e.getId() > lastId)
            .map(e -> {
                Map<String, Object> item = new HashMap<>();
                item.put("id",         e.getId());
                item.put("notes",      e.getNotes() != null ? e.getNotes() : "Community Program"); // matches frontend key
                item.put("eventDate",  e.getEventDate().toString());
                item.put("startTime",  e.getStartTime() != null ? e.getStartTime().toString() : null);
                item.put("location",   e.getLocation() != null ? e.getLocation() : "TBD");
                return item;
            })
            .collect(Collectors.toList());

        return ResponseEntity.ok(upcoming);
    }

    @GetMapping("/month")
    public ResponseEntity<List<Map<String, Object>>> getEventsForMonth(
            @RequestParam int year,
            @RequestParam int month) {

        LocalDate firstDay = LocalDate.of(year, month, 1);
        LocalDate lastDay = firstDay.withDayOfMonth(firstDay.lengthOfMonth());

        List<Map<String, Object>> events = calendarService.getEventsBetween(firstDay, lastDay)
            .stream()
            .map(e -> {
                Map<String, Object> item = new HashMap<>();
                item.put("id",        e.getId());
                item.put("day",       e.getEventDate().getDayOfMonth());
                item.put("notes",     e.getNotes() != null ? e.getNotes() : "");
                item.put("startTime", e.getStartTime() != null ? e.getStartTime().toString() : null);
                return item;
            })
            .collect(Collectors.toList());

        return ResponseEntity.ok(events);
    }

    // ── AI Chat Planner ───────────────────────────────────────────────────────

    @PostMapping("/chat-plan")
    public ResponseEntity<?> createFromChat(@RequestBody String userText, @RequestParam Long programId) {
        try {
            String username = getCurrentUsername();

            try {
                chatHistoryService.save("user", userText, username);
            } catch (Exception e) {
                System.err.println("Error saving user message: " + e.getMessage());
            }

            String conversationHistory = "";
            try {
                conversationHistory = chatHistoryService.getFormattedHistory(username, 12);
            } catch (Exception e) {
                System.err.println("Error getting conversation history: " + e.getMessage());
            }

            Double totalBudget = budgetService.getTotalRemainingBudget();
            if (totalBudget == null) totalBudget = 0.0;

            LocalDate today = LocalDate.now(MANILA_ZONE);
            String communityProfile;
            try {
                communityProfile = censusRecordService.getDemographicSummary();
            } catch (Exception e) {
                communityProfile = "Census data unavailable.";
            }

            String incidentTrendSummary = buildNonPiiIncidentSummary();
            String scheduledProgramsSummary = buildNonPiiScheduledProgramsSummary(today);

            String historyBlock = (conversationHistory != null && !conversationHistory.isBlank())
                ? "\n\nRECENT CONVERSATION HISTORY (remember and refine previously discussed programs when the user refers to them):\n" + conversationHistory + "\n"
                : "";

            String enrichedPrompt = String.format(
                "You are a barangay program planner for Barangay San Sebastian, Kawit, Cavite. "
                + "Use this REAL non-sensitive aggregate barangay context (NO PII) to make data-driven recommendations:\n\n"
                + "%s\n%s\n%s\n"
                + "Today's date is %s (%s). The current available barangay budget is ₱%.2f.\n"
                + "MANDATORY REQUIREMENT: Respond strictly in clear, professional English only (do NOT use Filipino, Tagalog, or Taglish words or creative translations; only official proper nouns like Barangay San Sebastian, Kawit, Cavite are allowed). "
                + "Never output a bare plan with only title, date, venue, and budget. "
                + "Faithfully preserve EVERY custom detail the user mentions in userNotes and the plan fields. "
                + "When generating multiple programs, EVERY SINGLE program object MUST have its own complete rationale, objectives, targetBeneficiaries, implementationSteps, budgetBreakdown, expectedImpact, category, priority, and userNotes — NEVER truncate after the first program. "
                + "First write a clear human-readable explanation in your reply, then end with single-line JSON (object for 1 program, array or {\"programs\":[...],\"followUpSuggestions\":[...]} for multiple programs). "
                + "Do NOT suggest or accept any dates before today.%s\nUser request: %s",
                communityProfile,
                incidentTrendSummary,
                scheduledProgramsSummary,
                today.toString(), today.format(DateTimeFormatter.ofPattern("MMMM d, yyyy")),
                totalBudget, historyBlock, userText
            );

            String aiResponse = geminiService.getAiResponse(enrichedPrompt);
            String cleaned = stripCodeFences(aiResponse);

            ObjectMapper mapper = createLenientMapper();

            // Determine whether the response carries a top-level JSON array or a top-level JSON object.
            // Compare outer bounds carefully so array fields nested inside a single object (e.g. objectives: [...])
            // are never mistaken for a top-level multi-program JSON array.
            int[] arrayBounds = findValidJsonBounds(cleaned, '[', ']');
            int[] jsonBounds  = findValidJsonBounds(cleaned, '{', '}');

            boolean isTopLevelArray = arrayBounds != null
                && (jsonBounds == null || (arrayBounds[0] < jsonBounds[0] && arrayBounds[1] > jsonBounds[1]));
            boolean isTopLevelObject = jsonBounds != null
                && !isTopLevelArray;

            // Single lightweight retry if Gemini emitted a program JSON missing rationale or implementationSteps
            if (isTopLevelArray) {
                String candidateArray = cleaned.substring(arrayBounds[0], arrayBounds[1] + 1);
                try {
                    List<Map<String, Object>> checkList = mapper.readValue(
                        candidateArray, new TypeReference<List<Map<String, Object>>>() {});
                    if (!checkList.isEmpty() && looksLikeProgramJson(checkList.get(0))
                            && checkList.stream().anyMatch(this::isMissingMandatoryExplanationFields)) {
                        String retried = stripCodeFences(geminiService.retryWithMandatoryPlanDetails(enrichedPrompt, candidateArray));
                        if (retried != null && !retried.isBlank()) {
                            cleaned = retried;
                            arrayBounds = findValidJsonBounds(cleaned, '[', ']');
                            jsonBounds  = findValidJsonBounds(cleaned, '{', '}');
                            isTopLevelArray = arrayBounds != null
                                && (jsonBounds == null || (arrayBounds[0] < jsonBounds[0] && arrayBounds[1] > jsonBounds[1]));
                            isTopLevelObject = jsonBounds != null && !isTopLevelArray;
                        }
                    }
                } catch (Exception ignored) {
                    // Proceed with fallback parser
                }
            } else if (isTopLevelObject) {
                String candidateObj = cleaned.substring(jsonBounds[0], jsonBounds[1] + 1);
                try {
                    Map<String, Object> checkMap = mapper.readValue(
                        candidateObj, new TypeReference<Map<String, Object>>() {});
                    if (looksLikeProgramJson(checkMap) && isMissingMandatoryExplanationFields(checkMap)) {
                        String retried = stripCodeFences(geminiService.retryWithMandatoryPlanDetails(enrichedPrompt, candidateObj));
                        if (retried != null && !retried.isBlank()) {
                            cleaned = retried;
                            arrayBounds = findValidJsonBounds(cleaned, '[', ']');
                            jsonBounds  = findValidJsonBounds(cleaned, '{', '}');
                            isTopLevelArray = arrayBounds != null
                                && (jsonBounds == null || (arrayBounds[0] < jsonBounds[0] && arrayBounds[1] > jsonBounds[1]));
                            isTopLevelObject = jsonBounds != null && !isTopLevelArray;
                        }
                    }
                } catch (Exception ignored) {
                    // Proceed with fallback parser
                }
            }

            // ── Top-level JSON array (multi-program / annual plan) ──────────────
            if (isTopLevelArray && arrayBounds != null) {
                String arrayPart          = cleaned.substring(arrayBounds[0], arrayBounds[1] + 1);
                String conversationalText = extractConversationalText(cleaned, arrayBounds[0], arrayBounds[1]);

                try {
                    List<Map<String, Object>> parsedRawList = mapper.readValue(
                        arrayPart, new TypeReference<List<Map<String, Object>>>() {});

                    if (!parsedRawList.isEmpty() && looksLikeProgramJson(parsedRawList.get(0))) {
                        List<Map<String, Object>> pendingList = new ArrayList<>();
                        List<String> followUps = new ArrayList<>();
                        for (Map<String, Object> rawProg : parsedRawList) {
                            if (followUps.isEmpty() && rawProg.get("followUpSuggestions") != null) {
                                followUps.addAll(asStringList(rawProg.get("followUpSuggestions")));
                            }
                            pendingList.add(normalizeAndCompletePlan(rawProg, conversationalText, programId, totalBudget, today));
                        }

                        String aiMessage = ensureConversationalExplanation(conversationalText, pendingList, totalBudget);

                        try { chatHistoryService.save("ai", aiMessage, username); }
                        catch (Exception e) { System.err.println("Error saving AI response: " + e.getMessage()); }

                        Map<String, Object> responseBody = new HashMap<>();
                        responseBody.put("message",             aiMessage);
                        responseBody.put("pendingList",         pendingList);
                        responseBody.put("followUpSuggestions", resolveFollowUpSuggestions(followUps, pendingList, userText));
                        return ResponseEntity.ok(responseBody);
                    }
                } catch (Exception e) {
                    System.err.println("Error parsing event array JSON: " + e.getMessage());
                }
            }

            // ── Top-level JSON object (single program OR wrapper {programs:[...], followUpSuggestions:[...]}) ──
            if (isTopLevelObject && jsonBounds != null) {
                String jsonPart           = cleaned.substring(jsonBounds[0], jsonBounds[1] + 1);
                String conversationalText = extractConversationalText(cleaned, jsonBounds[0], jsonBounds[1]);

                try {
                    Map<String, Object> rawMap = mapper.readValue(
                        jsonPart, new TypeReference<Map<String, Object>>() {});

                    List<String> modelFollowUps = asStringList(rawMap.get("followUpSuggestions"));

                    // Wrapper shape: {"programs": [...], "followUpSuggestions": [...]}
                    if (rawMap.get("programs") instanceof List<?> wrappedList && !wrappedList.isEmpty()) {
                        List<Map<String, Object>> pendingList = new ArrayList<>();
                        for (Object elem : wrappedList) {
                            if (elem instanceof Map<?, ?> m) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> progMap = (Map<String, Object>) m;
                                if (looksLikeProgramJson(progMap)) {
                                    pendingList.add(normalizeAndCompletePlan(progMap, conversationalText, programId, totalBudget, today));
                                }
                            }
                        }
                        if (!pendingList.isEmpty()) {
                            String aiMessage = ensureConversationalExplanation(conversationalText, pendingList, totalBudget);
                            try { chatHistoryService.save("ai", aiMessage, username); }
                            catch (Exception e) { System.err.println("Error saving AI response: " + e.getMessage()); }

                            Map<String, Object> responseBody = new HashMap<>();
                            responseBody.put("message",             aiMessage);
                            responseBody.put("pendingList",         pendingList);
                            responseBody.put("followUpSuggestions", resolveFollowUpSuggestions(modelFollowUps, pendingList, userText));
                            return ResponseEntity.ok(responseBody);
                        }
                    }

                    if (looksLikeProgramJson(rawMap)) {
                        Map<String, Object> normalizedPlan = normalizeAndCompletePlan(
                            rawMap, conversationalText, programId, totalBudget, today);

                        String aiMessage = ensureConversationalExplanation(
                            conversationalText, List.of(normalizedPlan), totalBudget);

                        try { chatHistoryService.save("ai", aiMessage, username); }
                        catch (Exception e) { System.err.println("Error saving AI response: " + e.getMessage()); }

                        Map<String, Object> responseBody = new HashMap<>();
                        responseBody.put("message",             aiMessage);
                        responseBody.put("pending",             normalizedPlan);
                        responseBody.put("followUpSuggestions", resolveFollowUpSuggestions(modelFollowUps, List.of(normalizedPlan), userText));
                        return ResponseEntity.ok(responseBody);
                    }
                } catch (Exception e) {
                    System.err.println("Error parsing event JSON: " + e.getMessage());
                    return ResponseEntity.internalServerError().body(Map.of("message", "Error parsing event: " + e.getMessage()));
                }
            }

            try { chatHistoryService.save("ai", cleaned, username); }
            catch (Exception e) { System.err.println("Error saving AI response: " + e.getMessage()); }

            Map<String, Object> fallbackResp = new HashMap<>();
            fallbackResp.put("message", cleaned);
            fallbackResp.put("followUpSuggestions", resolveFollowUpSuggestions(List.of(), List.of(), userText));
            return ResponseEntity.ok(fallbackResp);

        } catch (Exception e) {
            System.err.println("FATAL ERROR in chat-plan endpoint: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("message", "Server error: " + e.getMessage()));
        }
    }

    // ── Suggested Programs ────────────────────────────────────────────────────

    /**
     * Scans backward from the end of {@code text} to locate the last outermost JSON object
     * ({@code {...}} starting with a quoted key) or JSON array of objects ({@code [{...}]}),
     * skipping prose brackets like {@code [Shopee: ...]} or {@code [link removed...]} and
     * brackets inside JSON string literals.
     */
    private int[] findValidJsonBounds(String text, char open, char close) {
        if (text == null || text.isEmpty()) return null;
        int searchFrom = text.length() - 1;

        while (searchFrom >= 0) {
            int end = text.lastIndexOf(close, searchFrom);
            if (end == -1) return null;

            int start = findMatchingOpenIndex(text, end, open, close);
            if (start == -1) {
                searchFrom = end - 1;
                continue;
            }

            String inner = text.substring(start + 1, end).trim();
            boolean shapeMatches = (open == '[')
                    ? inner.startsWith("{")
                    : inner.startsWith("\"");
            if (shapeMatches) {
                return new int[]{start, end};
            }
            searchFrom = start - 1;
        }
        return null;
    }

    private int findMatchingOpenIndex(String text, int end, char open, char close) {
        int depth = 0;
        boolean inString = false;
        for (int i = end; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '"') {
                int backslashes = 0;
                for (int b = i - 1; b >= 0 && text.charAt(b) == '\\'; b--) {
                    backslashes++;
                }
                if (backslashes % 2 == 0) {
                    inString = !inString;
                }
            } else if (!inString) {
                if (c == close) {
                    depth++;
                } else if (c == open) {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    @GetMapping("/suggested")
    public List<SuggestedProgram> getSuggestedPrograms() {
        return suggestedProgramService.getAllSuggestedPrograms();
    }

    @GetMapping("/census-test")
    public ResponseEntity<String> testCensus() {
        try {
            long count = censusRecordService.getTotalCount();
            String summary = censusRecordService.getDemographicSummary();
            return ResponseEntity.ok("COUNT: " + count + "\n\n" + summary);
        } catch (Exception e) {
            return ResponseEntity.ok("ERROR: " + e.getClass().getName() + " - " + e.getMessage());
        }
    }

    @PostMapping("/suggested")
    public ResponseEntity<?> addSuggestedProgram(
            @RequestBody Map<String, Object> programData,
            HttpServletRequest request) {

        try {
            SuggestedProgram program = new SuggestedProgram();
            program.setProgramName((String) programData.getOrDefault("programName", "Community Program"));

            String programDateStr = (String) programData.get("programDate");
            if (programDateStr != null && !programDateStr.isBlank()) {
                try {
                    LocalDate parsedDate = LocalDate.parse(programDateStr.trim());
                    if (parsedDate.isBefore(LocalDate.now(MANILA_ZONE))) {
                        return ResponseEntity.badRequest().body(Map.of(
                            "error", "Cannot schedule a program on a past date. Please select today or a future date."
                        ));
                    }
                } catch (DateTimeParseException ignored) {
                    // Allow non-ISO placeholder like "TBD"
                }
                program.setProgramDate(programDateStr.trim());
            }

            program.setProgram_place((String) programData.getOrDefault("program_place", "TBD"));

            LocalTime parsedStart = parseSafeLocalTime(asCleanString(programData.get("programTime")), null);
            if (parsedStart != null) {
                program.setProgramTime(parsedStart);
            }

            LocalTime parsedEnd = parseSafeLocalTime(
                firstNonBlank(asCleanString(programData.get("programendTime")), asCleanString(programData.get("programEndTime"))),
                null
            );
            if (parsedEnd != null) {
                program.setProgramendTime(parsedEnd);
            }

            program.setProgram_budget(parseSafeInt(programData.get("program_budget"), 0));

            populateSuggestedProgramDetails(program, programData);

            if (program.getProgramId() == null) program.setProgramId(1L);

            SuggestedProgram saved = suggestedProgramService.saveManualEntry(program);

            activityLogService.log(
                getCurrentUsername(), "ADMIN", "CREATED", "Program Planner",
                "Added suggested program: " + saved.getProgramName(),
                request.getRemoteAddr(), "Success"
            );

            return ResponseEntity.ok(saved);

        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Failed to save program: " + e.getMessage()));
        }
    }

    @PostMapping("/suggested/bulk")
    public ResponseEntity<?> addSuggestedProgramsBulk(
            @RequestBody List<Map<String, Object>> programList,
            HttpServletRequest request) {

        List<SuggestedProgram> saved = new ArrayList<>();
        for (Map<String, Object> programData : programList) {
            try {
                SuggestedProgram program = new SuggestedProgram();
                program.setProgramName((String) programData.getOrDefault("programName", "Community Program"));

                String programDateStr = asCleanString(programData.get("programDate"));
                if (programDateStr != null && !programDateStr.isEmpty()) {
                    try {
                        LocalDate parsedDate = LocalDate.parse(programDateStr);
                        if (parsedDate.isBefore(LocalDate.now(MANILA_ZONE))) {
                            continue;
                        }
                    } catch (DateTimeParseException ignored) {}
                    program.setProgramDate(programDateStr);
                }

                program.setProgram_place(firstNonBlank(asCleanString(programData.get("program_place")), "TBD"));

                LocalTime parsedStart = parseSafeLocalTime(asCleanString(programData.get("programTime")), null);
                if (parsedStart != null) {
                    program.setProgramTime(parsedStart);
                }

                LocalTime parsedEnd = parseSafeLocalTime(
                    firstNonBlank(asCleanString(programData.get("programendTime")), asCleanString(programData.get("programEndTime"))),
                    null
                );
                if (parsedEnd != null) {
                    program.setProgramendTime(parsedEnd);
                }

                program.setProgram_budget(parseSafeInt(programData.get("program_budget"), 0));

                populateSuggestedProgramDetails(program, programData);

                if (program.getProgramId() == null) program.setProgramId(1L);

                saved.add(suggestedProgramService.saveManualEntry(program));
            } catch (Exception e) {
                System.err.println("Bulk save error for one program: " + e.getMessage());
            }
        }

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "CREATED", "Program Planner",
            "Bulk-added " + saved.size() + " suggested programs (annual plan)",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(Map.of("saved", saved.size(), "programs", saved));
    }

    @PutMapping("/suggested/{id}")
    public ResponseEntity<?> updateSuggestedProgram(
            @PathVariable Long id,
            @RequestBody Map<String, Object> programData,
            HttpServletRequest request) {
        try {
            SuggestedProgram existing = suggestedProgramService.getById(id);
            if (existing == null) {
                return ResponseEntity.notFound().build();
            }

            String name = firstNonBlank(asCleanString(programData.get("programName")), asCleanString(programData.get("title")));
            if (name != null) existing.setProgramName(name);

            String dateStr = asCleanString(programData.get("programDate"));
            if (dateStr != null && !dateStr.isBlank()) {
                try {
                    LocalDate parsedDate = LocalDate.parse(dateStr.trim());
                    if (parsedDate.isBefore(LocalDate.now(MANILA_ZONE))) {
                        return ResponseEntity.badRequest().body(Map.of(
                            "error", "Cannot schedule a program on a past date. Please select today or a future date."
                        ));
                    }
                } catch (DateTimeParseException ignored) {}
                existing.setProgramDate(dateStr.trim());
            }

            String place = firstNonBlank(asCleanString(programData.get("program_place")), asCleanString(programData.get("location")));
            if (place != null) existing.setProgram_place(place);

            LocalTime parsedStart = parseSafeLocalTime(asCleanString(programData.get("programTime")), null);
            if (parsedStart != null) existing.setProgramTime(parsedStart);

            LocalTime parsedEnd = parseSafeLocalTime(
                firstNonBlank(asCleanString(programData.get("programendTime")), asCleanString(programData.get("programEndTime"))),
                null
            );
            if (parsedEnd != null) existing.setProgramendTime(parsedEnd);

            if (programData.containsKey("program_budget")) {
                existing.setProgram_budget(parseSafeInt(programData.get("program_budget"), existing.getProgram_budget()));
            }

            populateSuggestedProgramDetails(existing, programData);
            SuggestedProgram updated = suggestedProgramService.saveManualEntry(existing);

            activityLogService.log(
                getCurrentUsername(), "ADMIN", "UPDATED", "Program Planner",
                "Updated suggested program: " + updated.getProgramName(),
                request.getRemoteAddr(), "Success"
            );

            return ResponseEntity.ok(updated);
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to update program: " + e.getMessage()));
        }
    }

    /**
     * Soft-delete: sets status = DELETED so the record disappears from
     * the suggestion list but remains visible in the Activity Log.
     */
    @DeleteMapping("/suggested/{id}")
    public ResponseEntity<Void> deleteSuggestedProgram(
            @PathVariable Long id,
            HttpServletRequest request) {

        suggestedProgramService.deleteSuggestedProgram(id);

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "DELETED", "Program Planner",
            "Deleted suggested program ID: " + id,
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.noContent().build();
    }

    /**
     * Marks a suggested program as ADDED after it has been sent to the calendar.
     * Called by the frontend immediately after a successful POST /api/calendar/add.
     */
    @PatchMapping("/suggested/{id}/mark-added")
    public ResponseEntity<Void> markSuggestedProgramAdded(
            @PathVariable Long id,
            HttpServletRequest request) {

        suggestedProgramService.markAsAdded(id);

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "UPDATED", "Program Planner",
            "Marked suggested program ID " + id + " as ADDED to calendar",
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.noContent().build();
    }

    /**
     * Returns the activity log: all programs with status ADDED or DELETED,
     * sorted most-recent first. Powers the Activity Log modal.
     */
    @GetMapping("/suggested/log")
    public ResponseEntity<List<Map<String, Object>>> getSuggestedProgramLog() {
        List<Map<String, Object>> log = suggestedProgramService.getActivityLog()
            .stream()
            .map(p -> {
                Map<String, Object> item = new HashMap<>();
                item.put("id",              p.getId());
                item.put("programName",     p.getProgramName());
                item.put("programDate",     p.getProgramDate()     != null ? p.getProgramDate()              : "");
                item.put("programTime",     p.getProgramTime()     != null ? p.getProgramTime().toString()   : "");
                item.put("program_place",   p.getProgram_place()   != null ? p.getProgram_place()            : "");
                item.put("program_budget",  p.getProgram_budget());
                item.put("status",          p.getStatus());
                item.put("statusUpdatedAt", p.getStatusUpdatedAt() != null ? p.getStatusUpdatedAt().toString() : "");
                return item;
            })
            .collect(Collectors.toList());

        return ResponseEntity.ok(log);
    }

    @PostMapping("/suggested/approve")
    public ResponseEntity<?> approveSuggestedProgram(
            @RequestBody SuggestedProgram program,
            HttpServletRequest request) {

        if (program.getProgramName() == null || program.getProgramName().isEmpty()) {
            program.setProgramName("Community Program");
        }
        if (program.getProgramId() == null) program.setProgramId(1L);

        SuggestedProgram saved = suggestedProgramService.saveManualEntry(program);

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "UPDATED", "Program Planner",
            "Approved suggested program: " + saved.getProgramName(),
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(saved);
    }

    // ── Calendar Events ───────────────────────────────────────────────────────

    @PostMapping("/add")
    public ResponseEntity<?> addToCalendar(
            @RequestBody Map<String, Object> payload,
            HttpServletRequest request) {

        LocalDate today = LocalDate.now(MANILA_ZONE);
        if (payload == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Event data is required."));
        }

        ProgramCalendar event = new ProgramCalendar();

        String eventTitle = firstNonBlank(
            asCleanString(payload.get("notes")),
            asCleanString(payload.get("title")),
            asCleanString(payload.get("programName")),
            "Community Program"
        );
        event.setNotes(eventTitle);

        String dateStr = firstNonBlank(
            asCleanString(payload.get("eventDate")),
            asCleanString(payload.get("programDate")),
            asCleanString(payload.get("date"))
        );
        if (dateStr == null || dateStr.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "Event date is required."
            ));
        }
        LocalDate parsedEventDate;
        try {
            parsedEventDate = LocalDate.parse(dateStr.trim());
        } catch (DateTimeParseException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "Invalid event date format. Expected YYYY-MM-DD."
            ));
        }
        if (parsedEventDate.isBefore(today)) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "Cannot add events on past dates. Please select today or a future date."
            ));
        }
        event.setEventDate(parsedEventDate);

        String startStr = firstNonBlank(
            asCleanString(payload.get("startTime")),
            asCleanString(payload.get("programTime"))
        );
        LocalTime parsedStartTime = parseSafeLocalTime(startStr, null);
        if (parsedStartTime != null) {
            event.setStartTime(parsedStartTime);
        }

        String endStr = firstNonBlank(
            asCleanString(payload.get("endTime")),
            asCleanString(payload.get("programendTime")),
            asCleanString(payload.get("programEndTime"))
        );
        LocalTime parsedEndTime = parseSafeLocalTime(endStr, null);
        if (parsedEndTime != null) {
            event.setEndTime(parsedEndTime);
        }

        event.setLocation(firstNonBlank(
            asCleanString(payload.get("location")),
            asCleanString(payload.get("venue")),
            asCleanString(payload.get("program_place")),
            "TBD"
        ));

        Object budgetVal = payload.containsKey("program_budget") ? payload.get("program_budget")
            : (payload.containsKey("budget") ? payload.get("budget") : payload.get("estimatedBudget"));
        event.setProgramBudget(parseSafeInt(budgetVal, 0));

        Object progIdVal = payload.get("programId");
        event.setProgramId(progIdVal instanceof Number n ? n.longValue() : 1L);

        // Preserve full plan explanation & details into the calendar event description
        String resolvedDescription = resolveCalendarEventDescription(payload);
        event.setDescription(resolvedDescription);

        // Check if this event already exists (to prevent duplicates)
        List<ProgramCalendar> existingEvents = calendarService.getAllEvents();
        boolean isDuplicate = existingEvents.stream().anyMatch(e ->
            e.getEventDate() != null &&
            e.getEventDate().equals(event.getEventDate()) &&
            java.util.Objects.equals(e.getStartTime(), event.getStartTime()) &&
            e.getLocation() != null &&
            e.getLocation().equals(event.getLocation()) &&
            e.getNotes() != null &&
            e.getNotes().equals(event.getNotes())
        );

        if (isDuplicate) {
            return ResponseEntity.badRequest().body(Map.of(
                "error", "This event already exists in the calendar."
            ));
        }

        ProgramCalendar saved = calendarService.saveEvent(event);

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "CREATED", "Program Planner",
            "Added calendar event: " + (saved.getNotes() != null ? saved.getNotes() : "Unnamed") + " on " + saved.getEventDate(),
            request.getRemoteAddr(), "Success"
        );

        return ResponseEntity.ok(saved);
    }
    
    @GetMapping("/all")
    public List<ProgramCalendar> getAllEvents() {
        return calendarService.getAllEvents();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteEvent(
            @PathVariable Long id,
            HttpServletRequest request) {

        activityLogService.log(
            getCurrentUsername(), "ADMIN", "DELETED", "Program Planner",
            "Deleted calendar event ID: " + id,
            request.getRemoteAddr(), "Success"
        );

        calendarService.deleteEvent(id);
        return ResponseEntity.noContent().build();
    }

    // ── Chat History ──────────────────────────────────────────────────────────

    @GetMapping("/chat-history")
    public ResponseEntity<?> getChatHistory() {
        try {
            return ResponseEntity.ok(chatHistoryService.getHistory(getCurrentUsername()));
        } catch (Exception e) {
            return ResponseEntity.ok(List.of());
        }
    }

    @DeleteMapping("/chat-history")
    public ResponseEntity<?> clearChatHistory(HttpServletRequest request) {
        try {
            chatHistoryService.clearHistory(getCurrentUsername());

            activityLogService.log(
                getCurrentUsername(), "ADMIN", "DELETED", "Program Planner",
                "Cleared AI chat history",
                request.getRemoteAddr(), "Success"
            );

            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", "Failed to clear history"));
        }
    }

    // ── AI Plan Normalization, Completeness Fallback & Summary Helpers ────────

    private ObjectMapper createLenientMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return mapper;
    }

    private String stripCodeFences(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("```[a-zA-Z]*", "").replace("```", "").trim();
    }

    private String extractConversationalText(String cleaned, int jsonStart, int jsonEnd) {
        String beforeText = cleaned.substring(0, jsonStart).trim();
        String afterText  = cleaned.substring(jsonEnd + 1).trim();
        return afterText.isEmpty() ? beforeText
            : (beforeText.isEmpty() ? afterText : beforeText + "\n\n" + afterText);
    }

    private String buildNonPiiIncidentSummary() {
        try {
            List<Object[]> rows = safetyReportRepository.countActiveGroupedByType();
            if (rows == null || rows.isEmpty()) {
                return "AGGREGATE SAFETY & INCIDENT TRENDS (NON-PII): No active safety incident clusters recorded yet.";
            }
            StringBuilder sb = new StringBuilder("AGGREGATE SAFETY & INCIDENT TRENDS (NON-PII CATEGORY COUNTS):\n");
            int shown = 0;
            for (Object[] row : rows) {
                if (row == null || row.length < 2) continue;
                String cat = row[0] != null ? row[0].toString().trim() : "General";
                long cnt = row[1] instanceof Number n ? n.longValue() : 0L;
                if (cnt <= 0) continue;
                sb.append("- ").append(cat).append(": ").append(cnt).append(" report(s)\n");
                if (++shown >= 8) break;
            }
            return shown > 0 ? sb.toString()
                : "AGGREGATE SAFETY & INCIDENT TRENDS (NON-PII): No active safety incident clusters recorded yet.";
        } catch (Exception e) {
            return "AGGREGATE SAFETY & INCIDENT TRENDS (NON-PII): Incident summary unavailable.";
        }
    }

    private String buildNonPiiScheduledProgramsSummary(LocalDate today) {
        try {
            List<ProgramCalendar> upcoming = calendarService.getEventsBetween(today, today.plusMonths(6));
            if (upcoming == null || upcoming.isEmpty()) {
                return "EXISTING UPCOMING CALENDAR PROGRAMS: None scheduled in the next 6 months (clear opportunity to fill program gaps).";
            }
            StringBuilder sb = new StringBuilder("EXISTING UPCOMING CALENDAR PROGRAMS (avoid duplicate dates/venues and address remaining gaps):\n");
            upcoming.stream()
                .sorted(Comparator.comparing(ProgramCalendar::getEventDate, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(8)
                .forEach(ev -> sb.append("- ")
                    .append(ev.getEventDate())
                    .append(": ")
                    .append(ev.getNotes() != null ? ev.getNotes() : "Community Program")
                    .append(" at ")
                    .append(ev.getLocation() != null ? ev.getLocation() : "TBD")
                    .append("\n"));
            return sb.toString();
        } catch (Exception e) {
            return "EXISTING UPCOMING CALENDAR PROGRAMS: Calendar summary unavailable.";
        }
    }

    private boolean looksLikeProgramJson(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) return false;
        if (raw.containsKey("budgetItem") && !raw.containsKey("eventDate") && !raw.containsKey("title") && !raw.containsKey("notes")) {
            return false;
        }
        return raw.containsKey("eventDate")
            || raw.containsKey("programDate")
            || raw.containsKey("date")
            || raw.containsKey("title")
            || raw.containsKey("programName")
            || raw.containsKey("notes");
    }

    private boolean isMissingMandatoryExplanationFields(Map<String, Object> raw) {
        if (raw == null) return true;
        String rationale = firstNonBlank(
            asCleanString(raw.get("rationale")),
            asCleanString(raw.get("why")),
            asCleanString(raw.get("reason"))
        );
        List<String> steps = asStringList(firstNonNull(
            raw.get("implementationSteps"),
            raw.get("activities"),
            raw.get("steps")
        ));
        return rationale == null || rationale.isBlank() || steps.isEmpty();
    }

    private Map<String, Object> normalizeAndCompletePlan(
            Map<String, Object> raw,
            String conversationalText,
            Long programId,
            Double availableBudget,
            LocalDate today) {

        String title = firstNonBlank(
            asCleanString(raw.get("title")),
            asCleanString(raw.get("programName")),
            asCleanString(raw.get("notes")),
            "Barangay Community Program"
        );

        String dateStr = firstNonBlank(
            asCleanString(raw.get("eventDate")),
            asCleanString(raw.get("programDate")),
            asCleanString(raw.get("date"))
        );
        if (dateStr == null || dateStr.isBlank()) {
            dateStr = today.plusDays(7).toString();
        } else {
            try {
                LocalDate parsed = LocalDate.parse(dateStr.trim());
                if (parsed.isBefore(today)) {
                    dateStr = today.plusDays(7).toString();
                } else {
                    dateStr = parsed.toString();
                }
            } catch (DateTimeParseException ignored) {
                dateStr = today.plusDays(7).toString();
            }
        }

        String startTime = normalizeTimeHHmm(firstNonBlank(
            asCleanString(raw.get("startTime")),
            asCleanString(raw.get("programTime")),
            asCleanString(raw.get("time"))
        ), "09:00");
        String endTime = normalizeTimeHHmm(firstNonBlank(
            asCleanString(raw.get("endTime")),
            asCleanString(raw.get("programendTime")),
            asCleanString(raw.get("programEndTime"))
        ), "12:00");
        String venue = firstNonBlank(
            asCleanString(raw.get("location")),
            asCleanString(raw.get("venue")),
            asCleanString(raw.get("program_place")),
            "Barangay Hall"
        );

        int estimatedBudget = parseSafeInt(
            firstNonNull(raw.get("program_budget"), raw.get("estimatedBudget"), raw.get("cost"), raw.get("budget")),
            0
        );
        double safeAvail = availableBudget != null ? availableBudget : 0.0;

        // 1. Rationale (with fallback from conversational explanation or context)
        String rationale = firstNonBlank(
            asCleanString(raw.get("rationale")),
            asCleanString(raw.get("why")),
            asCleanString(raw.get("reason")),
            extractFallbackRationale(conversationalText, title, venue, estimatedBudget, safeAvail)
        );

        // 2. Target Beneficiaries
        String targetBeneficiaries = firstNonBlank(
            asJoinedText(raw.get("targetBeneficiaries")),
            asJoinedText(raw.get("beneficiaries")),
            asJoinedText(raw.get("targetAudience")),
            inferFallbackBeneficiaries(title, conversationalText)
        );

        // 3. Objectives (2–4 clear goals)
        List<String> objectives = asStringList(firstNonNull(raw.get("objectives"), raw.get("goals")));
        if (objectives.isEmpty()) {
            objectives = buildFallbackObjectives(title, targetBeneficiaries, venue);
        }

        // 4. Implementation Steps / Key Activities
        List<String> implementationSteps = asStringList(firstNonNull(
            raw.get("implementationSteps"),
            raw.get("activities"),
            raw.get("steps")
        ));
        if (implementationSteps.isEmpty()) {
            implementationSteps = extractOrBuildFallbackSteps(conversationalText, title, venue, dateStr, estimatedBudget, targetBeneficiaries);
        }

        // 5. Budget Breakdown
        String budgetBreakdown = formatBudgetBreakdownField(raw.get("budgetBreakdown"), estimatedBudget, safeAvail);

        // 6. Expected Impact
        String expectedImpact = firstNonBlank(
            asCleanString(raw.get("expectedImpact")),
            asCleanString(raw.get("impact")),
            asCleanString(raw.get("expectedOutcome")),
            buildFallbackImpact(title, targetBeneficiaries)
        );

        // 7. Category, Priority & User-Specified Notes
        String category = firstNonBlank(
            asCleanString(raw.get("category")),
            inferFallbackCategory(title)
        );
        String priority = firstNonBlank(
            asCleanString(raw.get("priority")),
            "Medium"
        );
        String userNotes = firstNonBlank(
            asCleanString(raw.get("userNotes")),
            asCleanString(raw.get("additionalDetails")),
            asCleanString(raw.get("customRequirements"))
        );

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("programName",         title);
        plan.put("title",               title);
        plan.put("category",            category);
        plan.put("priority",            priority);
        plan.put("programDate",         dateStr);
        plan.put("date",                dateStr);
        plan.put("eventDate",           dateStr);
        plan.put("programTime",         startTime);
        plan.put("startTime",           startTime);
        plan.put("programendTime",      endTime);
        plan.put("endTime",             endTime);
        plan.put("program_place",       venue);
        plan.put("venue",               venue);
        plan.put("location",            venue);
        plan.put("program_budget",      estimatedBudget);
        plan.put("estimatedBudget",     estimatedBudget);
        plan.put("cost",                estimatedBudget);
        plan.put("programId",           programId != null ? programId : 1L);
        plan.put("rationale",           rationale);
        plan.put("objectives",          objectives);
        plan.put("targetBeneficiaries", targetBeneficiaries);
        plan.put("implementationSteps", implementationSteps);
        plan.put("activities",          implementationSteps);
        plan.put("budgetBreakdown",     budgetBreakdown);
        plan.put("expectedImpact",      expectedImpact);
        plan.put("userNotes",           userNotes != null ? userNotes : "");

        String formattedSummary = buildFormattedPlanSummary(plan);
        plan.put("notes",               formattedSummary);
        plan.put("description",         formattedSummary);

        return plan;
    }

    private String inferFallbackCategory(String title) {
        String lower = title != null ? title.toLowerCase() : "";
        if (lower.contains("flood") || lower.contains("disaster") || lower.contains("evac") || lower.contains("fire") || lower.contains("drill")) return "Disaster Preparedness";
        if (lower.contains("senior") || lower.contains("pwd") || lower.contains("health") || lower.contains("medical") || lower.contains("wellness") || lower.contains("feeding")) return "Health & Welfare";
        if (lower.contains("youth") || lower.contains("sport") || lower.contains("sk") || lower.contains("student")) return "Youth & Sports";
        if (lower.contains("safety") || lower.contains("crime") || lower.contains("patrol") || lower.contains("tanod")) return "Public Safety";
        if (lower.contains("livelihood") || lower.contains("job") || lower.contains("training")) return "Livelihood";
        return "Community Program";
    }

    private List<String> resolveFollowUpSuggestions(List<String> fromModel, List<Map<String, Object>> plans, String userText) {
        List<String> result = new ArrayList<>();
        if (fromModel != null) {
            for (String s : fromModel) {
                if (s != null && !s.isBlank() && result.size() < 4) {
                    result.add(s.trim());
                }
            }
        }
        if (result.size() >= 3) {
            return result;
        }
        if (plans == null || plans.isEmpty()) {
            List<String> defaults = List.of(
                "Generate Based on Barangay Data",
                "Suggest 3 priority programs within budget",
                "Plan a disaster preparedness & evacuation drill",
                "Create a senior citizen & PWD outreach program"
            );
            for (String d : defaults) {
                if (!result.contains(d) && result.size() < 4) result.add(d);
            }
            return result;
        }
        if (plans.size() > 1) {
            List<String> defaults = List.of(
                "Make the second program more budget-friendly",
                "Move the first program to Covered Court",
                "Add a feeding & health checkup program too",
                "Spread the schedule across different weekends"
            );
            for (String d : defaults) {
                if (!result.contains(d) && result.size() < 4) result.add(d);
            }
            return result;
        }
        String singleTitle = asCleanString(plans.get(0).get("programName"));
        String shortTitle = (singleTitle != null && singleTitle.length() <= 35) ? singleTitle : "this program";
        List<String> defaults = List.of(
            "Reduce the budget for " + shortTitle + " by 20%",
            "Change the venue to Covered Court",
            "Add a second complementary program for seniors & PWDs",
            "Expand the implementation steps with volunteer roles"
        );
        for (String d : defaults) {
            if (!result.contains(d) && result.size() < 4) result.add(d);
        }
        return result;
    }

    private String ensureConversationalExplanation(
            String conversationalText,
            List<Map<String, Object>> plans,
            double availableBudget) {
        if (conversationalText != null && conversationalText.trim().length() >= 60) {
            return conversationalText.trim();
        }
        StringBuilder sb = new StringBuilder();
        if (conversationalText != null && !conversationalText.isBlank()) {
            sb.append(conversationalText.trim()).append("\n\n");
        }
        if (plans.size() == 1) {
            Map<String, Object> p = plans.get(0);
            sb.append("Recommended Program: ").append(p.get("programName")).append("\n\n")
              .append("Why This Plan Was Chosen:\n")
              .append(p.get("rationale")).append("\n\n")
              .append("Target Beneficiaries: ").append(p.get("targetBeneficiaries")).append("\n")
              .append("Expected Impact: ").append(p.get("expectedImpact")).append("\n")
              .append(String.format("Estimated Cost: ₱%,d (Available Barangay Budget: ₱%,.2f)",
                  parseSafeInt(p.get("program_budget"), 0), availableBudget));
        } else {
            int totalEst = plans.stream().mapToInt(p -> parseSafeInt(p.get("program_budget"), 0)).sum();
            sb.append("I have prepared a ").append(plans.size()).append("-program recommendation tailored to Barangay San Sebastian:\n\n");
            for (int i = 0; i < plans.size(); i++) {
                Map<String, Object> p = plans.get(i);
                sb.append(i + 1).append(". ").append(p.get("programName"))
                  .append(" (").append(p.get("programDate")).append(", ").append(p.get("program_place"))
                  .append(", Est. ₱").append(String.format("%,d", parseSafeInt(p.get("program_budget"), 0))).append(")\n")
                  .append("• Why: ").append(p.get("rationale")).append("\n")
                  .append("• Beneficiaries: ").append(p.get("targetBeneficiaries")).append("\n")
                  .append("• Expected Impact: ").append(p.get("expectedImpact")).append("\n\n");
            }
            sb.append(String.format("Combined Estimated Cost: ₱%,d out of ₱%,.2f available barangay funds.", totalEst, availableBudget));
        }
        return sb.toString().trim();
    }

    private void populateSuggestedProgramDetails(SuggestedProgram program, Map<String, Object> programData) {
        String budgetBreakdown = asCleanString(programData.get("budgetBreakdown"));
        program.setBudgetBreakdown(budgetBreakdown != null ? budgetBreakdown : "");

        String submittedNotes = asCleanString(programData.get("notes"));
        String generatedSummary = buildFormattedPlanSummary(programData);
        if (submittedNotes != null && !submittedNotes.isBlank() && !submittedNotes.equals(program.getProgramName())) {
            program.setNotes(submittedNotes);
        } else {
            program.setNotes(generatedSummary);
        }

        // Persist structured detail metadata as JSON inside SuggestedProgram.description (TEXT column)
        // so reopening a saved suggestion in ProgramPlanner.html restores all structured sections cleanly.
        Map<String, Object> structuredMeta = extractStructuredDetailsOnly(programData);
        if (!structuredMeta.isEmpty()) {
            try {
                program.setDescription(createLenientMapper().writeValueAsString(structuredMeta));
            } catch (Exception e) {
                program.setDescription(program.getNotes());
            }
        } else {
            String desc = asCleanString(programData.get("description"));
            program.setDescription(desc != null && !desc.isBlank() ? desc : program.getNotes());
        }
    }

    private Map<String, Object> extractStructuredDetailsOnly(Map<String, Object> data) {
        Map<String, Object> meta = new LinkedHashMap<>();
        if (data == null) return meta;
        String category = asCleanString(data.get("category"));
        String priority = asCleanString(data.get("priority"));
        String userNotes = firstNonBlank(asCleanString(data.get("userNotes")), asCleanString(data.get("additionalDetails")));
        String rationale = asCleanString(data.get("rationale"));
        List<String> objectives = asStringList(data.get("objectives"));
        String beneficiaries = asJoinedText(data.get("targetBeneficiaries"));
        List<String> steps = asStringList(firstNonNull(data.get("implementationSteps"), data.get("activities")));
        String breakdown = asCleanString(data.get("budgetBreakdown"));
        String impact = asCleanString(data.get("expectedImpact"));

        if (category != null && !category.isBlank()) meta.put("category", category);
        if (priority != null && !priority.isBlank()) meta.put("priority", priority);
        if (userNotes != null && !userNotes.isBlank()) meta.put("userNotes", userNotes);
        if (rationale != null && !rationale.isBlank()) meta.put("rationale", rationale);
        if (!objectives.isEmpty()) meta.put("objectives", objectives);
        if (beneficiaries != null && !beneficiaries.isBlank()) meta.put("targetBeneficiaries", beneficiaries);
        if (!steps.isEmpty()) meta.put("implementationSteps", steps);
        if (breakdown != null && !breakdown.isBlank()) meta.put("budgetBreakdown", breakdown);
        if (impact != null && !impact.isBlank()) meta.put("expectedImpact", impact);
        return meta;
    }

    private String resolveCalendarEventDescription(Map<String, Object> payload) {
        String explicitDesc = asCleanString(payload.get("description"));
        Map<String, Object> structured = extractStructuredDetailsOnly(payload);

        // If the user already reviewed/edited a rich multi-section description in the modal, keep their exact edits.
        if (explicitDesc != null && !explicitDesc.isBlank()) {
            if (structured.isEmpty() || explicitDesc.length() >= 80 || explicitDesc.contains("WHY THIS PLAN") || explicitDesc.contains("Rationale")) {
                return explicitDesc;
            }
            String structuredText = buildFormattedPlanSummary(payload);
            return structuredText.isBlank() ? explicitDesc : (explicitDesc + "\n\n" + structuredText);
        }

        if (!structured.isEmpty()) {
            return buildFormattedPlanSummary(payload);
        }
        return "";
    }

    private String buildFormattedPlanSummary(Map<String, Object> data) {
        if (data == null) return "";
        String category = asCleanString(data.get("category"));
        String priority = asCleanString(data.get("priority"));
        String userNotes = firstNonBlank(asCleanString(data.get("userNotes")), asCleanString(data.get("additionalDetails")));
        String rationale = asCleanString(data.get("rationale"));
        String beneficiaries = asJoinedText(data.get("targetBeneficiaries"));
        List<String> objectives = asStringList(data.get("objectives"));
        List<String> steps = asStringList(firstNonNull(data.get("implementationSteps"), data.get("activities")));
        String breakdown = asCleanString(data.get("budgetBreakdown"));
        String impact = asCleanString(data.get("expectedImpact"));

        StringBuilder sb = new StringBuilder();
        if ((category != null && !category.isBlank()) || (priority != null && !priority.isBlank())) {
            sb.append("CATEGORY / PRIORITY: ")
              .append(category != null && !category.isBlank() ? category : "Community Program")
              .append(" · Priority: ")
              .append(priority != null && !priority.isBlank() ? priority : "Medium")
              .append("\n\n");
        }
        if (rationale != null && !rationale.isBlank()) {
            sb.append("WHY THIS PLAN (RATIONALE):\n").append(rationale.trim()).append("\n\n");
        }
        if (userNotes != null && !userNotes.isBlank()) {
            sb.append("USER-SPECIFIED REQUIREMENTS / NOTES:\n").append(userNotes.trim()).append("\n\n");
        }
        if (beneficiaries != null && !beneficiaries.isBlank()) {
            sb.append("TARGET BENEFICIARIES:\n").append(beneficiaries.trim()).append("\n\n");
        }
        if (!objectives.isEmpty()) {
            sb.append("OBJECTIVES:\n");
            for (String obj : objectives) {
                sb.append("• ").append(stripLeadingBulletOrNumber(obj)).append("\n");
            }
            sb.append("\n");
        }
        if (!steps.isEmpty()) {
            sb.append("IMPLEMENTATION STEPS / KEY ACTIVITIES:\n");
            for (int i = 0; i < steps.size(); i++) {
                sb.append(i + 1).append(". ").append(stripLeadingBulletOrNumber(steps.get(i))).append("\n");
            }
            sb.append("\n");
        }
        if (breakdown != null && !breakdown.isBlank()) {
            sb.append("BUDGET BREAKDOWN:\n").append(breakdown.trim()).append("\n\n");
        }
        if (impact != null && !impact.isBlank()) {
            sb.append("EXPECTED IMPACT:\n").append(impact.trim());
        }
        return sb.toString().trim();
    }

    private String extractFallbackRationale(String conversationalText, String title, String venue, int estBudget, double availBudget) {
        if (conversationalText != null && !conversationalText.isBlank()) {
            String[] paragraphs = conversationalText.split("\\n\\s*\\n");
            for (String p : paragraphs) {
                String clean = p.replaceAll("[#*`]+", "").trim();
                if (clean.length() >= 45
                        && !clean.toLowerCase().startsWith("here is")
                        && !clean.toLowerCase().startsWith("detailed budget")
                        && !clean.startsWith("•")
                        && !clean.startsWith("1.")) {
                    return clean.length() > 360 ? clean.substring(0, 357).trim() + "..." : clean;
                }
            }
        }
        String budgetNote = availBudget > 0
            ? String.format("Its estimated cost of ₱%,d fits responsibly within Barangay San Sebastian's ₱%,.2f available budget.", estBudget, availBudget)
            : String.format("Designed as a practical ₱%,d community intervention at %s.", estBudget, venue);
        return String.format(
            "%s is recommended to address priority community safety, welfare, and service needs in Barangay San Sebastian at %s. %s",
            title, venue, budgetNote
        );
    }

    private String inferFallbackBeneficiaries(String title, String conversationalText) {
        String combined = ((title != null ? title : "") + " " + (conversationalText != null ? conversationalText : "")).toLowerCase();
        List<String> groups = new ArrayList<>();
        if (combined.contains("senior") || combined.contains("elder")) groups.add("Senior citizens");
        if (combined.contains("pwd") || combined.contains("disabil")) groups.add("Persons with Disabilities (PWDs)");
        if (combined.contains("youth") || combined.contains("student") || combined.contains("sk")) groups.add("Youth and students");
        if (combined.contains("flood") || combined.contains("disaster") || combined.contains("evac") || combined.contains("safety") || combined.contains("hotspot")) {
            groups.add("Households in hazard- and incident-prone zones");
        }
        if (combined.contains("solo parent") || combined.contains("4ps") || combined.contains("livelihood")) {
            groups.add("Solo parents, 4Ps beneficiaries, and job-seeking residents");
        }
        if (groups.isEmpty()) {
            return "General residents and households of Barangay San Sebastian";
        }
        return String.join(", ", groups) + " in Barangay San Sebastian";
    }

    private List<String> buildFallbackObjectives(String title, String beneficiaries, String venue) {
        return List.of(
            "Deliver accessible \"" + title + "\" services directly to " + beneficiaries,
            "Strengthen preventive community readiness, health, or neighborhood safety across Barangay San Sebastian",
            "Maximize resident participation at " + venue + " while staying strictly within allocated barangay funds"
        );
    }

    private List<String> extractOrBuildFallbackSteps(
            String conversationalText,
            String title,
            String venue,
            String dateStr,
            int estBudget,
            String beneficiaries) {
        if (conversationalText != null && !conversationalText.isBlank()) {
            List<String> extracted = new ArrayList<>();
            for (String line : conversationalText.split("\\r?\\n")) {
                String t = line.replaceAll("[*`]+", "").trim();
                if (t.matches("^(?:[•\\-]|\\d+[\\.)])\\s+.+") && !t.contains("₱") && !t.toLowerCase().contains("shopee") && !t.toLowerCase().contains("lazada")) {
                    String item = stripLeadingBulletOrNumber(t);
                    if (item.length() >= 15 && item.length() <= 200) {
                        extracted.add(item);
                    }
                }
                if (extracted.size() >= 5) break;
            }
            if (extracted.size() >= 2) {
                return extracted;
            }
        }
        return List.of(
            "Coordinate venue setup at " + venue + " and assign barangay staff, committee leads, and tanod support",
            String.format("Procure required supplies, materials, and refreshments within the ₱%,d budget allocation", estBudget),
            "Publish barangay announcement and notify " + beneficiaries + " ahead of " + dateStr,
            "Conduct registration, main program activities, attendance tracking, and post-event budget liquidation"
        );
    }

    private String formatBudgetBreakdownField(Object rawBreakdown, int estBudget, double availBudget) {
        String text = null;
        if (rawBreakdown instanceof String s && !s.isBlank()) {
            text = s.trim();
        } else if (rawBreakdown instanceof List<?> list && !list.isEmpty()) {
            text = list.stream()
                .map(item -> "• " + stripLeadingBulletOrNumber(String.valueOf(item)))
                .collect(Collectors.joining("\n"));
        } else if (rawBreakdown instanceof Map<?, ?> map && !map.isEmpty()) {
            text = map.entrySet().stream()
                .map(e -> "• " + e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("\n"));
        }

        String fitLine = availBudget > 0
            ? (estBudget <= availBudget
                ? String.format("Budget Check: Estimated ₱%,d fits within ₱%,.2f available barangay budget.", estBudget, availBudget)
                : String.format("Budget Warning: Estimated ₱%,d exceeds ₱%,.2f available barangay budget.", estBudget, availBudget))
            : String.format("Total Estimated Cost: approx. ₱%,d", estBudget);

        if (text != null && !text.isBlank()) {
            if (!text.toLowerCase().contains("available") && !text.toLowerCase().contains("budget check")) {
                return text + "\n" + fitLine;
            }
            return text;
        }

        if (estBudget <= 0) {
            return "• Venue & Manpower: Existing barangay facilities and staff (₱0)\n• " + fitLine;
        }
        int supplies = (int) Math.round(estBudget * 0.45);
        int refreshments = (int) Math.round(estBudget * 0.35);
        int logistics = (int) Math.round(estBudget * 0.10);
        int contingency = Math.max(0, estBudget - supplies - refreshments - logistics);
        return String.format(
            "1. Program Materials & Supplies: approx. ₱%,d\n"
            + "2. Participant Refreshments & Water: approx. ₱%,d\n"
            + "3. Venue Setup, Printing & Logistics: approx. ₱%,d\n"
            + "4. Contingency Reserve (10%%): approx. ₱%,d\n"
            + "%s",
            supplies, refreshments, logistics, contingency, fitLine
        );
    }

    private String buildFallbackImpact(String title, String beneficiaries) {
        return "Measurable improvement in community awareness, service coverage, and resident engagement for "
            + beneficiaries + " following completion of \"" + title + "\".";
    }

    private Object firstNonNull(Object... values) {
        if (values == null) return null;
        for (Object v : values) {
            if (v != null) return v;
        }
        return null;
    }

    private String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private String asCleanString(Object val) {
        if (val == null) return null;
        if (val instanceof String s) return s.trim();
        return String.valueOf(val).trim();
    }

    private String asJoinedText(Object val) {
        if (val == null) return null;
        if (val instanceof List<?> list) {
            return list.stream()
                .filter(java.util.Objects::nonNull)
                .map(o -> String.valueOf(o).trim())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.joining(", "));
        }
        return asCleanString(val);
    }

    private List<String> asStringList(Object val) {
        if (val == null) return List.of();
        if (val instanceof List<?> list) {
            return list.stream()
                .filter(java.util.Objects::nonNull)
                .map(o -> stripLeadingBulletOrNumber(String.valueOf(o).trim()))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
        }
        String str = asCleanString(val);
        if (str == null || str.isEmpty()) return List.of();
        return Arrays.stream(str.split("\\r?\\n|(?<=\\.)\\s+(?=\\d+[\\.)])"))
            .map(this::stripLeadingBulletOrNumber)
            .filter(s -> !s.isEmpty())
            .collect(Collectors.toList());
    }

    private String stripLeadingBulletOrNumber(String text) {
        if (text == null) return "";
        return text.replaceFirst("^(?:[•\\-*]+|\\d+[\\.)])\\s*", "").trim();
    }

    private String normalizeTimeHHmm(String raw, String fallback) {
        LocalTime parsed = parseSafeLocalTime(raw, null);
        if (parsed != null) {
            return String.format("%02d:%02d", parsed.getHour(), parsed.getMinute());
        }
        return fallback;
    }

    private LocalTime parseSafeLocalTime(String raw, LocalTime fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        String t = raw.trim().toUpperCase();
        try {
            return LocalTime.parse(t);
        } catch (DateTimeParseException ignored) {}

        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d{1,2}):(\\d{2})(?::\\d{2})?\\s*(AM|PM)?$")
                .matcher(t);
        if (m.matches()) {
            try {
                int hour = Integer.parseInt(m.group(1));
                int min = Integer.parseInt(m.group(2));
                String ampm = m.group(3);
                if ("PM".equals(ampm) && hour < 12) hour += 12;
                else if ("AM".equals(ampm) && hour == 12) hour = 0;
                if (hour >= 0 && hour <= 23 && min >= 0 && min <= 59) {
                    return LocalTime.of(hour, min);
                }
            } catch (Exception ignored) {}
        }
        return fallback;
    }

    private int parseSafeInt(Object val, int fallback) {
        if (val == null) return fallback;
        if (val instanceof Number n) return Math.max(0, (int) Math.round(n.doubleValue()));
        String cleaned = String.valueOf(val).replaceAll("[^0-9.\\-]", "").trim();
        if (cleaned.isEmpty()) return fallback;
        try {
            return Math.max(0, (int) Math.round(Double.parseDouble(cleaned)));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

}
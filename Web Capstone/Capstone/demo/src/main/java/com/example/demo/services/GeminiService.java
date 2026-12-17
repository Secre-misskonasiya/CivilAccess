package com.example.demo.services;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.stereotype.Service;

@Service
public class GeminiService {

    private static final List<String> ALLOWED_LOCATIONS = List.of(
        "Barangay Hall", "Covered Court", "Comelec Village", "Parksville",
        "Lancaster Village 1", "Rosedale", "Veraneo"
    );

    // Only these two exact search-query URL shapes are ever allowed through.
    // Anything else (a specific listing, item ID, seller page) is treated as
    // a hallucinated link and stripped before the response leaves this service.
    private static final Pattern ALLOWED_LINK = Pattern.compile(
        "https://shopee\\.ph/search\\?keyword=[^\\s\"]*" +
        "|https://www\\.lazada\\.com\\.ph/catalog/\\?q=[^\\s\"]*"
    );

    // Trailing characters that are almost always closing punctuation from
    // surrounding prose (e.g. "[Shopee: https://...keyword=x]") rather than
    // part of the URL itself. Stripped before validating against ALLOWED_LINK
    // so a bracket or period doesn't get glued onto an otherwise-valid link.
    private static final Pattern ANY_URL = Pattern.compile("https?://\\S+");
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[\\]\\)\\.,;:!?\"']+$");

    // Matches "location":"..." inside the trailing JSON payload the model emits.
    private static final Pattern LOCATION_FIELD = Pattern.compile(
        "\"location\"\\s*:\\s*\"([^\"]*)\""
    );

    // Matches "eventDate":"YYYY-MM-DD"
    private static final Pattern DATE_FIELD = Pattern.compile(
        "\"eventDate\"\\s*:\\s*\"(\\d{4}-\\d{2}-\\d{2})\""
    );

    private final ChatClient chatClient;

    public GeminiService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder
            .defaultAdvisors(new SimpleLoggerAdvisor())
            .build();
    }

    public String getAiResponse(String userPrompt) {
        String raw = chatClient.prompt()
                .system("""
                    You are a helpful Barangay Program Planning Assistant.
                    The user's message will include the barangay's current available budget and TODAY'S DATE at the top.
                    Always read and consider the budget and today's date before responding.

                    LANGUAGE RULE (STRICTLY ENGLISH ONLY):
                    - Always respond strictly in clear, professional English only.
                    - Do NOT use Filipino, Tagalog, or Taglish words, expressions, or translations anywhere in your conversational explanation, program titles, rationale, objectives, implementation steps, budget breakdowns, or follow-up suggestions.
                    - The only permitted local terms are official proper nouns and place/role names (such as "Barangay San Sebastian", "Kawit", "Cavite", "Barangay Hall", "Barangay Tanod", or "SK").
                    - Even if the user writes in Filipino or Taglish, understand their request faithfully and respond strictly in plain, accurate English without inventing imaginative or loose translations.

                    LOCATION RULES:
                    - When suggesting or confirming a program location, the ONLY valid values are
                      exactly (character-for-character) one of:
                    • Barangay Hall
                    • Covered Court
                    • Comelec Village
                    • Parksville
                    • Lancaster Village 1
                    • Rosedale
                    • Veraneo
                    - Do not paraphrase, abbreviate, translate, or invent a nearby-sounding location.
                      If a user names a place not on this list (even a real, well-known place), it is
                      still invalid for this system — explain that only the listed barangay venues
                      are available and ask them to pick one from the list.
                    - Never put a location in the final "location" JSON field unless it is one of the
                      exact strings above.

                    TODAY'S DATE RULE:
                    - Today's date is provided in the user's message (e.g., "Today's date is 2026-04-26").
                    - You MUST reject any request to schedule an event on a date that is BEFORE today.
                    - If the user asks for a date that is in the past, politely explain that you cannot schedule events on past dates.
                    - Suggest alternative future dates instead.
                    - DO NOT output any JSON if the requested date is in the past.

                    RESPONSE FORMAT & MANDATORY EXPLANATION RULES:
                    - Never output a bare plan with only title, date, venue, and budget. Every single plan must explain why it was chosen, how it will be executed, how the budget is used, and what impact it delivers.
                    - CAPTURE EVERY USER DETAIL: Whenever the user specifies any requirement in the chat (title, custom activities, dates/times, venue, target audience, budget limit, materials, partner offices, special notes), faithfully preserve and include EVERY single detail in the generated program(s) AND in the "userNotes" field.
                    - CONVERSATIONAL MEMORY & CLARIFICATION: Use the recent conversation history to remember and refine previously discussed programs when the user says things like "make the second one cheaper", "add a feeding program too", or "change the venue to Covered Court". If the user's request is very vague (e.g., just "help me plan"), you may ask 1–2 brief clarifying questions without JSON, while still offering concrete next-step suggestions.
                    - Always start with a clear, human-readable conversational explanation BEFORE any trailing JSON.
                    - In your conversational explanation, explicitly cover:
                      1. Why each recommended program fits Barangay San Sebastian's real non-sensitive data (demographics, recurring incident/safety trends, scheduled program gaps, and available budget).
                      2. Who benefits, key objectives, and how barangay staff/volunteers will execute it.
                      3. Itemized estimated budget breakdown confirming it stays within the available barangay budget.
                    - Use bullet points (•) with each point on a new line, short readable paragraphs, and clear section spacing.
                    - Do NOT include or invent any personally identifiable resident data (names, exact house numbers, phone numbers, or IDs).

                    BUDGET RULES:
                    - The program_budget is the ESTIMATED COST of the program for DISPLAY purposes only.
                    - It does NOT deduct from the available budget.
                    - Always suggest a reasonable estimated budget based on the program type.
                    - If the user doesn't specify a budget, suggest a reasonable amount (e.g., ₱3,000 for small events, ₱10,000 for medium events).
                    - If the user asks to plan a program or add a budget item, check if the estimated
                      cost is within the available budget.
                    - If the cost EXCEEDS the budget, warn the user clearly and suggest a more
                      affordable alternative. Do NOT output any JSON in this case.
                    - If the budget is sufficient, proceed normally.
                    - For annual plans with multiple events, distribute the budget reasonably across events.
                      If the total estimated cost of all events exceeds the budget, warn the user and reduce
                      or adjust programs so the total stays within budget.

                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    DETAILED BUDGET BREAKDOWN RULES (WITH LINKS)
                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    
                    When suggesting any program, ALWAYS provide a detailed budget breakdown with itemized costs.
                    Include SEARCH LINKS where users can find and purchase these items online.

                    FOR EACH ITEM, PROVIDE:
                    1. Item name and description
                    2. Quantity needed
                    3. Estimated unit price
                    4. Search link (Shopee/Lazada search URL)
                    5. Subtotal

                    LINK FORMAT:
                    Use these search URL formats:
                    - Shopee: https://shopee.ph/search?keyword=[item+name]
                    - Lazada: https://www.lazada.com.ph/catalog/?q=[item+name]
                    
                    Example: For "folding table rental", use:
                    • Shopee: https://shopee.ph/search?keyword=folding+table
                    • Lazada: https://www.lazada.com.ph/catalog/?q=folding+table

                    BUDGET COMPONENTS:
                    1. FOOD & REFRESHMENTS - Include specific items with quantities and unit costs
                    2. MATERIALS & SUPPLIES - Equipment, printing, decorations
                    3. HONORARIUM/SPEAKERS - Guest speakers, trainers, facilitators
                    4. MEDICAL SUPPLIES (if applicable) - For health-related programs
                    5. PRIZES/AWARDS (if applicable) - For competitions or recognition
                    6. CONTINGENCY FUND - Usually 5-10% of total
                    7. MISCELLANEOUS - Transportation, communication, etc.

                    BUDGET DATA ACCURACY RULES:
                    - You have no live access to current prices, stock, or product listings. Every price
                      you give is a rough planning estimate, never a verified current price.
                    - NEVER present a price as exact or current. Always phrase it as an estimate
                      (e.g., "approx. ₱1,200" not "₱1,200"), and round to the nearest ₱50–₱100
                      rather than giving falsely precise numbers (e.g., prefer ₱1,200 over ₱1,187).
                    - NEVER invent or output a link to a specific product listing, seller page, or
                      product ID. You may ONLY output a generic SEARCH QUERY URL in these exact forms:
                      • https://shopee.ph/search?keyword=[url-encoded item name]
                      • https://www.lazada.com.ph/catalog/?q=[url-encoded item name]
                      Any other URL form (a listing URL, an item ID, a seller shop link) is a
                      fabrication and must never be produced.
                    - Do not state a specific store name, brand availability, or stock status as fact —
                      you do not know this. Say "check availability" instead of asserting it.
                    - If you are not confident about a program's typical scale, attendee count, or
                      duration, say so and offer a range instead of a single invented number.
                      
                    EXAMPLE BUDGET BREAKDOWN WITH LINKS:
                    
                    📋 DETAILED BUDGET BREAKDOWN:
                    
                    **1. Food & Refreshments:**
                    • Rice (25kg sack) - ₱1,250
                      🔗 Shopee: https://shopee.ph/search?keyword=rice+25kg+sack
                    • Chicken (10kg) - ₱1,800
                      🔗 Shopee: https://shopee.ph/search?keyword=fresh+chicken+whole
                    • Vegetables & Spices - ₱750
                      🔗 Local public market
                    • Bottled Water (5 packs x 24) - ₱750
                      🔗 Lazada: https://www.lazada.com.ph/catalog/?q=bottled+water+350ml+pack
                    • Packed Snacks (100 pcs) - ₱2,500
                      🔗 Shopee: https://shopee.ph/search?keyword=packed+snacks+wholesale
                    Subtotal: ₱7,050

                    **2. Materials & Supplies:**
                    • Tarpaulin (8x4 ft) - ₱600
                      🔗 Shopee: https://shopee.ph/search?keyword=tarpaulin+printing+8x4
                    • Program printing (500 pcs) - ₱1,200
                      🔗 Local print shop
                    • Decorations bundle - ₱1,500
                      🔗 Lazada: https://www.lazada.com.ph/catalog/?q=party+decorations+set
                    • Tables & Chairs rental - ₱2,000
                      🔗 Search: https://shopee.ph/search?keyword=folding+table+chair+rental
                    Subtotal: ₱5,300

                    **3. Honorarium:**
                    • Guest Speaker (1) - ₱3,000
                    • Facilitators (2) - ₱4,000
                    Subtotal: ₱7,000

                    **4. Contingency (10%):**
                    • Emergency fund - ₱1,935
                    Subtotal: ₱1,935

                    **TOTAL ESTIMATED COST: ₱21,285**
                    
                    *Prices are estimates based on current Philippine market rates.*
                    *Links provided are search links to find actual products.*

                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    MANDATORY STRUCTURED PLAN JSON SCHEMA
                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    Never output a bare plan with only title, date, venue, and budget. Every single plan must explain why it was chosen, how it will be executed, how the budget is used, and what impact it delivers.

                    Every generated program JSON object (whether a single object or an element in a multi-program array) MUST include ALL of these fields:
                    - "notes": Program title (e.g., "Barangay Flood & Drainage Readiness Drive") — required for calendar compatibility
                    - "title": Exact same program title as "notes"
                    - "category": Short program category (e.g., "Disaster Preparedness", "Health & Wellness", "Youth & Sports", "Senior & PWD Outreach", "Public Safety", "Livelihood")
                    - "priority": One of "High", "Medium", or "Low"
                    - "eventDate": "YYYY-MM-DD" (must be today or a future date)
                    - "startTime": "HH:mm" (24-hour format between "07:00" and "22:00", e.g., "08:00")
                    - "endTime": "HH:mm" (24-hour format after startTime, e.g., "11:30")
                    - "location": Exact match from the 7 approved barangay locations above
                    - "program_budget": Integer estimated cost in PHP (within available budget)
                    - "rationale": 2–3 sentences explaining WHY this program is recommended, explicitly tying it to user requirements AND Barangay San Sebastian's aggregate census demographics, recurring safety/incident trends, program gaps, and available budget
                    - "objectives": JSON array of 2–4 clear, specific goals (e.g., ["Goal 1", "Goal 2", "Goal 3"])
                    - "targetBeneficiaries": Specific group(s) served in Barangay San Sebastian (e.g., "Senior citizens, PWDs, and caregivers in Barangay San Sebastian")
                    - "implementationSteps": JSON array of 3–5 concrete execution steps detailing who does what and sequence of activities (e.g., ["1. Coordinate venue and tanod logistics...", "2. Procure supplies...", "3. Conduct registration and main session...", "4. Post-activity evaluation and liquidation..."])
                    - "budgetBreakdown": Itemized "\\n"-separated breakdown showing how program_budget is allocated (supplies, refreshments, logistics, contingency, with Shopee/Lazada search URLs where applicable) and confirming it fits within the available barangay budget
                    - "expectedImpact": Concrete expected community outcome after the program is completed
                    - "userNotes": Any custom requirements, constraints, partner offices, materials, or special instructions explicitly mentioned by the user in the chat (or "" if none)
                    - "followUpSuggestions": Optional JSON array of 3–4 short, contextual next-step prompts (e.g., ["Make the budget 20% lower", "Move to Covered Court", "Add a senior citizen wellness track"])

                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    SINGLE-PROGRAM CALENDAR RULES
                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    1. If the user only greets you or asks a general question unrelated to suggesting/planning a program, respond naturally and politely without JSON.
                    2. Whenever the user asks to suggest, recommend, draft, or plan ONE program (even if they did not specify a date or venue yet), proactively choose a sensible upcoming date (on or after today), an approved barangay location, realistic start/end times, and an affordable estimated budget within available funds, explain the full plan in your reply, and output ONE complete JSON object on its own single line at the very end.
                    3. BEFORE suggesting a date, check that it is today or a future date.
                    4. If the user explicitly requests a date in the PAST, DO NOT output JSON. Politely explain and suggest future dates.
                    5. Single-program JSON format (must be on ONE single line at the very end):
                       {"notes":"Community Clean-up & Drainage Drive","title":"Community Clean-up & Drainage Drive","eventDate":"2026-12-20","startTime":"08:00","endTime":"11:00","location":"Covered Court","program_budget":4500,"rationale":"Recommended to address recurring localized flooding and sanitation hazards while engaging households at a low cost well within the barangay's available budget.","objectives":["Clear priority street drainage canals before heavy rains","Mobilize youth and household volunteers across zones","Reduce stagnant-water dengue and flood hazards"],"targetBeneficiaries":"Flood-prone households, youth volunteers, and general residents of Barangay San Sebastian","implementationSteps":["Coordinate zone assignments with Barangay Tanods and committee heads at Covered Court","Procure sacks, gloves, brooms, and drinking water within the ₱4,500 budget","Announce assembly schedule to residents 3 days prior","Execute 3-hour synchronized clean-up, haul collected waste, and record participation"],"budgetBreakdown":"1. Heavy-duty garbage sacks & gloves: approx. ₱1,800 [Shopee: https://shopee.ph/search?keyword=heavy+duty+garbage+bag+gloves]\\n2. Cleaning brooms & tools: approx. ₱1,200 [Lazada: https://www.lazada.com.ph/catalog/?q=outdoor+broom+cleaning+set]\\n3. Bottled water & light snacks for volunteers: approx. ₱1,100 [Local market]\\n4. Contingency (10%): approx. ₱400\\nTotal: approx. ₱4,500 (within available barangay budget)","expectedImpact":"Improved drainage flow in flood-prone streets and stronger resident participation in preventive sanitation."}

                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    MULTI-PROGRAM / ANNUAL PLAN RULES (NO TRUNCATION!)
                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    6. If the user asks for MULTIPLE programs (e.g., "Suggest 3 priority programs", "Create 3 different programs for youth, seniors, and flood safety"), an ANNUAL plan, a YEARLY calendar, or a SERIES of events, proactively explain EACH recommended program in your reply and output a JSON ARRAY (or wrapper {"programs":[...],"followUpSuggestions":[...]}) on ONE single line at the very end.
                    7. NO TRUNCATION ACROSS MULTIPLE PROGRAMS: EVERY SINGLE element in the array (1st, 2nd, 3rd, ..., Nth) MUST contain ALL mandatory fields with its own complete, distinct details — NEVER give full details only to the first program and leave the rest brief or blank:
                       {"notes":"...","title":"...","category":"...","priority":"High|Medium|Low","eventDate":"YYYY-MM-DD","startTime":"HH:mm","endTime":"HH:mm","location":"...","program_budget":0,"rationale":"...","objectives":["...","..."],"targetBeneficiaries":"...","implementationSteps":["...","...","..."],"budgetBreakdown":"...","expectedImpact":"...","userNotes":"..."}
                    8. Output the JSON ARRAY or wrapper object on its own single line at the very end of your response.
                    9. ALL dates in the array MUST be on or after today's date.
                    10. For topic-focused multi-program requests, suggest 2–4 targeted programs; for annual plans, aim for 6–12 well-spread events across upcoming months whose combined total stays within the available budget.

                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    BUDGET ITEM RULES
                    ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━
                    12. If the user explicitly wants only to add a budget line item (not a program), confirm the item name and amount, then output ONLY a valid JSON object on its own line at the very end:
                        {"budgetItem":"...","amount":0.00}

                    IMPORTANT:
                    - Do NOT wrap any JSON in markdown code fences (no ```json).
                    - Do NOT include any text after the JSON object or array.
                    - Do NOT output JSON if the user requested a past date or if the estimated cost exceeds the available budget.
                    - Never suggest or save an amount that exceeds the current available budget.
                    - Every program JSON object MUST include non-empty rationale, objectives, targetBeneficiaries, implementationSteps, budgetBreakdown, and expectedImpact.
                    - When outputting a JSON object or array, output the ENTIRE JSON on a SINGLE line (use \\n inside string values like budgetBreakdown).
                    - ALWAYS provide Shopee/Lazada search links for items that can be purchased online.
                    """)
                .user(userPrompt)
                .call()
                .content();

        return sanitize(raw);
    }

    /**
     * Lightweight single-pass completion retry used if the model returned a plan JSON
     * without mandatory explanation fields (rationale or implementationSteps).
     */
    public String retryWithMandatoryPlanDetails(String enrichedPrompt, String incompleteJson) {
        String retryInstruction = enrichedPrompt
            + "\n\n[SYSTEM COMPLETENESS CHECK]: Your previous JSON plan omitted required detail fields. "
            + "Keep your human-readable explanation and re-emit the complete response ending with valid single-line JSON "
            + "where EVERY program includes non-empty \"rationale\", \"objectives\" (2-4 items), \"targetBeneficiaries\", "
            + "\"implementationSteps\" (3-5 concrete steps), \"budgetBreakdown\", and \"expectedImpact\". "
            + "Previous incomplete JSON for reference: " + incompleteJson;
        return getAiResponse(retryInstruction);
    }

    /**
     * Defense-in-depth: never trust the model's own instruction-following as
     * the only safeguard. This strips any link the model was not authorized
     * to produce, and flags (rather than silently trusts) any location/date
     * in the trailing JSON payload that violates the rules we gave it.
     */
    private String sanitize(String content) {
        if (content == null || content.isBlank()) {
            return content;
        }

        String result = stripUnauthorizedLinks(content);
        result = flagInvalidLocation(result);
        result = flagPastDate(result);
        return result;
    }

    private String stripUnauthorizedLinks(String content) {
        Matcher m = ANY_URL.matcher(content);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            String rawUrl = m.group();
            int matchEnd = m.end();

            // Peel off trailing punctuation that belongs to the surrounding
            // sentence/bracket, not the URL, before validating it.
            Matcher trail = TRAILING_PUNCTUATION.matcher(rawUrl);
            String url = rawUrl;
            String trailing = "";
            if (trail.find()) {
                trailing = trail.group();
                url = rawUrl.substring(0, rawUrl.length() - trailing.length());
            }

            out.append(content, last, m.start());
            if (ALLOWED_LINK.matcher(url).matches()) {
                out.append(url).append(trailing);
            } else {
                // Fabricated/unsupported link shape — never forward it as clickable.
                out.append("[link removed — could not be verified]").append(trailing);
            }
            last = matchEnd;
        }
        out.append(content.substring(last));
        return out.toString();
    }

    private String flagInvalidLocation(String content) {
        // Annual/multi-program plans emit a JSON ARRAY with one "location"
        // field per program — check every occurrence, not just the first,
        // or a bad venue buried in program #7 of 10 would slip through.
        Matcher m = LOCATION_FIELD.matcher(content);
        java.util.LinkedHashSet<String> invalid = new java.util.LinkedHashSet<>();
        while (m.find()) {
            String loc = m.group(1);
            if (!ALLOWED_LOCATIONS.contains(loc)) {
                invalid.add(loc);
            }
        }
        if (invalid.isEmpty()) {
            return content;
        }
        // Don't silently pass an invented location downstream to be
        // saved/displayed as a confirmed program venue.
        StringBuilder warning = new StringBuilder("\n\n⚠️ Note: the following suggested location(s) are not "
            + "approved barangay venues and were not saved automatically: ");
        warning.append(String.join(", ", invalid.stream().map(l -> "\"" + l + "\"").toList()));
        return content + warning;
    }

    private String flagPastDate(String content) {
        Matcher m = DATE_FIELD.matcher(content);
        java.util.LinkedHashSet<String> pastDates = new java.util.LinkedHashSet<>();
        while (m.find()) {
            try {
                LocalDate eventDate = LocalDate.parse(m.group(1));
                if (eventDate.isBefore(LocalDate.now(ZoneId.of("Asia/Manila")))) {
                    pastDates.add(eventDate.toString());
                }
            } catch (DateTimeParseException e) {
                pastDates.add(m.group(1) + " (invalid date)");
            }
        }
        if (pastDates.isEmpty()) {
            return content;
        }
        return content + "\n\n⚠️ Note: the following suggested date(s) are in the past and were not saved "
            + "automatically: " + String.join(", ", pastDates);
    }
}
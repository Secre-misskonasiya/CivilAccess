package com.example.demo;

import com.example.demo.services.ResidentUserService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResidentIdGenerationTest {

    @Test
    void startsAt0001WhenNoExistingIds() {
        assertEquals("RES-2026-0001", ResidentUserService.computeNextResidentId(2026, Collections.emptyList()));
        assertEquals("RES-2026-0001", ResidentUserService.computeNextResidentId(2026, null));
    }

    @Test
    void incrementsSequentiallyFromExistingLowIds() {
        List<String> existing = Arrays.asList("RES-2026-0001", "RES-2026-0002", "RES-2026-0003");
        assertEquals("RES-2026-0004", ResidentUserService.computeNextResidentId(2026, existing));
    }

    @Test
    void startsLowWhenOnlyLegacyRandomIdsExist() {
        List<String> existing = Arrays.asList("RES-2026-4812", "RES-2026-9103");
        assertEquals("RES-2026-0001", ResidentUserService.computeNextResidentId(2026, existing));
    }

    @Test
    void incrementsLowSequenceEvenWithLegacyRandomIdsPresent() {
        List<String> existing = Arrays.asList("RES-2026-0001", "RES-2026-0002", "RES-2026-4812", "RES-2026-9103");
        assertEquals("RES-2026-0003", ResidentUserService.computeNextResidentId(2026, existing));
    }

    @Test
    void doesNotReuseDeletedIdsInLowSequence() {
        List<String> existing = Arrays.asList("RES-2026-0001", "RES-2026-0003");
        assertEquals("RES-2026-0004", ResidentUserService.computeNextResidentId(2026, existing));
    }

    @Test
    void skipsCollisionWhenRollingPast999() {
        List<String> existing = Arrays.asList("RES-2026-0999", "RES-2026-1000");
        assertEquals("RES-2026-1001", ResidentUserService.computeNextResidentId(2026, existing));
    }

    @Test
    void ignoresOtherYearsAndMalformedIds() {
        List<String> existing = Arrays.asList("RES-2025-0042", "INVALID", "RES-2026-ABCD", "RES-2026-0005");
        assertEquals("RES-2026-0006", ResidentUserService.computeNextResidentId(2026, existing));
    }
}

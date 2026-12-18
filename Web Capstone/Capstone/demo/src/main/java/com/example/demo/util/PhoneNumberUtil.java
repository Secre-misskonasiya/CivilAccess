package com.example.demo.util;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Utility for normalizing Philippine mobile numbers across formats:
 * 09XXXXXXXXX, 639XXXXXXXXX, +639XXXXXXXXX, 9XXXXXXXXX, with optional spaces/dashes/parens.
 */
public final class PhoneNumberUtil {

    private PhoneNumberUtil() {
    }

    /**
     * Normalizes a Philippine mobile number into canonical 11-digit "09XXXXXXXXX" form
     * when recognizable, or digits-only otherwise. Returns null for blank input.
     */
    public static String normalizePhMobile(String raw) {
        if (raw == null) {
            return null;
        }
        String digits = raw.replaceAll("\\D", "");
        if (digits.isEmpty()) {
            return null;
        }
        if (digits.length() == 12 && digits.startsWith("639")) {
            return "0" + digits.substring(2);
        }
        if (digits.length() == 10 && digits.startsWith("9")) {
            return "0" + digits;
        }
        return digits;
    }

    /**
     * Returns digit-only variants (09..., 639..., 9...) for SQL regexp_replace matching
     * so records saved in any PH format cannot collide.
     */
    public static Set<String> getDigitVariants(String raw) {
        Set<String> variants = new LinkedHashSet<>();
        String canonical = normalizePhMobile(raw);
        if (canonical == null) {
            return variants;
        }
        variants.add(canonical);
        if (canonical.length() == 11 && canonical.startsWith("09")) {
            String tenDigits = canonical.substring(1); // 9XXXXXXXXX
            variants.add("63" + tenDigits);            // 639XXXXXXXXX
            variants.add(tenDigits);                   // 9XXXXXXXXX
        }
        String rawDigits = raw.replaceAll("\\D", "");
        if (!rawDigits.isEmpty()) {
            variants.add(rawDigits);
        }
        return variants;
    }

    public static boolean isEquivalent(String a, String b) {
        String normA = normalizePhMobile(a);
        String normB = normalizePhMobile(b);
        return normA != null && normA.equals(normB);
    }
}

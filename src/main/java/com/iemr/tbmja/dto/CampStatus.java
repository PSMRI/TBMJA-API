package com.iemr.tbmja.dto;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Where a camp stands, from its visits only (AMRIT has no camp plans, so there is no "upcoming"
 * or "not conducted"): the team still recording visits today, or a camp held earlier.
 */
public enum CampStatus {
    /** The van recorded visits in this village today. */
    ONGOING("Ongoing"),
    /** The van recorded visits in this village in the period, last on an earlier day. */
    CONDUCTED("Conducted");

    public final String label;

    CampStatus(String label) {
        this.label = label;
    }

    public static CampStatus derive(LocalDate lastVisitDay, LocalDate today) {
        return lastVisitDay != null && !lastVisitDay.isBefore(today) ? ONGOING : CONDUCTED;
    }

    /** Accepts "CONDUCTED", "conducted", "Ongoing"... */
    public static CampStatus parse(String raw) {
        if (raw == null) return null;
        String k = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (CampStatus s : values()) if (s.name().equals(k)) return s;
        return null;
    }

    /** Comma-separated list; unknown words are rejected (null). Empty input = empty set. */
    public static Set<CampStatus> parseList(String raw) {
        Set<CampStatus> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) return out;
        for (String part : raw.split(",")) {
            if (part.isBlank()) continue;
            CampStatus s = parse(part);
            if (s == null) return null;
            out.add(s);
        }
        return out;
    }
}

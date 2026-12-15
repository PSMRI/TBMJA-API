package com.iemr.tbmja.dto;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Where a camp stands, from its visits only (AMRIT has no camp plans, so there is no "upcoming"
 * or "not conducted"): the team still recording visits on the last day of the data, or a camp held earlier.
 */
public enum CampStatus {
    /** The van recorded visits in this village on the status day (the last day of the data) or later. */
    ONGOING("Ongoing"),
    /** The van recorded visits in this village in the period, last on an earlier day. */
    CONDUCTED("Conducted");

    public final String label;

    CampStatus(String label) {
        this.label = label;
    }

    /**
     * ONGOING when the camp's last visit day is on or after {@code statusDay}, else CONDUCTED. The status day is the
     * last day the data holds (CampService.statusDay): the day before the last nightly refresh, so a team in the
     * field on that day is ongoing even though today's visits are not in db_reporting yet.
     */
    public static CampStatus derive(LocalDate lastVisitDay, LocalDate statusDay) {
        return lastVisitDay != null && !lastVisitDay.isBefore(statusDay) ? ONGOING : CONDUCTED;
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

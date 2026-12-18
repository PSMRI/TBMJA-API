package com.iemr.tbmja.reporting;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The nightly age bands and the children-15 counts are on the registration date, not the visit or the run day. */
class RegistrationAgeEtlTest {

    private static final String REG_BAND = "TIMESTAMPDIFF(YEAR, m.dob, COALESCE(m.created_date, CURDATE()))";

    @Test
    void derivedTablesAgeOnTheRegistrationDate() {
        for (String sql : new String[] {ReportingProfileSql.personDay("R"), ReportingProfileSql.analysisDay("R"),
                ReportingEtlSql.analysisSelect("R", true), ReportingEtlSql.analysisSelect("R", false)}) {
            assertTrue(sql.contains(REG_BAND), sql);
            assertFalse(sql.contains("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(e.ts"), sql);
            assertFalse(sql.contains("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(sc.fv"), sql);
        }
        assertTrue(ReportingProfileSql.unscreenedArea("R").contains(REG_BAND + " <= 15 child15"));
    }

    @Test
    void swappedTablesAgeOnTheRegistrationDate() {
        String all = ReportingEtlSql.build("I", "D", "R").stream().map(ReportingEtlSql.Step::sql)
                .reduce("", String::concat);
        assertTrue(all.contains(REG_BAND), "build steps");
        assertFalse(all.contains("TIMESTAMPDIFF(YEAR, m.dob, CURDATE())"), "no age on the run day");
        assertFalse(all.contains("TIMESTAMPDIFF(YEAR, m.dob, COALESCE(e.f_ts"), "no age on the first visit");
    }
}

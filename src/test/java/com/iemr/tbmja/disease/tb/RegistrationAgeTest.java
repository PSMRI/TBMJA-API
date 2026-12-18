package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.DashboardFixtures;
import com.iemr.tbmja.testsupport.FakeDb;

/** Every dashboard age (bands, the 15-year split, list and profile age) is worked out on the registration date. */
class RegistrationAgeTest {

    private final FakeDb fake = new FakeDb();

    @Test
    void matrixBucketsAreAgedOnTheRegistrationDate() {
        TbScreeningService tb = new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), Reporting.off());
        for (String k : List.of("a0", "a1", "a5", "a15", "a30", "a60")) {
            String sql = tb.matrixBucketSql(k);
            assertTrue(sql.contains("TIMESTAMPDIFF(YEAR, p.dob, COALESCE(p.reg, CURDATE()))"), sql);
            assertFalse(sql.contains("p.visit"), sql);
        }
    }

    @Test
    void breakdownAgeGroupIsOnTheRegistrationDate() {
        TbIndicatorService t = new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
        String fast = t.breakdownReportingSql(DashboardFixtures.dated(), new HashMap<>());
        assertTrue(fast.contains("TIMESTAMPDIFF(YEAR, p.dob, COALESCE(p.reg, CURDATE())) <= 15"), fast);
        assertTrue(fast.contains("MAX(m.created_date) reg"), fast);
        String live = t.breakdownSql(DashboardFixtures.dated(), new HashMap<>());
        assertTrue(live.contains("MAX(mp.CreatedDate) reg"), live);
    }

    @Test
    void ageFromDobCountsWholeYearsToTheRegistrationDate() {
        assertEquals(14, TbScreeningService.ageFromDob("2010-06-15", "2025-06-14"));
        assertEquals(15, TbScreeningService.ageFromDob("2010-06-15", "2025-06-15"));
        assertEquals(15, TbScreeningService.ageFromDob("2010-06-15", "2025-07-01"));
        assertEquals(0, TbScreeningService.ageFromDob("2026-01-01", "2025-01-01"));
        assertNull(TbScreeningService.ageFromDob(null, "2025-01-01"));
        // no registration date: on today, as before
        assertTrue(TbScreeningService.ageFromDob("2000-01-01", null) >= 26);
    }

    @Test
    void listAgeColumnIsOnTheRegistrationDate() {
        assertEquals(14, TbDiseaseProgram.ageYears("2010-06-15", "2025-06-14 10:30:00"));
        assertEquals(15, TbDiseaseProgram.ageYears("2010-06-15T00:00", "2025-06-15"));
        assertTrue(TbDiseaseProgram.ageYears("2000-01-01", null) >= 26);
        assertNull(TbDiseaseProgram.ageYears(null, "2025-01-01"));
        assertNull(TbDiseaseProgram.ageYears("not a date", "2025-01-01"));
        // born after the registration date: 0, never negative (same as ageFromDob)
        assertEquals(0, TbDiseaseProgram.ageYears("2026-01-01", "2025-01-01"));

        Map<String, Object> raw = new HashMap<>(Map.of("DOB", "2010-06-15", "RegDate", "2025-06-14"));
        Map<String, Object> row = new HashMap<>();
        new TbDiseaseProgram(null, null, null).addDiseaseColumns(raw, row);
        assertEquals(14, row.get("age"));
    }
}

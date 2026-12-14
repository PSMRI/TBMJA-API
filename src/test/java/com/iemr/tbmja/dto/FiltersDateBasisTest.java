package com.iemr.tbmja.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.reporting.Reporting;

class FiltersDateBasisTest {

    private static Filters f(String basis) {
        return Filters.parse(Map.of("from", "2026-02-01", "to", "2026-02-28", "dateBasis", basis));
    }

    @Test
    void parsesOnlyKnownValues() {
        assertEquals("registration", f("Registration").dateBasis);
        assertEquals("screening", f(" screening ").dateBasis);
        assertEquals("", f("visit").dateBasis);
        assertEquals("", Filters.parse(Map.of()).dateBasis);
        assertEquals("registration", f("registration").copy().dateBasis);
    }

    @Test
    void cacheKeyUnchangedWithoutDateBasis() {
        Filters none = f("");
        assertFalse(none.cacheKey("x").contains("|b:"));
        assertTrue(f("registration").cacheKey("x").endsWith("|b:registration"));
        assertTrue(!f("screening").cacheKey("x").equals(f("registration").cacheKey("x")));
    }

    @Test
    void noDateBasisKeepsEachQuerysOwnDate() {
        Filters F = f("");
        assertEquals("AND sc.visit_date >= :from AND sc.visit_date < DATE_ADD(:to, INTERVAL 1 DAY)",
                Reporting.screenDate("sc.visit_date", F));
        assertEquals("", Reporting.regDate("m", F));
        assertFalse(Reporting.byRegistration(F));
        assertFalse(Reporting.byScreening(F));
    }

    @Test
    void registrationMovesTheRangeToTheMappingRow() {
        Filters F = f("registration");
        assertEquals("", Reporting.screenDate("sc.visit_date", F));
        assertEquals("AND m.created_date >= :from AND m.created_date < DATE_ADD(:to, INTERVAL 1 DAY)", Reporting.regDate("m", F));
    }

    @Test
    void dateBasisWithoutDatesChangesNothing() {
        Filters F = Filters.parse(Map.of("dateBasis", "registration"));
        assertFalse(Reporting.byRegistration(F));
        assertEquals("", Reporting.screenDate("sc.visit_date", F));
        assertEquals("", Reporting.regDate("m", F));
    }
}

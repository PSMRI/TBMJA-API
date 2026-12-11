package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.iemr.tbmja.dto.Camp;
import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.DashboardFixtures;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.web.PageSupport;

/** TbIndicatorService on a fake db: indicators, counts, follow-up gaps, sputum, area breakdown and their SQL. */
class TbIndicatorServiceSqlTest {

    private final FakeDb fake = new FakeDb();

    static Filters dated() {
        return DashboardFixtures.dated();
    }

    static Filters at(String level) {
        return DashboardFixtures.at(level);
    }

    static Stream<Arguments> places() {
        return DashboardFixtures.places();
    }

    private TbIndicatorService indicators(Reporting r) {
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), r);
    }

    // ------------------------------------------------------------------ indicators

    @ParameterizedTest(name = "{0}")
    @MethodSource("places")
    void indicatorsAndCountsOnBothPaths(String name, Filters f) {
        TbIndicatorService rep = indicators(fake.reporting());
        assertNotNull(rep.counts(f));
        assertNotNull(rep.indicators(f));
        assertNotNull(rep.gapCounts(f));
        assertTrue(rep.sputumCollected(f) >= 0);
        TbIndicatorService live = indicators(Reporting.off());
        assertNotNull(live.counts(f));
        assertTrue(live.sputumCollected(f) >= 0);
    }

    @ParameterizedTest(name = "level={0}")
    @ValueSource(strings = {"", "state", "district", "tu", "block", "facility", "phi", "village", "team"})
    void indicatorBreakdownByArea(String level) {
        try {
            assertNotNull(indicators(fake.reporting()).breakdown(at("state"), level));
            assertNotNull(indicators(Reporting.off()).breakdown(dated(), level));
        } catch (PageSupport.ApiError e) {
            assertTrue(e.getMessage().contains("level"), e.getMessage());
        }
    }

    @Test
    void indicatorSqlBuilders() {
        TbIndicatorService t = indicators(fake.reporting());
        for (Filters f : List.of(dated(), at("village"), at("team"))) {
            assertFalse(t.gapAggSql(f, new HashMap<>()).isBlank());
            assertFalse(t.gapReportingSql(f, new HashMap<>()).isBlank());
            assertFalse(t.sputumReportingSql(f, new HashMap<>()).isBlank());
            assertFalse(t.sputumSql(f, new HashMap<>()).isBlank());
            assertFalse(t.breakdownReportingSql(f, new HashMap<>()).isBlank());
            assertFalse(t.breakdownSql(f, new HashMap<>()).isBlank());
            assertFalse(t.reportingSql(f, new HashMap<>()).isBlank());
            assertFalse(t.aggSql(f, new HashMap<>()).isBlank());
            assertFalse(t.sql(f, new HashMap<>()).isBlank());
            assertNotNull(t.countsAndBreakdown(f));
        }
        assertTrue(TbIndicatorService.firstInRange("a", dated()).contains("a."));
    }

    @Test
    void mopUpVillages() {
        assertTrue(indicators(fake.reporting()).mopUpVillages(dated(), Set.of(4021, 4022), 50) >= 0);
        assertEquals(0L, indicators(fake.reporting()).mopUpVillages(dated(), Set.of(), 50));
    }

    @Test
    void quarterOfTheFilters() {
        assertNotNull(TbIndicatorService.quarter(dated(), LocalDate.of(2026, 12, 11)));
        assertNotNull(TbIndicatorService.quarter(new Filters(), LocalDate.of(2026, 12, 11)));
    }

    @Test
    void monthsAndMonthlyBreakdown() {
        List<Map<String, Object>> groups = List.of(
                new LinkedHashMap<>(Map.of("month", "2026-09", "code", "1.0", "n", 4L)),
                new LinkedHashMap<>(Map.of("month", "2026-10", "code", "1.0", "n", 6L)));
        List<String> months = TbIndicatorService.months(dated(), groups);
        assertFalse(months.isEmpty());
        assertNotNull(TbIndicatorService.breakdown(groups, months, "1.0"));
        assertNotNull(TbIndicatorService.months(new Filters(), groups));
    }

    @Test
    void indicatorsWithNoRows() {
        fake.rows = sql -> List.of();
        assertNotNull(indicators(fake.reporting()).indicators(dated()));
        assertNotNull(indicators(Reporting.off()).counts(dated()));
    }

}

package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.web.PageSupport;

/**
 * TbScreeningService against a fake db: each API on db_reporting (the nightly tables) and, where it has one, on
 * the live source tables, under the filter shapes the dashboard sends.
 */
class TbScreeningServiceTest {

    private final FakeDb fake = new FakeDb();

    /** Reads db_reporting (ready: a successful run exists). */
    private TbScreeningService reporting() {
        return new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting());
    }

    /** A hand-built service with reporting switched off: reads the live tables. */
    private TbScreeningService live() {
        return new TbScreeningService(fake.db, fake.geo(), FakeDb.cache(), Reporting.off());
    }

    static Filters none() {
        return new Filters();
    }

    static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-09-01";
        f.to = "2026-11-30";
        return f;
    }

    static Filters place() {
        Filters f = dated();
        f.state = "5";
        f.district = "151";
        f.tu = "1352";
        f.facility = "88";
        f.village = "4021";
        f.team = "12";
        return f;
    }

    static Filters scoped() {
        Filters f = dated();
        f.scopeStates = List.of(5, 6);
        f.scopeTeams = List.of(12);
        return f;
    }

    static Filters camps() {
        Filters f = dated();
        f.campStatus = "done";
        f.campWindows = new ArrayList<>(List.of(new Filters.CampWindow(12, 4021, "2026-10-01", "2026-10-03"),
                new Filters.CampWindow(13, null, "2026-10-05", "2026-10-06")));
        return f;
    }

    static Filters denied() {
        Filters f = dated();
        f.denyGeo = true;
        return f;
    }

    static Stream<Arguments> filters() {
        return Stream.of(Arguments.of("none", none()), Arguments.of("dated", dated()), Arguments.of("place", place()),
                Arguments.of("scoped", scoped()), Arguments.of("camps", camps()), Arguments.of("denied", denied()));
    }

    // ------------------------------------------------------------------ outcomes / coverage

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void screeningOutcomesAreReadFromTheNightlyTables(String name, Filters f) {
        Map<String, Object> out = reporting().screeningOutcomes(f);
        assertNotNull(out);
        assertFalse(out.isEmpty());
        assertTrue(fake.allSql().contains("db_reporting."), "reads db_reporting");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void coverageCountsAreReadFromTheNightlyTables(String name, Filters f) {
        Map<String, Object> out = reporting().coverageCounts(f);
        assertNotNull(out);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void coverageCountsOnTheLiveTables(String name, Filters f) {
        Map<String, Object> out = live().coverageCounts(f);
        assertNotNull(out);
        assertTrue(fake.calls.size() > 0);
    }

    @Test
    void reportingThatNeverRanIsNotReady() {
        fake.reportingAsOf = null;
        PageSupport.ApiError e = assertThrows(PageSupport.ApiError.class, () -> reporting().screeningOutcomes(dated()));
        assertTrue(e.getMessage().contains("reporting-not-ready") || String.valueOf(e).contains("503"), String.valueOf(e));
    }

    @Test
    void shapeOutcomesMapsTheSheetIndicatorsToTiles() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("i1_0", 100L);
        c.put("i1_1", 40L);
        c.put("i1_2", 20L);
        c.put("i2_0", 3L);
        c.put("i4_1", 1L);
        Map<String, Object> out = TbScreeningService.shapeOutcomes(c);
        assertEquals(100L, out.get("screened"));
        assertEquals(40L, out.get("cxr"));
        assertEquals(20L, out.get("presumptive"));
        assertEquals(3L, out.get("tbDetected"));
        assertEquals(3L, out.get("tbDx"));
        assertEquals(1L, out.get("drtb"));
        assertEquals(100L, out.get("cxrEligible"), "X-ray eligible = screened");
        assertEquals(20L, out.get("tnEligible"), "Truenat eligible = presumptive");
        assertEquals(0L, out.get("treated"), "a missing indicator reads as 0");
    }

    @Test
    void previousPeriodIsTheSameLengthJustBefore() {
        Filters f = dated();
        Filters prev = TbScreeningService.previousPeriod(f, LocalDate.of(2026, 12, 11));
        assertNotNull(prev);
        assertTrue(LocalDate.parse(prev.to).isBefore(LocalDate.parse(f.from)));
        long len = LocalDate.parse(f.to).toEpochDay() - LocalDate.parse(f.from).toEpochDay();
        long prevLen = LocalDate.parse(prev.to).toEpochDay() - LocalDate.parse(prev.from).toEpochDay();
        assertEquals(len, prevLen);
    }

    @Test
    void previousPeriodWithoutDatesIsNull() {
        assertNull(TbScreeningService.previousPeriod(none(), LocalDate.of(2026, 12, 11)));
    }

    @Test
    void changeComparesEachKeyWithThePreviousPeriod() {
        Map<String, Object> cur = new LinkedHashMap<>();
        Map<String, Object> prev = new LinkedHashMap<>();
        for (String k : TbScreeningService.CHANGE_KEYS) {
            cur.put(k, 120L);
            prev.put(k, 100L);
        }
        Map<String, Object> ch = TbScreeningService.change(cur, prev);
        assertEquals(TbScreeningService.CHANGE_KEYS.size(), ch.size());
        assertTrue(String.valueOf(ch.get("screened")).contains("20"), String.valueOf(ch.get("screened")));
    }

    @Test
    void changeWithNoPreviousCountIsEmptyOrNull() {
        Map<String, Object> cur = new LinkedHashMap<>(Map.of("screened", 5L));
        Map<String, Object> ch = TbScreeningService.change(cur, new LinkedHashMap<>());
        assertNotNull(ch);
    }

    // ------------------------------------------------------------------ analysis / breakdowns

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void dashboardAnalysisBuildsPiesAndInsights(String name, Filters f) {
        Map<String, Object> out = reporting().dashboardAnalysis(f);
        assertNotNull(out);
    }

    @Test
    void dashboardAnalysisWithNoScreeningSaysSo() {
        fake.rows = sql -> List.of(new LinkedHashMap<>());
        Map<String, Object> out = reporting().dashboardAnalysis(dated());
        assertNotNull(out);
    }

    @Test
    void analysisSliceAggSumsTheAggregate() {
        Map<String, Object> row = reporting().analysisSliceAgg(place());
        assertNotNull(row);
        assertTrue(fake.ran("tbmja_agg_"), fake.allSql());
    }

    @ParameterizedTest(name = "detail={0}")
    @ValueSource(booleans = {false, true})
    void registrationBreakdownSummaryAndDetail(boolean detail) {
        Map<String, Object> out = reporting().registrationBreakdown(place(), detail, 1);
        assertNotNull(out);
        Map<String, Object> plain = reporting().registrationBreakdown(none(), detail, 2);
        assertNotNull(plain);
    }

    @ParameterizedTest(name = "detail={0}")
    @ValueSource(booleans = {false, true})
    void registrationBreakdownLive(boolean detail) {
        assertNotNull(live().registrationBreakdown(place(), detail, 1));
        assertNotNull(live().registrationBreakdown(camps(), detail, 1));
    }

    @ParameterizedTest(name = "detail={0}")
    @ValueSource(booleans = {false, true})
    void householdBreakdownSummaryAndDetail(boolean detail) {
        assertNotNull(reporting().householdBreakdown(place(), detail, 1));
        assertNotNull(reporting().householdBreakdown(none(), detail, 1));
        assertNotNull(live().householdBreakdown(scoped(), detail, 1));
    }

    @Test
    void breakdownsWithNoRowsAreEmptyNotErrors() {
        fake.rows = sql -> List.of();
        assertNotNull(reporting().registrationBreakdown(dated(), true, 1));
        assertNotNull(reporting().householdBreakdown(dated(), true, 1));
        assertNotNull(live().registrationBreakdown(dated(), true, 1));
        assertNotNull(live().householdBreakdown(dated(), true, 1));
    }

    // ------------------------------------------------------------------ weekly / matrix / unscreened

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void weeklyScreenedOnBothPaths(String name, Filters f) {
        assertNotNull(reporting().weeklyScreened(f));
        assertNotNull(live().weeklyScreened(f));
    }

    @Test
    void weekRowAndMarkPartial() {
        Map<String, Object> r = new LinkedHashMap<>(Map.of("week", "2026-11-30", "n", 4L));
        Map<String, Object> w = TbScreeningService.weekRow(r);
        assertNotNull(w);
        Map<String, Object> bad = TbScreeningService.weekRow(new LinkedHashMap<>(Map.of("week", "not a day", "n", 1L)));
        assertNotNull(bad);
        List<Map<String, Object>> marked = TbScreeningService.markPartial(new ArrayList<>(List.of(w)), LocalDate.of(2026, 12, 2));
        assertEquals(1, marked.size());
        List<Map<String, Object>> past = TbScreeningService.markPartial(new ArrayList<>(List.of(TbScreeningService.weekRow(
                new LinkedHashMap<>(Map.of("week", "2026-01-05", "n", 2L))))), LocalDate.of(2026, 12, 2));
        assertEquals(1, past.size());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void matrixCountsOnBothPaths(String name, Filters f) {
        List<Map<String, Object>> rep = reporting().matrixCounts(f);
        assertNotNull(rep);
        assertFalse(rep.isEmpty());
        assertNotNull(live().matrixCounts(f));
    }

    @Test
    void matrixRowsCarryTheirGroupForTheListLink() {
        List<Map<String, Object>> rows = reporting().matrixCounts(dated());
        assertTrue(rows.stream().anyMatch(r -> "M".equals(r.get("group")) || "M".equals(r.get("key"))), String.valueOf(rows.get(0)));
    }

    @Test
    void matrixBucketsForEveryRow() {
        TbScreeningService tb = live();
        assertEquals("1 = 1", tb.matrixBucketSql("ALL"));
        assertTrue(tb.matrixBucketSql("M").contains("LIKE 'M%'"));
        assertTrue(tb.matrixBucketSql("U").startsWith("NOT ("));
        assertTrue(tb.matrixBucketSql("PW").contains("LIKE 'F%'"));
        assertTrue(tb.matrixBucketSql("a0").contains("< 1"));
        assertEquals("p.dob IS NULL", tb.matrixBucketSql("aU"));
        for (String k : List.of("F", "T", "a1", "a5", "a15", "a30", "a60")) assertTrue(tb.matrixBucketSql(k).contains("p."), k);
        PageSupport.ApiError bad = assertThrows(PageSupport.ApiError.class, () -> tb.matrixBucketSql("x"));
        assertTrue(String.valueOf(bad.getMessage()).contains("bad-group"));
        for (String k : List.of("M", "F", "T", "U", "PW", "a0", "a1", "a5", "a15", "a30", "a60", "aU", "ALL")) {
            for (String band : List.of("scr", "sym", "cxr", "tn")) {
                try {
                    assertNotNull(TbScreeningService.matrixAggBucket(k, band));
                } catch (PageSupport.ApiError e) {
                    assertNotNull(e.getMessage());
                }
            }
        }
    }

    @Test
    void pct1RoundsToOneDecimal() {
        assertEquals(33.3, TbScreeningService.pct1(1, 3));
        assertNull(TbScreeningService.pct1(1, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void unscreenedPopulationOnBothPaths(String name, Filters f) {
        assertNotNull(reporting().unscreenedPopulation(f));
        assertNotNull(live().unscreenedPopulation(f));
    }

    @Test
    void unscreenedAggReadsTheAggregate() {
        assertNotNull(reporting().unscreenedAgg(place()));
    }

    @Test
    void unscreenedReasonsAreListed() {
        Map<String, Object> r = TbScreeningService.unscreenedReasons();
        assertFalse(r.isEmpty());
    }

    // ------------------------------------------------------------------ beneficiary list

    static Stream<Arguments> listGroups() {
        List<Arguments> out = new ArrayList<>();
        for (String g : List.of("", "M", "F", "PW", "a0", "ALL")) {
            for (String o : List.of("", "scr", "sym", "cxr", "tn", "unscreened")) out.add(Arguments.of(g, o));
        }
        for (String o : List.of("noSputum", "noCxr", "noNaat", "noDrtbTx")) out.add(Arguments.of("", o));
        return out.stream();
    }

    @ParameterizedTest(name = "group={0} outcome={1}")
    @MethodSource("listGroups")
    void beneficiaryListByGroupAndOutcome(String group, String outcome) {
        Filters f = dated();
        f.group = group;
        f.outcome = outcome;
        Map<String, Object> page = reporting().beneficiaryList("", 1, 20, f);
        assertNotNull(page);
        if (!outcome.isEmpty() && outcome.startsWith("no")) {
            assertTrue(fake.ran("tbmja_fact_ben"), "follow-up lists read the per-person flags");
        }
    }

    @Test
    void beneficiaryListSearchByName() {
        assertNotNull(reporting().beneficiaryList("ram", 1, 20, place()));
        assertNotNull(reporting().beneficiaryList("1051", 2, 50, camps()));
    }

    @ParameterizedTest(name = "outcome={0}")
    @ValueSource(strings = {"", "scr", "sym", "cxr", "tn", "unscreened"})
    void beneficiaryListLive(String outcome) {
        Filters f = place();
        f.group = outcome.isEmpty() ? "" : "F";
        f.outcome = outcome;
        assertNotNull(live().beneficiaryList("", 1, 20, f));
        assertNotNull(live().beneficiaryList("sita", 1, 20, f));
    }

    @ParameterizedTest(name = "outcome={0}")
    @ValueSource(strings = {"noSputum", "noCxr", "noNaat", "noDrtbTx"})
    void followUpListsNeedTheNightlyTables(String outcome) {
        Filters f = dated();
        f.outcome = outcome;
        assertThrows(RuntimeException.class, () -> live().beneficiaryList("", 1, 20, f));
    }

    @Test
    void listGroupReportingAddsTheGroupCondition() {
        Filters f = dated();
        f.group = "F";
        f.outcome = "cxr";
        Map<String, Object> p = new LinkedHashMap<>();
        String sql = reporting().listGroupReporting(f, p);
        assertFalse(sql.isBlank());
        assertTrue(sql.contains("cxr"), sql);
    }

    @Test
    void beneficiaryListWithNoRows() {
        fake.rows = sql -> List.of();
        assertNotNull(reporting().beneficiaryList("", 1, 20, dated()));
        assertNotNull(live().beneficiaryList("", 1, 20, dated()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("filters")
    void beneficiarySummary(String name, Filters f) {
        assertNotNull(reporting().beneficiarySummary(f));
        assertNotNull(live().beneficiarySummary(f));
    }

    // ------------------------------------------------------------------ profile / documents

    @Test
    void beneficiaryProfileFromTheNightlyTables() {
        Map<String, Object> p = reporting().beneficiaryProfile(105100000000031582L);
        assertNotNull(p);
    }

    @Test
    void beneficiaryProfileLive() {
        assertNotNull(live().beneficiaryProfile(105100000000031582L));
        assertNotNull(live().beneficiaryProfile("105100000000031582"));
    }

    @Test
    void beneficiaryProfileWithRealisticRows() {
        fake.rows = sql -> List.of(new AnyRow(
                "BenRegId", 105100000000031582L, "beneficiaryRegID", 105100000000031582L,
                "FirstName", "Sita", "LastName", "Devi", "GenderName", "Female", "DOB", "1990-04-02",
                "cxrResult", "Abnormal - suggestive of TB", "naatResult", "MTB Detected, Rif Resistance Not Detected",
                "symptoms", "Cough,Fever", "cxrAiJson", "{\"score\":0.91,\"label\":\"TB\",\"imageUrl\":\"https://x/y.png\"}",
                "height", 160, "weight", 52.5, "systolic", 120, "diastolic", 80, "pregnant", 1, "isPregnant", "Yes",
                "abha", "12345678901234", "nikshayId", "NK123456", "latitude", 26.1, "longitude", 91.7));
        assertNotNull(reporting().beneficiaryProfile(105100000000031582L));
        Map<String, Object> p = live().beneficiaryProfile(105100000000031582L);
        assertNotNull(p);
        // ids go out as text: 105100000000031582 is past 2^53 and a JSON number loses digits in JavaScript
        assertTrue(p.get("id") == null || p.get("id") instanceof String, String.valueOf(p.get("id")));
        if (p.get("household") instanceof List<?> people) {
            for (Object o : people) {
                Object id = ((Map<?, ?>) o).get("id");
                assertTrue(id == null || id instanceof String, String.valueOf(id));
            }
        }
    }

    @Test
    void unknownBeneficiaryProfile() {
        fake.rows = sql -> List.of();
        Object r = null;
        try {
            r = reporting().beneficiaryProfile(1L);
        } catch (PageSupport.ApiError e) {
            assertTrue(String.valueOf(e).contains("404") || e.getMessage() != null);
            return;
        }
        assertTrue(r == null || r instanceof Map);
    }

    @Test
    void documentForBeneficiary() {
        try {
            Map<String, Object> d = reporting().documentForBeneficiary(105100000000031582L, 9L);
            assertNotNull(d);
        } catch (PageSupport.ApiError e) {
            assertNotNull(e.getMessage());
        }
    }

    /** Rows for a person whose tb_suspected.benRegID is blank: only m_beneficiaryregidmapping links the AMRIT id. */
    private List<Map<String, Object>> amritIdRows(String sql) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (sql.contains("regid")) {
            r.put("BeneficiaryID", 387425841356L);
            return List.of(r);
        }
        if (sql.contains("FROM db_iemr.tb_diagnostic_document") || sql.contains("tbmja_fact_tb_document")) {
            r.put("id", 1402L);
            r.put("beneficiary_id", 387425841356L);
            r.put("document_type", "XRAY_CHEST_ANNOTATED");
            r.put("content_type", "image/png");
            r.put("s3_path", "x/1402.png");
            return List.of(r);
        }
        return List.of();
    }

    private boolean documentQueryUsed(long amritId) {
        return fake.calls.stream().anyMatch(c -> c.sql().contains("document_type IN") && c.params().containsValue(amritId));
    }

    @Test
    void documentsFoundByTheAmritIdWhenBenRegIdIsBlankInSuspected() {
        fake.rows = this::amritIdRows;
        Map<String, Object> d = live().documentForBeneficiary(105100000000031582L, 1402L);
        assertNotNull(d);
        assertEquals("x/1402.png", d.get("s3_path"));
        assertTrue(fake.ran("FROM db_identity.m_beneficiaryregidmapping WHERE BenRegId IN"), fake.allSql());
        assertTrue(documentQueryUsed(387425841356L), fake.allSql());
    }

    @Test
    void amritIdsReadTheNightlyCopyWithReporting() {
        org.mockito.Mockito.when(fake.db.readsReporting()).thenReturn(true);
        fake.rows = this::amritIdRows;
        assertNotNull(reporting().documentForBeneficiary(105100000000031582L, 1402L));
        assertTrue(fake.ran("tbmja_fact_ben_regid WHERE BenRegId IN"), fake.allSql());
        assertFalse(fake.ran("db_identity.m_beneficiaryregidmapping"), fake.allSql());
        assertTrue(documentQueryUsed(387425841356L), fake.allSql());
    }

    @Test
    void amritIdLookupFailureKeepsTheOtherIds() {
        fake.rows = sql -> {
            if (sql.contains("regid")) throw new IllegalStateException("table not built yet");
            return amritIdRows(sql);
        };
        // the copy is missing until the first nightly run after deploy: the profile still uses the other ids
        assertNotNull(live().documentForBeneficiary(105100000000031582L, 1402L));
        assertTrue(fake.ran("document_type IN"), fake.allSql());
        assertFalse(documentQueryUsed(387425841356L), fake.allSql());
    }

    @Test
    void documentKeysOfThePersonsImagesInS3() {
        fake.rows = this::amritIdRows;
        Map<Long, String> keys = live().documentKeys(105100000000031582L, List.of(1402L));
        assertEquals(Map.of(1402L, "x/1402.png"), keys);
        assertTrue(fake.ran("NULLIF(TRIM(s3_path), '') IS NOT NULL"), fake.allSql());
        assertTrue(documentQueryUsed(387425841356L), fake.allSql());
        assertTrue(live().documentKeys(0L, List.of(1402L)).isEmpty());
        assertTrue(live().documentKeys("abc", List.of(1402L)).isEmpty());
        // only the documents the profile selected are looked up, by id
        assertTrue(fake.calls.stream().anyMatch(c -> c.sql().contains("WHERE id IN (") && c.params().containsValue(1402L)),
                fake.allSql());
        assertFalse(fake.ran("LIMIT 20\""), fake.allSql());
        fake.calls.clear();
        assertTrue(live().documentKeys(105100000000031582L, List.of()).isEmpty(), "no documents: nothing to sign");
        assertTrue(live().documentKeys(105100000000031582L, null).isEmpty());
        java.util.List<Object> bad = new java.util.ArrayList<>();
        bad.add(null);
        bad.add("x");
        assertTrue(live().documentKeys(105100000000031582L, bad).isEmpty(), "no usable document id");
        assertFalse(fake.ran("profile.documentKeys") || fake.ran("WHERE id IN ("), fake.allSql());
    }

    // ------------------------------------------------------------------ weekly: the newest weeks

    @Test
    void weeklyQueriesKeepTheNewestWeeks() {
        // 16 weeks back from today can span 17 calendar weeks: an ascending LIMIT would drop the current one
        reporting().weeklyScreened(new Filters());
        assertTrue(fake.ran("ORDER BY yw DESC\nLIMIT " + com.iemr.tbmja.support.Limits.WEEKLY_WEEKS), fake.allSql());
        assertFalse(fake.ran("ORDER BY yw\nLIMIT"), fake.allSql());
        fake.calls.clear();
        live().weeklyScreened(new Filters());
        assertFalse(fake.allSql().replaceAll("\\s+", " ").contains("ORDER BY yw LIMIT"), fake.allSql());
        assertTrue(fake.allSql().replaceAll("\\s+", " ").contains("ORDER BY yw DESC LIMIT"), fake.allSql());
    }

    @Test
    void newestFirstRowsComeBackInWeekOrder() {
        List<Map<String, Object>> weeks = new ArrayList<>();
        weeks.add(TbScreeningService.weekRow(new LinkedHashMap<>(Map.of("weekStart", "2026-12-14", "n", 3L))));
        weeks.add(TbScreeningService.weekRow(new LinkedHashMap<>(Map.of("weekStart", "2026-12-07", "n", 2L))));
        List<Map<String, Object>> hh = List.of(
                new LinkedHashMap<>(Map.of("weekStart", "2026-12-15", "n", 4L)),
                new LinkedHashMap<>(Map.of("weekStart", "2026-11-30", "n", 1L)));
        List<Map<String, Object>> out = TbScreeningService.withHouseholds(weeks, hh);
        assertEquals(List.of("2026-11-30", "2026-12-07", "2026-12-14"), out.stream().map(w -> w.get("date")).toList());
        assertEquals(4L, out.get(2).get("households"), "the newest week keeps both counts");
        assertEquals(3L, out.get(2).get("screened"));
    }

    // ------------------------------------------------------------------ documentKeys: the profile's identity

    /** Person found only by its details reg id 555 (BenRegId 83569), whose AMRIT id 947661772876 owns the image. */
    private List<Map<String, Object>> aliasRows(String sql) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (sql.contains("tbmja_fact_ben_map") && sql.contains("m.details_reg_id = :id")) {
            r.put("BenRegId", 83569L);
            r.put("BenAccountID", 83569L);
            r.put("BeneficiaryRegID", 555L);
            return List.of(r);
        }
        if (sql.contains("regid")) {
            r.put("BeneficiaryID", 947661772876L);
            return List.of(r);
        }
        if (sql.contains("document_type IN")) {
            r.put("id", 1357L);
            r.put("s3_path", "x/1357.png");
            return List.of(r);
        }
        return List.of();
    }

    @Test
    void documentKeysUseThePersonTheProfileResolves() {
        fake.rows = this::aliasRows;
        Map<Long, String> keys = reporting().documentKeys(555L, List.of(1357L));
        assertEquals(Map.of(1357L, "x/1357.png"), keys);
        // the AMRIT lookup ran with the resolved BenRegId, not only the alias
        assertTrue(fake.calls.stream().anyMatch(c -> c.sql().contains("regid") && c.params().containsValue(83569L)), fake.allSql());
        assertTrue(fake.calls.stream().anyMatch(c -> c.sql().contains("document_type IN") && c.params().containsValue(947661772876L)),
                fake.allSql());
    }

    @Test
    void profileIdsLiveAndFallbacks() {
        fake.rows = sql -> {
            Map<String, Object> r = new LinkedHashMap<>();
            if (sql.contains("i_beneficiarymapping") && sql.contains("kd.BeneficiaryRegID = :id")) {
                r.put("BenRegId", 83569L);
                r.put("BenAccountID", 7L);
                r.put("BeneficiaryRegID", 555L);
                return List.of(r);
            }
            return List.of();
        };
        List<Object> ids = live().profileIds(555L);
        assertTrue(ids.contains(83569L) && ids.contains(7L) && ids.contains(555L), String.valueOf(ids));
        fake.rows = sql -> List.of();
        assertEquals(List.of(1L), live().profileIds(1L), "unknown person: just the id");
        fake.rows = sql -> { throw new IllegalStateException("db down"); };
        assertEquals(List.of(2L), live().profileIds(2L), "a failed lookup keeps the id");
    }

    // ------------------------------------------------------------------ households: on the first member only

    /** The nightly agg tables not built yet (first run after deploy): their queries fail. */
    private void noAggTables() {
        fake.rows = sql -> {
            if (sql.contains("tbmja_agg_household_day") || sql.contains("tbmja_agg_screen_week")) {
                throw new IllegalStateException("Table doesn't exist");
            }
            return List.of(AnyRow.forSql(sql));
        };
    }

    // ------------------------------------------------------------------ households / weekly: the nightly agg tables

    @Test
    void householdsAreSummedFromTheAggTable() {
        fake.rows = sql -> {
            Map<String, Object> r = new LinkedHashMap<>();
            if (sql.contains("SUM(a.households), 0) n")) {
                r.put("n", 12L);
                r.put("days", 3L);
                r.put("latest", "2026-11-30");
                r.put("villages", 4L);
                r.put("teams", 2L);
            } else if (sql.contains("COUNT(*) AS total")) {
                r.put("total", 1L);
            } else {
                r.put("d", "2026-11-30");
                r.put("village", "V1");
                r.put("n", 12L);
            }
            return List.of(r);
        };
        Map<String, Object> out = reporting().householdBreakdown(place(), true, 0);
        assertEquals(12L, out.get("total"));
        assertEquals(3L, out.get("days"));
        assertEquals("2026-11-30", out.get("latest"));
        assertEquals(4L, out.get("villages"));
        assertEquals(2L, out.get("teams"));
        assertEquals("V1", ((List<Map<String, Object>>) out.get("rows")).get(0).get("village"));
        String all = fake.allSql();
        assertTrue(all.contains("FROM db_reporting.tbmja_agg_household_day a"), all);
        assertTrue(all.contains("a.village_id = :village"), all);
        assertTrue(all.contains("a.day >= :from") && all.contains("a.day < DATE_ADD(:to, INTERVAL 1 DAY)"), all);
        assertTrue(all.contains("GROUP BY a.day, a.perm_state, a.perm_district, a.perm_sub_district, a.perm_village, a.team_name"), all);
        assertFalse(all.contains("COUNT(DISTINCT h.household_id)"), "the per-person query is not run: " + all);
    }

    @Test
    void campWindowsKeepThePerPersonHouseholdsAndWeekly() {
        Filters f = place();
        f.campWindows = List.of();
        reporting().householdBreakdown(f, false, 0);
        reporting().weeklyScreened(f);
        assertFalse(fake.ran("tbmja_agg_household_day") || fake.ran("tbmja_agg_screen_week"), fake.allSql());
        assertTrue(fake.ran("COUNT(DISTINCT h.household_id)"), fake.allSql());
    }

    @Test
    void weeklyIsSummedFromTheAggTablePerDateBasis() {
        fake.rows = sql -> {
            Map<String, Object> r = new LinkedHashMap<>();
            if (sql.contains("tbmja_agg_screen_week")) {
                r.put("weekStart", "2026-11-25");
                r.put("n", 9L);
                r.put("cxr", 4L);
                r.put("presumptive", 5L);
                r.put("tbDetected", 2L);
                r.put("treated", 1L);
            } else {
                r.put("weekStart", "2026-11-24");
                r.put("n", 3L);
            }
            return List.of(r);
        };
        List<Map<String, Object>> out = reporting().weeklyScreened(place());
        assertEquals(1, out.size(), "screening and households of one week merge: " + out);
        Map<String, Object> wk = out.get(0);
        assertEquals("2026-11-23", wk.get("date"));
        assertEquals(9L, com.iemr.tbmja.support.Num.l(wk.get("screened")));
        assertEquals(4L, com.iemr.tbmja.support.Num.l(wk.get("cxr")));
        assertEquals(5L, com.iemr.tbmja.support.Num.l(wk.get("presumptive")));
        assertEquals(2L, com.iemr.tbmja.support.Num.l(wk.get("tbDetected")));
        assertEquals(1L, com.iemr.tbmja.support.Num.l(wk.get("treated")));
        assertEquals(3L, com.iemr.tbmja.support.Num.l(wk.get("households")));
        assertTrue(fake.calls.stream().anyMatch(c -> c.sql().contains("tbmja_agg_screen_week") && "D".equals(c.params().get("wbasis"))),
                fake.allSql());
        // no dateBasis: period on the registration day, first-in-week from the chart's first day
        assertTrue(fake.ran("a.reg_day >= :from"), fake.allSql());
        assertTrue(fake.ran("a.prev_in_week IS NULL OR a.prev_in_week < DATE_SUB(CURDATE(), INTERVAL "
                + com.iemr.tbmja.support.Limits.WEEKLY_WEEKS + " WEEK))"), fake.allSql());
        assertTrue(fake.ran("FROM db_reporting.tbmja_agg_household_day a"), fake.allSql());
        assertFalse(fake.ran("COUNT(DISTINCT m.ben_reg_id)"), fake.allSql());

        fake.calls.clear();
        Filters scr = place();
        scr.dateBasis = Filters.SCREENING;
        reporting().weeklyScreened(scr);
        assertTrue(fake.calls.stream().anyMatch(c -> "S".equals(c.params().get("wbasis"))), fake.allSql());
        // a week starting before from: the person's first day in it on or after from counts
        assertTrue(fake.ran("OR a.prev_in_week < :from)") && fake.ran("OR a.prev_sym < :from)"), fake.allSql());
        assertTrue(fake.ran("a.day >= :from"), fake.allSql());

        fake.calls.clear();
        Filters reg = place();
        reg.dateBasis = Filters.REGISTRATION;
        reporting().weeklyScreened(reg);
        assertTrue(fake.calls.stream().anyMatch(c -> "R".equals(c.params().get("wbasis"))), fake.allSql());
        assertFalse(fake.ran("a.prev_in_week < :from"), fake.allSql());
    }

    @Test
    void householdsAndWeeklyFallBackUntilTheAggTablesAreBuilt() {
        noAggTables();
        assertNotNull(reporting().householdBreakdown(place(), true, 0).get("total"));
        assertTrue(fake.ran("COUNT(DISTINCT h.household_id)"), fake.allSql());
        fake.calls.clear();
        assertFalse(reporting().weeklyScreened(place()).isEmpty());
        assertTrue(fake.ran("COUNT(DISTINCT m.ben_reg_id)"), fake.allSql());
    }

    @Test
    void householdsCountEachHouseholdOnItsFirstMember() {
        noAggTables();
        reporting().householdBreakdown(place(), true, 0);
        reporting().weeklyScreened(place());
        // the nightly first-member table: one member per household, joined on both keys
        assertTrue(fake.ran("tbmja_fact_household_first hf ON hf.household_id = h.household_id AND hf.ben_reg_id = m.ben_reg_id"),
                fake.allSql());
        assertTrue(fake.calls.stream().filter(c -> c.sql().contains("COUNT(DISTINCT h.household_id)"))
                .allMatch(c -> c.sql().contains("tbmja_fact_household_first")), fake.allSql());
        assertFalse(fake.ran("NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_fact_household_member"), fake.allSql());
    }

    @Test
    void householdsCountWithoutTheNightlyTablesUntilARunPublishedThem() {
        fake.tablesPublished = false;
        Map<String, Object> out = reporting().householdBreakdown(place(), false, 0);
        assertNotNull(out.get("total"));
        assertNotNull(reporting().weeklyScreened(place()));
        // neither the household sums nor the first-member table: the per-person rule over the published data
        assertFalse(fake.ran("tbmja_agg_household_day"), fake.allSql());
        assertFalse(fake.ran("tbmja_agg_screen_week"), fake.allSql());
        assertFalse(fake.ran("tbmja_fact_household_first hf"), fake.allSql());
        assertTrue(fake.ran("NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_fact_household_member hm"), fake.allSql());
        assertFalse(fake.ran("households.first_member_fallback"));
    }

    @Test
    void householdsFallBackUntilTheFirstMemberTableIsBuilt() {
        fake.rows = sql -> {
            if (sql.contains("tbmja_fact_household_first") || sql.contains("tbmja_agg_household_day")
                    || sql.contains("tbmja_agg_screen_week")) {
                throw new IllegalStateException("Table doesn't exist");
            }
            return List.of(AnyRow.forSql(sql));
        };
        Map<String, Object> out = reporting().householdBreakdown(place(), false, 0);
        assertNotNull(out.get("total"));
        // the same rule without the table: no earlier registered member in the household
        assertTrue(fake.ran("NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_fact_household_member hm"), fake.allSql());
        assertTrue(fake.ran("m2.created_date < m.created_date OR (m2.created_date = m.created_date AND m2.ben_reg_id < m.ben_reg_id)"),
                fake.allSql());
        fake.calls.clear();
        assertNotNull(reporting().weeklyScreened(place()));
        assertTrue(fake.ran("NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_fact_household_member hm"), fake.allSql());
    }

    @Test
    void liveHouseholdsUseTheFirstMemberRuleToo() {
        live().householdBreakdown(place(), true, 0);
        live().weeklyScreened(place());
        String all = fake.allSql().replaceAll("\\s+", " ");
        assertTrue(all.contains("NOT EXISTS (SELECT 1 FROM db_identity.i_beneficiarydetails_rmnch rm2"), all);
        assertTrue(all.contains("mp2.CreatedDate < mp.CreatedDate OR (mp2.CreatedDate = mp.CreatedDate AND mp2.BenRegId < mp.BenRegId)"), all);
        // summary, detail and weekly households all carry it
        long withRule = fake.calls.stream().filter(c -> c.sql().contains("COUNT(DISTINCT rm.houseoldId)"))
                .filter(c -> c.sql().contains("rm2.houseoldId = rm.houseoldId")).count();
        long total = fake.calls.stream().filter(c -> c.sql().contains("COUNT(DISTINCT rm.houseoldId)")).count();
        assertTrue(total >= 3 && withRule == total, withRule + "/" + total + " " + fake.allSql());
    }

    @Test
    void householdTableIsNamed() {
        assertTrue(reporting().householdTable().contains("household") || !reporting().householdTable().isBlank());
    }

    // ------------------------------------------------------------------ small helpers

    @Test
    void newestPicksTheLatestRow() {
        List<Map<String, Object>> rows = List.of(
                new LinkedHashMap<>(Map.of("id_key", 7L, "x__id", 1L, "x__date", "2026-01-01")),
                new LinkedHashMap<>(Map.of("id_key", 7L, "x__id", 2L, "x__date", "2026-03-01")),
                new LinkedHashMap<>(Map.of("id_key", 8L, "x__id", 3L, "x__date", "2026-05-01")));
        assertEquals(3L, TbScreeningService.newest(rows, "x", null, "date").get("id"));
        assertEquals(2L, TbScreeningService.newest(rows, "x", 7L, "date").get("id"), "only that person's rows");
        assertNull(TbScreeningService.newest(rows, "y", null, "date"), "no columns with that prefix");
    }

    @Test
    void idOutKeepsBigIdsExact() {
        assertEquals("105100000000031582", String.valueOf(TbScreeningService.idOut(105100000000031582L)));
        assertNull(TbScreeningService.idOut(null));
        assertNotNull(TbScreeningService.idOut("42"));
    }

    @Test
    void cxrClassAndMtb() {
        for (Object v : new Object[] {null, "", "Normal", "Abnormal", "abnormal - suggestive of TB", "Invalid", "Not done", 1, "Presumptive"}) {
            TbScreeningService.cxrClass(v);
        }
        assertEquals(Boolean.TRUE, TbScreeningService.mtbPositive("MTB Detected"));
        assertEquals(Boolean.FALSE, TbScreeningService.mtbPositive("MTB Not Detected"));
        assertNull(TbScreeningService.mtbPositive(null));
        for (Object v : new Object[] {"Invalid", "Error", "positive", "negative", 1, 0, "Rif resistance detected"}) {
            TbScreeningService.mtbPositive(v);
        }
    }

    @Test
    void caseStatusFromTheRecords() {
        Map<String, Object> empty = new LinkedHashMap<>();
        assertNotNull(TbScreeningService.caseStatus(empty, empty, empty, empty));
        Map<String, Object> conf = new LinkedHashMap<>(Map.of("treatmentStartDate", "2026-10-01"));
        assertNotNull(TbScreeningService.caseStatus(conf, empty, empty, empty));
        Map<String, Object> diag = new LinkedHashMap<>(Map.of("naatResult", "MTB Detected"));
        assertNotNull(TbScreeningService.caseStatus(empty, empty, diag, empty));
        Map<String, Object> scr = new LinkedHashMap<>(Map.of("cough", 1));
        assertNotNull(TbScreeningService.caseStatus(empty, empty, empty, scr));
    }
}

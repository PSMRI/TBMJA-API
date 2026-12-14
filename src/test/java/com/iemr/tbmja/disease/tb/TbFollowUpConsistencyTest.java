package com.iemr.tbmja.disease.tb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.DashboardFixtures;
import com.iemr.tbmja.testsupport.FakeDb;

/**
 * GET /api/dashboard/followup: the team backlog keeps only the filtered team of a multi-team vanset, and the list
 * counts and the extra keys (ageing, byDistrict, teamBacklog) always come from the same db_reporting run.
 */
class TbFollowUpConsistencyTest {

    private static final String OLD_RUN = "2026-12-10 02:00:00";
    private static final String NEW_RUN = "2026-12-11 02:00:00";

    private final FakeDb fake = new FakeDb();

    private TbIndicatorService service(Reporting r) {
        return new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), r);
    }

    private String teamBacklogSql() {
        return fake.calls.stream().map(FakeDb.Call::sql)
                .filter(s -> s.startsWith("SELECT vs.van_id id")).findFirst().orElseThrow();
    }

    private String byDistrictSql() {
        return fake.calls.stream().map(FakeDb.Call::sql)
                .filter(s -> s.startsWith("SELECT a.district_id id")).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ team filter on the vanset member

    @Test
    void aTeamFilterLimitsTheJoinedVansetMember() {
        Filters f = DashboardFixtures.dated();
        f.team = "12";
        assertNotNull(service(fake.reporting()).gapCounts(f).get("teamBacklog"));
        // the outer condition on the joined member, besides aggWhere's EXISTS (vanset holds the team)
        assertTrue(teamBacklogSql().contains("AND vs.van_id = :team\nGROUP BY vs.van_id"), teamBacklogSql());
        // the district split has no vanset join: only aggWhere's EXISTS, no outer team condition
        assertFalse(byDistrictSql().contains(":team\nGROUP BY"), byDistrictSql());
    }

    @Test
    void scopeTeamsLimitTheJoinedVansetMember() {
        Filters f = DashboardFixtures.dated();
        f.scopeTeams = List.of(12, 13);
        service(fake.reporting()).gapCounts(f);
        assertTrue(teamBacklogSql().contains("AND vs.van_id IN (:stm0,:stm1)\nGROUP BY vs.van_id"), teamBacklogSql());
    }

    @Test
    void noTeamFilterLeavesTheBacklogUnchanged() {
        service(fake.reporting()).gapCounts(DashboardFixtures.dated());
        assertFalse(teamBacklogSql().contains("vs.van_id = :team"), teamBacklogSql());
        assertFalse(teamBacklogSql().contains("vs.van_id IN"), teamBacklogSql());
    }

    // ------------------------------------------------------------------ ageing start date

    @Test
    @SuppressWarnings("unchecked")
    void ageingCountsFromTheDiagnosisDate() {
        Map<String, Object> out = service(fake.reporting()).gapCounts(DashboardFixtures.dated());
        String sql = new TbIndicatorService(fake.db, fake.geo(), FakeDb.cache(), fake.reporting())
                .gapAgeingSql(DashboardFixtures.dated(), new java.util.LinkedHashMap<>());
        // TB not on treatment: days since the first TB positive row; DR-TB: since RR/MDR-TB diagnosed
        assertTrue(sql.contains("DATEDIFF(CURDATE(), COALESCE(dx.pos_day, p.last)) <= 7), 0) noTx_0"), sql);
        assertTrue(sql.contains("DATEDIFF(CURDATE(), COALESCE(dx.drtb_day, p.last)) > 30), 0) noDrtbTx_3"), sql);
        // the lists before diagnosis still count from the last screening visit
        assertTrue(sql.contains("DATEDIFF(CURDATE(), p.last) <= 7), 0) noSputum_0"), sql);
        assertTrue(sql.contains("tbmja_fact_tb_suspected sp"), sql);
        Map<String, String> from = new java.util.HashMap<>();
        for (Map<String, Object> l : (List<Map<String, Object>>) out.get("lists")) {
            from.put((String) l.get("key"), (String) l.get("ageingFrom"));
        }
        assertEquals("tbPositiveDate", from.get("noTx"));
        assertEquals("drtbDiagnosedDate", from.get("noDrtbTx"));
        assertEquals("lastScreeningDate", from.get("noSputum"));
    }

    // ------------------------------------------------------------------ one reporting snapshot

    @Test
    @SuppressWarnings("unchecked")
    void theListsCarryNoLogicTextItIsInTheExplanation() {
        Map<String, Object> out = service(fake.reporting()).gapCounts(DashboardFixtures.dated());
        for (Map<String, Object> one : (List<Map<String, Object>>) out.get("lists")) {
            for (String k : List.of("formula", "sheetBasis", "conditions", "ageingRule")) {
                assertFalse(one.containsKey(k), one.get("key") + " " + k);
            }
            assertNotNull(one.get("count"));
            assertNotNull(one.get("ageingFrom"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void sameRunKeepsTheExtras() {
        Map<String, Object> out = service(fake.reporting()).gapCounts(DashboardFixtures.dated());
        assertEquals(OLD_RUN, out.get("reportingAsOf"));
        assertNotNull(out.get("byDistrict"));
        assertNotNull(out.get("teamBacklog"));
        assertNotNull(((List<Map<String, Object>>) out.get("lists")).get(0).get("ageing"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRunPublishedBetweenTheReadsRereadsTheCounts() {
        // counts read on the old run, extras on the new one, counts read again on the new one
        Reporting r = spy(fake.reporting());
        doReturn(OLD_RUN, NEW_RUN, NEW_RUN).when(r).asOf();
        Map<String, Object> out = service(r).gapCounts(DashboardFixtures.dated());
        assertEquals(NEW_RUN, out.get("reportingAsOf"));
        assertNotNull(out.get("byDistrict"));
        assertNotNull(out.get("teamBacklog"));
        assertNotNull(((List<Map<String, Object>>) out.get("lists")).get(0).get("ageing"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void runsStillApartAfterTheRereadDropTheExtras() {
        // counts old, extras new, counts again old: never the same run, so no extras rather than mixed data
        Reporting r = spy(fake.reporting());
        doReturn(OLD_RUN, NEW_RUN, OLD_RUN).when(r).asOf();
        Map<String, Object> out = service(r).gapCounts(DashboardFixtures.dated());
        assertEquals(OLD_RUN, out.get("reportingAsOf"));
        assertNull(out.get("byDistrict"));
        assertNull(out.get("teamBacklog"));
        Map<String, Object> first = ((List<Map<String, Object>>) out.get("lists")).get(0);
        assertNull(first.get("ageing"));
        assertNull(first.get("over14Days"));
        assertNotNull(first.get("count"));
    }
}

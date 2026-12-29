package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;
import com.iemr.tbmja.web.PageSupport;

/**
 * campStatus with more camps than one parameter set each (CampService.MAX_CAMP_WINDOWS): on db_reporting the
 * queries select the matching camps in SQL from tbmja_agg_camp_day instead of failing with too-many-camps.
 */
class CampStatusInSqlTest {

    private final FakeDb fake = new FakeDb();

    /** {@code n} camps in district 151, all last visited on 5 Nov (before the status day, 20 Nov). */
    private void camps(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add(new AnyRow("van", 1000 + i, "state", 5, "district", 151, "tu", 1352, "facility", 88,
                    "village", 50000 + i, "firstDay", "2026-11-02", "lastDay", "2026-11-05", "days", 2, "people", 4,
                    "syncedAt", null));
        }
        fake.rows = sql -> {
            if (sql.contains("multi_van")) return List.of(new AnyRow("multi_van", 0L));
            // every camp here was last visited before the status day: none is ongoing
            if (sql.contains("firstDay")) return sql.contains("HAVING MAX(c.day) >= :statusDay") ? List.of() : rows;
            return List.of(AnyRow.forSql(sql));
        };
    }

    private CampService campService(Reporting r) {
        SyncService sync = new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr", r);
        return new CampService(fake.db, fake.geo(), FakeDb.cache(), sync, () -> LocalDateTime.of(2026, 11, 20, 10, 0), r);
    }

    private static Filters filters(String status) {
        Filters f = new Filters();
        f.from = "2026-11-01";
        f.to = "2026-11-30";
        f.district = "151";
        f.campStatus = status;
        return f;
    }

    @Test
    void manyConductedCampsAreSelectedInSqlNotAsParameters() {
        camps(CampService.MAX_CAMP_WINDOWS + 1);
        Reporting r = fake.reporting();
        Filters f = campService(r).applyCampFilters(filters("conducted"));

        assertTrue(f.campWindows.isEmpty(), "too many to list: matched in SQL");
        assertEquals("2026-11-20", f.campStatusDay, "the status day of the live run, capped at today");
        assertNotNull(f.campScope);
        assertFalse(GeoService.filterParams(f).containsKey("cv0"), "no parameter set per camp");

        Map<String, Object> p = new HashMap<>();
        String area = r.areaWhere(f, "a", p);
        assertTrue(area.contains("EXISTS (SELECT 1 FROM db_reporting.tbmja_agg_camp_day c"), area);
        assertTrue(area.contains("AND c.van_id = a.camp_van AND c.village_id = a.village_id AND c.day = a.camp_day)"), area);
        // conducted: no visit in the period on or after the status day
        assertTrue(area.contains("AND NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_agg_camp_day cl WHERE cl.van_id = a.camp_van"
                + " AND cl.village_id = a.village_id AND cl.day >= :cwDay AND cl.day >= :cw_from"), area);
        assertTrue(area.contains("(a.camp_prev IS NULL OR a.camp_prev < :cw_from)"), area);
        assertFalse(area.contains("GROUP BY"), "no grouping of camps: " + area);
        assertTrue(area.contains("c.district_id = :cw_district") && area.contains("c.day >= :cw_from"), area);
        assertFalse(area.contains(":cv0"), area);
        assertEquals("2026-11-20", p.get("cwDay"));
        assertEquals("2026-11-01", p.get("cw_from"));
        assertEquals(151L, ((Number) p.get("cw_district")).longValue());

        String map = r.mapWhere(f, "m", new HashMap<>());
        assertTrue(map.contains("AND c.van_id = o.van_id AND c.village_id = m.village_id AND c.day = DATE(o.created_date))"),
                "registered on a visit day of the camp: " + map);
        assertTrue(map.contains("AND NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_agg_camp_day cl WHERE cl.van_id = o.van_id"), map);
    }

    @Test
    void theMatchingCampsAreCountedInSqlWithoutLoadingEveryCamp() {
        camps(CampService.MAX_CAMP_WINDOWS + 1);
        campService(fake.reporting()).applyCampFilters(filters("conducted"));
        String match = fake.calls.stream().map(FakeDb.Call::sql).filter(q -> q.contains("firstDay")).findFirst().orElseThrow();
        assertTrue(match.contains("GROUP BY c.van_id, c.state_id, c.district_id, c.tu_id, c.facility_id, c.village_id"
                + "\nHAVING MAX(c.day) < :statusDay"), match);
        assertTrue(match.endsWith("LIMIT " + (CampService.MAX_CAMP_WINDOWS + 1)), "one more than the limit, no more: " + match);
        assertFalse(fake.ran("COUNT(DISTINCT c.day) days"), "the camp list (every camp of the area) is not read");
    }

    @Test
    void ongoingKeepsCampsStillVisitedOnTheStatusDayAndBothKeepAll() {
        camps(CampService.MAX_CAMP_WINDOWS + 1);
        Reporting r = fake.reporting();
        // all camps here are conducted, so ongoing matches none: no SQL needed
        assertEquals("AND 1 = 0", r.areaWhere(campService(r).applyCampFilters(filters("ongoing")), "a", new HashMap<>()));

        Filters both = campService(r).applyCampFilters(filters("conducted,ongoing"));
        String area = r.areaWhere(both, "a", new HashMap<>());
        assertTrue(area.contains("c.day = a.camp_day)"), area);
        assertFalse(area.contains("cl.day >= :cwDay"), "no status check for both statuses: " + area);

        Filters ongoing = filters("ongoing");
        ongoing.campWindows = new ArrayList<>(List.of(new Filters.CampWindow(1, 2, "2026-11-19", "2026-11-20")));
        ongoing.campStatus = "ONGOING";
        ongoing.campStatusDay = "2026-11-20";
        String on = r.areaWhere(ongoing, "a", new HashMap<>());
        assertTrue(on.contains(" AND EXISTS (SELECT 1 FROM db_reporting.tbmja_agg_camp_day cl") && !on.contains("NOT EXISTS (SELECT 1 FROM db_reporting.tbmja_agg_camp_day cl"), on);
    }

    @Test
    void theCampsStayThoseOfTheRequestWhenACopyDropsItsDates() {
        camps(CampService.MAX_CAMP_WINDOWS + 1);
        Reporting r = fake.reporting();
        Filters f = campService(r).applyCampFilters(filters("conducted"));
        // the beneficiary list reads its scope without dates
        Filters noDates = f.copy();
        noDates.from = "";
        noDates.to = "";
        Map<String, Object> p = new HashMap<>();
        String map = r.mapWhere(noDates, "m", p);
        assertTrue(map.contains("c.day >= :cw_from"), map);
        assertEquals("2026-11-01", p.get("cw_from"));
        assertEquals("2026-11-30", p.get("cw_to"));
    }

    @Test
    void upToTheLimitTheCampsStayParameters() {
        camps(CampService.MAX_CAMP_WINDOWS);
        Reporting r = fake.reporting();
        Filters f = campService(r).applyCampFilters(filters("conducted"));
        assertEquals("", f.campStatusDay);
        assertNull(f.campScope);
        assertTrue(GeoService.filterParams(f).containsKey("cv0"));
        assertTrue(r.areaWhere(f, "a", new HashMap<>()).contains("a.camp_van = :cv0"));
    }

    @Test
    void onTheLiveTablesTooManyCampsIsStillABadRequest() {
        camps(CampService.MAX_CAMP_WINDOWS + 1);
        PageSupport.ApiError e = assertThrows(PageSupport.ApiError.class,
                () -> campService(Reporting.off()).applyCampFilters(filters("conducted")));
        assertTrue(e.getMessage().contains("too-many-camps"), e.getMessage());
    }
}

package com.iemr.tbmja.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.dto.CampStatus;
import com.iemr.tbmja.dto.Filters;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.testsupport.FakeDb.AnyRow;

/**
 * Ongoing / conducted is decided on the last day the data holds: db_reporting is refreshed nightly, so a camp whose
 * team was in the field on the day before the last refresh is ongoing, though today's visits are not in it yet.
 */
class CampStatusDayTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 10, 15, 0);

    private final FakeDb fake = new FakeDb();

    private CampService camps(Reporting r) {
        return new CampService(fake.db, fake.geo(), FakeDb.cache(), new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr"),
                () -> NOW, r);
    }

    private static Filters dated() {
        Filters f = new Filters();
        f.from = "2026-11-01";
        f.to = "2026-12-10";
        return f;
    }

    /** One camp of van 12 in village 4021 whose last visit day is {@code lastDay}. */
    private void campEndingOn(String lastDay) {
        fake.rows = sql -> sql.contains("tbmja_agg_camp_day")
                ? List.of(new AnyRow("van", 12, "state", 5, "district", 151, "tu", 1352, "facility", 88, "village", 4021,
                        "firstDay", "2026-12-01", "lastDay", lastDay, "days", 3, "people", 10, "syncedAt", lastDay + " 20:00:00"))
                : List.of(AnyRow.forSql(sql));
    }

    private CampStatus statusOf(String lastDay, Reporting r) {
        campEndingOn(lastDay);
        List<CampService.CampView> views = camps(r).campViews(dated());
        assertEquals(1, views.size());
        return views.get(0).status();
    }

    @Test
    void theStatusDayIsTheDayBeforeTheLastRefresh() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        assertEquals(LocalDate.of(2026, 12, 9), camps(fake.reporting()).statusDay());
    }

    @Test
    void aTeamInTheFieldOnTheLastDataDayIsOngoing() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        // today is 10 Dec, but the data ends on 9 Dec: the camp's last visit on 9 Dec is ongoing, not conducted
        assertEquals(CampStatus.ONGOING, statusOf("2026-12-09", fake.reporting()));
        assertEquals(CampStatus.CONDUCTED, statusOf("2026-12-08", fake.reporting()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theCampListCountsItAsOngoing() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        campEndingOn("2026-12-09");
        Map<String, Object> summary = (Map<String, Object>) camps(fake.reporting()).campList(dated()).get("summary");
        assertEquals(1L, summary.get("ongoing"));
        assertEquals(0L, summary.get("conducted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void theCampListIsPagedButItsSummaryCountsEveryCamp() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        fake.rows = sql -> {
            if (!sql.contains("tbmja_agg_camp_day")) return List.of(AnyRow.forSql(sql));
            List<Map<String, Object>> out = new java.util.ArrayList<>();
            for (int van = 11; van <= 13; van++) {
                out.add(new AnyRow("van", van, "state", 5, "district", 151, "tu", 1352, "facility", 88, "village", 4000 + van,
                        "firstDay", "2026-12-01", "lastDay", "2026-12-05", "days", 3, "people", 10, "syncedAt", "2026-12-05 20:00:00"));
            }
            return out;
        };
        Map<String, Object> body = camps(fake.reporting()).campList(dated(), null, null, 85,
                com.iemr.tbmja.support.Pager.of("2", "2"));
        assertEquals(1, ((List<?>) body.get("camps")).size(), "page 2 of 3 camps, 2 a page");
        assertEquals(3L, ((Map<String, Object>) body.get("summary")).get("total"));
        Map<String, Object> paging = (Map<String, Object>) body.get("paging");
        assertEquals(3L, paging.get("total"));
        assertEquals(2L, paging.get("pages"));
        assertEquals(false, paging.get("hasMore"));
        assertNull(camps(fake.reporting()).campList(dated()).get("paging"), "no pager: every camp, as before");
    }

    @Test
    void theLiveTablesUseToday() {
        assertEquals(NOW.toLocalDate(), camps(Reporting.off()).statusDay());
    }

    @Test
    void theStatusDayIsNeverAfterToday() {
        fake.reportingAsOf = "2026-12-20 02:00:00";
        assertEquals(NOW.toLocalDate(), camps(fake.reporting()).statusDay());
    }

    @Test
    void noRefreshYetUsesToday() {
        fake.reportingAsOf = null;
        assertEquals(NOW.toLocalDate(), camps(fake.reporting()).statusDay());
    }

    // ---------------------------------------------------------------- status day bound to the rows' run

    @Test
    void rowsAreTaggedWithTheRunTheyWereReadFrom() {
        Reporting r = mock(Reporting.class);
        when(r.asOf()).thenReturn("2026-12-10 02:00:00", "2026-12-11 02:00:00", "2026-12-11 02:00:00", "2026-12-11 02:00:00");
        int[] reads = {0};
        List<Map<String, Object>> rows = camps(r).withDataDay(() -> {
            reads[0]++;
            return List.of(new java.util.LinkedHashMap<>(Map.of("van", 12)));
        });
        // a run was published during the first read: read again, then the rows and their day match
        assertEquals(2, reads[0]);
        assertEquals("2026-12-11 02:00:00", rows.get(0).get(CampService.DATA_AS_OF));
        assertEquals(12, rows.get(0).get("van"));

        Reporting steady = mock(Reporting.class);
        when(steady.asOf()).thenReturn("2026-12-10 02:00:00");
        int[] once = {0};
        camps(steady).withDataDay(() -> {
            once[0]++;
            return null;
        });
        assertEquals(1, once[0], "no run in between: one read");
    }

    @Test
    void theStatusComesFromTheRowsRunNotTheLiveOne() {
        fake.reportingAsOf = "2026-12-10 02:00:00";
        campEndingOn("2026-12-09");
        Reporting r = spy(fake.reporting());
        // the run of 11 Dec is published while the camp rows are read: they are read again, from that run
        when(r.asOf()).thenReturn("2026-12-10 02:00:00", "2026-12-11 02:00:00");
        List<CampService.CampView> views = camps(r).campViews(dated());
        assertEquals(1, views.size());
        // status day 10 Dec (day before the 11 Dec run, capped at today): the camp that ended on 9 Dec is over
        assertEquals(CampStatus.CONDUCTED, views.get(0).status());
        assertEquals(2, fake.calls.stream().filter(c -> c.sql().contains("tbmja_agg_camp_day")).count());
    }

    @Test
    void statusDayOfAGivenRun() {
        CampService c = camps(fake.reporting());
        assertEquals(LocalDate.of(2026, 12, 8), c.statusDay("2026-12-09 02:00:00"));
        assertEquals(NOW.toLocalDate(), c.statusDay(null), "live tables: today");
        assertEquals(NOW.toLocalDate(), c.statusDay("bad"));
        assertNull(new CampService.CampRows(List.of(), null).asOf());
    }
}

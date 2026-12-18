package com.iemr.tbmja.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.disease.DiseaseRegistry;
import com.iemr.tbmja.disease.tb.TbDiseaseProgram;
import com.iemr.tbmja.disease.tb.TbIndicatorService;
import com.iemr.tbmja.disease.tb.TbScreeningService;
import com.iemr.tbmja.disease.tb.TbVillageSummaryService;
import com.iemr.tbmja.reporting.Reporting;
import com.iemr.tbmja.service.CampService;
import com.iemr.tbmja.service.CoverageService;
import com.iemr.tbmja.service.DocumentStoreService;
import com.iemr.tbmja.service.GeoService;
import com.iemr.tbmja.service.SyncService;
import com.iemr.tbmja.testsupport.FakeDb;
import com.iemr.tbmja.web.PageSupport;

/**
 * Every dashboard URL through MockMvc, on the real controllers and services over a fake db: 200 with a JSON body
 * for good requests, the error status and body for bad ones, 503 when MySQL is down.
 */
class DashboardEndpointsTest {

    private final FakeDb fake = new FakeDb();
    private final MysqlStatus mysql = mock(MysqlStatus.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(mysql.isOk()).thenReturn(true);
        when(mysql.snapshot()).thenReturn(Map.of("ok", false, "message", "MySQL is not reachable"));
        Reporting reporting = fake.reporting();
        GeoService geo = fake.geo();
        SyncService sync = new SyncService(fake.db, FakeDb.cache(), 24, "db_iemr");
        CampService camps = new CampService(fake.db, geo, FakeDb.cache(), sync, reporting);
        CoverageService coverage = new CoverageService(fake.db, camps, FakeDb.cache(), reporting);
        TbScreeningService tb = new TbScreeningService(fake.db, geo, FakeDb.cache(), reporting);
        TbIndicatorService indicators = new TbIndicatorService(fake.db, geo, FakeDb.cache(), reporting);
        TbVillageSummaryService village = new TbVillageSummaryService(fake.db, camps, tb);
        DiseaseRegistry diseases = new DiseaseRegistry(List.of(new TbDiseaseProgram(tb, indicators, village)));
        PageSupport pages = new PageSupport(geo, mysql, camps);
        DocumentStoreService docs = new DocumentStoreService("", "", "", "");
        mvc = MockMvcBuilders.standaloneSetup(
                new DiseaseDashboardController(pages, diseases),
                new BeneficiaryController(pages, diseases, tb, docs,
                        new com.iemr.tbmja.service.clinicalassessment.DocumentLinkSigner(null, "")),
                new GeoFilterController(pages, geo, coverage, camps),
                new CampController(pages, camps, diseases, 85)).build();
    }

    private MockHttpServletResponse call(String url) throws Exception {
        return mvc.perform(get(url)).andReturn().getResponse();
    }

    private static final String Q = "?from=2026-09-01&to=2026-11-30&state=5&district=151";

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/diseases", "/api/dashboard/village-summary", "/api/dashboard/indicators",
            "/api/dashboard/outcomes", "/api/dashboard/registrations", "/api/dashboard/households",
            "/api/dashboard/coverage", "/api/dashboard/weekly", "/api/dashboard/analysis", "/api/dashboard/matrix",
            "/api/dashboard/breakdown", "/api/dashboard/followup", "/api/dashboard/unscreened",
            "/api/tb/dashboard/indicators", "/api/tb/dashboard/followup", "/api/tb/dashboard/matrix",
            "/api/beneficiaries", "/api/tb/beneficiaries", "/api/dashboard/beneficiaries", "/api/beneficiaries/summary",
            "/api/filters", "/api/filters/suggest", "/api/dashboard/geo", "/api/dashboard/geo/list", "/api/camps"})
    void everyDashboardUrlAnswersWithJson(String url) throws Exception {
        MockHttpServletResponse r = call(url + Q);
        assertTrue(r.getStatus() == 200 || r.getStatus() == 400, url + " -> " + r.getStatus() + " " + r.getContentAsString());
        assertTrue(r.getContentAsString().startsWith("{") || r.getContentAsString().startsWith("["), r.getContentAsString());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/dashboard/registrations?detail=1&page=2", "/api/dashboard/households?detail=true",
            "/api/dashboard/breakdown?level=tu", "/api/dashboard/breakdown?level=village",
            "/api/dashboard/beneficiaries?group=F&outcome=cxr", "/api/dashboard/beneficiaries?outcome=noSputum",
            "/api/beneficiaries?q=ram&page=2&size=50", "/api/filters/suggest?level=village&q=ra",
            "/api/dashboard/geo/list?level=villages&status=active", "/api/dashboard/geo/list?level=districts&sort=id&pageSize=5",
            "/api/dashboard/indicators?campStatus=ongoing"})
    void urlsWithOptions(String url) throws Exception {
        MockHttpServletResponse r = call(url);
        assertTrue(r.getStatus() < 500, url + " -> " + r.getStatus() + " " + r.getContentAsString());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"/api/dashboard/geo/list?level=villages&format=csv", "/api/dashboard/geo/list?level=states&format=xlsx",
            "/api/beneficiaries?format=csv", "/api/beneficiaries?format=xlsx"})
    void exportsAreFiles(String url) throws Exception {
        MockHttpServletResponse r = call(url);
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertTrue(r.getContentAsByteArray().length > 0);
        assertEquals("false", r.getHeader("X-Truncated"), "a small list is exported whole");
        assertEquals(r.getHeader("X-Total-Rows"), r.getHeader("X-Exported-Rows"));
        assertEquals("true", r.getHeader("X-Total-Rows-Exact"), "a whole list's total is exact");
        assertTrue(r.getHeader("Access-Control-Expose-Headers").contains("X-Total-Rows-Exact"));
    }

    @Test
    void aBadLevelIsA400WithTheReason() throws Exception {
        MockHttpServletResponse r = call("/api/dashboard/geo/list?level=planet");
        assertEquals(400, r.getStatus());
        assertTrue(r.getContentAsString().contains("bad-level"), r.getContentAsString());
    }

    @Test
    void anUnknownDiseaseIs404() throws Exception {
        MockHttpServletResponse r = call("/api/malaria/dashboard/indicators");
        assertEquals(404, r.getStatus(), r.getContentAsString());
    }

    @Test
    void beneficiaryProfile() throws Exception {
        assertTrue(call("/api/beneficiaries/105100000000031582").getStatus() < 500);
        assertTrue(call("/api/dashboard/beneficiary/105100000000031582").getStatus() < 500);
        assertTrue(call("/api/tb/dashboard/beneficiary/105100000000031582").getStatus() < 500);
    }

    @Test
    void documentsWithoutAStoreAreNotServed() throws Exception {
        MockHttpServletResponse r = call("/api/beneficiaries/105100000000031582/documents/9");
        assertTrue(r.getStatus() >= 400, String.valueOf(r.getStatus()));
    }

    @Test
    void mysqlDownIs503WithTheStatus() throws Exception {
        when(mysql.isOk()).thenReturn(false);
        MockHttpServletResponse r = call("/api/dashboard/indicators");
        assertEquals(503, r.getStatus());
        assertTrue(r.getContentAsString().contains("mysql-disconnected"), r.getContentAsString());
    }

    @Test
    void reportingNotReadyIs503() throws Exception {
        fake.reportingAsOf = null;
        setUp();
        MockHttpServletResponse r = call("/api/dashboard/indicators" + Q);
        assertEquals(503, r.getStatus(), r.getContentAsString());
    }

    @Test
    void aFailingQueryIs500WithoutDetails() throws Exception {
        fake.rows = sql -> { throw new IllegalStateException("secret table name"); };
        MockHttpServletResponse r = call("/api/dashboard/matrix" + Q);
        assertTrue(r.getStatus() >= 500, String.valueOf(r.getStatus()));
        assertTrue(!r.getContentAsString().contains("secret table name"), r.getContentAsString());
    }

    // ------------------------------------------------------------------ breakdown export (format=csv / xlsx)

    /** Village breakdown rows: 4021 Kothrud 50 of 100 screened, 4022 "Baner, East" 90 of 100. */
    private void villageRows() {
        fake.rows = sql -> {
            if (sql.contains("COUNT(*) enumerated") || sql.contains("SUM(x.enumerated) enumerated")) {
                return List.of(area(4021, 100, 50), area(4022, 100, 90));
            }
            if (sql.contains("m_nikshay_village") && sql.contains("name")) {
                return List.of(new FakeDb.AnyRow("id", 4021, "name", "Kothrud"),
                        new FakeDb.AnyRow("id", 4022, "name", "Baner, East"));
            }
            return List.of(FakeDb.AnyRow.forSql(sql));
        };
    }

    private static FakeDb.AnyRow area(int id, long enumerated, long screened) {
        return new FakeDb.AnyRow("id", id, "enumerated", enumerated, "screened", screened, "presumptive", 7,
                "detected", 2, "treated", 1, "cxrDone", 5, "abnormalCxr", 3, "sputum", 4, "naatTested", 4);
    }

    @Test
    void breakdownDownloadsAsCsv() throws Exception {
        villageRows();
        MockHttpServletResponse r = call("/api/dashboard/breakdown" + Q + "&level=village&format=csv");
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertTrue(r.getContentType().startsWith("text/csv"), r.getContentType());
        assertTrue(r.getHeader("Content-Disposition").contains("village-breakdown.csv"), r.getHeader("Content-Disposition"));
        String csv = new String(r.getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        String[] lines = csv.replace("\uFEFF", "").split("\r\n");
        assertEquals("Village ID,Village,People registered,People screened,Coverage %,Mop-up required,Presumptive TB,"
                + "CXR done,Abnormal CXR,Sputum collected,NAAT tested,TB detected,Started treatment,Yield per lakh", lines[0]);
        assertEquals(3, lines.length, csv);
        // sorted by screened, biggest first, as the table; 50% below 85% needs mop-up; a comma in a name is quoted
        assertTrue(lines[1].startsWith("4022,\"Baner, East\",100,90,90"), lines[1]);
        assertTrue(lines[2].startsWith("4021,Kothrud,100,50,50"), lines[2]);
        // mopUpRequired is written as Yes / No by the export
        assertTrue(lines[2].contains(",Yes,"), lines[2]);
        assertTrue(lines[1].contains(",No,"), lines[1]);
    }

    @Test
    void breakdownDownloadsAsExcelWithTheLevelInTheName() throws Exception {
        MockHttpServletResponse r = call("/api/dashboard/breakdown" + Q + "&level=district&format=xlsx");
        assertEquals(200, r.getStatus(), r.getContentAsString());
        assertTrue(r.getContentType().contains("spreadsheetml"), r.getContentType());
        assertTrue(r.getHeader("Content-Disposition").contains("district-breakdown.xlsx"), r.getHeader("Content-Disposition"));
        assertTrue(r.getContentAsByteArray().length > 0);
    }

    @Test
    void breakdownWithoutAFormatStaysJson() throws Exception {
        villageRows();
        MockHttpServletResponse r = call("/api/dashboard/breakdown" + Q + "&level=village");
        assertEquals(200, r.getStatus());
        assertTrue(r.getContentType().contains("json"), r.getContentType());
        assertTrue(r.getContentAsString().contains("\"rows\""), r.getContentAsString());
        assertTrue(r.getContentAsString().contains("\"explanation\""), r.getContentAsString());
    }

    @Test
    void breakdownWithABadFormatIsABadRequest() throws Exception {
        MockHttpServletResponse r = call("/api/dashboard/breakdown" + Q + "&level=village&format=pdf");
        assertEquals(400, r.getStatus());
        assertTrue(r.getContentAsString().contains("bad-format"), r.getContentAsString());
    }

    @Test
    void aHugeBreakdownExportHoldsItsFirstRowsAndSaysSo() throws Exception {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (int i = 1; i <= DiseaseDashboardController.EXPORT_MAX + 5; i++) rows.add(Map.of("id", String.valueOf(i)));
        org.springframework.http.ResponseEntity<Object> r =
                DiseaseDashboardController.exportBreakdown("csv", Map.of("level", "village", "rows", rows));
        assertEquals(200, r.getStatusCode().value());
        assertEquals(String.valueOf(DiseaseDashboardController.EXPORT_MAX + 5), r.getHeaders().getFirst("X-Total-Rows"));
        assertEquals(String.valueOf(DiseaseDashboardController.EXPORT_MAX), r.getHeaders().getFirst("X-Exported-Rows"));
        assertEquals("true", r.getHeaders().getFirst("X-Truncated"));
        String csv = new String((byte[]) r.getBody(), java.nio.charset.StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertEquals(DiseaseDashboardController.EXPORT_MAX + 1, lines.length, "header + the first rows");
        assertTrue(lines[lines.length - 1].startsWith(DiseaseDashboardController.EXPORT_MAX + ","), lines[lines.length - 1]);
        // no level: generic header and name
        assertEquals(200, DiseaseDashboardController.exportBreakdown("csv", null).getStatusCode().value());
    }

    @Test
    void aSmallBreakdownExportIsWholeAndSaysSo() {
        org.springframework.http.ResponseEntity<Object> r = DiseaseDashboardController.exportBreakdown("xlsx",
                Map.of("level", "district", "rows", List.of(Map.of("id", "1"), Map.of("id", "2"))));
        assertEquals("2", r.getHeaders().getFirst("X-Total-Rows"));
        assertEquals("2", r.getHeaders().getFirst("X-Exported-Rows"));
        assertEquals("false", r.getHeaders().getFirst("X-Truncated"));
        assertTrue(r.getHeaders().getFirst("Access-Control-Expose-Headers").contains("X-Truncated"));
    }
}

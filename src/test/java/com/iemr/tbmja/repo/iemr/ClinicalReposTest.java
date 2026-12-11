package com.iemr.tbmja.repo.iemr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseListFilter;
import com.iemr.tbmja.dto.clinicalassessment.dashboard.DashboardFilter;
import com.iemr.tbmja.testsupport.JdbcFake;

/**
 * The clinical-assessment repositories on a fake JDBC source answering one typed row per query: each finder runs
 * its SQL against db_iemr / db_identity and maps the row into its DTO; the writers run their UPDATE.
 */
class ClinicalReposTest {

    private final JdbcFake jdbc = new JdbcFake();
    private NamedParameterJdbcTemplate template;

    @BeforeEach
    void setUp() {
        jdbc.typed = true;
        jdbc.typedStrings.putAll(java.util.Map.of("Status", "IN_REVIEW", "StatusBeforeReview", "PENDING_INITIAL",
                "XrayState", "ABNORMAL", "NaatState", "POSITIVE", "Outcome", "NORMAL"));
        template = new NamedParameterJdbcTemplate(jdbc.dataSource());
    }

    @Test
    void beneficiaryDetailsFinders() {
        BeneficiaryDetailsRepo r = new BeneficiaryDetailsRepo(template);
        assertTrue(r.findProfile(1L).isPresent());
        assertFalse(r.findStopTbVisits(1L).isEmpty());
        r.visitHasRecords(1L, 2L, 3L);
        assertFalse(r.findScreenings(1L, 3L).isEmpty());
        assertFalse(r.findGeneralExaminations(1L, 3L).isEmpty());
        assertFalse(r.findVitals(1L, 3L).isEmpty());
        assertFalse(r.findAnthropometry(1L, 3L).isEmpty());
        assertFalse(r.findOpdVisits(1L, 3L, 4).isEmpty());
        assertFalse(r.findChiefComplaints(List.of(5L)).isEmpty());
        assertFalse(r.findPrescribedDrugs(List.of(5L)).isEmpty());
        assertFalse(r.findPrescriptions(List.of(5L)).isEmpty());
        assertFalse(r.findOpdNotes(1L, 3L).isEmpty());
        assertFalse(r.findDeviceOrders(2L, 3L).isEmpty());
        assertFalse(r.findDeviceResults(List.of("EXT-1")).isEmpty());
        assertFalse(r.findDocuments(2L).isEmpty());
        assertTrue(r.findDocument(9L).isPresent());
        assertFalse(r.findTbSuspected(1L, 2L, 3L).isEmpty());
        assertFalse(r.findTbConfirmed(1L, 2L, 3L).isEmpty());
        assertTrue(jdbc.ran.size() >= 18);
    }

    @Test
    void caseListQueries() {
        CaseListRepo r = new CaseListRepo(template);
        assertNotNull(r.countCases(List.of(12, 13), null));
        assertNotNull(r.countCases(List.of(12), true));
        assertTrue(r.findCard(1L).isPresent());
        CaseListFilter f = new CaseListFilter();
        f.setCamps(List.of(12));
        f.setPage(0);
        f.setSize(20);
        // the service always sets these (request defaults)
        f.setSort(com.iemr.tbmja.data.enums.CaseSort.values()[0]);
        f.setTab(com.iemr.tbmja.data.enums.CaseTab.values()[0]);
        f.setType(com.iemr.tbmja.data.enums.CaseType.values()[0]);
        assertTrue(r.countPage(f) >= 0);
        assertNotNull(r.findPage(f));
        f.setSearch("sita");
        f.setAiInvalidCxr(true);
        assertNotNull(r.findPage(f));
        for (var tab : com.iemr.tbmja.data.enums.CaseTab.values()) {
            f.setTab(tab);
            for (var sort : com.iemr.tbmja.data.enums.CaseSort.values()) {
                f.setSort(sort);
                assertNotNull(r.findPage(f));
            }
            assertTrue(r.countPage(f) >= 0);
        }
        for (var type : com.iemr.tbmja.data.enums.CaseType.values()) {
            f.setType(type);
            assertNotNull(r.findPage(f));
        }
    }

    @Test
    void caseEvidenceQueries() {
        CaseEvidenceRepo r = new CaseEvidenceRepo(template);
        assertNotNull(r.databaseNow());
        assertNotNull(r.findAllBeneficiaries());
        assertNotNull(r.findChangedBeneficiaries(LocalDateTime.of(2026, 10, 1, 0, 0), LocalDateTime.of(2026, 10, 2, 0, 0)));
        assertNotNull(r.findBornBetween(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1)));
        assertFalse(r.findScreenings(List.of(1L)).isEmpty());
        assertFalse(r.findAppTests(List.of(1L)).isEmpty());
        assertFalse(r.findDeviceTests(List.of(1L)).isEmpty());
        assertFalse(r.findIdentities(List.of(1L)).isEmpty());
    }

    @Test
    void dashboardQueries() {
        DashboardRepo r = new DashboardRepo(template);
        DashboardFilter f = new DashboardFilter(List.of(12), null, LocalDateTime.of(2026, 10, 1, 0, 0), LocalDateTime.of(2026, 11, 1, 0, 0));
        assertFalse(r.findCases(f).isEmpty());
        assertNotNull(r.findSubmittedAssessments(f));
        f.setVillageID(4021L);
        assertNotNull(r.findCases(f));
        assertNotNull(r.findVillages(List.of(12)));
    }

    @Test
    void diagnosticResultWrites() {
        DiagnosticResultWriteRepo r = new DiagnosticResultWriteRepo(template);
        assertTrue(r.findOrder("EXT-1").isPresent());
        assertEquals(1, r.updateXrayResult(5L, "Abnormal", true, "doctor"));
        assertTrue(r.findLatestTbSuspectedID(2L).isPresent());
        assertEquals(1, r.updateTbSuspectedXray(6L, "Abnormal", true, "doctor"));
        assertTrue(jdbc.ran("UPDATE"));
    }
}

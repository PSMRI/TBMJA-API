package com.iemr.tbmja.repository;

import com.iemr.tbmja.config.AppProperties;
import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.reporting.Reporting;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** With db_reporting on, the APIs read only its copies of the source tables. */
class ReportingOnlyReadsTest {

    private static NativeQueryRepository repo(boolean reporting) {
        AppProperties props = new AppProperties();
        props.getReporting().setSchema("db_reporting");
        return new NativeQueryRepository(mock(DataSource.class), mock(MysqlStatus.class), props, reporting);
    }

    @Test
    void sourceTablesArePointedAtTheirNightlyCopies() {
        NativeQueryRepository db = repo(true);
        assertEquals("SELECT v.VanName FROM db_reporting.tbmja_src_m_van v\n"
                        + "JOIN db_reporting.tbmja_src_m_user u ON u.UserID = v.VanID\n"
                        + "JOIN db_reporting.tbmja_fact_ben_map m ON m.van_id = v.VanID",
                db.toReporting("SELECT v.VanName FROM db_iemr.m_van v\n"
                        + "JOIN `db_iemr`.`m_user` u ON u.UserID = v.VanID\n"
                        + "JOIN db_reporting.tbmja_fact_ben_map m ON m.van_id = v.VanID"));
        // person and TB records are read from the denormalised tables, never copied whole
        assertThrows(IllegalStateException.class, () -> db.toReporting("SELECT 1 FROM db_identity.i_beneficiarydetails"));
        assertThrows(IllegalStateException.class, () -> db.toReporting("SELECT 1 FROM db_iemr.tb_suspected"));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> db.toReporting("SELECT 1 FROM db_iemr.t_prescription"));
        assertTrue(e.getMessage().contains("db_iemr.t_prescription"));
    }

    @Test
    void withReportingOffQueriesAreUnchanged() {
        String sql = "SELECT 1 FROM db_iemr.t_prescription JOIN db_identity.i_beneficiarydetails d";
        assertEquals(sql, repo(false).toReporting(sql));
    }

    @Test
    void secretsAndBiometricsAreNotCopied() {
        assertTrue(Reporting.mirrored(false).containsAll(java.util.List.of("m_user", "m_nikshay_village", "m_van")));
        // no identity or TB record table is copied whole: they are denormalised (ReportingProfileSql)
        assertTrue(Reporting.mirrored(true).isEmpty());
        assertFalse(Reporting.mirrored(false).contains("tb_suspected"));
    }
}

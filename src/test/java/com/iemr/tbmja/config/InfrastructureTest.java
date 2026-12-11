package com.iemr.tbmja.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.controller.version.VersionController;
import com.iemr.tbmja.job.JobLock;
import com.iemr.tbmja.repository.NativeQueryRepository;
import com.iemr.tbmja.service.health.HealthService;
import com.iemr.tbmja.testsupport.JdbcFake;
import com.iemr.tbmja.web.RequestIdFilter;

/**
 * Shared infrastructure on a fake JDBC source: MySQL status and its connection-error test, the native query
 * repository, the job lock, /health's MySQL / Redis / dashboard checks, the request id filter and /version.
 */
class InfrastructureTest {

    private final JdbcFake jdbc = new JdbcFake();

    private MysqlStatus mysql() {
        return new MysqlStatus(jdbc.dataSource(), mock(ApplicationEventPublisher.class), "127.0.0.1", 3306);
    }

    // ------------------------------------------------------------------ MysqlStatus

    @Test
    void connectionErrorsAreRecognised() {
        assertTrue(MysqlStatus.isConnError(new SQLTransientConnectionException("x")));
        assertTrue(MysqlStatus.isConnError(new DataAccessResourceFailureException("x")));
        assertTrue(MysqlStatus.isConnError(new RuntimeException(new ConnectException("refused"))));
        assertTrue(MysqlStatus.isConnError(new SQLException("x", "08S01")));
        assertTrue(MysqlStatus.isConnError(new SQLException("Access denied", "28000", 1045)));
        assertTrue(MysqlStatus.isConnError(new RuntimeException("HikariPool - Connection is not available, request timed out")));
        assertFalse(MysqlStatus.isConnError(new SQLException("syntax", "42000", 1064)));
        assertFalse(MysqlStatus.isConnError(new IllegalArgumentException("nope")));
        assertFalse(MysqlStatus.isConnError(null));
    }

    @Test
    void pingMarksMysqlUp() {
        MysqlStatus s = mysql();
        assertTrue(s.ping());
        assertTrue(s.isOk());
        Map<String, Object> snap = s.snapshot();
        assertEquals(true, snap.get("ok"));
        assertEquals("MySQL online", snap.get("label"));
        assertNotNull(s.message());
    }

    @Test
    void aFailedConnectionMarksMysqlDown() {
        MysqlStatus s = mysql();
        jdbc.connectionFails = true;
        s.watch();
        assertFalse(s.isOk());
        Map<String, Object> snap = s.snapshot();
        assertEquals("MySQL unavailable", snap.get("label"));
        assertEquals("127.0.0.1", snap.get("host"));
        s.retryNow();
        assertFalse(s.isOk());
        jdbc.connectionFails = false;
        s.retryNow();
        assertTrue(s.isOk());
        s.markDown(new SQLException("gone", "08001"));
        assertFalse(s.isOk());
        s.markUp();
        assertTrue(s.isOk());
        s.resetPool();
    }

    // ------------------------------------------------------------------ NativeQueryRepository

    @Test
    void nativeQueriesReturnRowsAsMaps() {
        jdbc.columnNames = List.of("id", "name");
        jdbc.rows = sql -> List.<Object[]>of(new Object[] {7, "Sita"}, new Object[] {8, "Ram"});
        NativeQueryRepository db = new NativeQueryRepository(jdbc.dataSource(), mysql(), new AppProperties());
        List<Map<String, Object>> rows = db.iemr("SELECT id, name FROM db_iemr.m_district WHERE x = :x", Map.of("x", 1));
        assertEquals(2, rows.size());
        assertEquals("Sita", rows.get(0).get("name"));
        assertEquals("Sita", db.first("SELECT id, name FROM t", Map.of()).get("name"));
        assertEquals(2, db.identity("SELECT 1").size());
        assertEquals(2, db.dashboard("SELECT 1", Map.of()).size());
        assertEquals("db_iemr", db.iemrDb());
        assertEquals("db_identity", db.identityDb());
        assertTrue(db.exec("UPDATE t SET a = 1") >= 0);
        assertNotNull(db.sourceQuery("SELECT 1", Map.of()));
        assertTrue(db.readsReporting());
        assertEquals("SELECT 1", db.toReporting("SELECT 1"));
        assertTrue(jdbc.ran("FROM db_reporting.tbmja_src_m_district"), "db_iemr tables are read from their nightly copy");
    }

    @Test
    void aSourceTableWithoutANightlyCopyIsRefused() {
        NativeQueryRepository db = new NativeQueryRepository(jdbc.dataSource(), mysql(), new AppProperties());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> db.toReporting("SELECT * FROM db_iemr.t_secret"));
        assertTrue(e.getMessage().contains("not copied to db_reporting: db_iemr.t_secret"), e.getMessage());
        assertEquals("SELECT * FROM db_reporting.tbmja_src_m_facility f JOIN db_reporting.tbmja_src_m_district d",
                db.toReporting("SELECT * FROM `db_iemr`.`m_facility` f JOIN db_iemr.m_district d"));
        assertNull(db.toReporting(null));
    }

    @Test
    void anEmptyResultHasNoFirstRow() {
        jdbc.rows = sql -> List.of();
        NativeQueryRepository db = new NativeQueryRepository(jdbc.dataSource(), mysql(), new AppProperties());
        assertTrue(db.first("SELECT 1", Map.of()).isEmpty());
    }

    @Test
    void checkedAndOptionalWrapFailures() {
        assertEquals("ok", NativeQueryRepository.checked("w", () -> "ok"));
        assertThrows(RuntimeException.class, () -> NativeQueryRepository.checked("w", () -> { throw new IllegalStateException("x"); }));
        assertEquals("fallback", NativeQueryRepository.optional("w", () -> { throw new IllegalStateException("x"); }, "fallback"));
        assertEquals("ok", NativeQueryRepository.optional("w", () -> "ok", "fallback"));
        assertNotNull(NativeQueryRepository.failed("w", new IllegalStateException("x")));
    }

    @Test
    void aDatabaseThatIsDownFailsTheQuery() {
        jdbc.connectionFails = true;
        NativeQueryRepository db = new NativeQueryRepository(jdbc.dataSource(), mysql(), new AppProperties());
        assertThrows(RuntimeException.class, () -> db.iemr("SELECT 1"));
    }

    // ------------------------------------------------------------------ JobLock

    @Test
    void jobLockRunsTheTaskOnlyWithTheLock() {
        JobLock lock = new JobLock(jdbc.dataSource());
        AtomicBoolean ran = new AtomicBoolean();
        assertTrue(lock.runExclusively("job", () -> ran.set(true)));
        assertTrue(ran.get());
        assertTrue(jdbc.ran("RELEASE_LOCK"));

        jdbc.rows = sql -> List.<Object[]>of(new Object[] {0});
        AtomicBoolean ran2 = new AtomicBoolean();
        assertFalse(lock.runExclusively("job", () -> ran2.set(true)), "held elsewhere");
        assertFalse(ran2.get());

        jdbc.connectionFails = true;
        assertFalse(lock.runExclusively("job", () -> { }));
    }

    // ------------------------------------------------------------------ /health checks

    private HealthService health(boolean redisUp) {
        RedisConnectionFactory redis = mock(RedisConnectionFactory.class);
        if (redisUp) when(redis.getConnection()).thenReturn(mock(RedisConnection.class));
        else when(redis.getConnection()).thenThrow(new IllegalStateException("redis down"));
        return new HealthService(jdbc.dataSource(), redis, new AppProperties());
    }

    @Test
    void healthIsUpWithFreshData() {
        jdbc.rows = sql -> {
            if (sql.contains("ORDER BY id DESC")) return List.<Object[]>of(new Object[] {16L, "SUCCESS", "2026-12-11 02:00:00", "2026-12-11 02:23:00", 1380000L, null, 60L});
            if (sql.contains("status = 'SUCCESS'")) return List.<Object[]>of(new Object[] {"2026-12-11 02:00:00", 60L});
            return List.<Object[]>of(new Object[] {1});
        };
        jdbc.columnNames = List.of();
        Map<String, Object> h = health(true).checkHealth();
        assertEquals("UP", h.get("status"));
        assertNotNull(h.get("checkedAt"));
        assertEquals("UP", ((Map<?, ?>) h.get("mysql")).get("status"));
        assertEquals("UP", ((Map<?, ?>) h.get("redis")).get("status"));
    }

    @Test
    void redisDownMakesTheServiceDown() {
        Map<String, Object> h = health(false).checkHealth();
        assertEquals("DOWN", h.get("status"));
        assertEquals("CRITICAL", ((Map<?, ?>) h.get("redis")).get("severity"));
    }

    @Test
    void mysqlDownMakesTheServiceAndTheDashboardDown() {
        jdbc.connectionFails = true;
        Map<String, Object> h = health(true).checkHealth();
        assertEquals("DOWN", h.get("status"));
        Map<?, ?> d = (Map<?, ?>) h.get("dashboard");
        assertEquals("DOWN", d.get("status"));
        assertEquals("Database not reachable", d.get("message"));
    }

    @Test
    void anUnreadableRunLogIsADashboardDownOnly() {
        jdbc.failOn = sql -> sql.contains("tbmja_etl_run_log");
        Map<String, Object> h = health(true).checkHealth();
        assertEquals("UP", h.get("status"), "the service stays up");
        assertEquals("DOWN", ((Map<?, ?>) h.get("dashboard")).get("status"));
    }

    @Test
    void noRunYetIsADashboardDown() {
        jdbc.rows = sql -> sql.contains("tbmja_etl_run_log") ? List.<Object[]>of() : List.<Object[]>of(new Object[] {1});
        Map<?, ?> d = (Map<?, ?>) health(true).checkHealth().get("dashboard");
        assertEquals("DOWN", d.get("status"));
        assertEquals("No successful data refresh yet", d.get("message"));
    }

    @Test
    void healthControllerAnswers200Or503() {
        com.iemr.tbmja.controller.health.HealthController c = new com.iemr.tbmja.controller.health.HealthController(health(true));
        ResponseEntity<Map<String, Object>> ok = c.checkHealth();
        assertEquals(200, ok.getStatusCode().value());
        com.iemr.tbmja.controller.health.HealthController down = new com.iemr.tbmja.controller.health.HealthController(health(false));
        assertEquals(503, down.checkHealth().getStatusCode().value());
    }

    // ------------------------------------------------------------------ request id / version

    @Test
    void requestIdIsKeptOrMade() throws Exception {
        RequestIdFilter f = new RequestIdFilter();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/x");
        req.addHeader("x-request-id", "abc123");
        MockHttpServletResponse res = new MockHttpServletResponse();
        f.doFilter(req, res, new MockFilterChain());
        assertEquals("abc123", res.getHeader("x-request-id"));
        assertEquals("abc123", RequestIdFilter.id(req));

        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/api/x");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        f.doFilter(req2, res2, new MockFilterChain());
        assertEquals(8, res2.getHeader("x-request-id").length());
        assertEquals("-", RequestIdFilter.id(new MockHttpServletRequest()));
    }

    @Test
    void versionAnswersEvenWithoutGitProperties() {
        ResponseEntity<?> r = new VersionController().versionInformation();
        assertEquals(200, r.getStatusCode().value());
        assertNotNull(r.getBody());
    }

    @Test
    void appPropertiesDefaults() {
        AppProperties p = new AppProperties();
        assertEquals("db_reporting", p.getReporting().getSchema());
        assertEquals(26, p.getReporting().getStaleAfterHours());
        assertEquals(180, p.getReporting().getMaxRunMinutes());
        p.getReporting().setStaleAfterHours(30);
        p.getReporting().setMaxRunMinutes(60);
        p.getReporting().setMinGapMinutes(5);
        p.getReporting().setSchema("r");
        assertEquals(30, p.getReporting().getStaleAfterHours());
        assertEquals(60, p.getReporting().getMaxRunMinutes());
        assertEquals(5, p.getReporting().getMinGapMinutes());
        assertEquals("r", p.getReporting().getSchema());
    }
}

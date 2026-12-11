package com.iemr.tbmja.config.database;

import com.iemr.tbmja.support.Log;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tracks whether MySQL is reachable, pings it on a timer, and evicts pooled connections after a drop.
 * Fires {@link MysqlUpEvent} whenever the connection comes back (and on first successful ping).
 */
@Component
public class MysqlStatus {

    private final DataSource dataSource;
    private final JdbcTemplate ping;
    private final ApplicationEventPublisher events;
    private final String host;
    private final int port;

    private volatile boolean ok = false;
    private volatile boolean retrying = false;
    private volatile String lastError = "";
    private volatile int attempts = 0;

    public MysqlStatus(DataSource dataSource,
                       ApplicationEventPublisher events,
                       @Value("${MYSQL_HOST:127.0.0.1}") String host,
                       @Value("${MYSQL_PORT:3306}") int port) {
        this.dataSource = dataSource;
        this.events = events;
        this.host = host;
        this.port = port;
        this.ping = new JdbcTemplate(dataSource);
        this.ping.setQueryTimeout(15);
    }

    public boolean isOk() {
        return ok;
    }

    public static boolean isConnError(Throwable err) {
        Throwable t = err;
        while (t != null) {
            if (t instanceof CannotGetJdbcConnectionException
                    || t instanceof DataAccessResourceFailureException
                    || t instanceof SQLTransientConnectionException
                    || t instanceof SQLNonTransientConnectionException
                    || t instanceof ConnectException
                    || t instanceof UnknownHostException
                    || t instanceof SocketTimeoutException
                    || t instanceof SocketException) {
                return true;
            }
            if (t.getClass().getName().endsWith("CommunicationsException")) return true;
            if (t instanceof SQLException s) {
                String state = s.getSQLState();
                if (state != null && state.startsWith("08")) return true;
                if (s.getErrorCode() == 1045) return true; // ER_ACCESS_DENIED_ERROR
            }
            String msg = String.valueOf(t.getMessage());
            if (msg.matches("(?is).*(pool is closed|has been closed|connection is not available).*")) return true;
            t = t.getCause();
        }
        return false;
    }

    /** Evicts the pool's connections. */
    public synchronized void resetPool() {
        evict(dataSource);
    }

    private static void evict(DataSource ds) {
        if (ds instanceof HikariDataSource h) {
            HikariPoolMXBean mx = h.getHikariPoolMXBean();
            if (mx != null) mx.softEvictConnections();
        }
    }

    /**
     * Marks MySQL reachable. Every recovery path (scheduled ping, health retry, a successful repository query)
     * comes here; the one call that flips down -> up publishes {@link MysqlUpEvent}.
     */
    public void markUp() {
        boolean wasDown;
        synchronized (this) {
            wasDown = !ok;
            ok = true;
            retrying = false;
            lastError = "";
            attempts = 0;
        }
        if (wasDown) {
            Log.info("mysql.up", Map.of("host", host));
            publishUp();
        }
    }

    /** Listener failures are logged and never reach the caller (a ping, a retry or a query). */
    private void publishUp() {
        try {
            events.publishEvent(new MysqlUpEvent(this));
        } catch (RuntimeException err) {
            Log.error("mysql.reconnect_hook", Log.err(err));
        }
    }

    public void markDown(Throwable err) {
        SQLException sql = Log.findSql(err);
        String error = sql != null && sql.getSQLState() != null
                ? sql.getSQLState() + (sql.getErrorCode() != 0 ? "/" + sql.getErrorCode() : "")
                : err == null ? "disconnected" : err.getClass().getSimpleName();
        boolean wasOk;
        synchronized (this) {
            wasOk = ok;
            ok = false;
            retrying = true;
            lastError = error;
            attempts += 1;
        }
        if (wasOk) {
            Map<String, Object> extra = new LinkedHashMap<>();
            extra.put("host", host);
            Log.error("mysql.down", Log.err(err, extra));
        }
    }

    /** SELECT 1; on a connection error evicts the pool and tries once more. */
    public boolean ping() {
        try {
            return doPing();
        } catch (RuntimeException err) {
            if (isConnError(err)) {
                resetPool();
                return doPing();
            }
            throw err;
        }
    }

    private boolean doPing() {
        Integer one = ping.queryForObject("SELECT 1 AS ok", Integer.class);
        boolean good = one != null && one == 1;
        if (good) markUp();
        return good;
    }

    /** Health retry button: evict, ping, never throw. */
    public void retryNow() {
        try {
            resetPool();
            ping();
        } catch (RuntimeException err) {
            markDown(err);
            Log.warn("mysql.health_retry", Log.err(err));
        }
    }

    @Scheduled(initialDelay = 0, fixedDelayString = "${app.mysql.watch-ms:8000}")
    public void watch() {
        try {
            ping();
        } catch (RuntimeException err) {
            markDown(err);
        }
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mysql", ok);
        m.put("ok", ok);
        m.put("retrying", retrying);
        m.put("host", host);
        m.put("port", port);
        m.put("error", lastError == null || lastError.isEmpty() ? null : lastError);
        m.put("attempts", attempts);
        m.put("label", ok ? "MySQL online" : "MySQL unavailable");
        m.put("message", message());
        return m;
    }

    public String message() {
        return ok
                ? "MySQL online · " + host + ":" + port
                : "MySQL unavailable · " + host + ":" + port + (lastError == null || lastError.isEmpty() ? "" : " (" + lastError + ")");
    }

}

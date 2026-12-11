package com.iemr.tbmja.controller;

import com.iemr.tbmja.config.database.MysqlStatus;
import com.iemr.tbmja.reporting.Reporting;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController("dashboardHealthController")
public class HealthController {

    private final MysqlStatus mysql;
    private final Reporting reporting;

    public HealthController(MysqlStatus mysql, Reporting reporting) {
        this.mysql = mysql;
        this.reporting = reporting;
    }

    /** MySQL status, plus "reporting": db_reporting state (enabled, ready, dataAsOf, last nightly run). */
    @GetMapping("/api/health")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>(mysql.snapshot());
        // No db_reporting lookup while MySQL is down: the health answer must stay fast.
        m.put("reporting", mysql.isOk() ? reporting.snapshot() : Map.of("enabled", reporting.enabled(), "ready", false));
        return m;
    }

    @PostMapping("/api/health/retry")
    public Map<String, Object> retry() {
        mysql.retryNow();
        return health();
    }
}

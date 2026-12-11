/*
 * AMRIT – Accessible Medical Records via Integrated Technology
 * Integrated EHR (Electronic Health Records) Solution
 *
 * Copyright (C) "Piramal Swasthya Management and Research Institute"
 *
 * This file is part of AMRIT.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see https://www.gnu.org/licenses/.
 */
package com.iemr.tbmja.service.health;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;

import com.iemr.tbmja.config.AppProperties;

/**
 * GET /health, in the shape of the other AMRIT services (Common-API): overall status, checkedAt, and per
 * dependency a status (UP / DOWN) and severity (OK / CRITICAL). The overall status, and so the HTTP code, follows
 * MySQL and Redis only: a load balancer must not take every instance out because the nightly data is late.
 *
 * <p>{@code dashboard} says whether the dashboard's data can be trusted, from db_reporting.tbmja_etl_run_log
 * (one row per nightly run). It is DOWN when no run has ever succeeded, when the last run failed, when the last
 * good data is older than {@code app.reporting.stale-after-hours}, or when a run has been RUNNING longer than
 * {@code app.reporting.max-run-minutes} (stuck, or the app stopped during it). The run's error text stays in the
 * logs: this endpoint is public.</p>
 */
@Service
public class HealthService {
	private static final Logger logger = LoggerFactory.getLogger(HealthService.class);
	public static final String UP = "UP";
	public static final String DOWN = "DOWN";
	static final String OK = "OK";
	static final String CRITICAL = "CRITICAL";
	private static final int DB_TIMEOUT_SECONDS = 3;

	private final DataSource dataSource;
	private final RedisConnectionFactory redisConnectionFactory;
	private final AppProperties.Reporting reporting;

	public HealthService(DataSource dataSource, RedisConnectionFactory redisConnectionFactory, AppProperties props) {
		this.dataSource = dataSource;
		this.redisConnectionFactory = redisConnectionFactory;
		this.reporting = props.getReporting();
	}

	public Map<String, Object> checkHealth() {
		Map<String, Object> mysql = checkDatabase();
		Map<String, Object> redis = checkRedis();
		Map<String, Object> dashboard = UP.equals(mysql.get("status")) ? checkDashboard()
				: dashboard(DOWN, "Database not reachable", null);
		boolean up = UP.equals(mysql.get("status")) && UP.equals(redis.get("status"));
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("status", up ? UP : DOWN);
		out.put("checkedAt", Instant.now().toString());
		out.put("mysql", mysql);
		out.put("redis", redis);
		out.put("dashboard", dashboard);
		return out;
	}

	private Map<String, Object> checkDatabase() {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(DB_TIMEOUT_SECONDS);
			statement.execute("SELECT 1");
			return component(UP);
		} catch (Exception e) {
			logger.warn("Health check failed for MySQL: {}", e.getMessage());
			return component(DOWN);
		}
	}

	private Map<String, Object> checkRedis() {
		try (RedisConnection connection = redisConnectionFactory.getConnection()) {
			connection.ping();
			return component(UP);
		} catch (Exception e) {
			logger.warn("Health check failed for Redis: {}", e.getMessage());
			return component(DOWN);
		}
	}

	private static Map<String, Object> component(String status) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("status", status);
		m.put("severity", UP.equals(status) ? OK : CRITICAL);
		return m;
	}

	/** The last run and the last successful one, read from the run log (ages in minutes by MySQL's own clock). */
	private Map<String, Object> checkDashboard() {
		String log = reporting.getSchema() + ".tbmja_etl_run_log";
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(DB_TIMEOUT_SECONDS);
			Map<String, Object> last = null;
			try (ResultSet rs = statement.executeQuery("SELECT id, status, DATE_FORMAT(started_at, '%Y-%m-%d %H:%i:%s') startedAt,"
					+ " DATE_FORMAT(finished_at, '%Y-%m-%d %H:%i:%s') finishedAt, duration_ms, error,"
					+ " TIMESTAMPDIFF(MINUTE, started_at, NOW()) runMinutes FROM " + log + " ORDER BY id DESC LIMIT 1")) {
				if (rs.next()) {
					last = new LinkedHashMap<>();
					last.put("id", rs.getLong("id"));
					last.put("status", rs.getString("status"));
					last.put("startedAt", rs.getString("startedAt"));
					last.put("finishedAt", rs.getString("finishedAt"));
					last.put("durationMs", rs.getObject("duration_ms"));
					last.put("error", rs.getString("error"));
					last.put("runMinutes", rs.getLong("runMinutes"));
				}
			}
			String asOf = null;
			Long ageMinutes = null;
			try (ResultSet rs = statement.executeQuery("SELECT DATE_FORMAT(MAX(started_at), '%Y-%m-%d %H:%i:%s') asOf,"
					+ " TIMESTAMPDIFF(MINUTE, MAX(started_at), NOW()) ageMinutes FROM " + log + " WHERE status = 'SUCCESS'")) {
				if (rs.next() && rs.getString("asOf") != null) {
					asOf = rs.getString("asOf");
					ageMinutes = rs.getLong("ageMinutes");
				}
			}
			return evaluate(last, asOf, ageMinutes, reporting.getStaleAfterHours(), reporting.getMaxRunMinutes());
		} catch (Exception e) {
			logger.warn("Health check failed for the dashboard data: {}", e.getMessage());
			return dashboard(DOWN, "Dashboard data not readable (db_reporting run log)", null);
		}
	}

	/**
	 * The dashboard object from the last run ({@code last}: status, times, error, runMinutes since it started) and the
	 * last good data ({@code asOf}, {@code ageMinutes} since it was taken; null when no run ever succeeded).
	 */
	static Map<String, Object> evaluate(Map<String, Object> last, String asOf, Long ageMinutes, int staleAfterHours,
			int maxRunMinutes) {
		Map<String, Object> run = null;
		if (last != null) {
			run = new LinkedHashMap<>();
			run.put("id", last.get("id"));
			run.put("status", last.get("status"));
			run.put("startedAt", last.get("startedAt"));
			run.put("finishedAt", last.get("finishedAt"));
			run.put("durationMs", last.get("durationMs"));
			if ("FAILED".equals(last.get("status"))) run.put("failedStep", failedStep((String) last.get("error")));
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("dataAsOf", asOf);
		data.put("dataAgeHours", ageMinutes == null ? null : Math.round(ageMinutes / 6.0) / 10.0);
		data.put("staleAfterHours", staleAfterHours);
		data.put("lastRun", run);

		if (asOf == null) return dashboard(DOWN, "No successful data refresh yet", data);
		if (last != null && "FAILED".equals(last.get("status"))) {
			return dashboard(DOWN, "Last data refresh failed at " + last.get("finishedAt") + "; showing data as of " + asOf, data);
		}
		if (last != null && "RUNNING".equals(last.get("status"))) {
			long running = ((Number) last.get("runMinutes")).longValue();
			if (running > maxRunMinutes) {
				return dashboard(DOWN, "Data refresh started at " + last.get("startedAt") + " has been running for " + running
						+ " minutes (stuck, or the service stopped during it)", data);
			}
		}
		if (ageMinutes > staleAfterHours * 60L) {
			return dashboard(DOWN, "Data is stale: last refreshed " + Math.round(ageMinutes / 60.0) + " hours ago (as of " + asOf + ")",
					data);
		}
		return dashboard(UP, "Data is current (as of " + asOf + ")", data);
	}

	/** The step a failed run stopped at ("step: message" in the run log); the message is not shown. */
	static String failedStep(String error) {
		if (error == null) return null;
		int i = error.indexOf(": ");
		return i > 0 ? error.substring(0, i) : null;
	}

	private static Map<String, Object> dashboard(String status, String message, Map<String, Object> data) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("status", status);
		m.put("severity", UP.equals(status) ? OK : CRITICAL);
		m.put("message", message);
		if (data != null) m.putAll(data);
		return m;
	}
}

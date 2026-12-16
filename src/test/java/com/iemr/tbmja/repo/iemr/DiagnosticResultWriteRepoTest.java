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
package com.iemr.tbmja.repo.iemr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Runs the repo's real SQL on H2 (MySQL mode) to check that a doctor's reading is down-synced to the camp again:
 * a delivered row ('P') becomes 'U' with a new last_mod_date, so central's down-sync query (MMU-API
 * DataSyncRepositoryCentralDownload#getDownSyncDataFromTable) selects it and the camp sees central's copy as newer.
 */
class DiagnosticResultWriteRepoTest {

	/** The old timestamps of a row the camp already has: delivered at DELIVERED, last changed before that. */
	private static final Timestamp LAST_MOD = Timestamp.valueOf("2026-11-01 10:00:00");
	private static final Timestamp DELIVERED = Timestamp.valueOf("2026-11-01 10:05:00");

	/** The WHERE clause central uses to pick a transactional table's rows for a van (VanID filter left out). */
	private static final String DOWN_SYNC_PICK = " ( DownSynced IS NULL OR DownSynced IN ('N', 'U', 'F') "
			+ " OR ( DownSynced = 'P' AND DownSyncDate IS NOT NULL AND last_mod_date > DownSyncDate ) ) ";

	private JdbcTemplate jdbc;
	private DiagnosticResultWriteRepo repo;

	@BeforeEach
	void setUp() {
		DriverManagerDataSource ds = new DriverManagerDataSource(
				"jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
		jdbc = new JdbcTemplate(ds);
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_result (
				  id BIGINT PRIMARY KEY, result_summary VARCHAR(255), tb_presence BOOLEAN, tb_confidence DOUBLE,
				  modified_by VARCHAR(100), created_date DATETIME, last_mod_date DATETIME,
				  DownSynced CHAR(1) NOT NULL DEFAULT 'N', DownSyncDate DATETIME)
				""");
		jdbc.execute("""
				CREATE TABLE tb_suspected (
				  id BIGINT PRIMARY KEY, is_chest_xray_done TINYINT, chest_xray_result VARCHAR(255),
				  is_tb_confirmed TINYINT, modified_by VARCHAR(100), last_mod_date DATETIME,
				  DownSynced CHAR(1) NOT NULL DEFAULT 'N', DownSyncDate DATETIME)
				""");
		repo = new DiagnosticResultWriteRepo(new NamedParameterJdbcTemplate(ds));
	}

	private void insertResult(long id, String downSynced) {
		jdbc.update("INSERT INTO tb_diagnostic_result VALUES (?, 'TB Presumptive', TRUE, 0.9, 'camp', ?, ?, ?, ?)",
				id, LAST_MOD, LAST_MOD, downSynced, "N".equals(downSynced) ? null : DELIVERED);
	}

	private void insertSuspected(long id, String downSynced, int tbConfirmed) {
		jdbc.update("INSERT INTO tb_suspected VALUES (?, 0, NULL, ?, 'camp', ?, ?, ?)", id, tbConfirmed, LAST_MOD,
				downSynced, "N".equals(downSynced) ? null : DELIVERED);
	}

	private Map<String, Object> row(String table, long id) {
		return jdbc.queryForMap("SELECT * FROM " + table + " WHERE id = ?", id);
	}

	private List<Long> pickedForDownSync(String table) {
		return jdbc.queryForList("SELECT id FROM " + table + " WHERE " + DOWN_SYNC_PICK + " ORDER BY id", Long.class);
	}

	@Test
	void deliveredResultIsSentToTheCampAgain() {
		insertResult(1L, "P");
		assertTrue(pickedForDownSync("tb_diagnostic_result").isEmpty(), "before: a delivered row is not picked");

		assertEquals(1, repo.updateXrayResult(1L, "TB Negative", false, "doctor"));

		Map<String, Object> r = row("tb_diagnostic_result", 1L);
		assertEquals("TB Negative", r.get("result_summary"));
		assertEquals(false, r.get("tb_presence"));
		assertEquals(null, r.get("tb_confidence"));
		assertEquals("doctor", r.get("modified_by"));
		assertEquals("U", r.get("DownSynced"));
		Timestamp lastMod = (Timestamp) r.get("last_mod_date");
		assertTrue(lastMod.after(DELIVERED), "last_mod_date is after the last delivery");
		// the camp applies central's copy only when its last_mod_date is after the camp's own
		assertTrue(lastMod.after(LAST_MOD), "central's copy is newer than the camp's");
		assertEquals(LAST_MOD, r.get("created_date"), "created_date is kept for the listing job");
		assertEquals(List.of(1L), pickedForDownSync("tb_diagnostic_result"));
	}

	@Test
	void resultNotSentYetOrInConflictKeepsItsState() {
		insertResult(1L, "N");
		insertResult(2L, "F");
		insertResult(3L, "U");

		repo.updateXrayResult(1L, "Normal", false, "doctor");
		repo.updateXrayResult(2L, "Normal", false, "doctor");
		repo.updateXrayResult(3L, "Normal", false, "doctor");

		assertEquals("N", row("tb_diagnostic_result", 1L).get("DownSynced"));
		assertEquals("F", row("tb_diagnostic_result", 2L).get("DownSynced"));
		assertEquals("U", row("tb_diagnostic_result", 3L).get("DownSynced"));
	}

	@Test
	void onlyTheNamedResultChanges() {
		insertResult(1L, "P");
		insertResult(2L, "P");

		repo.updateXrayResult(1L, "TB Negative", false, "doctor");

		Map<String, Object> other = row("tb_diagnostic_result", 2L);
		assertEquals("TB Presumptive", other.get("result_summary"));
		assertEquals("P", other.get("DownSynced"));
		assertEquals(LAST_MOD, other.get("last_mod_date"));
		assertEquals(List.of(1L), pickedForDownSync("tb_diagnostic_result"));
	}

	@Test
	void deliveredTbSuspectedIsSentToTheCampAgain() {
		insertSuspected(1L, "P", 0);

		assertEquals(1, repo.updateTbSuspectedXray(1L, "Suggestive of TB", true, "doctor"));

		Map<String, Object> s = row("tb_suspected", 1L);
		assertEquals(1, ((Number) s.get("is_chest_xray_done")).intValue());
		assertEquals("Suggestive of TB", s.get("chest_xray_result"));
		assertEquals(1, ((Number) s.get("is_tb_confirmed")).intValue());
		assertEquals("U", s.get("DownSynced"));
		assertTrue(((Timestamp) s.get("last_mod_date")).after(DELIVERED));
		assertEquals(List.of(1L), pickedForDownSync("tb_suspected"));
	}

	@Test
	void tbConfirmedIsNeverSetBack() {
		insertSuspected(1L, "N", 1);

		repo.updateTbSuspectedXray(1L, "Normal", false, "doctor");

		Map<String, Object> s = row("tb_suspected", 1L);
		assertEquals(1, ((Number) s.get("is_tb_confirmed")).intValue());
		assertEquals("N", s.get("DownSynced"));
	}
}

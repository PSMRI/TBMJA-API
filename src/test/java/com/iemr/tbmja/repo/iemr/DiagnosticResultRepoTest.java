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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.iemr.tbmja.dto.clinicalassessment.LatestXrayOrder;

/** Runs the repo's real SQL on H2 (MySQL mode). */
class DiagnosticResultRepoTest {

	private static final long AMRIT_ID = 947705813085L;
	private static final Timestamp OLD = Timestamp.valueOf("2026-11-01 10:00:00");

	private JdbcTemplate jdbc;
	private DiagnosticResultRepo repo;

	@BeforeEach
	void setUp() {
		DriverManagerDataSource ds = new DriverManagerDataSource(
				"jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
		jdbc = new JdbcTemplate(ds);
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_order (
				  id BIGINT PRIMARY KEY, external_order_id VARCHAR(100), beneficiary_id BIGINT,
				  order_type VARCHAR(30), deleted BOOLEAN)
				""");
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_result (
				  id BIGINT PRIMARY KEY, diagnostic_order_id BIGINT, external_order_id VARCHAR(100),
				  result_summary VARCHAR(255), clinical_assessment_result VARCHAR(60), modified_by VARCHAR(100),
				  created_date DATETIME, last_mod_date DATETIME, deleted BOOLEAN,
				  DownSynced CHAR(1) NOT NULL DEFAULT 'N')
				""");
		repo = new DiagnosticResultRepo(new NamedParameterJdbcTemplate(ds));
	}

	private void order(long id, String externalOrderID, long beneficiaryID, String type) {
		jdbc.update("INSERT INTO tb_diagnostic_order (id, external_order_id, beneficiary_id, order_type, deleted) "
				+ "VALUES (?, ?, ?, ?, FALSE)", id, externalOrderID, beneficiaryID, type);
	}

	private void result(long id, Long orderID, String externalOrderID, boolean deleted, String downSynced) {
		jdbc.update("INSERT INTO tb_diagnostic_result (id, diagnostic_order_id, external_order_id, result_summary, "
				+ "clinical_assessment_result, modified_by, created_date, last_mod_date, deleted, DownSynced) "
				+ "VALUES (?, ?, ?, 'TB Presumptive', NULL, 'camp', ?, ?, ?, ?)",
				id, orderID, externalOrderID, OLD, OLD, deleted, downSynced);
	}

	@Test
	void findsTheLatestResultOfThisBeneficiarysChestXray() {
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, 1L, "X-1", false, "P");
		result(11L, 1L, "X-1", false, "P");
		result(12L, 1L, "X-1", true, "P");

		assertEquals(Optional.of(11L), repo.findLatestXrayResultID("X-1", AMRIT_ID), "newest not deleted");
	}

	@Test
	void findsAnOlderResultLinkedOnlyByExternalOrderID() {
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, null, "X-1", false, "P");

		assertEquals(Optional.of(10L), repo.findLatestXrayResultID("X-1", AMRIT_ID));
	}

	@Test
	void findsNothingForAnotherBeneficiaryAnotherTestOrNoResult() {
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, 1L, "X-1", false, "P");
		order(2L, "M-1", AMRIT_ID, "MTB");
		result(20L, 2L, "M-1", false, "P");
		order(3L, "X-3", AMRIT_ID, "XRAY_CHEST");

		assertTrue(repo.findLatestXrayResultID("X-1", 123L).isEmpty(), "another beneficiary");
		assertTrue(repo.findLatestXrayResultID("M-1", AMRIT_ID).isEmpty(), "not a chest X-ray");
		assertTrue(repo.findLatestXrayResultID("X-3", AMRIT_ID).isEmpty(), "no result yet");
		assertTrue(repo.findLatestXrayResultID("NOPE", AMRIT_ID).isEmpty(), "unknown order");
	}

	@Test
	void savesTheOutcomeAndSendsTheRowToTheCampAgain() {
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, 1L, "X-1", false, "P");

		assertEquals(1, repo.saveClinicalAssessmentResult(10L, "SUGGESTIVE_OF_TB", "chetan03"));

		Map<String, Object> r = jdbc.queryForMap("SELECT * FROM tb_diagnostic_result WHERE id = 10");
		assertEquals("SUGGESTIVE_OF_TB", r.get("clinical_assessment_result"));
		assertEquals("TB Presumptive", r.get("result_summary"), "the AI's result is kept");
		assertEquals(OLD, r.get("created_date"), "created_date is kept");
		assertEquals("chetan03", r.get("modified_by"));
		assertEquals("U", r.get("DownSynced"));
		assertTrue(((Timestamp) r.get("last_mod_date")).after(OLD));
	}

	@Test
	void rowNotSentYetKeepsItsState() {
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, 1L, "X-1", false, "N");

		repo.saveClinicalAssessmentResult(10L, "NORMAL", "chetan03");

		assertEquals("N", jdbc.queryForObject("SELECT DownSynced FROM tb_diagnostic_result WHERE id = 10",
				String.class));
	}

	/** The extra columns the CXR Assessment reads and writes, and an auto-numbered result id. */
	private void addCxrColumns() {
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN status VARCHAR(20)");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN vanID INT");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN parkingPlaceID INT");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN created_date DATETIME");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN modified_by VARCHAR(100)");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN last_mod_date DATETIME");
		jdbc.execute("ALTER TABLE tb_diagnostic_order ADD COLUMN DownSynced CHAR(1) NOT NULL DEFAULT 'N'");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ALTER COLUMN id BIGINT AUTO_INCREMENT");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN result_type VARCHAR(20)");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN beneficiary_id BIGINT");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN provider_status VARCHAR(20)");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN tb_presence BOOLEAN");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN tb_confidence DOUBLE");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN created_by VARCHAR(100)");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN vanID INT");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN parkingPlaceID INT");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN vanSerialNo BIGINT");
		jdbc.execute("ALTER TABLE tb_diagnostic_result ADD COLUMN synced_date DATETIME");
	}

	private void xrayOrder(long id, String externalOrderID, String status, String created, String downSynced) {
		jdbc.update("INSERT INTO tb_diagnostic_order (id, external_order_id, beneficiary_id, order_type, deleted, "
				+ "status, vanID, parkingPlaceID, created_date, DownSynced) VALUES (?, ?, ?, 'XRAY_CHEST', FALSE, ?, "
				+ "409, 12, ?, ?)", id, externalOrderID, AMRIT_ID, status, Timestamp.valueOf(created), downSynced);
	}

	@Test
	void findsTheLatestXrayOrderWithItsResult() {
		addCxrColumns();
		xrayOrder(1L, "X-OLD", "COMPLETED", "2026-11-01 10:00:00", "P");
		xrayOrder(2L, "X-NEW", "MANUAL_ENTRY", "2026-11-20 10:00:00", "P");
		result(10L, 1L, "X-OLD", false, "P");

		LatestXrayOrder latest = repo.findLatestXrayOrder(AMRIT_ID).orElseThrow();
		assertEquals(2L, latest.getOrderID());
		assertEquals("X-NEW", latest.getExternalOrderID());
		assertEquals("MANUAL_ENTRY", latest.getStatus());
		assertEquals(409, latest.getVanID());
		assertEquals(12, latest.getParkingPlaceID());
		assertNull(latest.getResultID(), "the newest order has no result row yet");

		result(11L, 2L, "X-NEW", false, "N");
		assertEquals(11L, repo.findLatestXrayOrder(AMRIT_ID).orElseThrow().getResultID());
		assertTrue(repo.findLatestXrayOrder(1L).isEmpty());
	}

	@Test
	void overwritesTheResultAndSendsItToTheCampAgain() {
		addCxrColumns();
		order(1L, "X-1", AMRIT_ID, "XRAY_CHEST");
		result(10L, 1L, "X-1", false, "P");
		jdbc.update("UPDATE tb_diagnostic_result SET tb_presence = FALSE, tb_confidence = 0.42 WHERE id = 10");

		assertEquals(1, repo.overwriteXrayResult(10L, "Normal", false, "NORMAL", "chetan03"));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM tb_diagnostic_result WHERE id = 10");
		assertEquals("Normal", row.get("RESULT_SUMMARY"));
		assertEquals(false, row.get("TB_PRESENCE"));
		assertNull(row.get("TB_CONFIDENCE"));
		assertEquals("NORMAL", row.get("CLINICAL_ASSESSMENT_RESULT"));
		assertEquals("chetan03", row.get("MODIFIED_BY"));
		assertEquals("U", row.get("DOWNSYNCED"));
		assertEquals(OLD, row.get("CREATED_DATE"));
	}

	@Test
	void createsTheMissingResultForTheOrdersCampWithoutAVanSerialNo() {
		addCxrColumns();
		xrayOrder(2L, "X-NEW", "MANUAL_ENTRY", "2026-11-20 10:00:00", "P");
		LatestXrayOrder order = repo.findLatestXrayOrder(AMRIT_ID).orElseThrow();

		assertEquals(1, repo.insertXrayResult(order, AMRIT_ID, "TB Presumptive", true, "SUGGESTIVE_OF_TB", "chetan03"));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM tb_diagnostic_result");
		assertEquals(2L, row.get("DIAGNOSTIC_ORDER_ID"));
		assertEquals("X-NEW", row.get("EXTERNAL_ORDER_ID"));
		assertEquals("XRAY_CHEST", row.get("RESULT_TYPE"));
		assertEquals(AMRIT_ID, row.get("BENEFICIARY_ID"));
		assertEquals("COMPLETED", row.get("PROVIDER_STATUS"));
		assertEquals("TB Presumptive", row.get("RESULT_SUMMARY"));
		assertEquals(true, row.get("TB_PRESENCE"));
		assertEquals("SUGGESTIVE_OF_TB", row.get("CLINICAL_ASSESSMENT_RESULT"));
		assertEquals("chetan03", row.get("CREATED_BY"));
		assertEquals(409, row.get("VANID"));
		assertEquals(12, row.get("PARKINGPLACEID"));
		assertNull(row.get("VANSERIALNO"), "set by the camp's acknowledgement, never on central");
		assertNull(row.get("SYNCED_DATE"));
		assertEquals("N", row.get("DOWNSYNCED"));
		assertTrue(repo.findLatestXrayOrder(AMRIT_ID).orElseThrow().getResultID() != null);
	}

	@Test
	void completesTheOrderOnceAndSendsItToTheCamp() {
		addCxrColumns();
		xrayOrder(2L, "X-NEW", "MANUAL_ENTRY", "2026-11-20 10:00:00", "P");
		xrayOrder(3L, "X-DONE", "COMPLETED", "2026-11-21 10:00:00", "P");

		assertEquals(1, repo.completeXrayOrder(2L, "chetan03"));
		assertEquals(0, repo.completeXrayOrder(3L, "chetan03"), "an order already completed is left alone");

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM tb_diagnostic_order WHERE id = 2");
		assertEquals("COMPLETED", row.get("STATUS"));
		assertEquals("chetan03", row.get("MODIFIED_BY"));
		assertEquals("U", row.get("DOWNSYNCED"));
		assertEquals("P", jdbc.queryForObject("SELECT DownSynced FROM tb_diagnostic_order WHERE id = 3", String.class));
	}
}

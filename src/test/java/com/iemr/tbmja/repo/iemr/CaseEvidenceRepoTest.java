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

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** {@link CaseEvidenceRepo#findGovtTestsAwaitingResult} on H2 in MySQL mode. */
class CaseEvidenceRepoTest {

	private JdbcTemplate jdbc;
	private CaseEvidenceRepo repo;

	@BeforeEach
	void setUp() {
		DriverManagerDataSource ds = new DriverManagerDataSource(
				"jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
		jdbc = new JdbcTemplate(ds);
		jdbc.execute("CREATE SCHEMA db_identity");
		jdbc.execute("""
				CREATE TABLE db_identity.m_beneficiaryregidmapping (
				  BenRegId BIGINT, BeneficiaryID BIGINT, Deleted BOOLEAN)
				""");
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_order (
				  id BIGINT PRIMARY KEY, external_order_id VARCHAR(100), beneficiary_id BIGINT, order_type VARCHAR(30),
				  status VARCHAR(30), provider_code VARCHAR(30), deleted BOOLEAN)
				""");
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_result (
				  id BIGINT PRIMARY KEY, external_order_id VARCHAR(100), result_type VARCHAR(30),
				  result_summary VARCHAR(255), deleted BOOLEAN)
				""");
		jdbc.execute("""
				CREATE TABLE tb_diagnostic_document (
				  id BIGINT PRIMARY KEY, external_order_id VARCHAR(100), deleted BOOLEAN)
				""");
		jdbc.execute("""
				CREATE TABLE t_clinical_assessment_case (
				  CaseID BIGINT PRIMARY KEY, BenRegID BIGINT, Status VARCHAR(30), ReasonAiInvalidCxr BOOLEAN,
				  Deleted BOOLEAN)
				""");
		repo = new CaseEvidenceRepo(new NamedParameterJdbcTemplate(ds));
	}

	/** A beneficiary with a government X-ray waiting for its result that already has a document. */
	private void govtXrayWithDocument(long benRegID) {
		long amritID = 9000 + benRegID;
		String orderID = "GOVT-" + benRegID;
		jdbc.update("INSERT INTO db_identity.m_beneficiaryregidmapping VALUES (?, ?, FALSE)", benRegID, amritID);
		jdbc.update("INSERT INTO tb_diagnostic_order VALUES (?, ?, ?, 'XRAY_CHEST', 'MANUAL_ENTRY', 'GOVERNMENT', FALSE)",
				benRegID, orderID, amritID);
		jdbc.update("INSERT INTO tb_diagnostic_document VALUES (?, ?, FALSE)", benRegID, orderID);
	}

	private void ruleDCase(long caseID, long benRegID, String status) {
		jdbc.update("INSERT INTO t_clinical_assessment_case VALUES (?, ?, ?, TRUE, FALSE)", caseID, benRegID, status);
	}

	@Test
	void anOpenRuleDCaseHidesTheBeneficiaryButAClosedOneDoesNot() {
		govtXrayWithDocument(1);
		ruleDCase(11, 1, "PENDING_INITIAL");
		govtXrayWithDocument(2);
		ruleDCase(21, 2, "IN_REVIEW");
		govtXrayWithDocument(3);
		ruleDCase(31, 3, "COMPLETED");
		govtXrayWithDocument(4);
		ruleDCase(41, 4, "REFER_HC");
		govtXrayWithDocument(5);
		ruleDCase(51, 5, "WITHDRAWN");
		govtXrayWithDocument(6);

		List<Long> found = repo.findGovtTestsAwaitingResult();

		assertEquals(List.of(3L, 4L, 5L, 6L), found.stream().sorted().toList(),
				"open rule D cases (1, 2) are skipped; closed ones (3, 4, 5) and no case (6) are found");
	}
}

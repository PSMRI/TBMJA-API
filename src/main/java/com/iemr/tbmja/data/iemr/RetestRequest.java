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
package com.iemr.tbmja.data.iemr;

import java.time.LocalDateTime;

import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * A test the doctor asks the camp to repeat (db_iemr.t_clinical_assessment_retest_request). Down-synced to
 * the camp, which only reads it. Central owns every column: the listing job fills OrderID and OrderedAt from
 * the first matching device order the camp places, and sets ORDERED and DONE.
 */
@Data
@Entity
@Table(name = "t_clinical_assessment_retest_request")
public class RetestRequest {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "RetestRequestID")
	private Long retestRequestID;

	@Column(name = "CaseID", nullable = false)
	private Long caseID;

	/** The review that asked for it. */
	@Column(name = "AssessmentID", nullable = false)
	private Long assessmentID;

	@Column(name = "BenRegID", nullable = false)
	private Long benRegID;

	/** Camp that must redo the test. */
	@Column(name = "VanID", nullable = false)
	private Integer vanID;

	@Enumerated(EnumType.STRING)
	@Column(name = "TestType", nullable = false)
	private RetestTestType testType;

	@Column(name = "Reason")
	private String reason;

	@Enumerated(EnumType.STRING)
	@Column(name = "Status", nullable = false)
	private RetestStatus status;

	@Column(name = "RequestedAt", nullable = false)
	private LocalDateTime requestedAt;

	/** tb_diagnostic_order.external_order_id of the repeat test, filled by the listing job. */
	@Column(name = "OrderID")
	private String orderID;

	@Column(name = "OrderedAt")
	private LocalDateTime orderedAt;

	@Column(name = "DoneAt")
	private LocalDateTime doneAt;

	@Column(name = "Deleted", nullable = false)
	private Boolean deleted = false;

	@Column(name = "CreatedBy", nullable = false, updatable = false)
	private String createdBy;

	@Column(name = "CreatedDate", insertable = false, updatable = false)
	private LocalDateTime createdDate;

	@Column(name = "ModifiedBy")
	private String modifiedBy;

	@Column(name = "LastModDate", insertable = false, updatable = false)
	private LocalDateTime lastModDate;

	/** N never sent, P delivered, U update pending, F conflict. The column default N is used on insert. */
	@Column(name = "DownSynced", insertable = false)
	private String downSynced;

	@Column(name = "DownSyncDate", insertable = false)
	private LocalDateTime downSyncDate;

	@Column(name = "DownSyncFailureReason", insertable = false)
	private String downSyncFailureReason;
}

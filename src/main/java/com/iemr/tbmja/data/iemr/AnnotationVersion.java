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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/**
 * The doctor's markings on an X-ray image for one assessment (db_iemr.t_clinical_assessment_annotation_version).
 * Saved by the assessment's Save Draft (replaced on every draft save) and Submit (gets the image's next version
 * number and never changes again). Whether it is still a draft comes from the assessment. The markings themselves
 * are {@link Annotation} rows. Central only, not down-synced.
 */
@Data
@Entity
@Table(name = "t_clinical_assessment_annotation_version")
public class AnnotationVersion {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "AnnotationVersionID")
	private Long annotationVersionID;

	/** The assessment (draft or submitted) the markings belong to; one set per assessment (FR-47). */
	@Column(name = "AssessmentID", nullable = false)
	private Long assessmentID;

	/** The X-ray image: tb_diagnostic_document.id ("imageID" in the API). */
	@Column(name = "DocumentID", nullable = false)
	private Long documentID;

	/** 1, 2, 3 ... per image, given on submit; null while the assessment is a draft. */
	@Column(name = "VersionNo")
	private Integer versionNo;

	/** AMRIT ID of the person the image belongs to. */
	@Column(name = "BeneficiaryID", nullable = false)
	private Long beneficiaryID;

	/** The case of the assessment. */
	@Column(name = "CaseID", nullable = false)
	private Long caseID;

	@Column(name = "StudyInstanceUID")
	private String studyInstanceUID;

	@Column(name = "SopInstanceUID")
	private String sopInstanceUID;

	@Column(name = "Note")
	private String note;

	/** 0 when this version removed all markings. */
	@Column(name = "AnnotationCount", nullable = false)
	private Integer annotationCount;

	@Column(name = "DoctorUserID", nullable = false)
	private Integer doctorUserID;

	/** The doctor's name when the set was saved. */
	@Column(name = "DoctorName")
	private String doctorName;

	/** The last draft save, or the submit time (database time). */
	@Column(name = "LastSavedAt", nullable = false)
	private LocalDateTime lastSavedAt;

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
}

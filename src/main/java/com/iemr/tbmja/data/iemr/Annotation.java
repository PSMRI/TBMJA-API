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
 * One marking (arrow, rectangle, text label, measurement ...) of an {@link AnnotationVersion}
 * (db_iemr.t_clinical_assessment_annotation). Never changed after it is saved.
 */
@Data
@Entity
@Table(name = "t_clinical_assessment_annotation")
public class Annotation {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "AnnotationID")
	private Long annotationID;

	@Column(name = "AnnotationVersionID", nullable = false)
	private Long annotationVersionID;

	/** Position in the list the viewer sent, from 0. */
	@Column(name = "SortOrder", nullable = false)
	private Integer sortOrder;

	/** The viewer's own id of the marking, e.g. "a-1732957123456". */
	@Column(name = "ClientAnnotationID", nullable = false)
	private String clientAnnotationID;

	/** The viewer tool, e.g. RectangleROI, ArrowAnnotate. */
	@Column(name = "Tool", nullable = false)
	private String tool;

	@Column(name = "Comment")
	private String comment;

	/** The viewer's shape object, stored as the JSON text it sent. */
	@Column(name = "Shape", nullable = false, columnDefinition = "json")
	private String shape;

	/** The doctor who drew or last changed this marking; carried to the next version while it is unchanged. */
	@Column(name = "AuthorUserID", nullable = false)
	private Integer authorUserID;

	@Column(name = "AuthorName")
	private String authorName;

	/** When this marking was drawn or last changed. */
	@Column(name = "UpdatedAt", nullable = false)
	private LocalDateTime updatedAt;

	@Column(name = "CreatedDate", insertable = false, updatable = false)
	private LocalDateTime createdDate;
}

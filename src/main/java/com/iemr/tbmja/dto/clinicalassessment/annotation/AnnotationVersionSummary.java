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
package com.iemr.tbmja.dto.clinicalassessment.annotation;

import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One line of an image's version history: one submitted assessment that marked the image. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnnotationVersionSummary {

	private Integer versionNo;

	/** The submitted assessment the version belongs to. */
	private Long assessmentID;

	private Long caseID;

	/** The assessment's visit number in its case. */
	private Integer visitNo;

	/** The doctor who submitted it. */
	private String savedBy;

	/** When it was submitted. */
	private LocalDateTime savedAt;

	private String note;

	/** Number of markings in this version. */
	private Integer annotationCount;
}

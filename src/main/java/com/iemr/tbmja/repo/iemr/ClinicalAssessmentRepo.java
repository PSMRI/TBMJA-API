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

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.data.iemr.ClinicalAssessment;

/** Assessments of a case (t_clinical_assessment): the one draft, and the submitted reviews. */
@Repository
public interface ClinicalAssessmentRepo extends JpaRepository<ClinicalAssessment, Long> {

	/** The case's current draft, if any. */
	Optional<ClinicalAssessment> findFirstByCaseIDAndIsDraftTrueAndDeletedFalseOrderByAssessmentIDDesc(Long caseID);

	/** The case's submitted reviews ("Previous Visits"), newest first. */
	List<ClinicalAssessment> findByCaseIDAndIsDraftFalseAndDeletedFalseOrderByVisitNoDesc(Long caseID);

	/** Number of submitted reviews of the case; the next submit is visit count + 1. */
	long countByCaseIDAndIsDraftFalseAndDeletedFalse(Long caseID);
}

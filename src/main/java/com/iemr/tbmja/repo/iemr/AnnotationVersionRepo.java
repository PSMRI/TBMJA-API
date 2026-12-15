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

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.data.iemr.AnnotationVersion;

/**
 * Sets of X-ray markings, one per assessment (t_clinical_assessment_annotation_version). A set with a version
 * number belongs to a submitted assessment; one without is still a draft.
 */
@Repository
public interface AnnotationVersionRepo extends JpaRepository<AnnotationVersion, Long> {

	/** The markings sets of an assessment, one per X-ray image, in image order. */
	List<AnnotationVersion> findByAssessmentIDAndDeletedFalseOrderByDocumentIDAsc(Long assessmentID);

	/** The sets of several assessments in one query, each assessment's sets by image. */
	List<AnnotationVersion> findByAssessmentIDInAndDeletedFalseOrderByAssessmentIDAscDocumentIDAsc(
			Collection<Long> assessmentIDs);

	/** The markings set of one X-ray image of an assessment, if it has one. */
	Optional<AnnotationVersion> findByAssessmentIDAndDocumentIDAndDeletedFalse(Long assessmentID, Long documentID);

	/** The image's newest submitted version, if it has any. */
	Optional<AnnotationVersion> findFirstByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(
			Long documentID);

	/** The image's submitted versions, newest first. */
	List<AnnotationVersion> findByDocumentIDAndVersionNoIsNotNullAndDeletedFalseOrderByVersionNoDesc(Long documentID);

	/** One submitted version of the image. */
	Optional<AnnotationVersion> findByDocumentIDAndVersionNoAndDeletedFalse(Long documentID, Integer versionNo);

	/**
	 * The image's highest version number (0 when it has none), locking the image's sets until the end of the
	 * transaction, so two submits at the same moment get different numbers.
	 */
	@Query(value = """
			SELECT COALESCE(MAX(v.VersionNo), 0)
			  FROM t_clinical_assessment_annotation_version v
			 WHERE v.DocumentID = :documentID
			   FOR UPDATE
			""", nativeQuery = true)
	int lockHighestVersionNo(@Param("documentID") Long documentID);
}

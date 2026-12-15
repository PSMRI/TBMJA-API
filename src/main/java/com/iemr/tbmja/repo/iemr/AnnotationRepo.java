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

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.data.iemr.Annotation;

/** The markings of a set (t_clinical_assessment_annotation). */
@Repository
public interface AnnotationRepo extends JpaRepository<Annotation, Long> {

	/** The markings of one set, in the order the viewer sent them. */
	List<Annotation> findByAnnotationVersionIDOrderBySortOrderAsc(Long annotationVersionID);

	/** The markings of several sets in one query, each set's in the order they were sent. */
	List<Annotation> findByAnnotationVersionIDInOrderByAnnotationVersionIDAscSortOrderAsc(
			Collection<Long> annotationVersionIDs);

	/** Removes the markings of a draft set before its new markings are saved. */
	@Modifying
	@Query("DELETE FROM Annotation a WHERE a.annotationVersionID = :annotationVersionID")
	int deleteByVersion(@Param("annotationVersionID") Long annotationVersionID);
}

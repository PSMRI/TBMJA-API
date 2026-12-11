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

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;

/**
 * Cases (t_clinical_assessment_case). The listing job changes a case only with the targeted updates below,
 * never by saving the whole row, so it cannot undo a doctor's Review, Cancel or Submit made at the same time.
 */
@Repository
public interface ClinicalAssessmentCaseRepo extends JpaRepository<ClinicalAssessmentCase, Long> {

	/** The beneficiary's open case (Pending Initial, Pending Re-review or In review), if any. */
	Optional<ClinicalAssessmentCase> findFirstByBenRegIDAndStatusInAndDeletedFalseOrderByCaseIDDesc(Long benRegID,
			Collection<CaseStatus> statuses);

	/** The beneficiary's newest case, whatever its status. */
	Optional<ClinicalAssessmentCase> findFirstByBenRegIDAndDeletedFalseOrderByCaseIDDesc(Long benRegID);

	/** Refreshes the evidence of a case. Status and review fields are not touched. */
	@Modifying
	@Query("""
			UPDATE ClinicalAssessmentCase c
			   SET c.reasonAbnormalCxr = :reasonA, c.reasonNoCxrHighRisk = :reasonB, c.reasonChild = :reasonC,
			       c.reasonAiInvalidCxr = :reasonD,
			       c.xrayState = :xray, c.naatState = :naat, c.symptomatic = :symptomatic,
			       c.isPregnant = :pregnant,
			       c.latestScreeningID = :screeningID, c.latestDiagnosticsID = :diagnosticsID,
			       c.evidenceUpdatedAt = :evidenceAt, c.modifiedBy = :by
			 WHERE c.caseID = :caseID
			""")
	int updateEvidence(@Param("caseID") Long caseID, @Param("reasonA") Boolean reasonA,
			@Param("reasonB") Boolean reasonB, @Param("reasonC") Boolean reasonC, @Param("reasonD") Boolean reasonD,
			@Param("xray") XrayState xray,
			@Param("naat") NaatState naat, @Param("symptomatic") Boolean symptomatic,
			@Param("pregnant") Boolean pregnant, @Param("screeningID") Long screeningID,
			@Param("diagnosticsID") Long diagnosticsID,
			@Param("evidenceAt") LocalDateTime evidenceAt, @Param("by") String by);

	/**
	 * Withdraws a case nobody has worked on: still Pending Initial (not In review) and no draft or
	 * submitted assessment. Returns 0 when a doctor has started on it, so it stays.
	 */
	@Modifying
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.Status = 'WITHDRAWN', c.WithdrawnReason = :reason, c.ModifiedBy = :by
			 WHERE c.CaseID = :caseID AND c.Status = 'PENDING_INITIAL'
			   AND NOT EXISTS (SELECT 1 FROM t_clinical_assessment a WHERE a.CaseID = c.CaseID AND a.Deleted = false)
			""", nativeQuery = true)
	int withdrawUntouched(@Param("caseID") Long caseID, @Param("reason") String reason, @Param("by") String by);

	/**
	 * Ends reviews left idle for {@code timeoutMinutes} or held by a doctor who is no longer an active Clinical
	 * Specialist: the case goes back to the status it had before Review; the draft stays. Uses the database
	 * clock, like the Review that set LockedAt.
	 */
	@Modifying
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.Status = COALESCE(c.StatusBeforeReview, 'PENDING_INITIAL'), c.StatusBeforeReview = NULL,
			       c.LockedBy = NULL, c.LockedAt = NULL, c.ModifiedBy = :by
			 WHERE c.Status = 'IN_REVIEW' AND c.Deleted = false
			   AND (c.LockedAt IS NULL OR c.LockedAt < NOW() - INTERVAL :timeoutMinutes MINUTE
			        OR NOT EXISTS (SELECT 1 FROM m_user u WHERE u.UserID = c.LockedBy
			                          AND COALESCE(u.Deleted, false) = false AND u.StatusID <= 2
			                          AND u.IsClinicianSpecialist = true))
			""", nativeQuery = true)
	int expireReviews(@Param("timeoutMinutes") int timeoutMinutes, @Param("by") String by);

	/**
	 * The Review button: the caller takes the case for review, in one conditional UPDATE so two doctors cannot
	 * both win. Allowed when the case is Pending Initial or Pending Re-review, or In review and held by the caller
	 * (the lock is refreshed), timed out (no activity for {@code timeoutMinutes}), or held by a doctor who is no
	 * longer an active Clinical Specialist. {@code StatusBeforeReview} keeps the status the case had before its
	 * review started. Returns 1 when the caller now holds the case, else 0.
	 */
	@Modifying
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.StatusBeforeReview = IF(c.Status = 'IN_REVIEW', c.StatusBeforeReview, c.Status),
			       c.Status = 'IN_REVIEW', c.LockedBy = :userID, c.LockedAt = NOW(), c.ModifiedBy = :by
			 WHERE c.CaseID = :caseID AND c.Deleted = false
			   AND (c.Status IN ('PENDING_INITIAL', 'PENDING_RE_REVIEW')
			        OR (c.Status = 'IN_REVIEW'
			            AND (c.LockedBy = :userID OR c.LockedAt IS NULL
			                 OR c.LockedAt < NOW() - INTERVAL :timeoutMinutes MINUTE
			                 OR NOT EXISTS (SELECT 1 FROM m_user u WHERE u.UserID = c.LockedBy
			                                   AND COALESCE(u.Deleted, false) = false AND u.StatusID <= 2
			                                   AND u.IsClinicianSpecialist = true))))
			""", nativeQuery = true)
	int takeReview(@Param("caseID") Long caseID, @Param("userID") Integer userID,
			@Param("timeoutMinutes") int timeoutMinutes, @Param("by") String by);

	/**
	 * Confirms the caller still holds the review and restarts its time-out (draft save and submit). Matches only
	 * when the case is In review by the caller and the lock has not timed out. The row stays locked until the
	 * transaction ends, so nobody can take the case over in the middle of a submit. Returns 1 when held, else 0.
	 */
	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.LockedAt = NOW()
			 WHERE c.CaseID = :caseID AND c.Deleted = false AND c.Status = 'IN_REVIEW' AND c.LockedBy = :userID
			   AND c.LockedAt >= NOW() - INTERVAL :timeoutMinutes MINUTE
			""", nativeQuery = true)
	int holdReview(@Param("caseID") Long caseID, @Param("userID") Integer userID,
			@Param("timeoutMinutes") int timeoutMinutes);

	/**
	 * Ends the caller's review after a submit: the new status and outcome, the Re-review start or completion
	 * date, no new evidence pending, and the lock cleared.
	 */
	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.Status = :status, c.Outcome = :outcome,
			       c.ReReviewSince = IF(:status = 'PENDING_RE_REVIEW', NOW(), c.ReReviewSince),
			       c.CompletedDate = IF(:status = 'COMPLETED', NOW(), c.CompletedDate),
			       c.NewEvidenceAt = NULL, c.StatusBeforeReview = NULL, c.LockedBy = NULL, c.LockedAt = NULL,
			       c.ModifiedBy = :by
			 WHERE c.CaseID = :caseID AND c.Status = 'IN_REVIEW' AND c.LockedBy = :userID
			""", nativeQuery = true)
	int finishReview(@Param("caseID") Long caseID, @Param("userID") Integer userID, @Param("status") String status,
			@Param("outcome") String outcome, @Param("by") String by);

	/**
	 * Flags "New evidence" on a case waiting for re-review: a result recorded after the last submit
	 * ({@code ReReviewSince}) has arrived. Only Pending Re-review, or In review that was Re-review before Review,
	 * and only when not flagged yet. Cleared again by the next submit. Returns 1 when flagged now.
	 */
	@Modifying
	@Query(value = """
			UPDATE t_clinical_assessment_case c
			   SET c.NewEvidenceAt = NOW(), c.ModifiedBy = :by
			 WHERE c.CaseID = :caseID AND c.Deleted = false AND c.NewEvidenceAt IS NULL
			   AND c.ReReviewSince IS NOT NULL AND c.ReReviewSince < :resultAt
			   AND (c.Status = 'PENDING_RE_REVIEW'
			        OR (c.Status = 'IN_REVIEW' AND c.StatusBeforeReview = 'PENDING_RE_REVIEW'))
			""", nativeQuery = true)
	int markNewEvidence(@Param("caseID") Long caseID, @Param("resultAt") LocalDateTime resultAt,
			@Param("by") String by);
}

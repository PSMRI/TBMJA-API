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
package com.iemr.tbmja.service.clinicalassessment;

import java.util.List;

import org.springframework.stereotype.Service;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.iemr.ClinicalAssessmentCase;
import com.iemr.tbmja.exception.NotFoundException;
import com.iemr.tbmja.repo.iemr.ClinicalAssessmentCaseRepo;

/**
 * Decides whether the caller may see a case. Used by every API under /clinicalAssessment/case/{caseID}.
 */
@Service
public class CaseAccessService {

    static final String CASE_NOT_FOUND = "Case not found.";

    private final DoctorAccessService doctorAccessService;
    private final ClinicalAssessmentCaseRepo caseRepo;

    public CaseAccessService(DoctorAccessService doctorAccessService, ClinicalAssessmentCaseRepo caseRepo) {
        this.doctorAccessService = doctorAccessService;
        this.caseRepo = caseRepo;
    }

    /**
     * The case, if the caller may see it: an active doctor (403 otherwise), the case exists, is not deleted or
     * withdrawn, and belongs to one of the caller's camps (404 otherwise, so other camps' cases stay hidden).
     */
    public ClinicalAssessmentCase visibleCase(Integer userID, Long caseID) {
        List<Integer> camps = doctorAccessService.allowedCampIDs(userID, null);
        return caseRepo.findById(caseID)
                .filter(c -> !Boolean.TRUE.equals(c.getDeleted()) && c.getStatus() != CaseStatus.WITHDRAWN
                        && camps.contains(c.getVanID()))
                .orElseThrow(() -> new NotFoundException(CASE_NOT_FOUND));
    }
}

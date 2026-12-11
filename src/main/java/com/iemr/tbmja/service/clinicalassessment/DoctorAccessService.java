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

import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;

/**
 * Checks on every call that the caller is an active Clinical Specialist with an active role, and returns
 * the camps linked to them. A doctor with no camps is allowed and simply sees nothing.
 */
@Service
public class DoctorAccessService {

	static final String NOT_A_DOCTOR = "Access is only for active Clinical Specialist doctors. Please contact the admin.";
	static final String CAMP_NOT_LINKED = "This camp is not linked to you.";

	private final DoctorAccessRepo doctorAccessRepo;

	public DoctorAccessService(DoctorAccessRepo doctorAccessRepo) {
		this.doctorAccessRepo = doctorAccessRepo;
	}

	/** The caller's linked camps; {@link ForbiddenException} (403) if not an active doctor. */
	public List<CampResponse> linkedCamps(Integer userID) {
		if (userID == null || doctorAccessRepo.countActiveDoctor(userID) == 0
				|| doctorAccessRepo.countClinicalSpecialistRoles(userID) == 0) {
			throw new ForbiddenException(NOT_A_DOCTOR);
		}
		return doctorAccessRepo.findLinkedCamps(userID).stream()
				.map(camp -> new CampResponse(camp.getVanID(), camp.getVanName())).toList();
	}

	/**
	 * The camps a list or count may cover: all the caller's linked camps, or only {@code vanID} when given.
	 * {@link ForbiddenException} (403) if the caller is not an active doctor or {@code vanID} is not one of
	 * their camps. May be empty (no camps linked yet).
	 */
	public List<Integer> allowedCampIDs(Integer userID, Integer vanID) {
		List<Integer> linked = linkedCamps(userID).stream().map(CampResponse::getVanID).toList();
		if (vanID == null) {
			return linked;
		}
		if (!linked.contains(vanID)) {
			throw new ForbiddenException(CAMP_NOT_LINKED);
		}
		return List.of(vanID);
	}
}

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo.Camp;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;

class DoctorAccessServiceTest {

	private DoctorAccessRepo repo;
	private DoctorAccessService service;

	@BeforeEach
	void setUp() {
		repo = mock(DoctorAccessRepo.class);
		service = new DoctorAccessService(repo);
	}

	private static Camp camp(int vanID, String name) {
		return new Camp() {
			public Integer getVanID() {
				return vanID;
			}

			public String getVanName() {
				return name;
			}
		};
	}

	@Test
	void activeDoctorWithRoleGetsLinkedCamps() {
		when(repo.countActiveDoctor(2539)).thenReturn(1);
		when(repo.countClinicalSpecialistRoles(2539)).thenReturn(2);
		when(repo.findLinkedCamps(2539)).thenReturn(List.of(camp(409, "Stop TB Camp 409"), camp(410, "Stop TB Camp 410")));

		assertEquals(List.of(new CampResponse(409, "Stop TB Camp 409"), new CampResponse(410, "Stop TB Camp 410")),
				service.linkedCamps(2539));
	}

	@Test
	void doctorWithNoCampsGetsEmptyList() {
		when(repo.countActiveDoctor(2539)).thenReturn(1);
		when(repo.countClinicalSpecialistRoles(2539)).thenReturn(1);
		when(repo.findLinkedCamps(2539)).thenReturn(List.of());

		assertEquals(List.of(), service.linkedCamps(2539));
	}

	@Test
	void deactivatedOrNonDoctorUserIsForbidden() {
		when(repo.countActiveDoctor(2526)).thenReturn(0);

		ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.linkedCamps(2526));
		assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
		assertEquals(DoctorAccessService.NOT_A_DOCTOR, e.getMessage());
		verify(repo, never()).findLinkedCamps(2526);
	}

	@Test
	void doctorWithoutActiveRoleIsForbidden() {
		when(repo.countActiveDoctor(2539)).thenReturn(1);
		when(repo.countClinicalSpecialistRoles(2539)).thenReturn(0);

		assertThrows(ForbiddenException.class, () -> service.linkedCamps(2539));
		verify(repo, never()).findLinkedCamps(2539);
	}

	@Test
	void allowedCampsAreAllLinkedCampsWithoutVanID() {
		when(repo.countActiveDoctor(2539)).thenReturn(1);
		when(repo.countClinicalSpecialistRoles(2539)).thenReturn(1);
		when(repo.findLinkedCamps(2539)).thenReturn(List.of(camp(409, "A"), camp(410, "B")));

		assertEquals(List.of(409, 410), service.allowedCampIDs(2539, null));
		assertEquals(List.of(410), service.allowedCampIDs(2539, 410));
	}

	@Test
	void scenario46_campNotLinkedIsForbidden() {
		when(repo.countActiveDoctor(2539)).thenReturn(1);
		when(repo.countClinicalSpecialistRoles(2539)).thenReturn(1);
		when(repo.findLinkedCamps(2539)).thenReturn(List.of(camp(409, "A")));

		ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.allowedCampIDs(2539, 999));
		assertEquals(DoctorAccessService.CAMP_NOT_LINKED, e.getMessage());
	}

	@Test
	void missingUserIsForbidden() {
		assertThrows(ForbiddenException.class, () -> service.linkedCamps(null));
	}
}

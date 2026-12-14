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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.iemr.tbmja.dto.clinicalassessment.CampResponse;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo.Access;
import com.iemr.tbmja.repo.iemr.DoctorAccessRepo;

class DoctorAccessServiceTest {

	private DoctorAccessRepo repo;
	private DoctorAccessService service;

	@BeforeEach
	void setUp() {
		repo = mock(DoctorAccessRepo.class);
		service = new DoctorAccessService(repo);
	}

	/** A row of the access query: the two checks, and a camp (null vanID: no camp). */
	private static Access row(long activeDoctor, long roles, Integer vanID, String name) {
		return new Access() {
			public Number getActiveDoctor() {
				return activeDoctor;
			}

			public Number getSpecialistRoles() {
				return roles;
			}

			public Integer getVanID() {
				return vanID;
			}

			public String getVanName() {
				return name;
			}
		};
	}

	/** What the query returns for an active doctor with a role and these camps (vanID, name pairs). */
	private void doctorWithCamps(int userID, Object... camps) {
		List<Access> rows = new ArrayList<>();
		for (int i = 0; i < camps.length; i += 2) {
			rows.add(row(1, 1, (Integer) camps[i], (String) camps[i + 1]));
		}
		if (rows.isEmpty()) {
			rows.add(row(1, 1, null, null));
		}
		when(repo.findAccess(userID)).thenReturn(rows);
	}

	@Test
	void activeDoctorWithRoleGetsLinkedCamps() {
		when(repo.findAccess(2539)).thenReturn(List.of(row(1, 2, 409, "Stop TB Camp 409"),
				row(1, 2, 410, "Stop TB Camp 410")));

		assertEquals(List.of(new CampResponse(409, "Stop TB Camp 409"), new CampResponse(410, "Stop TB Camp 410")),
				service.linkedCamps(2539));
		verify(repo, times(1)).findAccess(2539);
	}

	@Test
	void doctorWithNoCampsGetsEmptyList() {
		doctorWithCamps(2539);

		assertEquals(List.of(), service.linkedCamps(2539));
	}

	@Test
	void deactivatedOrNonDoctorUserIsForbidden() {
		when(repo.findAccess(2526)).thenReturn(List.of(row(0, 1, 409, "A")));

		ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.linkedCamps(2526));
		assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
		assertEquals(DoctorAccessService.NOT_A_DOCTOR, e.getMessage());
	}

	@Test
	void doctorWithoutActiveRoleIsForbidden() {
		when(repo.findAccess(2539)).thenReturn(List.of(row(1, 0, 409, "A")));

		assertThrows(ForbiddenException.class, () -> service.linkedCamps(2539));
	}

	@Test
	void noRowAtAllIsForbidden() {
		when(repo.findAccess(2539)).thenReturn(List.of());

		assertThrows(ForbiddenException.class, () -> service.linkedCamps(2539));
	}

	@Test
	void allowedCampsAreAllLinkedCampsWithoutVanID() {
		doctorWithCamps(2539, 409, "A", 410, "B");

		assertEquals(List.of(409, 410), service.allowedCampIDs(2539, null));
		assertEquals(List.of(410), service.allowedCampIDs(2539, 410));
	}

	@Test
	void scenario46_campNotLinkedIsForbidden() {
		doctorWithCamps(2539, 409, "A");

		ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.allowedCampIDs(2539, 999));
		assertEquals(DoctorAccessService.CAMP_NOT_LINKED, e.getMessage());
	}

	@Test
	void missingUserIsForbidden() {
		assertThrows(ForbiddenException.class, () -> service.linkedCamps(null));
	}
}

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCardRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseCountsRow;
import com.iemr.tbmja.dto.clinicalassessment.caselist.CaseListFilter;
import com.iemr.tbmja.data.enums.CaseSort;
import com.iemr.tbmja.data.enums.CaseStatus;
import com.iemr.tbmja.data.enums.CaseTab;
import com.iemr.tbmja.data.enums.CaseType;
import com.iemr.tbmja.data.enums.ListingReason;
import com.iemr.tbmja.data.enums.NaatState;
import com.iemr.tbmja.data.enums.NoXrayRetestReason;
import com.iemr.tbmja.data.enums.RetestStatus;
import com.iemr.tbmja.data.enums.RetestTestType;
import com.iemr.tbmja.data.enums.SymptomIndicator;
import com.iemr.tbmja.data.enums.XrayState;
import com.iemr.tbmja.data.iemr.RetestRequest;
import com.iemr.tbmja.dto.clinicalassessment.BeneficiaryCard;
import com.iemr.tbmja.dto.clinicalassessment.CaseCard;
import com.iemr.tbmja.dto.clinicalassessment.CaseCountsResponse;
import com.iemr.tbmja.dto.clinicalassessment.CaseListRequest;
import com.iemr.tbmja.dto.clinicalassessment.CaseListResponse;
import com.iemr.tbmja.exception.ForbiddenException;
import com.iemr.tbmja.repo.iemr.CaseListRepo;
import com.iemr.tbmja.repo.iemr.RetestRequestRepo;

class CaseListServiceTest {

	private static final int DOCTOR = 2539;
	private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

	private DoctorAccessService access;
	private CaseListRepo repo;
	private RetestRequestRepo retestRepo;
	private CaseListService service;

	@BeforeEach
	void setUp() {
		access = mock(DoctorAccessService.class);
		repo = mock(CaseListRepo.class);
		retestRepo = mock(RetestRequestRepo.class);
		service = new CaseListService(access, repo, retestRepo, 20, 1440);
		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of(409, 410));
	}

	private static CaseListRequest request(CaseTab tab, CaseType type, CaseSort sort, String search, Integer page,
			Integer size) {
		return new CaseListRequest(tab, type, sort, null, null, search, page, size);
	}

	private static CaseCardRow row(long caseID, CaseStatus status, CaseStatus before, Integer lockedBy) {
		return new CaseCardRow(caseID, status, before, LocalDateTime.of(2026, 11, 20, 10, 0),
				LocalDateTime.of(2026, 11, 24, 9, 0), LocalDateTime.of(2026, 11, 25, 9, 0), 409, "Bagidora Van2", true,
				false, true, false, XrayState.ABNORMAL, NaatState.NEGATIVE, true, false, lockedBy, "Kilo Doctor", LocalDateTime.of(2026, 11, 26, 9, 0), 35065L,
				300512345678L, null, "Ramesh", null, "Kumar", "Male", LocalDate.of(1981, 6, 1), "Shiv Kumar", null,
				"9876543210", null, "Bagidora", null, "Tribal-NPVTG");
	}

	@Test
	void countsAddUpTabs() {
		when(repo.countCases(List.of(409, 410), null)).thenReturn(new CaseCountsRow(38, 3, 2, 1, 8, 4));

		assertEquals(new CaseCountsResponse(53, 41, 38, 3, 2, 1, 8, 4), service.counts(DOCTOR, null, null));
	}

	@Test
	void countsPassTheTabFilterToTheQuery() {
		when(repo.countCases(List.of(409, 410), false)).thenReturn(new CaseCountsRow(30, 2, 1, 0, 6, 0));

		assertEquals(new CaseCountsResponse(38, 32, 30, 2, 1, 0, 6, 0), service.counts(DOCTOR, null, false));
	}

	@Test
	void scenario44_noCampsGivesZeroWithoutQuery() {
		when(access.allowedCampIDs(DOCTOR, null)).thenReturn(List.of());

		assertEquals(new CaseCountsResponse(0, 0, 0, 0, 0, 0, 0, 0), service.counts(DOCTOR, null, null));
		CaseListResponse page = service.list(DOCTOR, request(CaseTab.PENDING, null, null, null, null, null), TODAY);
		assertTrue(page.getCases().isEmpty());
		verifyNoInteractions(repo);
	}

	@Test
	void campNotLinkedIsRefused() {
		when(access.allowedCampIDs(DOCTOR, 999)).thenThrow(new ForbiddenException("This camp is not linked to you."));

		assertThrows(ForbiddenException.class, () -> service.counts(DOCTOR, 999, null));
		assertThrows(ForbiddenException.class, () -> service.list(DOCTOR,
				new CaseListRequest(CaseTab.PENDING, null, null, 999, null, null, null, null), TODAY));
		verifyNoInteractions(repo);
	}

	@Test
	void listUsesDoctorCampsAndDefaults() {
		when(repo.countPage(any())).thenReturn(1L);
		when(repo.findPage(any())).thenReturn(List.of(row(101, CaseStatus.PENDING_INITIAL, null, null)));

		CaseListResponse page = service.list(DOCTOR, request(CaseTab.PENDING, CaseType.INITIAL, null, "  Ramesh ", null,
				null), TODAY);

		ArgumentCaptor<CaseListFilter> filter = ArgumentCaptor.forClass(CaseListFilter.class);
		verify(repo).findPage(filter.capture());
		assertEquals(new CaseListFilter(List.of(409, 410), CaseTab.PENDING, CaseType.INITIAL, null, "Ramesh",
				CaseSort.DATE_LISTED_OLDEST, 0, 20), filter.getValue());
		assertEquals(1, page.getTotal());
		assertEquals(101L, page.getCases().get(0).getCaseID());
	}

	@Test
	void completedDefaultsToNewestFirstAndBlankSearchIsNone() {
		when(repo.countPage(any())).thenReturn(0L);

		service.list(DOCTOR, request(CaseTab.COMPLETED, null, null, " ", 2, 50), TODAY);

		ArgumentCaptor<CaseListFilter> filter = ArgumentCaptor.forClass(CaseListFilter.class);
		verify(repo).countPage(filter.capture());
		assertEquals(CaseSort.DATE_LISTED_NEWEST, filter.getValue().getSort());
		assertNull(filter.getValue().getSearch());
		assertEquals(2, filter.getValue().getPage());
		assertEquals(50, filter.getValue().getSize());
		verify(repo, never()).findPage(any());
	}

	@Test
	void referHcTabIsPassedOnAndDefaultsToNewestFirst() {
		when(repo.countPage(any())).thenReturn(0L);

		service.list(DOCTOR, request(CaseTab.REFER_HC, null, null, null, 0, 20), TODAY);

		ArgumentCaptor<CaseListFilter> filter = ArgumentCaptor.forClass(CaseListFilter.class);
		verify(repo).countPage(filter.capture());
		assertEquals(CaseTab.REFER_HC, filter.getValue().getTab());
		assertEquals(CaseSort.DATE_LISTED_NEWEST, filter.getValue().getSort());
	}

	@Test
	void pageBeyondTheEndIsEmptyWithoutQuery() {
		when(repo.countPage(any())).thenReturn(20L);

		CaseListResponse page = service.list(DOCTOR, request(CaseTab.PENDING, null, null, null, 1, 20), TODAY);

		assertTrue(page.getCases().isEmpty());
		assertEquals(20, page.getTotal());
		verify(repo, never()).findPage(any());
	}

	@Test
	void openRetestsAreAddedToTheirCards() {
		RetestRequest xray = new RetestRequest();
		xray.setCaseID(101L);
		xray.setTestType(RetestTestType.XRAY);
		RetestRequest naat = new RetestRequest();
		naat.setCaseID(101L);
		naat.setTestType(RetestTestType.NAAT);
		when(repo.countPage(any())).thenReturn(2L);
		when(repo.findPage(any())).thenReturn(List.of(row(101, CaseStatus.PENDING_RE_REVIEW, null, null),
				row(102, CaseStatus.PENDING_INITIAL, null, null)));
		when(retestRepo.findByCaseIDInAndStatusInAndDeletedFalse(any(), any())).thenReturn(List.of(naat, xray));

		List<CaseCard> cards = service.list(DOCTOR, request(CaseTab.PENDING, null, null, null, null, null), TODAY)
				.getCases();

		assertEquals(List.of(RetestTestType.XRAY, RetestTestType.NAAT), cards.get(0).getOpenRetests());
		assertEquals(List.of(), cards.get(1).getOpenRetests());
		ArgumentCaptor<java.util.Collection<RetestStatus>> statuses = ArgumentCaptor.forClass(java.util.Collection.class);
		verify(retestRepo).findByCaseIDInAndStatusInAndDeletedFalse(any(), statuses.capture());
		assertTrue(statuses.getValue().containsAll(List.of(RetestStatus.REQUESTED, RetestStatus.ORDERED)));
	}

	@Test
	void noRepeatXrayForAPregnantWomanOrAChild() {
		CaseCardRow pregnant = row(101, CaseStatus.PENDING_INITIAL, null, null);
		pregnant.setPregnant(true);
		CaseCard card = CaseListService.toCard(pregnant, List.of(), DOCTOR, TODAY, 1440);
		assertTrue(card.isPregnant());
		assertFalse(card.isXrayRetestAllowed());
		assertEquals(NoXrayRetestReason.PREGNANT, card.getNoXrayRetestReason());

		CaseCardRow child = row(102, CaseStatus.PENDING_INITIAL, null, null);
		child.setDateOfBirth(TODAY.minusYears(9));
		assertEquals(NoXrayRetestReason.CHILD,
				CaseListService.toCard(child, List.of(), DOCTOR, TODAY, 1440).getNoXrayRetestReason());

		CaseCardRow adult = row(103, CaseStatus.PENDING_INITIAL, null, null);
		adult.setDateOfBirth(TODAY.minusYears(40));
		CaseCard adultCard = CaseListService.toCard(adult, List.of(), DOCTOR, TODAY, 1440);
		assertTrue(adultCard.isXrayRetestAllowed());
		assertNull(adultCard.getNoXrayRetestReason());
	}

		@Test
	void pendingInitialCard() {
		CaseCard card = CaseListService.toCard(row(101, CaseStatus.PENDING_INITIAL, null, null), List.of(), DOCTOR,
				TODAY, 1440);

		assertEquals(6L, card.getDaysWaiting(), "days since listed");
		assertEquals(List.of(ListingReason.ABNORMAL_CXR, ListingReason.CHILD), card.getReasons());
		assertFalse(card.isNewEvidence(), "only for Re-review");
		assertFalse(card.getInReview().isInReview());
		assertNull(card.getInReview().getByDoctor());
		assertNull(card.getInReview().getLockedUntil());
		assertEquals(409, card.getCamp().getVanID());
		assertEquals(SymptomIndicator.SYMPTOMATIC, card.getIndicators().getSymptoms());
		assertEquals(XrayState.ABNORMAL, card.getIndicators().getXray());
	}

	@Test
	void reReviewCardCountsDaysFromReReviewAndShowsNewEvidence() {
		CaseCard card = CaseListService.toCard(row(101, CaseStatus.PENDING_RE_REVIEW, null, null), List.of(), DOCTOR,
				TODAY, 1440);

		assertEquals(2L, card.getDaysWaiting());
		assertTrue(card.isNewEvidence());
	}

	@Test
	void inReviewByOtherDoctorAndByMe() {
		CaseCard other = CaseListService.toCard(row(101, CaseStatus.IN_REVIEW, CaseStatus.PENDING_RE_REVIEW, 2600),
				List.of(), DOCTOR, TODAY, 1440);
		assertTrue(other.getInReview().isInReview());
		assertEquals("Kilo Doctor", other.getInReview().getByDoctor());
		assertEquals(LocalDateTime.of(2026, 11, 27, 9, 0), other.getInReview().getLockedUntil(), "locked at + 1 day");
		assertFalse(other.getInReview().isMine());
		assertTrue(other.isNewEvidence(), "in review from Re-review keeps the flag");

		CaseCard mine = CaseListService.toCard(row(101, CaseStatus.IN_REVIEW, CaseStatus.PENDING_INITIAL, DOCTOR),
				List.of(), DOCTOR, TODAY, 1440);
		assertTrue(mine.getInReview().isMine());
		assertFalse(mine.isNewEvidence());
	}

	@Test
	void completedCardHasNoDaysWaiting() {
		assertNull(CaseListService.toCard(row(101, CaseStatus.COMPLETED, null, null), List.of(), DOCTOR, TODAY, 1440)
				.getDaysWaiting());
	}

	@Test
	void beneficiaryCardRules() {
		BeneficiaryCard b = CaseListService.beneficiary(row(101, CaseStatus.PENDING_INITIAL, null, null), TODAY);
		assertEquals("Ramesh Kumar", b.getFullName());
		assertEquals(45, b.getAge());
		assertEquals("Shiv Kumar", b.getRelativeName());
		assertEquals("Father", b.getRelation());
		assertEquals("9876543210", b.getPhone());
		assertEquals("Bagidora", b.getVillage());
		assertEquals("Tribal-NPVTG", b.getAreaType());
		assertEquals(300512345678L, b.getBeneficiaryID());
		assertNull(b.getNikshayID());
	}

	@Test
	void spouseFallbackPhonePlaceholderAndPermanentVillage() {
		CaseCardRow row = new CaseCardRow(101L, CaseStatus.PENDING_INITIAL, null, null, null, null, 409, "V", false,
				false, false, false, null, null, null, false, null, null, null, 1L, null, " NK-1 ", " Sita ", "", null, "Female", null, " ",
				"Ram", " ", "9999999999", " ", "Old Village", null);

		BeneficiaryCard b = CaseListService.beneficiary(row, TODAY);
		assertEquals("Sita", b.getFullName());
		assertEquals("NK-1", b.getNikshayID());
		assertNull(b.getAge());
		assertEquals("Ram", b.getRelativeName());
		assertEquals("Husband", b.getRelation());
		assertNull(b.getPhone(), "placeholder number is hidden");
		assertEquals("Old Village", b.getVillage());
		assertNull(CaseListService.toCard(row, List.of(), DOCTOR, TODAY, 1440).getIndicators().getSymptoms());
	}
}

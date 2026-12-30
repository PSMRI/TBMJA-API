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
package com.iemr.tbmja.job;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.CHILD_CHECK_JOB_NAME;

import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.LISTING_JOB_NAME;
import static com.iemr.tbmja.constants.ClinicalAssessmentConstants.LISTING_LOCK_NAME;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import com.iemr.tbmja.data.iemr.CaseListingJobState;
import com.iemr.tbmja.dto.clinicalassessment.listing.ListingRunCounts;
import com.iemr.tbmja.repo.iemr.CaseEvidenceRepo;
import com.iemr.tbmja.repo.iemr.CaseListingJobStateRepo;

import com.iemr.tbmja.service.clinicalassessment.listing.CaseListingService;

class CaseListingJobTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 26, 12, 0);

	private CaseEvidenceRepo evidenceRepo;
	
	private CaseListingService listingService;
	private JobLock jobLock;
	private final Map<String, CaseListingJobState> states = new HashMap<>();
	private CaseListingJob job;

	@BeforeEach
	void setUp() {
		evidenceRepo = mock(CaseEvidenceRepo.class);
		
		listingService = mock(CaseListingService.class);
		jobLock = mock(JobLock.class);
		CaseListingJobStateRepo stateRepo = mock(CaseListingJobStateRepo.class);
		when(stateRepo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(states.get(i.getArgument(0))));
		when(stateRepo.save(any())).thenAnswer(i -> {
			CaseListingJobState s = i.getArgument(0);
			states.put(s.getJobName(), s);
			return s;
		});
		
		when(evidenceRepo.databaseNow()).thenReturn(NOW);
		job = new CaseListingJob(jobLock, evidenceRepo, stateRepo, listingService, 10, 2);
	}

	private static CaseListingJobState state(String name, LocalDateTime watermark) {
		CaseListingJobState s = new CaseListingJobState();
		s.setJobName(name);
		s.setWatermark(watermark);
		return s;
	}

	private void childCheckDoneToday() {
		states.put(CHILD_CHECK_JOB_NAME, state(CHILD_CHECK_JOB_NAME, NOW.toLocalDate().atStartOfDay()));
	}

	@Test
	void runsOnlyUnderTheLock() {
		when(jobLock.runExclusively(eq(LISTING_LOCK_NAME), any())).thenReturn(false);
		job.run();
		verify(evidenceRepo, never()).databaseNow();
	}

	@Test
	void firstRunChecksEveryoneInBatchesAndSetsWatermark() {
		childCheckDoneToday();
		when(evidenceRepo.findAllBeneficiaries()).thenReturn(List.of(1L, 2L, 3L));

		job.runLocked();

		verify(listingService).process(eq(List.of(1L, 2L)), eq(NOW), anyCounts());
		verify(listingService).process(eq(List.of(3L)), eq(NOW), anyCounts());
		verify(evidenceRepo, never()).findChangedBeneficiaries(any(), any());
		CaseListingJobState s = states.get(LISTING_JOB_NAME);
		assertEquals(NOW, s.getWatermark());
		assertEquals(NOW, s.getLastRunStartedAt());
		assertNull(s.getLastError());
	}

	@Test
	void laterRunReadsChangesSinceWatermarkMinusOverlap() {
		childCheckDoneToday();
		LocalDateTime watermark = NOW.minusMinutes(5);
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, watermark));
		when(evidenceRepo.findChangedBeneficiaries(watermark.minusMinutes(10), NOW)).thenReturn(List.of(7L));

		job.runLocked();

		verify(listingService).process(eq(List.of(7L)), eq(NOW), anyCounts());
		verify(evidenceRepo, never()).findAllBeneficiaries();
	}

	@Test
	void nightlyRunAlsoChecksGovtTestsAwaitingResultEachBeneficiaryOnce() {
		childCheckDoneToday();
		LocalDateTime watermark = NOW.minusMinutes(5);
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, watermark));
		when(evidenceRepo.findChangedBeneficiaries(watermark.minusMinutes(10), NOW)).thenReturn(List.of(7L, 8L));
		when(evidenceRepo.findGovtTestsAwaitingResult()).thenReturn(List.of(8L, 9L));

		job.runLocked();

		verify(listingService).process(eq(List.of(7L, 8L)), eq(NOW), anyCounts());
		verify(listingService).process(eq(List.of(9L)), eq(NOW), anyCounts());
	}

	@Test
	void fullRunDoesNotNeedTheGovtTestQuery() {
		childCheckDoneToday();
		when(evidenceRepo.findAllBeneficiaries()).thenReturn(List.of(1L));

		job.runLocked();

		verify(evidenceRepo, never()).findGovtTestsAwaitingResult();
	}

	@Test
	void watermarkOlderThanTheChangeLogFallsBackToFullRun() {
		childCheckDoneToday();
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, NOW.minusDays(40)));
		when(evidenceRepo.findAllBeneficiaries()).thenReturn(List.of());

		job.runLocked();

		verify(evidenceRepo).findAllBeneficiaries();
	}

	@Test
	void failureKeepsWatermarkAndRecordsError() {
		childCheckDoneToday();
		LocalDateTime watermark = NOW.minusMinutes(5);
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, watermark));
		when(evidenceRepo.findChangedBeneficiaries(any(), any())).thenReturn(List.of(7L));
		doAnswer(i -> {
			((ListingRunCounts) i.getArgument(2)).failed(1, new IllegalStateException("bad row"));
			return null;
		}).when(listingService).process(any(), any(), any());

		job.runLocked();

		CaseListingJobState s = states.get(LISTING_JOB_NAME);
		assertEquals(watermark, s.getWatermark());
		assertTrue(s.getLastError().contains("bad row"));
	}

	@Test
	void childCheckRunsOncePerDayForChildrenTurningThree() {
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, NOW.minusMinutes(5)));
		states.put(CHILD_CHECK_JOB_NAME,
				state(CHILD_CHECK_JOB_NAME, LocalDate.of(2026, 11, 25).atStartOfDay()));
		when(evidenceRepo.findChangedBeneficiaries(any(), any())).thenReturn(List.of());
		when(evidenceRepo.findBornBetween(LocalDate.of(2023, 11, 25), LocalDate.of(2023, 11, 27)))
				.thenReturn(List.of(42L));

		job.runLocked();
		job.runLocked();

		verify(listingService).process(eq(List.of(42L)), eq(NOW), anyCounts());
		verify(evidenceRepo).findBornBetween(any(), any());
		assertEquals(NOW.toLocalDate().atStartOfDay(), states.get(CHILD_CHECK_JOB_NAME).getWatermark());
	}

	@Test
	void childCheckCoversMissedDays() {
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, NOW.minusMinutes(5)));
		states.put(CHILD_CHECK_JOB_NAME,
				state(CHILD_CHECK_JOB_NAME, LocalDate.of(2026, 11, 22).atStartOfDay()));
		when(evidenceRepo.findChangedBeneficiaries(any(), any())).thenReturn(List.of());

		job.runLocked();

		verify(evidenceRepo).findBornBetween(LocalDate.of(2023, 11, 22), LocalDate.of(2023, 11, 27));
	}

	@Test
	void nothingChangedProcessesNobody() {
		childCheckDoneToday();
		states.put(LISTING_JOB_NAME, state(LISTING_JOB_NAME, NOW.minusMinutes(5)));
		when(evidenceRepo.findChangedBeneficiaries(any(), any())).thenReturn(List.of());

		job.runLocked();

		verify(listingService, never()).process(any(), any(), any());
		assertEquals(NOW, states.get(LISTING_JOB_NAME).getWatermark());
	}

	private static ListingRunCounts anyCounts() {
		return any(ListingRunCounts.class);
	}

	@Test
	void defaultScheduleIsTwoAmIndiaTime() throws Exception {
		// 1. Read the default cron and zone from the @Scheduled annotation ("${property:default}").
		Scheduled scheduled = CaseListingJob.class.getMethod("run").getAnnotation(Scheduled.class);
		String cron = defaultOf(scheduled.cron());
		ZoneId zone = ZoneId.of(defaultOf(scheduled.zone()));

		// 2. From 3 PM on 3 Dec, the next run is 2 AM on 4 Dec, India time.
		ZonedDateTime afternoon = ZonedDateTime.of(2026, 12, 3, 15, 0, 0, 0, zone);
		ZonedDateTime next = CronExpression.parse(cron).next(afternoon);
		assertEquals(ZonedDateTime.of(2026, 12, 4, 2, 0, 0, 0, zone), next);
		assertEquals(ZoneId.of("Asia/Kolkata"), zone);
	}

	/** The part after the first ':' of "${property:default}". */
	private static String defaultOf(String placeholder) {
		int colon = placeholder.indexOf(':');
		return placeholder.substring(colon + 1, placeholder.length() - 1);
	}
}

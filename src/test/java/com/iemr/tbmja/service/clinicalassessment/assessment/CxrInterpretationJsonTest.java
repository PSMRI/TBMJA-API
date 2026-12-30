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
package com.iemr.tbmja.service.clinicalassessment.assessment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.iemr.tbmja.data.enums.AbnormalityLocation;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.CxrInterpretationSubOption;
import com.iemr.tbmja.exception.BadRequestException;

class CxrInterpretationJsonTest {

	private static String categoriesProblem(String text) {
		return assertThrows(BadRequestException.class, () -> CxrInterpretationJson.categories(text)).getMessage();
	}

	private static String subOptionsProblem(String text) {
		return assertThrows(BadRequestException.class, () -> CxrInterpretationJson.subOptions(text)).getMessage();
	}

	@Test
	void readsTheUisJsonText() {
		assertEquals(Set.of(CxrInterpretationCategory.LUNG_VOLUME_CHANGES, CxrInterpretationCategory.CAVITARY_LESIONS),
				CxrInterpretationJson.categories("[\"LUNG_VOLUME_CHANGES\",\"CAVITARY_LESIONS\"]"));
		assertEquals(Map.of(CxrInterpretationCategory.LUNG_VOLUME_CHANGES, Set.of(CxrInterpretationSubOption.VOLUME_LOSS),
				CxrInterpretationCategory.CAVITARY_LESIONS,
				Set.of(CxrInterpretationSubOption.SINGLE_CAVITY, CxrInterpretationSubOption.MULTIPLE_CAVITIES)),
				CxrInterpretationJson.subOptions("{\"LUNG_VOLUME_CHANGES\":[\"VOLUME_LOSS\"],"
						+ "\"CAVITARY_LESIONS\":[\"SINGLE_CAVITY\",\"MULTIPLE_CAVITIES\"]}"));
	}

	@Test
	void emptyMeansNothingChosen() {
		assertTrue(CxrInterpretationJson.categories(null).isEmpty());
		assertTrue(CxrInterpretationJson.categories(" ").isEmpty());
		assertTrue(CxrInterpretationJson.categories("[]").isEmpty());
		assertTrue(CxrInterpretationJson.subOptions(null).isEmpty());
		assertTrue(CxrInterpretationJson.subOptions("{}").isEmpty());
	}

	@Test
	void onlyKnownCodesInTheRightShapeAreAccepted() {
		assertEquals(CxrInterpretationJson.CATEGORIES_NOT_AN_ARRAY, categoriesProblem("[\"LUNG_OPACITIES\""));
		assertEquals(CxrInterpretationJson.CATEGORIES_NOT_AN_ARRAY, categoriesProblem("{\"LUNG_OPACITIES\":[]}"));
		assertEquals(CxrInterpretationJson.CATEGORIES_NOT_AN_ARRAY, categoriesProblem("[1]"));
		assertEquals(CxrInterpretationJson.UNKNOWN_CATEGORY + "lung_opacities", categoriesProblem("[\"lung_opacities\"]"));

		assertEquals(CxrInterpretationJson.SUB_OPTIONS_NOT_AN_OBJECT, subOptionsProblem("[\"CONSOLIDATION\"]"));
		assertEquals(CxrInterpretationJson.SUB_OPTIONS_NOT_AN_OBJECT, subOptionsProblem("{\"LUNG_OPACITIES\":\"CONSOLIDATION\"}"));
		assertEquals(CxrInterpretationJson.UNKNOWN_CATEGORY + "LUNGS", subOptionsProblem("{\"LUNGS\":[\"CONSOLIDATION\"]}"));
		assertEquals(CxrInterpretationJson.UNKNOWN_SUB_OPTION + "BIG_SHADOW",
				subOptionsProblem("{\"LUNG_OPACITIES\":[\"BIG_SHADOW\"]}"));
		assertEquals("CXR sub-option PNEUMOTHORAX does not belong to category LUNG_OPACITIES.",
				subOptionsProblem("{\"LUNG_OPACITIES\":[\"PNEUMOTHORAX\"]}"));
	}

	@Test
	void locationsOfEachCategoryAreReadFromTheirOwnKeyAndSkippedBySubOptions() {
		String text = "{\"CAVITARY_LESIONS\":[\"SINGLE_CAVITY\"],"
				+ "\"abnormalityLocation\":{\"CAVITARY_LESIONS\":[\"LEFT_UPPER_ZONE\",\"OTHER_SITES\"],\"LUCENCY\":[]}}";

		assertEquals(Map.of(CxrInterpretationCategory.CAVITARY_LESIONS, Set.of(CxrInterpretationSubOption.SINGLE_CAVITY)),
				CxrInterpretationJson.subOptions(text));
		assertEquals(Map.of(CxrInterpretationCategory.CAVITARY_LESIONS,
				Set.of(AbnormalityLocation.LEFT_UPPER_ZONE, AbnormalityLocation.OTHER_SITES),
				CxrInterpretationCategory.LUCENCY, Set.of()), CxrInterpretationJson.locations(text));
		assertTrue(CxrInterpretationJson.locations("{\"CAVITARY_LESIONS\":[\"SINGLE_CAVITY\"]}").isEmpty());
		assertTrue(CxrInterpretationJson.locations(null).isEmpty());
	}

	@Test
	void otherSitesAreReadTrimmedAndWrittenBackInTheCategoriesOrder() {
		Map<CxrInterpretationCategory, String> otherSites = CxrInterpretationJson
				.otherSites("{\"LUCENCY\":\" Apex \",\"LUNG_OPACITIES\":\"Hilum\"}");

		assertEquals(Map.of(CxrInterpretationCategory.LUCENCY, "Apex", CxrInterpretationCategory.LUNG_OPACITIES, "Hilum"),
				otherSites);
		assertEquals("{\"LUNG_OPACITIES\":\"Hilum\",\"LUCENCY\":\"Apex\"}",
				CxrInterpretationJson.otherSitesText(otherSites));
		assertEquals(null, CxrInterpretationJson.otherSitesText(Map.of()));
		assertEquals(CxrInterpretationJson.OTHER_SITES_NOT_AN_OBJECT, assertThrows(BadRequestException.class,
				() -> CxrInterpretationJson.otherSites("{\"LUCENCY\":[\"Apex\"]}")).getMessage());
	}
}

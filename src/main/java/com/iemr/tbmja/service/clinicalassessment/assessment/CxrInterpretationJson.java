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

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iemr.tbmja.data.enums.AbnormalityLocation;
import com.iemr.tbmja.data.enums.CxrInterpretationCategory;
import com.iemr.tbmja.data.enums.CxrInterpretationSubOption;
import com.iemr.tbmja.exception.BadRequestException;

/**
 * Reads the CXR interpretation fields, which the UI sends as JSON text, and checks that every value in them is a
 * known code:
 * <ul>
 * <li>cxrInterpretationCategories: a JSON array of category codes, e.g. ["LUNG_VOLUME_CHANGES","CAVITARY_LESIONS"]</li>
 * <li>cxrInterpretationSubOptions: a JSON object of category code to its sub-option codes, e.g.
 * {"CAVITARY_LESIONS":["SINGLE_CAVITY","MULTIPLE_CAVITIES"]}; each sub-option must belong to its category. It may
 * also hold the key {@value #LOCATION_KEY}: a JSON object of category code to its location codes, e.g.
 * {"CAVITARY_LESIONS":["LEFT_UPPER_ZONE","OTHER_SITES"]}.</li>
 * <li>abnormalityLocationOtherSites: a JSON object of category code to its "Other sites" text, e.g.
 * {"CAVITARY_LESIONS":"Left hilum"}, at most {@value #OTHER_SITES_MAX} characters each.</li>
 * </ul>
 * Empty or missing text means nothing chosen. Anything else is a 400.
 */
public final class CxrInterpretationJson {

	public static final String CATEGORIES_NOT_AN_ARRAY = "cxrInterpretationCategories must be a JSON array of "
			+ "category codes, e.g. [\"LUNG_OPACITIES\"].";
	public static final String SUB_OPTIONS_NOT_AN_OBJECT = "cxrInterpretationSubOptions must be a JSON object of "
			+ "category codes to arrays of sub-option codes, e.g. {\"LUNG_OPACITIES\":[\"CONSOLIDATION\"]}.";
	public static final String UNKNOWN_CATEGORY = "Unknown CXR interpretation category: ";
	public static final String UNKNOWN_SUB_OPTION = "Unknown CXR interpretation sub-option: ";
	public static final String LOCATIONS_NOT_AN_OBJECT = "abnormalityLocation in cxrInterpretationSubOptions must be "
			+ "a JSON object of category codes to arrays of location codes, e.g. {\"LUNG_OPACITIES\":[\"RIGHT_UPPER_ZONE\"]}.";
	public static final String UNKNOWN_LOCATION = "Unknown abnormality location: ";
	public static final String OTHER_SITES_NOT_AN_OBJECT = "abnormalityLocationOtherSites must be a JSON object of "
			+ "category codes to text, e.g. {\"LUNG_OPACITIES\":\"Right apex\"}.";
	public static final String OTHER_SITES_TOO_LONG = "Other sites can be at most 500 characters for each category.";

	/** the key in cxrInterpretationSubOptions that holds the locations of abnormality of each category */
	public static final String LOCATION_KEY = "abnormalityLocation";

	/** most characters of one category's "Other sites" text */
	public static final int OTHER_SITES_MAX = 500;
	public static final String SUB_OPTION_OF_ANOTHER_CATEGORY = "CXR sub-option %s does not belong to category %s.";

	private static final ObjectMapper JSON = new ObjectMapper();

	private CxrInterpretationJson() {
	}

	/** The chosen categories; empty when none. 400 when the text is not an array of category codes. */
	public static Set<CxrInterpretationCategory> categories(String text) {
		Set<CxrInterpretationCategory> categories = EnumSet.noneOf(CxrInterpretationCategory.class);
		if (text == null || text.isBlank()) {
			return categories;
		}
		JsonNode array = read(text, CATEGORIES_NOT_AN_ARRAY);
		if (!array.isArray()) {
			throw new BadRequestException(CATEGORIES_NOT_AN_ARRAY);
		}
		for (JsonNode item : array) {
			if (!item.isTextual()) {
				throw new BadRequestException(CATEGORIES_NOT_AN_ARRAY);
			}
			categories.add(category(item.asText()));
		}
		return categories;
	}

	/**
	 * The chosen sub-options by category; empty when none. 400 when the text is not an object of category codes to
	 * arrays of sub-option codes, or a sub-option is listed under a category it does not belong to.
	 */
	public static Map<CxrInterpretationCategory, Set<CxrInterpretationSubOption>> subOptions(String text) {
		Map<CxrInterpretationCategory, Set<CxrInterpretationSubOption>> subOptions = new EnumMap<>(
				CxrInterpretationCategory.class);
		if (text == null || text.isBlank()) {
			return subOptions;
		}
		JsonNode object = read(text, SUB_OPTIONS_NOT_AN_OBJECT);
		if (!object.isObject()) {
			throw new BadRequestException(SUB_OPTIONS_NOT_AN_OBJECT);
		}
		Iterator<Map.Entry<String, JsonNode>> entries = object.fields();
		while (entries.hasNext()) {
			Map.Entry<String, JsonNode> entry = entries.next();
			// The locations are read by locations().
			if (entry.getKey().equals(LOCATION_KEY)) {
				continue;
			}
			CxrInterpretationCategory category = category(entry.getKey());
			if (!entry.getValue().isArray()) {
				throw new BadRequestException(SUB_OPTIONS_NOT_AN_OBJECT);
			}
			Set<CxrInterpretationSubOption> ofCategory = EnumSet.noneOf(CxrInterpretationSubOption.class);
			for (JsonNode item : entry.getValue()) {
				if (!item.isTextual()) {
					throw new BadRequestException(SUB_OPTIONS_NOT_AN_OBJECT);
				}
				CxrInterpretationSubOption subOption = subOption(item.asText());
				if (subOption.getCategory() != category) {
					throw new BadRequestException(String.format(SUB_OPTION_OF_ANOTHER_CATEGORY, subOption, category));
				}
				ofCategory.add(subOption);
			}
			subOptions.put(category, ofCategory);
		}
		return subOptions;
	}

	/**
	 * The chosen locations of abnormality by category, from the {@value #LOCATION_KEY} key of the sub-options text;
	 * empty when none. 400 when that key is not an object of category codes to arrays of location codes.
	 */
	public static Map<CxrInterpretationCategory, Set<AbnormalityLocation>> locations(String subOptionsText) {
		Map<CxrInterpretationCategory, Set<AbnormalityLocation>> locations = new EnumMap<>(
				CxrInterpretationCategory.class);
		if (subOptionsText == null || subOptionsText.isBlank()) {
			return locations;
		}
		JsonNode subOptions = read(subOptionsText, SUB_OPTIONS_NOT_AN_OBJECT);
		if (!subOptions.isObject()) {
			throw new BadRequestException(SUB_OPTIONS_NOT_AN_OBJECT);
		}
		JsonNode object = subOptions.get(LOCATION_KEY);
		if (object == null || object.isNull()) {
			return locations;
		}
		if (!object.isObject()) {
			throw new BadRequestException(LOCATIONS_NOT_AN_OBJECT);
		}
		Iterator<Map.Entry<String, JsonNode>> entries = object.fields();
		while (entries.hasNext()) {
			Map.Entry<String, JsonNode> entry = entries.next();
			CxrInterpretationCategory category = category(entry.getKey());
			if (!entry.getValue().isArray()) {
				throw new BadRequestException(LOCATIONS_NOT_AN_OBJECT);
			}
			Set<AbnormalityLocation> ofCategory = EnumSet.noneOf(AbnormalityLocation.class);
			for (JsonNode item : entry.getValue()) {
				if (!item.isTextual()) {
					throw new BadRequestException(LOCATIONS_NOT_AN_OBJECT);
				}
				ofCategory.add(location(item.asText()));
			}
			locations.put(category, ofCategory);
		}
		return locations;
	}

	/**
	 * The "Other sites" text of each category, trimmed; empty when none. 400 when the text is not an object of
	 * category codes to text, or one text is longer than {@value #OTHER_SITES_MAX} characters.
	 */
	public static Map<CxrInterpretationCategory, String> otherSites(String text) {
		Map<CxrInterpretationCategory, String> otherSites = new EnumMap<>(CxrInterpretationCategory.class);
		if (text == null || text.isBlank()) {
			return otherSites;
		}
		JsonNode object = read(text, OTHER_SITES_NOT_AN_OBJECT);
		if (!object.isObject()) {
			throw new BadRequestException(OTHER_SITES_NOT_AN_OBJECT);
		}
		Iterator<Map.Entry<String, JsonNode>> entries = object.fields();
		while (entries.hasNext()) {
			Map.Entry<String, JsonNode> entry = entries.next();
			CxrInterpretationCategory category = category(entry.getKey());
			if (!entry.getValue().isTextual()) {
				throw new BadRequestException(OTHER_SITES_NOT_AN_OBJECT);
			}
			String siteText = entry.getValue().asText().trim();
			if (siteText.length() > OTHER_SITES_MAX) {
				throw new BadRequestException(OTHER_SITES_TOO_LONG);
			}
			otherSites.put(category, siteText);
		}
		return otherSites;
	}

	/** The "Other sites" texts as JSON text, e.g. {"LUNG_OPACITIES":"Right apex"}; null when there are none. */
	public static String otherSitesText(Map<CxrInterpretationCategory, String> otherSites) {
		if (otherSites.isEmpty()) {
			return null;
		}
		try {
			return JSON.writeValueAsString(otherSites);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("Other sites could not be written as JSON", e);
		}
	}

	private static JsonNode read(String text, String problem) {
		try {
			return JSON.readTree(text);
		} catch (JsonProcessingException e) {
			throw new BadRequestException(problem);
		}
	}

	private static CxrInterpretationCategory category(String code) {
		try {
			return CxrInterpretationCategory.valueOf(code);
		} catch (IllegalArgumentException e) {
			throw new BadRequestException(UNKNOWN_CATEGORY + code);
		}
	}

	private static AbnormalityLocation location(String code) {
		try {
			return AbnormalityLocation.valueOf(code);
		} catch (IllegalArgumentException e) {
			throw new BadRequestException(UNKNOWN_LOCATION + code);
		}
	}

	private static CxrInterpretationSubOption subOption(String code) {
		try {
			return CxrInterpretationSubOption.valueOf(code);
		} catch (IllegalArgumentException e) {
			throw new BadRequestException(UNKNOWN_SUB_OPTION + code);
		}
	}
}

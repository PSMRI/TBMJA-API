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
package com.iemr.tbmja.data.enums;

/**
 * New form: sub-options of the CXR interpretation categories. Several may be chosen, all optional. Each belongs to one
 * category, which must be chosen too.
 */
public enum CxrInterpretationSubOption {
	CONSOLIDATION(CxrInterpretationCategory.LUNG_OPACITIES),
	NODULAR_OPACITY(CxrInterpretationCategory.LUNG_OPACITIES),
	MASS_LIKE_OPACITY(CxrInterpretationCategory.LUNG_OPACITIES),
	RETICULAR_INTERSTITIAL_OPACITY(CxrInterpretationCategory.LUNG_OPACITIES),
	DIFFUSE_MICRONODULAR_OPACITY(CxrInterpretationCategory.LUNG_OPACITIES),
	FIBROTIC_LINEAR_OPACITY(CxrInterpretationCategory.LUNG_OPACITIES),

	SINGLE_CAVITY(CxrInterpretationCategory.CAVITARY_LESIONS),
	MULTIPLE_CAVITIES(CxrInterpretationCategory.CAVITARY_LESIONS),
	THICK_WALLED_CAVITY(CxrInterpretationCategory.CAVITARY_LESIONS),

	ATELECTASIS(CxrInterpretationCategory.LUNG_VOLUME_CHANGES),
	COLLAPSE(CxrInterpretationCategory.LUNG_VOLUME_CHANGES),
	VOLUME_LOSS(CxrInterpretationCategory.LUNG_VOLUME_CHANGES),

	PLEURAL_EFFUSION(CxrInterpretationCategory.PLEURAL_ABNORMALITIES),
	PLEURAL_THICKENING(CxrInterpretationCategory.PLEURAL_ABNORMALITIES),
	PLEURAL_BASED_OPACITY(CxrInterpretationCategory.PLEURAL_ABNORMALITIES),
	LOCULATED_PLEURAL_COLLECTION(CxrInterpretationCategory.PLEURAL_ABNORMALITIES),

	HILAR_ENLARGEMENT(CxrInterpretationCategory.HILAR_MEDIASTINAL),
	MEDIASTINAL_WIDENING(CxrInterpretationCategory.HILAR_MEDIASTINAL),
	HILAR_MEDIASTINAL_LYMPH_NODES(CxrInterpretationCategory.HILAR_MEDIASTINAL),

	ENLARGED_CARDIAC_SILHOUETTE(CxrInterpretationCategory.CARDIAC_PERICARDIAL),
	GLOBULAR_CARDIAC_SILHOUETTE(CxrInterpretationCategory.CARDIAC_PERICARDIAL),
	OTHER_CARDIAC_CONTOUR(CxrInterpretationCategory.CARDIAC_PERICARDIAL),

	PNEUMOTHORAX(CxrInterpretationCategory.LUCENCY),
	HYPERINFLATION(CxrInterpretationCategory.LUCENCY),
	EMPHYSEMATOUS_CHANGES(CxrInterpretationCategory.LUCENCY),
	BULLAE_CYSTIC_LUCENCIES(CxrInterpretationCategory.LUCENCY);

	/** the category this sub-option belongs to */
	private final CxrInterpretationCategory category;

	CxrInterpretationSubOption(CxrInterpretationCategory category) {
		this.category = category;
	}

	public CxrInterpretationCategory getCategory() {
		return category;
	}
}

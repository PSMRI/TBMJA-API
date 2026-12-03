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
package com.iemr.tbmja.controller.version;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import com.iemr.tbmja.dto.version.VersionResponse;
import io.swagger.v3.oas.annotations.Operation;

/**
 * Build information from git.properties.
 */
@RestController
public class VersionController {

    private static final Logger logger = LoggerFactory.getLogger(VersionController.class);
    private static final String UNKNOWN_VALUE = "unknown";

    @Operation(summary = "Get version information")
    @GetMapping(value = "/version", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<VersionResponse> versionInformation() {
        Properties git = new Properties();
        try (InputStream input = getClass().getClassLoader().getResourceAsStream("git.properties")) {
            if (input != null) {
                git.load(input);
            }
        } catch (IOException e) {
            logger.error("Failed to load version information", e);
        }
        return ResponseEntity.ok(new VersionResponse(git.getProperty("git.build.time", UNKNOWN_VALUE),
                git.getProperty("git.build.version", UNKNOWN_VALUE), git.getProperty("git.branch", UNKNOWN_VALUE),
                git.getProperty("git.commit.id.abbrev", UNKNOWN_VALUE)));
    }
}

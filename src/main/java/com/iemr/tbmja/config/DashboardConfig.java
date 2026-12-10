package com.iemr.tbmja.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on what the dashboard module needs from the application class: the {@code app.*}
 * properties ({@link AppProperties}) and scheduled tasks (MysqlStatus watcher, sync jobs).
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(AppProperties.class)
public class DashboardConfig {
}

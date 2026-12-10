package com.iemr.tbmja.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private final Mysql mysql = new Mysql();
    private final Cache cache = new Cache();
    private final Reporting reporting = new Reporting();

    public Mysql getMysql() { return mysql; }
    public Cache getCache() { return cache; }
    public Reporting getReporting() { return reporting; }

    /**
     * db_reporting: pre-resolved count tables rebuilt by ReportingEtlJob (tables from AMRIT-DB's dbreporting migrations).
     * The dashboard APIs always read it; its schedule is fixed in ReportingEtlJob.
     */
    public static class Reporting {
        private String schema = "db_reporting";
        /** A scheduled run is skipped when another instance finished one this many minutes ago. */
        private int minGapMinutes = 60;

        public String getSchema() { return schema; }
        public void setSchema(String schema) { this.schema = schema; }
        public int getMinGapMinutes() { return minGapMinutes; }
        public void setMinGapMinutes(int v) { this.minGapMinutes = v; }

        /** /health shows the dashboard DOWN when the data was taken more than this many hours ago (nightly + slack). */
        private int staleAfterHours = 26;
        /** /health shows the dashboard DOWN when a run has been RUNNING longer than this (stuck, or the app died mid-run). */
        private int maxRunMinutes = 180;

        public int getStaleAfterHours() { return staleAfterHours; }
        public void setStaleAfterHours(int v) { this.staleAfterHours = v; }
        public int getMaxRunMinutes() { return maxRunMinutes; }
        public void setMaxRunMinutes(int v) { this.maxRunMinutes = v; }
    }
    public static class Mysql {
        private String iemr = "db_iemr";
        private String identity = "db_identity";
        private int queryTimeoutSeconds = 25;

        public String getIemr() { return iemr; }
        public void setIemr(String iemr) { this.iemr = iemr; }
        public String getIdentity() { return identity; }
        public void setIdentity(String identity) { this.identity = identity; }
        public int getQueryTimeoutSeconds() { return queryTimeoutSeconds; }
        public void setQueryTimeoutSeconds(int v) { this.queryTimeoutSeconds = v; }

    }

    public static class Cache {
        private String prefix = "tbmja:cache:";
        private long geoLabelTtlMs = 300_000;

        public String getPrefix() { return prefix; }
        public void setPrefix(String prefix) { this.prefix = prefix; }
        public long getGeoLabelTtlMs() { return geoLabelTtlMs; }
        public void setGeoLabelTtlMs(long v) { this.geoLabelTtlMs = v; }
    }
}

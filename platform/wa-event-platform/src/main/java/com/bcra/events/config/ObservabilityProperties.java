package com.bcra.events.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Tunable thresholds for lag and DLQ operational alerts. */
@ConfigurationProperties(prefix = "events.observability")
public class ObservabilityProperties {

    private long lagAlertThreshold = 1000;
    private long lagAlertSustainedMs = 60_000;

    public long getLagAlertThreshold() {
        return lagAlertThreshold;
    }

    public void setLagAlertThreshold(long lagAlertThreshold) {
        this.lagAlertThreshold = lagAlertThreshold;
    }

    public long getLagAlertSustainedMs() {
        return lagAlertSustainedMs;
    }

    public void setLagAlertSustainedMs(long lagAlertSustainedMs) {
        this.lagAlertSustainedMs = lagAlertSustainedMs;
    }
}

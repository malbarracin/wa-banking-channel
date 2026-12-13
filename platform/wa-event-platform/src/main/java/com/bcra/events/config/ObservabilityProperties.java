package com.bcra.events.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Tunable thresholds for lag and DLQ operational alerts. */
@Getter
@Setter
@ConfigurationProperties(prefix = "events.observability")
public class ObservabilityProperties {

    private long lagAlertThreshold = 1000;
    private long lagAlertSustainedMs = 60_000;
}

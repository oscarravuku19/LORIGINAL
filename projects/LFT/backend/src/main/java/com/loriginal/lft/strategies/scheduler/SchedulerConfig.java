package com.loriginal.lft.strategies.scheduler;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the scan schedule. Scheduled scans are no-ops unless {@code lft.scanner.auto-enabled=true}. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(ScannerProperties.class)
public class SchedulerConfig {
}

package com.loriginal.lft.risk;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers {@link RiskParameters} ({@code lft.risk.*}). */
@Configuration
@EnableConfigurationProperties(RiskParameters.class)
public class RiskConfig {
}

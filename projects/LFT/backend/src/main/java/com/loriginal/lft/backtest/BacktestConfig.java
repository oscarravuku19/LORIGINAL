package com.loriginal.lft.backtest;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers {@link BacktestProperties} ({@code lft.backtest.*}). */
@Configuration
@EnableConfigurationProperties(BacktestProperties.class)
public class BacktestConfig {
}

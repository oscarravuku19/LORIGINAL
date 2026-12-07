package com.loriginal.lft.strategies;

import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds strategy parameters ({@code lft.strategy.*}). Invalid values fail at startup. */
@Configuration
@EnableConfigurationProperties({TrendPullbackParameters.class, StrategyScanProperties.class})
public class StrategyConfig {
}

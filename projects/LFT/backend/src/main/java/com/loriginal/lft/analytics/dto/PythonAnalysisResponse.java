package com.loriginal.lft.analytics.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Full response from Python POST /analysis/compute. */
public record PythonAnalysisResponse(
        @JsonProperty("symbol")          String symbol,
        @JsonProperty("timeframe")       String timeframe,
        @JsonProperty("bars_analysed")   int barsAnalysed,
        @JsonProperty("indicators")      List<PythonIndicatorPoint> indicators,
        @JsonProperty("swing_points")    List<PythonSwingPoint> swingPoints,
        @JsonProperty("sr_levels")       List<PythonSrLevel> srLevels,
        @JsonProperty("classifications") List<PythonMarketClassification> classifications,
        @JsonProperty("structure_events") List<PythonStructureEvent> structureEvents,
        @JsonProperty("fvg_zones") List<PythonFairValueGap> fvgZones,
        @JsonProperty("liquidity_zones") List<PythonLiquidityZone> liquidityZones,
        @JsonProperty("insufficient_data_warnings") List<String> insufficientDataWarnings
) {}

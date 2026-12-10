package com.loriginal.lft.analytics.dto;

import java.util.List;

/** Summary returned from POST /api/v1/analysis/compute. */
public record AnalysisResponse(
        String symbol,
        String timeframe,
        int barsAnalysed,
        int indicatorsPersisted,
        int classificationsPersisted,
        int swingPointsPersisted,
        int srLevelsPersisted,
        int structureEventsPersisted,
        int fvgZonesPersisted,
        int liquidityZonesPersisted,
        List<String> warnings
) {}

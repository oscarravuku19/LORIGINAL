package com.loriginal.lft.strategies.data;

import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;

import java.time.Instant;

/** Supplies completed, quality-checked bars plus indicators for one instrument × timeframe. Never throws for data problems. */
public interface MarketSnapshotProvider {

    MarketSnapshot snapshot(String symbol, TimeframeRequirement requirement, Instant now);
}

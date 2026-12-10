"""
Pydantic models for market analysis results.

All models are immutable after construction. Calculations are deterministic:
the same OHLCV input with the same parameters always produces the same output.
"""
from __future__ import annotations

from datetime import datetime
from decimal import Decimal
from enum import Enum
from typing import List

from pydantic import BaseModel, Field


# ── Input ─────────────────────────────────────────────────────────────────────

class OhlcvBar(BaseModel):
    """Single OHLCV bar passed to the analysis engine."""
    open_time: datetime
    open: Decimal
    high: Decimal
    low: Decimal
    close: Decimal
    tick_volume: int = 0


class AnalysisRequest(BaseModel):
    """
    Request to compute all indicators for a series of OHLCV bars.
    bars must be ordered chronologically (oldest first).
    """
    symbol: str
    timeframe: str
    bars: List[OhlcvBar] = Field(min_length=1)

    # Indicator periods
    ema_periods:  List[int] = Field(default=[20, 50, 200])
    rsi_period:   int       = Field(default=14, ge=2, le=200)
    atr_period:   int       = Field(default=14, ge=1, le=200)
    adx_period:   int       = Field(default=14, ge=2, le=200)

    # Swing detection
    swing_lookback: int = Field(default=5, ge=2, le=50)


# ── Output — indicators ───────────────────────────────────────────────────────

class IndicatorPoint(BaseModel):
    """Single indicator value at a specific candle timestamp."""
    open_time: datetime
    indicator: str   # EMA, RSI, ATR, ADX, DI_PLUS, DI_MINUS
    period: int
    value: Decimal


class SwingType(str, Enum):
    HIGH = "HIGH"
    LOW  = "LOW"


class SwingPoint(BaseModel):
    open_time: datetime
    swing_type: SwingType
    price: Decimal
    lookback: int
    confirmed: bool  # True once the full lookback window exists on both sides


class StructureEventType(str, Enum):
    BOS = "BOS"
    CHOCH = "CHOCH"


class StructureDirection(str, Enum):
    BULLISH = "BULLISH"
    BEARISH = "BEARISH"


class MarketStructureEvent(BaseModel):
    event_type: StructureEventType
    direction: StructureDirection
    level_price: Decimal
    pivot_time: datetime
    confirmation_time: datetime
    break_time: datetime
    close_price: Decimal
    description: str


class FvgDirection(str, Enum):
    BULLISH = "BULLISH"
    BEARISH = "BEARISH"


class FairValueGapStatus(str, Enum):
    ACTIVE = "ACTIVE"
    PARTIALLY_FILLED = "PARTIALLY_FILLED"
    FILLED = "FILLED"


class FairValueGap(BaseModel):
    """Three-candle price imbalance and its subsequent mitigation state."""
    direction: FvgDirection
    lower_price: Decimal
    upper_price: Decimal
    gap_size: Decimal
    first_candle_time: datetime
    formation_time: datetime
    mitigation_time: datetime | None = None
    status: FairValueGapStatus = FairValueGapStatus.ACTIVE


class LiquidityZoneType(str, Enum):
    EQUAL_HIGHS = "EQUAL_HIGHS"
    EQUAL_LOWS = "EQUAL_LOWS"


class LiquidityZone(BaseModel):
    """Cluster of confirmed swing points at approximately the same price."""
    zone_type: LiquidityZoneType
    level_price: Decimal
    zone_low: Decimal
    zone_high: Decimal
    tolerance: Decimal
    touch_count: int
    first_seen_at: datetime
    last_seen_at: datetime


class SrLevelType(str, Enum):
    SUPPORT    = "SUPPORT"
    RESISTANCE = "RESISTANCE"


class SupportResistanceLevel(BaseModel):
    level_type:    SrLevelType
    price_zone_low:  Decimal
    price_zone_high: Decimal
    touch_count:   int
    first_seen_at: datetime
    last_seen_at:  datetime


class TrendDirection(str, Enum):
    BULLISH  = "BULLISH"
    BEARISH  = "BEARISH"
    SIDEWAYS = "SIDEWAYS"


class TrendStrength(str, Enum):
    STRONG   = "STRONG"
    MODERATE = "MODERATE"
    WEAK     = "WEAK"


class VolatilityRegime(str, Enum):
    HIGH   = "HIGH"
    MEDIUM = "MEDIUM"
    LOW    = "LOW"


class MarketClassification(BaseModel):
    open_time:         datetime
    trend_direction:   TrendDirection
    trend_strength:    TrendStrength
    volatility_regime: VolatilityRegime
    adx_value:         Decimal | None = None
    atr_value:         Decimal | None = None
    atr_percent:       Decimal | None = None  # ATR / close * 100


# ── Full analysis response ────────────────────────────────────────────────────

class AnalysisResponse(BaseModel):
    symbol:          str
    timeframe:       str
    bars_analysed:   int
    indicators:      List[IndicatorPoint]
    swing_points:    List[SwingPoint]
    structure_events: List[MarketStructureEvent] = Field(default=[])
    fvg_zones: List[FairValueGap] = Field(default_factory=list)
    liquidity_zones: List[LiquidityZone] = Field(default_factory=list)
    sr_levels:       List[SupportResistanceLevel]
    classifications: List[MarketClassification]

    # Data-quality notes
    insufficient_data_warnings: List[str] = Field(default=[])

"""Pydantic models for candle (OHLCV) data."""
from __future__ import annotations

from datetime import datetime
from decimal import Decimal

from pydantic import BaseModel, field_validator, model_validator


class CandleData(BaseModel):
    open_time: datetime  # always UTC
    open: Decimal
    high: Decimal
    low: Decimal
    close: Decimal
    tick_volume: int = 0
    real_volume: int | None = None
    spread: int | None = None

    @field_validator("open", "high", "low", "close")
    @classmethod
    def prices_must_be_positive(cls, v: Decimal) -> Decimal:
        if v <= 0:
            raise ValueError("Price must be positive.")
        return v

    @model_validator(mode="after")
    def ohlc_relationships(self) -> "CandleData":
        if self.high < self.low:
            raise ValueError("high must be >= low.")
        if self.high < self.open:
            raise ValueError("high must be >= open.")
        if self.high < self.close:
            raise ValueError("high must be >= close.")
        if self.low > self.open:
            raise ValueError("low must be <= open.")
        if self.low > self.close:
            raise ValueError("low must be <= close.")
        return self


class TickData(BaseModel):
    time: datetime  # UTC
    bid: Decimal
    ask: Decimal
    last: Decimal | None = None
    spread_points: int | None = None

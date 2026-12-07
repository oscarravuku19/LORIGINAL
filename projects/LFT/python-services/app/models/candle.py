"""Pydantic models for candle (OHLCV) and tick data.

Timestamp contract (S2): see app/mt5/server_time.py.
  * server_time_raw / time_msc  - MT5 raw broker server wall-clock values, unchanged (authoritative).
  * open_time / time            - LEGACY encoding of the same wall clock with a "Z" offset. NOT true UTC.
  * time_basis                  - always "BROKER_SERVER_WALL_CLOCK".
True UTC is produced by the Java BrokerTimeConverter (S4), not by this service.
"""
from __future__ import annotations

from datetime import datetime
from decimal import Decimal

from pydantic import BaseModel, Field, field_validator, model_validator

from app.mt5.server_time import TIME_BASIS


class CandleData(BaseModel):
    open_time: datetime = Field(description="LEGACY: raw server wall clock rendered with 'Z'. Not true UTC.")
    open: Decimal
    high: Decimal
    low: Decimal
    close: Decimal
    tick_volume: int = 0
    real_volume: int | None = None
    spread: int | None = None
    server_time_raw: int | None = Field(default=None, description="MT5 bar `time`: raw server wall-clock seconds.")
    time_basis: str = TIME_BASIS
    is_current_bar: bool | None = Field(
        default=None, description="True if this is MT5's current bar, which may still be forming. Never persist it as final."
    )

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
    time: datetime = Field(description="LEGACY: raw server wall clock (seconds) rendered with 'Z'. Not true UTC.")
    bid: Decimal
    ask: Decimal
    last: Decimal | None = None
    spread_points: int | None = None  # (ask - bid) in MT5 points, from rounded prices
    digits: int | None = None  # MT5 symbol digits used for rounding; None if unavailable
    time_msc: int | None = Field(default=None, description="MT5 tick `time_msc`: raw server wall-clock milliseconds.")
    server_time_raw: int | None = Field(default=None, description="MT5 tick `time`: raw server wall-clock seconds.")
    time_basis: str = TIME_BASIS

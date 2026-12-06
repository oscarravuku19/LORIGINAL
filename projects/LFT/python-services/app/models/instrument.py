"""Pydantic models for instrument data."""
from __future__ import annotations

from decimal import Decimal

from pydantic import BaseModel, Field


class InstrumentInfo(BaseModel):
    symbol: str
    description: str
    currency_base: str
    currency_profit: str
    digits: int
    volume_min: Decimal | None = None
    volume_max: Decimal | None = None
    volume_step: Decimal | None = None
    trade_contract_size: Decimal | None = None

"""Broker account / symbol spec / position / deal response models (READ-ONLY).

All times are RAW broker server wall clock (see app/mt5/server_time.py). Decimals serialise as strings.
"""
from __future__ import annotations

from decimal import Decimal

from pydantic import BaseModel


class AccountResponse(BaseModel):
    login: int | None = None
    server: str | None = None
    company: str | None = None
    currency: str | None = None
    balance: Decimal | None = None
    equity: Decimal | None = None
    margin: Decimal | None = None
    margin_free: Decimal | None = None
    margin_level: Decimal | None = None
    leverage: int | None = None
    trade_mode: str | None = None  # DEMO | CONTEST | REAL
    trade_allowed: bool | None = None
    trade_expert: bool | None = None


class SymbolSpecResponse(BaseModel):
    symbol: str
    digits: int | None = None
    point: Decimal | None = None
    trade_tick_size: Decimal | None = None
    trade_tick_value: Decimal | None = None
    trade_tick_value_profit: Decimal | None = None
    trade_tick_value_loss: Decimal | None = None
    trade_contract_size: Decimal | None = None
    volume_min: Decimal | None = None
    volume_max: Decimal | None = None
    volume_step: Decimal | None = None
    currency_base: str | None = None
    currency_profit: str | None = None
    currency_margin: str | None = None
    stops_level: int | None = None
    freeze_level: int | None = None
    spread_points: int | None = None
    trade_mode: str | None = None  # DISABLED|LONGONLY|SHORTONLY|CLOSEONLY|FULL
    filling_mode: str | None = None  # human-readable flags: FOK, IOC, FOK|IOC or NONE
    filling_mode_flags: int | None = None  # raw MT5 SYMBOL_FILLING_MODE bit flags for typed Java clients
    bid: Decimal | None = None
    ask: Decimal | None = None
    tick_time_msc: int | None = None


class PositionResponse(BaseModel):
    ticket: int
    identifier: int | None = None
    symbol: str | None = None
    type: str | None = None  # BUY | SELL
    volume: Decimal | None = None
    price_open: Decimal | None = None
    sl: Decimal | None = None  # null when not set (MT5 reports 0)
    tp: Decimal | None = None
    price_current: Decimal | None = None
    profit: Decimal | None = None
    swap: Decimal | None = None
    time_raw: int | None = None
    time_msc: int | None = None
    magic: int | None = None
    comment: str | None = None


class DealResponse(BaseModel):
    ticket: int
    order: int | None = None
    position_id: int | None = None
    symbol: str | None = None
    type: str | None = None
    entry: str | None = None  # IN | OUT | INOUT | OUT_BY
    volume: Decimal | None = None
    price: Decimal | None = None
    profit: Decimal | None = None
    commission: Decimal | None = None
    swap: Decimal | None = None
    fee: Decimal | None = None
    time_raw: int | None = None
    time_msc: int | None = None
    magic: int | None = None
    comment: str | None = None

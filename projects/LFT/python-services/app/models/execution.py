"""Execution request/response models (restricted endpoints)."""
from __future__ import annotations

from decimal import Decimal
from typing import Any, Literal

from pydantic import BaseModel, Field


class OrderRequest(BaseModel):
    client_order_id: str = Field(pattern=r"^[A-Za-z0-9-]{8,24}$")
    symbol: str = Field(min_length=1, max_length=32)
    side: Literal["BUY", "SELL"]
    volume: Decimal = Field(gt=0)
    sl: Decimal = Field(gt=0)
    tp: Decimal = Field(gt=0)
    deviation_points: int = Field(default=10, ge=0, le=1000)
    magic: int = Field(ge=0, le=2_147_483_647)
    expected_price: Decimal | None = Field(default=None, gt=0)


class ExecutionStatusResponse(BaseModel):
    enabled: bool
    token_configured: bool
    allowed_accounts: list[str]
    account_login: int | None = None
    server: str | None = None
    trade_mode: str | None = None
    kill_file_present: bool
    allowed: bool
    reasons: list[str]


class OrderCheckResponse(BaseModel):
    client_order_id: str
    ok: bool
    retcode: int | None = None
    retcode_name: str | None = None
    comment: str | None = None
    margin: Decimal | None = None
    margin_free: Decimal | None = None
    balance: Decimal | None = None
    equity: Decimal | None = None
    request: dict[str, Any] | None = None


class ExecutionResult(BaseModel):
    client_order_id: str
    status: Literal["FILLED", "PARTIAL", "REJECTED", "UNCERTAIN", "DUPLICATE", "NOT_FOUND", "BLOCKED"]
    retcode: int | None = None
    retcode_name: str | None = None
    broker_comment: str | None = None
    order: int | None = None
    deal: int | None = None
    position_ticket: int | None = None
    volume_requested: Decimal | None = None
    volume_filled: Decimal | None = None
    price: Decimal | None = None
    sl_on_position: Decimal | None = None
    tp_on_position: Decimal | None = None
    protection_verified: bool = False
    server_time_raw: int | None = None
    details: list[str] = Field(default_factory=list)

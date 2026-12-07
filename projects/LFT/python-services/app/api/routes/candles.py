"""Candle (OHLCV) data endpoints — READ-ONLY."""
from __future__ import annotations

from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, status

from app.api.dependencies import get_candle_service
from app.config.settings import settings
from app.models.candle import CandleData
from app.mt5.server_time import AmbiguousDatetimeError
from app.mt5.timeframes import VALID_TIMEFRAMES
from app.services.candle_service import CandleService

router = APIRouter(prefix="/candles", tags=["candles"])


@router.get("/{symbol}", response_model=list[CandleData])
def get_candles(
    symbol: str,
    timeframe: Annotated[str, Query(description=f"Timeframe. Valid: {sorted(VALID_TIMEFRAMES)}")],
    from_dt: Annotated[datetime | None, Query(alias="from", description="LEGACY. Must include an offset. Compared with raw server time.")] = None,
    to_dt: Annotated[datetime | None, Query(alias="to", description="LEGACY. Must include an offset. Inclusive.")] = None,
    server_from: Annotated[int | None, Query(description="Raw broker server time (seconds), inclusive start.")] = None,
    server_to: Annotated[int | None, Query(description="Raw broker server time (seconds), EXCLUSIVE end.")] = None,
    limit: Annotated[int, Query(ge=1, le=settings.candle_max_limit)] = settings.candle_default_limit,
    service: CandleService = Depends(get_candle_service),
) -> list[CandleData]:
    """
    Return OHLCV candles in ascending raw server-time order. Times are broker server wall clock;
    see `server_time_raw` (authoritative) and `time_basis`. `open_time` is a legacy encoding, not UTC.

    - `server_from` [+ `server_to`]: half-open raw window, first `limit` bars (forward).
    - `from` + `to` (legacy): inclusive window. `from` only (legacy): first `limit` bars at or after `from`.
    - none: the most recent `limit` bars. `is_current_bar` marks MT5's (possibly forming) current bar.
    - Datetimes without an offset are rejected (400): MT5 would apply the PC's local time zone.
    """
    tf = timeframe.upper()
    if tf not in VALID_TIMEFRAMES:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Invalid timeframe: {timeframe!r}. Valid: {sorted(VALID_TIMEFRAMES)}",
        )
    try:
        return service.get_candles(symbol, tf, from_dt, to_dt, limit, server_from=server_from, server_to=server_to)
    except (AmbiguousDatetimeError, ValueError) as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

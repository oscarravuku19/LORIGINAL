"""Candle (OHLCV) data endpoints — READ-ONLY."""
from __future__ import annotations

from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, status

from app.api.dependencies import get_candle_service
from app.config.settings import settings
from app.models.candle import CandleData
from app.mt5.timeframes import VALID_TIMEFRAMES
from app.services.candle_service import CandleService

router = APIRouter(prefix="/candles", tags=["candles"])


@router.get("/{symbol}", response_model=list[CandleData])
def get_candles(
    symbol: str,
    timeframe: Annotated[str, Query(description=f"Timeframe. Valid: {sorted(VALID_TIMEFRAMES)}")],
    from_dt: Annotated[datetime | None, Query(alias="from")] = None,
    to_dt: Annotated[datetime | None, Query(alias="to")] = None,
    limit: Annotated[int, Query(ge=1, le=settings.candle_max_limit)] = settings.candle_default_limit,
    service: CandleService = Depends(get_candle_service),
) -> list[CandleData]:
    """
    Return OHLCV candles for a broker symbol and timeframe.

    - ``from`` and ``to`` accept ISO-8601 UTC timestamps.
    - If ``from`` is omitted, returns the most recent ``limit`` candles.
    - Maximum ``limit``: configured via ``candle_max_limit`` (default 5000).
    """
    tf = timeframe.upper()
    if tf not in VALID_TIMEFRAMES:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Invalid timeframe: {timeframe!r}. Valid: {sorted(VALID_TIMEFRAMES)}",
        )

    return service.get_candles(symbol, tf, from_dt, to_dt, limit)

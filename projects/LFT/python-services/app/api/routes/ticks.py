"""Live tick data endpoint — READ-ONLY."""
from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, status

from app.api.dependencies import get_candle_service
from app.models.candle import TickData
from app.services.candle_service import CandleService

router = APIRouter(prefix="/ticks", tags=["ticks"])


@router.get("/{symbol}", response_model=TickData)
def get_tick(
    symbol: str,
    service: CandleService = Depends(get_candle_service),
) -> TickData:
    """Return the most recent bid/ask tick for a broker symbol."""
    tick = service.get_latest_tick(symbol)
    if tick is None:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=f"Tick data unavailable for {symbol}. Check MT5 connection.",
        )
    return tick

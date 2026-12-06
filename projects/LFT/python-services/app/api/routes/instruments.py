"""Instrument discovery endpoints."""
from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, status

from app.api.dependencies import get_instrument_service
from app.models.instrument import InstrumentInfo
from app.services.instrument_service import InstrumentService

router = APIRouter(prefix="/instruments", tags=["instruments"])


@router.get("", response_model=list[InstrumentInfo])
def list_instruments(
    service: InstrumentService = Depends(get_instrument_service),
) -> list[InstrumentInfo]:
    """Return all available broker symbols from the MT5 terminal."""
    return service.get_all_symbols()


@router.get("/{symbol}", response_model=InstrumentInfo)
def get_instrument(
    symbol: str,
    service: InstrumentService = Depends(get_instrument_service),
) -> InstrumentInfo:
    """Return metadata for a specific broker symbol."""
    info = service.get_symbol(symbol)
    if info is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"Symbol not found: {symbol}",
        )
    return info

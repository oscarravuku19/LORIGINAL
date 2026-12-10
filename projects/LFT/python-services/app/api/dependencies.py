"""
FastAPI dependency injectors.

Provides singleton service instances to route handlers.
"""
from __future__ import annotations

from functools import lru_cache

from app.config.settings import settings
from app.mt5.connection import Mt5ConnectionManager
from app.services.candle_service import CandleService
from app.services.instrument_service import InstrumentService
from app.services.historical_tick_spread_store import HistoricalTickSpreadStore


@lru_cache(maxsize=1)
def get_connection_manager() -> Mt5ConnectionManager:
    return Mt5ConnectionManager(
        login=settings.mt5_login,
        password=settings.mt5_password,
        server=settings.mt5_server,
    )


@lru_cache(maxsize=1)
def get_instrument_service() -> InstrumentService:
    return InstrumentService(get_connection_manager())


@lru_cache(maxsize=1)
def get_candle_service() -> CandleService:
    return CandleService(get_connection_manager())


@lru_cache(maxsize=1)
def get_historical_tick_spread_store() -> HistoricalTickSpreadStore:
    return HistoricalTickSpreadStore()

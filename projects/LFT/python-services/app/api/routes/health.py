"""Health and MT5 status endpoints."""
from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.dependencies import get_connection_manager, get_historical_tick_spread_store
from app.mt5.connection import Mt5ConnectionManager, Mt5ConnectionStatus
from app.services.historical_tick_spread_store import HistoricalTickSpreadStore, aggregate_tick_spreads
from app.mt5.timeframes import get_mt5_timeframe

router = APIRouter()


@router.get("/health")
def health_check() -> dict:
    return {"status": "ok", "service": "lft-market-data"}


@router.get("/mt5/status", response_model=Mt5ConnectionStatus)
def mt5_status(
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
) -> Mt5ConnectionStatus:
    """
    Return the current MT5 connection status.
    Does NOT expose account passwords or credentials.
    """
    return connection.get_status()


@router.get("/mt5/diagnostics/ticks")
def mt5_historical_ticks_diagnostics(
    symbol: str,
    server_from: int,
    server_to: int,
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
) -> dict:
    """
    Summarize raw MT5 historical bid/ask ticks in [server_from, server_to).
    Read-only; maximum window is seven days and no reconnect/trading occurs.
    """
    from fastapi import HTTPException, status
    try:
        return connection.get_historical_ticks_diagnostics(
            symbol=symbol,
            server_from=server_from,
            server_to=server_to,
        )
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc)) from exc


@router.get("/mt5/diagnostics/rates")
def mt5_historical_rates_diagnostics(
    symbol: str,
    timeframe: str = "H1",
    server_from: int = 0,
    server_to: int = 0,
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
) -> dict:
    """
    Summarize raw MT5 historical rates in [server_from, server_to).
    Read-only: no reconnect and no trading operations.
    """
    from fastapi import HTTPException, status
    try:
        return connection.get_historical_rates_diagnostics(
            symbol=symbol,
            timeframe=timeframe,
            server_from=server_from,
            server_to=server_to,
        )
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc)) from exc


@router.get("/mt5/diagnostics/server-time")
def mt5_server_time_diagnostics(
    symbol: str,
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
) -> dict:
    """Compare one live tick with UTC; diagnostic only, no conversion or trading."""
    from fastapi import HTTPException, status
    try:
        return connection.get_server_time_diagnostics(symbol)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc)) from exc


@router.get("/mt5/diagnostics")
def mt5_diagnostics(
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
) -> dict:
    """
    Read raw account/terminal metadata from the already-initialized MT5
    connection. Does not reconnect, expose credentials, or execute trades.
    """
    try:
        return connection.get_diagnostics()
    except RuntimeError as exc:
        from fastapi import HTTPException, status
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail=str(exc),
        ) from exc



@router.post("/mt5/historical-spreads/import")
def import_historical_tick_spreads(
    symbol: str,
    timeframe: str,
    server_from: int,
    server_to: int,
    connection: Mt5ConnectionManager = Depends(get_connection_manager),
    store: HistoricalTickSpreadStore = Depends(get_historical_tick_spread_store),
) -> dict:
    """
    Import up to seven days of historical bid/ask ticks and persist per-bar spread statistics.
    Raw ticks are processed in memory only; no trading or order execution occurs.
    """
    from fastapi import HTTPException, status
    try:
        tf = timeframe.upper()
        get_mt5_timeframe(tf)
        raw = connection.get_historical_ticks_for_spread_import(
            symbol=symbol, server_from=server_from, server_to=server_to,
        )
        bars = aggregate_tick_spreads(
            raw["ticks"], symbol, tf, raw["point_size"], raw["digits"],
        )
        stored = store.upsert_bars(bars)
        return {
            "source": "MT5.copy_ticks_range",
            "read_only": True,
            "raw_ticks_persisted": False,
            "symbol": symbol,
            "timeframe": tf,
            "server_from": server_from,
            "server_to_exclusive": server_to,
            "raw_record_count": raw["raw_record_count"],
            "in_window_tick_count": raw["in_window_tick_count"],
            "valid_quote_count": raw["valid_quote_count"],
            "missing_or_nonpositive_quote_count": raw["missing_or_nonpositive_quote_count"],
            "crossed_quote_count": raw["crossed_quote_count"],
            "zero_spread_count": raw["zero_spread_count"],
            "bars_aggregated": len(bars),
            "bars_stored": stored,
            "store": "SQLite",
        }
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(exc)) from exc
    except RuntimeError as exc:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc)) from exc


@router.get("/mt5/historical-spreads")
def get_stored_historical_tick_spreads(
    symbol: str,
    timeframe: str,
    server_from: int,
    server_to: int,
    store: HistoricalTickSpreadStore = Depends(get_historical_tick_spread_store),
) -> list[dict]:
    """Read persisted per-bar tick spread statistics; never contacts MT5."""
    from fastapi import HTTPException, status
    try:
        get_mt5_timeframe(timeframe.upper())
        return store.get_bars(symbol, timeframe, server_from, server_to)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(exc)) from exc

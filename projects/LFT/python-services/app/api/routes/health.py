"""Health and MT5 status endpoints."""
from __future__ import annotations

from fastapi import APIRouter, Depends

from app.api.dependencies import get_connection_manager
from app.mt5.connection import Mt5ConnectionManager, Mt5ConnectionStatus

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

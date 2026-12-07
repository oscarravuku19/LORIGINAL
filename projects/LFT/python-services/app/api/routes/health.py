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

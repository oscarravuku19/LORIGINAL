"""Broker account, symbol spec, positions and deal history endpoints — READ-ONLY."""
from __future__ import annotations

from functools import lru_cache
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, status

from app.api.dependencies import get_connection_manager
from app.models.account import AccountResponse, DealResponse, PositionResponse, SymbolSpecResponse
from app.services.account_service import AccountService, Mt5Unavailable, UnknownSymbol

router = APIRouter(tags=["account"])


@lru_cache(maxsize=1)
def get_account_service() -> AccountService:
    return AccountService(get_connection_manager())


def _unavailable(exc: Exception) -> HTTPException:
    return HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc))


@router.get("/account", response_model=AccountResponse)
def get_account(service: AccountService = Depends(get_account_service)) -> AccountResponse:
    try:
        return service.get_account()
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc


@router.get("/symbols/{symbol}/spec", response_model=SymbolSpecResponse)
def get_symbol_spec(symbol: str, service: AccountService = Depends(get_account_service)) -> SymbolSpecResponse:
    try:
        return service.get_symbol_spec(symbol)
    except UnknownSymbol as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=f"Unknown symbol: {symbol!r}") from exc
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc


@router.get("/positions", response_model=list[PositionResponse])
def get_positions(service: AccountService = Depends(get_account_service)) -> list[PositionResponse]:
    try:
        return service.get_positions()
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc


@router.get("/history/deals", response_model=list[DealResponse])
def get_deals(
    server_from: Annotated[int, Query(description="Raw broker server time (seconds), inclusive start.")],
    server_to: Annotated[int, Query(description="Raw broker server time (seconds), EXCLUSIVE end.")],
    service: AccountService = Depends(get_account_service),
) -> list[DealResponse]:
    try:
        return service.get_deals(server_from, server_to)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc

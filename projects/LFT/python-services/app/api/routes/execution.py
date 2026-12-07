"""Restricted DEMO execution endpoints. Every POST is guarded; see app/services/execution_service.py."""
from __future__ import annotations

from functools import lru_cache
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException, Path, status

from app.api.dependencies import get_connection_manager
from app.models.execution import ExecutionResult, ExecutionStatusResponse, OrderCheckResponse, OrderRequest
from app.services.account_service import Mt5Unavailable
from app.services.execution_service import ExecutionForbidden, ExecutionService

router = APIRouter(prefix="/execution", tags=["execution"])

TokenHeader = Annotated[str | None, Header(alias="X-LFT-Execution-Token")]


@lru_cache(maxsize=1)
def get_execution_service() -> ExecutionService:
    return ExecutionService(get_connection_manager())


def _forbidden(exc: ExecutionForbidden) -> HTTPException:
    return HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail={"reasons": exc.reasons})


def _unavailable(exc: Exception) -> HTTPException:
    return HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=str(exc))


@router.get("/status", response_model=ExecutionStatusResponse)
def execution_status(service: ExecutionService = Depends(get_execution_service)) -> ExecutionStatusResponse:
    return service.get_status()


@router.post("/order-check", response_model=OrderCheckResponse)
def order_check(
    body: OrderRequest,
    x_lft_execution_token: TokenHeader = None,
    service: ExecutionService = Depends(get_execution_service),
) -> OrderCheckResponse:
    try:
        return service.order_check(body, x_lft_execution_token)
    except ExecutionForbidden as exc:
        raise _forbidden(exc) from exc
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc


@router.post("/orders", response_model=ExecutionResult)
def place_order(
    body: OrderRequest,
    x_lft_execution_token: TokenHeader = None,
    service: ExecutionService = Depends(get_execution_service),
) -> ExecutionResult:
    try:
        return service.execute(body, x_lft_execution_token)
    except ExecutionForbidden as exc:
        raise _forbidden(exc) from exc
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc


@router.get("/orders/{client_order_id}", response_model=ExecutionResult)
def lookup_order(
    client_order_id: Annotated[str, Path(pattern=r"^[A-Za-z0-9-]{8,24}$")],
    service: ExecutionService = Depends(get_execution_service),
) -> ExecutionResult:
    """Read-only lookup. Never places an order."""
    try:
        return service.lookup(client_order_id)
    except Mt5Unavailable as exc:
        raise _unavailable(exc) from exc

"""
Market analysis endpoint — POST /analysis/compute

Accepts an OHLCV series and returns indicators, swing points,
support/resistance levels and market classifications.

READ-ONLY. No execution, no order placement.
"""
from __future__ import annotations

from fastapi import APIRouter, HTTPException, status

from app.models.analysis import AnalysisRequest, AnalysisResponse
from app.services.analysis_service import analyse

router = APIRouter(prefix="/analysis", tags=["analysis"])


@router.post("/compute", response_model=AnalysisResponse)
def compute_analysis(request: AnalysisRequest) -> AnalysisResponse:
    """
    Compute technical indicators and market structure for the provided OHLCV bars.

    bars must be in chronological order (oldest first).
    Returns all configured indicator values, swing points, support/resistance
    levels and per-bar market classifications. Insufficient-data warnings are
    included in the response rather than causing an error.
    """
    if not request.bars:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="bars array must not be empty.",
        )

    import logging
    logging.getLogger(__name__).warning(
        "Analysis endpoint invoked: symbol=%s timeframe=%s bars=%d",
        request.symbol, request.timeframe, len(request.bars),
    )
    return analyse(request)

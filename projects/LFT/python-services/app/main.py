"""
LFT Market Data Service — entry point.

READ-ONLY service. No order execution, no position modification.
Provides historical candle data, instrument metadata and MT5 status
to the Java backend.
"""
from __future__ import annotations

import logging

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.api.dependencies import get_connection_manager
from app.api.routes import candles, health, instruments, ticks, analysis
from app.config.logging_config import configure_logging
from app.config.settings import settings

configure_logging()
logger = logging.getLogger(__name__)


def create_app() -> FastAPI:
    app = FastAPI(
        title="LFT Market Data Service",
        description=(
            "READ-ONLY market data service for LORiginal Forex Trader. "
            "Provides MT5 instrument metadata and historical OHLCV candles. "
            "No order execution is implemented or permitted."
        ),
        version="0.1.0",
        docs_url="/docs",
        redoc_url="/redoc",
    )

    # CORS: only allow requests from the Java backend (localhost by default).
    # Do not expose this service publicly.
    app.add_middleware(
        CORSMiddleware,
        allow_origins=["http://localhost:8080", "http://127.0.0.1:8080"],
        allow_methods=["GET"],
        allow_headers=["*"],
    )

    # Routers
    app.include_router(health.router)
    app.include_router(instruments.router)
    app.include_router(candles.router)
    app.include_router(ticks.router)
    app.include_router(analysis.router)

    @app.on_event("startup")
    async def startup() -> None:
        logger.info("LFT Market Data Service starting on %s:%d",
                    settings.lft_mds_host, settings.lft_mds_port)
        # Attempt MT5 connection at startup. Failure is non-fatal.
        cm = get_connection_manager()
        status = cm.get_status()
        if status.connected:
            logger.info("MT5 connected. Server: %s", status.server)
        else:
            logger.warning("MT5 not connected at startup: %s", status.message)

    @app.on_event("shutdown")
    async def shutdown() -> None:
        cm = get_connection_manager()
        cm.shutdown()
        logger.info("LFT Market Data Service stopped.")

    return app


app = create_app()

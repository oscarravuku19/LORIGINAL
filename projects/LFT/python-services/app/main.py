"""
LFT Market Data Service — entry point.

Provides market data and a separately guarded DEMO-only execution API.
Order execution remains disabled unless explicit environment safeguards are configured.
"""
from __future__ import annotations

import logging
from pathlib import Path

from dotenv import load_dotenv

# Populate os.environ because execution guards read their switches and shared token
# directly at request time. The same .env file is imported by Spring Boot.
load_dotenv(Path(__file__).resolve().parents[1] / ".env")

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.api.dependencies import get_connection_manager
from app.api.routes import candles, health, instruments, ticks, analysis, account, execution
from app.config.logging_config import configure_logging
from app.config.settings import settings

configure_logging()
logger = logging.getLogger(__name__)


def create_app() -> FastAPI:
    app = FastAPI(
        title="LFT Market Data and DEMO Execution Service",
        description=(
            "Market data service for LORiginal Forex Trader, with a separately guarded "
            "DEMO-only order execution API. Execution is disabled by default."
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
    app.include_router(account.router)
    app.include_router(execution.router)

    @app.on_event("startup")
    async def startup() -> None:
        logger.info("LFT Market Data Service starting on %s:%d",
                    settings.lft_mds_host, settings.lft_mds_port)
        # Attempt MT5 connection at startup. Failure is non-fatal.
        cm = get_connection_manager()
        status = cm.get_status()
        if status.connected:
            logger.info("MT5 connected. Server: %s", status.server)
            _subscribe_market_watch()
        else:
            logger.warning("MT5 not connected at startup: %s", status.message)

    @app.on_event("shutdown")
    async def shutdown() -> None:
        cm = get_connection_manager()
        cm.shutdown()
        logger.info("LFT Market Data Service stopped.")

    return app


#: Symbols kept in MT5 Market Watch so the terminal keeps their history current. MT5 only updates history
#: continuously for selected symbols; others return cached (stale) bars until a request triggers a sync
#: (observed 2026-12-07 for USDCHF, USDCAD, AUDUSD). Override with LFT_MARKET_WATCH_SYMBOLS (comma list).
DEFAULT_MARKET_WATCH = "EURUSD,GBPUSD,USDJPY,USDCHF,USDCAD,AUDUSD,NZDUSD,XAUUSD"


def _subscribe_market_watch() -> None:
    """Read-only: mt5.symbol_select(symbol, True) for each configured symbol. Never trades."""
    import os
    try:
        import MetaTrader5 as mt5
    except ImportError:
        return
    for sym in [s.strip() for s in os.environ.get("LFT_MARKET_WATCH_SYMBOLS", DEFAULT_MARKET_WATCH).split(",") if s.strip()]:
        try:
            ok = mt5.symbol_select(sym, True)
            logger.info("Market Watch subscribe %s: %s", sym, "ok" if ok else f"failed {mt5.last_error()}")
        except Exception as exc:  # non-fatal
            logger.warning("Market Watch subscribe %s raised %s", sym, exc)


app = create_app()

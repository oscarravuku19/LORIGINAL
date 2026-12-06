"""Structured logging configuration."""
from __future__ import annotations

import logging
import sys

from app.config.settings import settings


def configure_logging() -> None:
    level = getattr(logging, settings.lft_log_level.upper(), logging.INFO)
    logging.basicConfig(
        level=level,
        format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
        handlers=[logging.StreamHandler(sys.stdout)],
    )

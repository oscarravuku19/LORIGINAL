"""
Application settings loaded from environment variables.
Never hardcode secrets or credentials here.
"""
from __future__ import annotations

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore",
    )

    # Service bind
    lft_mds_host: str = "127.0.0.1"
    lft_mds_port: int = 8000

    # Logging
    lft_log_level: str = "INFO"

    # MT5 credentials (optional — leave unset to use the already-logged-in terminal)
    # These are NEVER logged or returned in API responses.
    mt5_login: int | None = None
    mt5_password: str | None = None
    mt5_server: str | None = None

    # Candle fetch defaults
    candle_default_limit: int = 500
    candle_max_limit: int = 5000


settings = Settings()

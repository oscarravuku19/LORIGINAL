"""
MT5 timeframe constants and label mapping.

IMPORTANT: MT5 attribute constants (TIMEFRAME_H1 etc.) are only valid after
mt5.initialize() has been called. This module uses hardcoded integer values
that match the MT5 API exactly, so the mapping is safe to use at import time
and after re-initialisation.

MT5 timeframe integer constants (from MT5 source / documentation):
  M1  = 1,  M2 = 2,  M3 = 3,  M4 = 4,  M5 = 5,  M6 = 6,  M10 = 10,
  M12 = 12, M15 = 15, M20 = 20, M30 = 30,
  H1  = 16385, H2 = 16386, H3 = 16387, H4 = 16388, H6 = 16390,
  H8  = 16392, H12 = 16396,
  D1  = 16408, W1 = 32769, MN1 = 49153
"""
from __future__ import annotations

# Hardcoded constants — do NOT read from mt5.TIMEFRAME_* at module level.
# Those attributes are only reliable after mt5.initialize().
MT5_TIMEFRAME_MAP: dict[str, int] = {
    "M1":  1,
    "M5":  5,
    "M15": 15,
    "M30": 30,
    "H1":  16385,
    "H4":  16388,
    "D1":  16408,
    "W1":  32769,
    "MN1": 49153,
}

VALID_TIMEFRAMES = set(MT5_TIMEFRAME_MAP.keys())


def get_mt5_timeframe(label: str) -> int:
    """Return the MT5 integer constant for a timeframe label."""
    upper = label.upper()
    if upper not in MT5_TIMEFRAME_MAP:
        raise ValueError(
            f"Unknown timeframe: {label!r}. Valid: {sorted(VALID_TIMEFRAMES)}"
        )
    return MT5_TIMEFRAME_MAP[upper]

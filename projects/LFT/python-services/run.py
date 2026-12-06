"""Run the LFT Market Data Service."""
import uvicorn
from app.config.settings import settings

if __name__ == "__main__":
    uvicorn.run(
        "app.main:app",
        host=settings.lft_mds_host,
        port=settings.lft_mds_port,
        reload=False,
        log_level=settings.lft_log_level.lower(),
    )

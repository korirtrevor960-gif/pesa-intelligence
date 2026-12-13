from fastapi import APIRouter, Depends, Response, status
from sqlalchemy import text
from sqlalchemy.orm import Session

from app import __version__
from app.db.session import get_db

router = APIRouter(tags=["health"])


@router.get("/health")
def health(response: Response, db: Session = Depends(get_db)) -> dict[str, str]:
    """Liveness plus database reachability. Never reveals error details."""
    try:
        db.execute(text("SELECT 1"))
        database = "ok"
    except Exception:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        database = "unavailable"
    return {
        "status": "ok" if database == "ok" else "degraded",
        "database": database,
        "version": __version__,
    }

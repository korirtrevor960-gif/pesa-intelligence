from fastapi import FastAPI

from app import __version__
from app.api.v1 import api_router


def create_app() -> FastAPI:
    app = FastAPI(
        title="M-Pesa Finance Intelligence API",
        version=__version__,
        openapi_url="/api/v1/openapi.json",
        docs_url="/api/v1/docs",
    )
    app.include_router(api_router, prefix="/api/v1")
    return app


app = create_app()

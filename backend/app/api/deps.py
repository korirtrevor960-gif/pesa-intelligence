import time
from dataclasses import dataclass

import jwt
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.security import decode_access_token
from app.db.session import get_db
from app.models import Device, User, now_ms
from app.services.audit import audit

bearer = HTTPBearer(auto_error=False)


def get_settings_dep(request: Request) -> Settings:
    return request.app.state.settings


def client_ip(request: Request, settings: Settings) -> str:
    if settings.trust_proxy:
        forwarded = request.headers.get("x-forwarded-for")
        if forwarded:
            return forwarded.split(",")[0].strip()[:64]
    return request.client.host if request.client else "unknown"


def rate_limited(kind: str):
    """Dependency factory: 'auth' routes get a much stricter limit than 'api' routes."""

    def dependency(request: Request) -> None:
        settings: Settings = request.app.state.settings
        limit = settings.auth_rate_limit_per_minute if kind == "auth" else settings.api_rate_limit_per_minute
        if not request.app.state.limiter.allow(f"{kind}:{client_ip(request, settings)}", limit):
            raise HTTPException(status.HTTP_429_TOO_MANY_REQUESTS, "Too many requests", headers={"Retry-After": "60"})

    return dependency


@dataclass
class AuthContext:
    user: User
    device: Device
    ip: str


def _unauthorized(detail: str = "Not authenticated") -> HTTPException:
    return HTTPException(status.HTTP_401_UNAUTHORIZED, detail, headers={"WWW-Authenticate": "Bearer"})


def current_auth(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    db: Session = Depends(get_db),
) -> AuthContext:
    settings: Settings = request.app.state.settings
    if credentials is None:
        raise _unauthorized()
    try:
        claims = decode_access_token(settings, credentials.credentials)
    except jwt.PyJWTError:
        raise _unauthorized("Invalid or expired token")

    user = db.get(User, claims["sub"])
    device = db.get(Device, claims["did"])
    # Device authorization: a revoked device stops working immediately, even with an unexpired token.
    if user is None or not user.is_active or device is None or device.user_id != user.id or device.revoked:
        raise _unauthorized("Invalid or expired token")

    now = now_ms()
    if device.last_seen_at is None or now - device.last_seen_at > 60_000:
        device.last_seen_at = now
        db.commit()
    return AuthContext(user=user, device=device, ip=client_ip(request, settings))


def record(db: Session, ctx: AuthContext, action: str, detail: str | None = None) -> None:
    audit(db, action, user_id=ctx.user.id, device_id=ctx.device.id, ip=ctx.ip, detail=detail)


__all__ = ["AuthContext", "current_auth", "rate_limited", "get_settings_dep", "client_ip", "record", "time"]

import uuid
from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from sqlalchemy import select, update
from sqlalchemy.orm import Session

from app.api.deps import client_ip, current_auth, get_settings_dep, rate_limited, AuthContext, record
from app.core.config import Settings
from app.core.security import (
    DUMMY_HASH, create_access_token, hash_password, hash_token, new_refresh_token, verify_password,
)
from app.db.session import get_db
from app.models import Device, RefreshToken, User, now_ms
from app.schemas.api import LoginIn, RefreshIn, RegisterIn, TokenOut
from app.services.audit import audit

router = APIRouter(prefix="/auth", tags=["auth"], dependencies=[Depends(rate_limited("auth"))])


def _issue(db: Session, settings: Settings, user: User, device: Device) -> TokenOut:
    access, ttl = create_access_token(settings, user.id, device.id)
    refresh = new_refresh_token()
    db.add(RefreshToken(
        id=str(uuid.uuid4()), user_id=user.id, device_id=device.id, token_hash=hash_token(refresh),
        expires_at=now_ms() + settings.refresh_token_days * 86_400_000,
    ))
    return TokenOut(access_token=access, refresh_token=refresh, expires_in=ttl, device_id=device.id)


@router.post("/register", status_code=status.HTTP_201_CREATED)
def register(body: RegisterIn, request: Request, db: Session = Depends(get_db),
             settings: Settings = Depends(get_settings_dep)) -> dict:
    ip = client_ip(request, settings)
    if not settings.allow_registration:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Registration is disabled on this server")
    if body.password.lower() == body.email:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Password must not be your email address")
    if db.scalar(select(User).where(User.email == body.email)) is not None:
        raise HTTPException(status.HTTP_409_CONFLICT, "An account with this email already exists")
    user = User(id=str(uuid.uuid4()), email=body.email, password_hash=hash_password(body.password))
    db.add(user)
    audit(db, "register", user_id=user.id, ip=ip)
    db.commit()
    return {"id": user.id, "email": user.email}


@router.post("/login", response_model=TokenOut)
def login(body: LoginIn, request: Request, db: Session = Depends(get_db),
          settings: Settings = Depends(get_settings_dep)) -> TokenOut:
    ip = client_ip(request, settings)
    user = db.scalar(select(User).where(User.email == body.email))
    # Always run one hash verification so timing does not reveal whether the email exists.
    password_ok = verify_password(user.password_hash if user else DUMMY_HASH, body.password)
    if user is None or not password_ok or not user.is_active:
        audit(db, "login_failed", user_id=user.id if user else None, ip=ip)
        db.commit()
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid email or password")

    device = db.scalar(select(Device).where(Device.user_id == user.id, Device.device_uid == body.device_id))
    if device is not None and device.revoked:
        audit(db, "login_revoked_device", user_id=user.id, device_id=device.id, ip=ip)
        db.commit()
        raise HTTPException(status.HTTP_403_FORBIDDEN, "This device has been revoked")
    if device is None:
        device = Device(id=str(uuid.uuid4()), user_id=user.id, device_uid=body.device_id,
                        name=body.device_name, platform=body.platform)
        db.add(device)
    else:
        device.name = body.device_name
    device.last_seen_at = now_ms()
    tokens = _issue(db, settings, user, device)
    audit(db, "login", user_id=user.id, device_id=device.id, ip=ip)
    db.commit()
    return tokens


@router.post("/refresh", response_model=TokenOut)
def refresh(body: RefreshIn, request: Request, db: Session = Depends(get_db),
            settings: Settings = Depends(get_settings_dep)) -> TokenOut:
    ip = client_ip(request, settings)
    row = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == hash_token(body.refresh_token)))
    if row is None:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid refresh token")
    if row.revoked:
        # A rotated token was presented again: assume theft and end every session on that device.
        db.execute(update(RefreshToken).where(RefreshToken.device_id == row.device_id).values(revoked=True))
        audit(db, "refresh_reuse_detected", user_id=row.user_id, device_id=row.device_id, ip=ip)
        db.commit()
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid refresh token")
    user = db.get(User, row.user_id)
    device = db.get(Device, row.device_id)
    if row.expires_at < now_ms() or user is None or not user.is_active or device is None or device.revoked:
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid refresh token")
    row.revoked = True
    tokens = _issue(db, settings, user, device)
    audit(db, "token_refresh", user_id=user.id, device_id=device.id, ip=ip)
    db.commit()
    return tokens


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
def logout(body: RefreshIn, request: Request, db: Session = Depends(get_db),
           settings: Settings = Depends(get_settings_dep)) -> Response:
    row = db.scalar(select(RefreshToken).where(RefreshToken.token_hash == hash_token(body.refresh_token)))
    if row is not None and not row.revoked:
        row.revoked = True
        audit(db, "logout", user_id=row.user_id, device_id=row.device_id, ip=client_ip(request, settings))
        db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


__all__ = ["router", "datetime", "current_auth", "AuthContext", "record"]

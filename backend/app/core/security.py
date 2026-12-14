import hashlib
import secrets
import time
import uuid

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

from app.core.config import Settings

_hasher = PasswordHasher()  # Argon2id with the library's recommended parameters

# Verified against when the user does not exist, so unknown-user and wrong-password take similar time.
DUMMY_HASH = _hasher.hash("not-a-real-password-for-timing-only")


def hash_password(password: str) -> str:
    return _hasher.hash(password)


def verify_password(password_hash: str, password: str) -> bool:
    try:
        return _hasher.verify(password_hash, password)
    except (VerifyMismatchError, VerificationError, InvalidHashError):
        return False


def create_access_token(settings: Settings, user_id: str, device_id: str, now: float | None = None) -> tuple[str, int]:
    issued = int(now if now is not None else time.time())
    ttl = settings.access_token_minutes * 60
    payload = {
        "iss": settings.jwt_issuer,
        "sub": user_id,
        "did": device_id,
        "typ": "access",
        "iat": issued,
        "exp": issued + ttl,
        "jti": uuid.uuid4().hex,
    }
    return jwt.encode(payload, settings.secret_key, algorithm="HS256"), ttl


def decode_access_token(settings: Settings, token: str) -> dict:
    """Raises jwt.PyJWTError for any invalid, expired or wrongly-typed token."""
    claims = jwt.decode(
        token,
        settings.secret_key,
        algorithms=["HS256"],
        issuer=settings.jwt_issuer,
        options={"require": ["exp", "sub", "did", "iss"]},
    )
    if claims.get("typ") != "access":
        raise jwt.InvalidTokenError("wrong token type")
    return claims


def new_refresh_token() -> str:
    return secrets.token_urlsafe(48)


def hash_token(token: str) -> str:
    """Refresh tokens are stored only as SHA-256 hashes."""
    return hashlib.sha256(token.encode()).hexdigest()

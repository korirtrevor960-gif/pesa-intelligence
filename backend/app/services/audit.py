from sqlalchemy.orm import Session

from app.models import AuditLog


def audit(
    db: Session,
    action: str,
    *,
    user_id: str | None = None,
    device_id: str | None = None,
    ip: str | None = None,
    detail: str | None = None,
) -> None:
    """Queues an audit entry; the caller commits. Never pass secrets or amounts as detail."""
    db.add(AuditLog(action=action, user_id=user_id, device_id=device_id, ip=ip, detail=(detail or "")[:300] or None))

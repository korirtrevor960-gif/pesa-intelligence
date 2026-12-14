import json
import time
import uuid
from urllib.parse import urlsplit

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, current_auth, rate_limited, record
from app.core.config import Settings
from app.db.session import get_db
from app.models import (
    AuditLog, BackupRow, BudgetRow, CategoryRuleRow, GoalRow, TransactionRow, WebhookDelivery, WebhookEndpoint, now_ms,
)
from app.schemas.api import (
    CATEGORY_IDS, BudgetPut, ContributionCreate, DeliveryBatchIn, GoalPut, RuleCreate, WebhookMeta,
)
from app.services.summaries import NAIROBI, summarise
from app.services.sync import (
    budget_to_dict, canonical_contributions, goal_to_dict, next_seq, rule_to_dict,
)
import hashlib

deps = [Depends(rate_limited("api"))]
NAMES = {
    "food": "Food and groceries", "transport": "Transport", "shopping": "Shopping", "education": "Education",
    "rent": "Rent and housing", "utilities": "Utilities", "entertainment": "Entertainment", "health": "Healthcare",
    "airtime": "Airtime and data", "business": "Business expenses", "family": "Family and friends",
    "savings": "Savings", "banking": "Banking", "other": "Other",
}

# ---------------- categories ----------------
categories = APIRouter(prefix="/categories", tags=["categories"], dependencies=deps)


@categories.get("")
def list_categories(ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    rules = db.scalars(select(CategoryRuleRow).where(CategoryRuleRow.user_id == ctx.user.id, CategoryRuleRow.deleted.is_(False))).all()
    return {"categories": [{"id": i, "name": NAMES[i]} for i in CATEGORY_IDS], "rules": [rule_to_dict(r) for r in rules]}


@categories.post("/rules", status_code=status.HTTP_201_CREATED)
def create_rule(body: RuleCreate, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    if body.category_id not in CATEGORY_IDS:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Unknown category")
    row = CategoryRuleRow(user_id=ctx.user.id, id=uuid.uuid4().hex, field=body.field, pattern=body.pattern,
                          category_id=body.category_id, version=1, server_seq=next_seq(db, ctx.user.id), updated_at=now_ms())
    db.add(row)
    db.commit()
    return rule_to_dict(row)


@categories.delete("/rules/{rule_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_rule(rule_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    row = db.get(CategoryRuleRow, (ctx.user.id, rule_id))
    if row is None or row.deleted:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Rule not found")
    row.deleted = True
    row.version += 1
    row.server_seq = next_seq(db, ctx.user.id)
    row.updated_at = now_ms()
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---------------- summaries ----------------
summaries = APIRouter(prefix="/summaries", tags=["summaries"], dependencies=deps)


@summaries.get("")
def get_summary(
    from_ms: int = Query(..., ge=0), to_ms: int = Query(..., ge=0),
    period: str = Query("none", pattern="^(none|day|week|month|year)$"),
    ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db),
) -> dict:
    """Income, spending, fees and category breakdown for [from_ms, to_ms), in Africa/Nairobi calendar buckets."""
    if to_ms <= from_ms:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "to_ms must be after from_ms")
    rows = db.scalars(select(TransactionRow).where(TransactionRow.user_id == ctx.user.id)).all()
    return summarise(list(rows), from_ms, to_ms, period)


# ---------------- budgets ----------------
budgets = APIRouter(prefix="/budgets", tags=["budgets"], dependencies=deps)


@budgets.get("")
def list_budgets(include_archived: bool = False, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    q = select(BudgetRow).where(BudgetRow.user_id == ctx.user.id)
    if not include_archived:
        q = q.where(BudgetRow.archived.is_(False))
    return {"budgets": [budget_to_dict(r) for r in db.scalars(q).all()]}


@budgets.put("/{budget_id}")
def put_budget(budget_id: str, body: BudgetPut, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    if body.category_id is not None and body.category_id not in CATEGORY_IDS:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Unknown category")
    row = db.get(BudgetRow, (ctx.user.id, budget_id))
    if row is None:
        row = BudgetRow(user_id=ctx.user.id, id=budget_id, category_id=body.category_id, period=body.period,
                        limit_cents=body.limit_cents, version=1, server_seq=next_seq(db, ctx.user.id), updated_at=now_ms())
        db.add(row)
    else:
        if body.expected_version is not None and body.expected_version != row.version:
            raise HTTPException(status.HTTP_409_CONFLICT, detail={"message": "Budget changed elsewhere", "current": budget_to_dict(row)})
        row.category_id, row.period, row.limit_cents, row.archived = body.category_id, body.period, body.limit_cents, False
        row.version += 1
        row.server_seq = next_seq(db, ctx.user.id)
        row.updated_at = now_ms()
    db.commit()
    return budget_to_dict(row)


@budgets.delete("/{budget_id}", status_code=status.HTTP_204_NO_CONTENT)
def archive_budget(budget_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    row = db.get(BudgetRow, (ctx.user.id, budget_id))
    if row is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Budget not found")
    row.archived = True
    row.version += 1
    row.server_seq = next_seq(db, ctx.user.id)
    row.updated_at = now_ms()
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---------------- savings goals ----------------
goals = APIRouter(prefix="/goals", tags=["goals"], dependencies=deps)


@goals.get("")
def list_goals(include_archived: bool = False, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    q = select(GoalRow).where(GoalRow.user_id == ctx.user.id)
    if not include_archived:
        q = q.where(GoalRow.archived.is_(False))
    return {"goals": [goal_to_dict(r) for r in db.scalars(q).all()]}


@goals.put("/{goal_id}")
def put_goal(goal_id: str, body: GoalPut, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    row = db.get(GoalRow, (ctx.user.id, goal_id))
    if row is None:
        row = GoalRow(user_id=ctx.user.id, id=goal_id, name=body.name, target_cents=body.target_cents,
                      start_epoch_day=body.start_epoch_day, target_epoch_day=body.target_epoch_day,
                      version=1, server_seq=next_seq(db, ctx.user.id), updated_at=now_ms())
        db.add(row)
    else:
        if body.expected_version is not None and body.expected_version != row.version:
            raise HTTPException(status.HTTP_409_CONFLICT, detail={"message": "Goal changed elsewhere", "current": goal_to_dict(row)})
        row.name, row.target_cents = body.name, body.target_cents
        row.start_epoch_day, row.target_epoch_day, row.archived = body.start_epoch_day, body.target_epoch_day, False
        row.version += 1
        row.server_seq = next_seq(db, ctx.user.id)
        row.updated_at = now_ms()
    db.commit()
    return goal_to_dict(row)


@goals.post("/{goal_id}/contributions", status_code=status.HTTP_201_CREATED)
def add_contribution(goal_id: str, body: ContributionCreate, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    row = db.get(GoalRow, (ctx.user.id, goal_id))
    if row is None or row.archived:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Goal not found")
    items = json.loads(row.contributions_json)
    items.append({"amount_cents": body.amount_cents, "at": body.at, "note": body.note})
    row.contributions_json = canonical_contributions(items)
    row.version += 1
    row.server_seq = next_seq(db, ctx.user.id)
    row.updated_at = now_ms()
    db.commit()
    return goal_to_dict(row)


@goals.delete("/{goal_id}", status_code=status.HTTP_204_NO_CONTENT)
def archive_goal(goal_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    row = db.get(GoalRow, (ctx.user.id, goal_id))
    if row is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Goal not found")
    row.archived = True
    row.version += 1
    row.server_seq = next_seq(db, ctx.user.id)
    row.updated_at = now_ms()
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---------------- webhooks (metadata and delivery monitoring) ----------------
webhooks = APIRouter(prefix="/webhooks", tags=["webhooks"], dependencies=deps)


def _clean_url(raw: str) -> str:
    """Stores scheme, host and path only: query strings often carry tokens and credentials must never be kept."""
    parts = urlsplit(raw.strip())
    if parts.scheme not in ("https", "http") or not parts.hostname:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Enter a valid http(s) URL")
    if parts.username or parts.password:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Do not put credentials in the URL")
    host = parts.hostname + (f":{parts.port}" if parts.port else "")
    return f"{parts.scheme}://{host}{parts.path}"


def _hook_out(w: WebhookEndpoint) -> dict:
    return {
        "id": w.id, "name": w.name, "url": w.url, "enabled": w.enabled,
        "types": [t for t in w.types_csv.split(",") if t], "categories": [c for c in w.categories_csv.split(",") if c],
        "payload_format": w.payload_format, "include_raw_message": w.include_raw_message,
        "created_at": w.created_at, "updated_at": w.updated_at,
    }


def _hook(db: Session, uid: str, hook_id: str) -> WebhookEndpoint:
    w = db.get(WebhookEndpoint, (uid, hook_id))
    if w is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Webhook not found")
    return w


@webhooks.get("")
def list_webhooks(ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    rows = db.scalars(select(WebhookEndpoint).where(WebhookEndpoint.user_id == ctx.user.id).order_by(WebhookEndpoint.created_at)).all()
    return {"webhooks": [_hook_out(w) for w in rows]}


@webhooks.post("", status_code=status.HTTP_201_CREATED)
def create_webhook(body: WebhookMeta, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    w = WebhookEndpoint(user_id=ctx.user.id, id=uuid.uuid4().hex, name=body.name, url=_clean_url(body.url), enabled=body.enabled,
                        types_csv=",".join(body.types), categories_csv=",".join(body.categories),
                        payload_format=body.payload_format, include_raw_message=body.include_raw_message)
    db.add(w)
    record(db, ctx, "webhook_registered", body.name)
    db.commit()
    return _hook_out(w)


@webhooks.put("/{hook_id}")
def update_webhook(hook_id: str, body: WebhookMeta, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    w = _hook(db, ctx.user.id, hook_id)
    w.name, w.url, w.enabled = body.name, _clean_url(body.url), body.enabled
    w.types_csv, w.categories_csv = ",".join(body.types), ",".join(body.categories)
    w.payload_format, w.include_raw_message, w.updated_at = body.payload_format, body.include_raw_message, now_ms()
    record(db, ctx, "webhook_updated", body.name)
    db.commit()
    return _hook_out(w)


@webhooks.delete("/{hook_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_webhook(hook_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    w = _hook(db, ctx.user.id, hook_id)
    db.query(WebhookDelivery).filter(WebhookDelivery.user_id == ctx.user.id, WebhookDelivery.webhook_id == hook_id).delete()
    db.delete(w)
    record(db, ctx, "webhook_deleted", w.name)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@webhooks.post("/{hook_id}/deliveries", status_code=status.HTTP_202_ACCEPTED)
def report_deliveries(hook_id: str, body: DeliveryBatchIn, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """Devices report their delivery history here so it can be monitored from the server/dashboard. Idempotent."""
    _hook(db, ctx.user.id, hook_id)
    stored = 0
    for d in body.deliveries:
        exists = db.scalar(select(WebhookDelivery.id).where(
            WebhookDelivery.user_id == ctx.user.id, WebhookDelivery.device_id == ctx.device.id,
            WebhookDelivery.outbox_id == d.outbox_id, WebhookDelivery.attempt == d.attempt))
        if exists is not None:
            continue
        db.add(WebhookDelivery(user_id=ctx.user.id, webhook_id=hook_id, device_id=ctx.device.id, outbox_id=d.outbox_id,
                               at=d.at, attempt=d.attempt, http_status=d.http_status, failure_class=d.failure_class,
                               duration_ms=d.duration_ms, note=d.note))
        stored += 1
    db.commit()
    return {"stored": stored}


@webhooks.get("/{hook_id}/deliveries")
def list_deliveries(hook_id: str, limit: int = Query(50, ge=1, le=500), ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    _hook(db, ctx.user.id, hook_id)
    rows = db.scalars(select(WebhookDelivery).where(WebhookDelivery.user_id == ctx.user.id, WebhookDelivery.webhook_id == hook_id)
                      .order_by(WebhookDelivery.at.desc()).limit(limit)).all()
    return {"deliveries": [
        {"outbox_id": r.outbox_id, "device_id": r.device_id, "at": r.at, "attempt": r.attempt, "http_status": r.http_status,
         "failure_class": r.failure_class, "duration_ms": r.duration_ms, "note": r.note} for r in rows]}


@webhooks.get("/{hook_id}/status")
def webhook_status(hook_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    _hook(db, ctx.user.id, hook_id)
    base = (WebhookDelivery.user_id == ctx.user.id, WebhookDelivery.webhook_id == hook_id)
    return {
        "last_success_at": db.scalar(select(func.max(WebhookDelivery.at)).where(*base, WebhookDelivery.failure_class == "NONE")),
        "last_failure_at": db.scalar(select(func.max(WebhookDelivery.at)).where(*base, WebhookDelivery.failure_class != "NONE")),
        "total_attempts": db.scalar(select(func.count()).select_from(WebhookDelivery).where(*base)),
    }


# ---------------- backups (opaque, client-side encrypted) ----------------
backups = APIRouter(prefix="/backups", tags=["backups"], dependencies=deps)
MAGIC = b"PESABK1"


@backups.post("", status_code=status.HTTP_201_CREATED)
async def upload_backup(request: Request, label: str = Query("backup", min_length=1, max_length=80),
                        ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """Stores an encrypted backup file (raw request body). Unencrypted uploads are refused."""
    settings: Settings = request.app.state.settings
    declared = request.headers.get("content-length")
    if declared and declared.isdigit() and int(declared) > settings.max_backup_bytes:
        raise HTTPException(status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, "Backup is too large")
    data = await request.body()
    if len(data) > settings.max_backup_bytes:
        raise HTTPException(status.HTTP_413_REQUEST_ENTITY_TOO_LARGE, "Backup is too large")
    if not data.startswith(MAGIC):
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Only encrypted Pesa Intelligence backups are accepted")
    row = BackupRow(id=str(uuid.uuid4()), user_id=ctx.user.id, label=label, size_bytes=len(data),
                    sha256=hashlib.sha256(data).hexdigest(), blob=data)
    db.add(row)
    record(db, ctx, "backup_uploaded", f"{len(data)} bytes")
    db.commit()
    return {"id": row.id, "label": row.label, "size_bytes": row.size_bytes, "sha256": row.sha256, "created_at": row.created_at}


@backups.get("")
def list_backups(ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    rows = db.execute(select(BackupRow.id, BackupRow.label, BackupRow.size_bytes, BackupRow.sha256, BackupRow.created_at)
                      .where(BackupRow.user_id == ctx.user.id).order_by(BackupRow.created_at.desc())).all()
    return {"backups": [{"id": r.id, "label": r.label, "size_bytes": r.size_bytes, "sha256": r.sha256, "created_at": r.created_at} for r in rows]}


def _backup(db: Session, uid: str, backup_id: str) -> BackupRow:
    row = db.get(BackupRow, backup_id)
    if row is None or row.user_id != uid:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Backup not found")
    return row


@backups.get("/{backup_id}/download")
def download_backup(backup_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    """Restore: download the encrypted file; the app decrypts it with your passphrase."""
    row = _backup(db, ctx.user.id, backup_id)
    record(db, ctx, "backup_downloaded", backup_id)
    db.commit()
    return Response(content=row.blob, media_type="application/octet-stream",
                    headers={"Content-Disposition": f'attachment; filename="pesa-backup-{row.id}.bak"', "X-Backup-SHA256": row.sha256})


@backups.delete("/{backup_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_backup(backup_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    row = _backup(db, ctx.user.id, backup_id)
    db.delete(row)
    record(db, ctx, "backup_deleted", backup_id)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---------------- audit ----------------
audit_router = APIRouter(prefix="/audit", tags=["audit"], dependencies=deps)


@audit_router.get("")
def list_audit(limit: int = Query(100, ge=1, le=500), ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    rows = db.scalars(select(AuditLog).where(AuditLog.user_id == ctx.user.id).order_by(AuditLog.id.desc()).limit(limit)).all()
    return {"events": [{"at": r.at, "action": r.action, "device_id": r.device_id, "ip": r.ip, "detail": r.detail} for r in rows]}


__all__ = ["time", "NAIROBI"]

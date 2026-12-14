from fastapi import APIRouter, Depends, Query
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, current_auth, rate_limited, record
from app.db.session import get_db
from app.models import BudgetRow, CategoryRuleRow, Device, GoalRow, TransactionRow, User, now_ms
from app.schemas.api import PushIn
from app.services import sync as svc

router = APIRouter(prefix="/sync", tags=["sync"], dependencies=[Depends(rate_limited("api"))])


@router.post("/push")
def push(body: PushIn, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """Idempotent batch upload. Re-sending the same batch after a lost response is always safe."""
    uid = ctx.user.id
    svc.lock_user(db, uid)
    result = svc.PushResult()
    for tx in body.transactions:
        result.add(svc.apply_transaction(db, uid, tx))
    for b in body.budgets:
        result.add(svc.apply_budget(db, uid, b))
    for g in body.goals:
        result.add(svc.apply_goal(db, uid, g))
    for r in body.rules:
        result.add(svc.apply_rule(db, uid, r))
    ctx.device.last_sync_at = now_ms()
    record(db, ctx, "sync_push", f"{len(result.accepted)} accepted, {len(result.conflicts)} conflicts")
    db.commit()
    cursor = db.execute(select(User.sync_counter).where(User.id == uid)).scalar_one()
    return {
        "accepted": result.accepted, "duplicates": result.duplicates, "conflicts": result.conflicts,
        "rejected": result.rejected, "cursor": cursor,
    }


@router.get("/pull")
def pull(cursor: int = Query(0, ge=0), limit: int = Query(200, ge=1, le=500),
         ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """cursor=0 is the initial full sync; afterwards pass the returned cursor for incremental sync."""
    page = svc.pull(db, ctx.user.id, cursor, limit)
    ctx.device.last_sync_at = now_ms()
    db.commit()
    return page


@router.get("/status")
def sync_status(ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    uid = ctx.user.id
    counts = {
        "transactions": db.scalar(select(func.count()).select_from(TransactionRow).where(TransactionRow.user_id == uid)),
        "budgets": db.scalar(select(func.count()).select_from(BudgetRow).where(BudgetRow.user_id == uid)),
        "goals": db.scalar(select(func.count()).select_from(GoalRow).where(GoalRow.user_id == uid)),
        "rules": db.scalar(select(func.count()).select_from(CategoryRuleRow).where(CategoryRuleRow.user_id == uid)),
    }
    devices = db.scalars(select(Device).where(Device.user_id == uid)).all()
    return {
        "server_cursor": db.execute(select(User.sync_counter).where(User.id == uid)).scalar_one(),
        "counts": counts,
        "devices": [
            {"id": d.id, "name": d.name, "last_sync_at": d.last_sync_at, "revoked": d.revoked, "current": d.id == ctx.device.id}
            for d in devices
        ],
    }

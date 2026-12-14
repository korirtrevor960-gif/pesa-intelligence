from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy import func, or_, select
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, current_auth, rate_limited, record
from app.db.session import get_db
from app.models import TransactionRow, now_ms
from app.schemas.api import CATEGORY_IDS, TX_TYPES, TxPatch
from app.services.sync import next_seq, tx_to_dict

router = APIRouter(prefix="/transactions", tags=["transactions"], dependencies=[Depends(rate_limited("api"))])


def _like(q: str) -> str:
    return "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"


@router.get("")
def list_transactions(
    from_ms: int | None = Query(None, ge=0), to_ms: int | None = Query(None, ge=0),
    type: str | None = None, category: str | None = None, direction: str | None = Query(None, pattern="^(IN|OUT|NEUTRAL)$"),
    q: str | None = Query(None, max_length=100),
    limit: int = Query(100, ge=1, le=500), offset: int = Query(0, ge=0),
    ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db),
) -> dict:
    if type is not None and type not in TX_TYPES:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Unknown transaction type")
    conds = [TransactionRow.user_id == ctx.user.id, TransactionRow.deleted.is_(False)]
    if from_ms is not None:
        conds.append(TransactionRow.occurred_at >= from_ms)
    if to_ms is not None:
        conds.append(TransactionRow.occurred_at < to_ms)
    if type:
        conds.append(TransactionRow.type == type)
    if category:
        conds.append(TransactionRow.category_id == category)
    if direction:
        conds.append(TransactionRow.direction == direction)
    if q:
        p = _like(q)
        conds.append(or_(
            TransactionRow.reference.ilike(p, escape="\\"), TransactionRow.counterparty_name.ilike(p, escape="\\"),
            TransactionRow.merchant_name.ilike(p, escape="\\"), TransactionRow.counterparty_phone.ilike(p, escape="\\"),
            TransactionRow.note.ilike(p, escape="\\"),
        ))
    total = db.scalar(select(func.count()).select_from(TransactionRow).where(*conds))
    rows = db.scalars(
        select(TransactionRow).where(*conds).order_by(TransactionRow.occurred_at.desc(), TransactionRow.server_seq.desc())
        .limit(limit).offset(offset)
    ).all()
    return {"total": total, "items": [tx_to_dict(r) for r in rows]}


def _get(db: Session, uid: str, tx_id: str) -> TransactionRow:
    row = db.get(TransactionRow, (uid, tx_id))
    if row is None or row.deleted:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Transaction not found")
    return row


@router.get("/{tx_id}")
def get_transaction(tx_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    return tx_to_dict(_get(db, ctx.user.id, tx_id))


@router.patch("/{tx_id}")
def patch_transaction(tx_id: str, body: TxPatch, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """Only the category and note can be edited: amounts and references of M-Pesa transactions are immutable."""
    row = _get(db, ctx.user.id, tx_id)
    if body.expected_version is not None and body.expected_version != row.version:
        raise HTTPException(status.HTTP_409_CONFLICT, detail={"message": "Transaction changed since you loaded it", "current": tx_to_dict(row)})
    changed = False
    if "category_id" in body.model_fields_set:
        if body.category_id is not None and body.category_id not in CATEGORY_IDS:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_ENTITY, "Unknown category")
        row.category_id = body.category_id
        changed = True
    if "note" in body.model_fields_set:
        row.note = body.note
        changed = True
    if changed:
        row.version += 1
        row.server_seq = next_seq(db, ctx.user.id)
        row.updated_at = now_ms()
        record(db, ctx, "transaction_edited", tx_id)
        db.commit()
    return tx_to_dict(row)

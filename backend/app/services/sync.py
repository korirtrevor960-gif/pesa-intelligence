import json
from dataclasses import dataclass, field
from typing import Any

from sqlalchemy import select, update
from sqlalchemy.orm import Session

from app.models import BudgetRow, CategoryRuleRow, GoalRow, TransactionRow, User
from app.schemas.api import BudgetIn, GoalIn, RuleIn, TxIn

TX_CORE = [
    "source", "reference", "type", "direction", "amount_cents", "fee_cents", "occurred_at",
    "counterparty_name", "counterparty_phone", "merchant_name", "account_ref",
    "reported_balance_cents", "fuliza_outstanding_cents", "original_reference", "fingerprint",
]
TX_EDITABLE = ["category_id", "note", "deleted"]
TX_ALL = TX_CORE + ["time_estimated"] + TX_EDITABLE


@dataclass
class Outcome:
    kind: str  # accepted | duplicate | conflict | rejected
    entity: str
    id: str
    version: int | None = None
    server_seq: int | None = None
    existing_id: str | None = None
    server_state: dict[str, Any] | None = None
    reason: str | None = None


@dataclass
class PushResult:
    accepted: list[dict] = field(default_factory=list)
    duplicates: list[dict] = field(default_factory=list)
    conflicts: list[dict] = field(default_factory=list)
    rejected: list[dict] = field(default_factory=list)

    def add(self, o: Outcome) -> None:
        if o.kind == "accepted":
            self.accepted.append({"entity": o.entity, "id": o.id, "version": o.version, "server_seq": o.server_seq})
        elif o.kind == "duplicate":
            self.duplicates.append({"entity": o.entity, "id": o.id, "existing_id": o.existing_id})
        elif o.kind == "conflict":
            self.conflicts.append({"entity": o.entity, "id": o.id, "server_state": o.server_state})
        else:
            self.rejected.append({"entity": o.entity, "id": o.id, "reason": o.reason})


def next_seq(db: Session, user_id: str) -> int:
    db.execute(update(User).where(User.id == user_id).values(sync_counter=User.sync_counter + 1))
    return db.execute(select(User.sync_counter).where(User.id == user_id)).scalar_one()


def lock_user(db: Session, user_id: str) -> None:
    """Serialises concurrent pushes per user on PostgreSQL (a no-op on SQLite)."""
    db.execute(select(User.id).where(User.id == user_id).with_for_update())


# ---------- serialisation ----------
def tx_to_dict(r: TransactionRow) -> dict[str, Any]:
    d = {f: getattr(r, f) for f in TX_ALL}
    d.update(id=r.id, version=r.version, server_seq=r.server_seq, updated_at=r.updated_at)
    return d


def budget_to_dict(r: BudgetRow) -> dict[str, Any]:
    return {
        "id": r.id, "category_id": r.category_id, "period": r.period, "limit_cents": r.limit_cents,
        "archived": r.archived, "version": r.version, "server_seq": r.server_seq, "updated_at": r.updated_at,
    }


def goal_to_dict(r: GoalRow) -> dict[str, Any]:
    return {
        "id": r.id, "name": r.name, "target_cents": r.target_cents, "start_epoch_day": r.start_epoch_day,
        "target_epoch_day": r.target_epoch_day, "archived": r.archived, "contributions": json.loads(r.contributions_json),
        "version": r.version, "server_seq": r.server_seq, "updated_at": r.updated_at,
    }


def rule_to_dict(r: CategoryRuleRow) -> dict[str, Any]:
    return {
        "id": r.id, "field": r.field, "pattern": r.pattern, "category_id": r.category_id, "deleted": r.deleted,
        "version": r.version, "server_seq": r.server_seq, "updated_at": r.updated_at,
    }


def canonical_contributions(items: list[dict]) -> str:
    ordered = sorted(items, key=lambda c: (c["at"], c["amount_cents"], c.get("note") or ""))
    return json.dumps(ordered, sort_keys=True, separators=(",", ":"))


# ---------- transactions ----------
def _find_duplicate(db: Session, uid: str, it: TxIn) -> TransactionRow | None:
    """The same M-Pesa transaction arriving from a second device must not be counted twice."""
    if it.source != "SMS":
        return None
    if it.reference:
        dup = db.scalar(select(TransactionRow).where(
            TransactionRow.user_id == uid, TransactionRow.reference == it.reference, TransactionRow.id != it.id))
        if dup:
            return dup
    return db.scalar(select(TransactionRow).where(
        TransactionRow.user_id == uid, TransactionRow.fingerprint == it.fingerprint, TransactionRow.id != it.id))


def apply_transaction(db: Session, uid: str, it: TxIn) -> Outcome:
    row = db.get(TransactionRow, (uid, it.id))
    if row is None:
        dup = _find_duplicate(db, uid, it)
        if dup is not None:
            return Outcome("duplicate", "transaction", it.id, existing_id=dup.id)
        row = TransactionRow(
            user_id=uid, id=it.id, version=1, server_seq=next_seq(db, uid), updated_at=it.updated_at,
            **{f: getattr(it, f) for f in TX_ALL},
        )
        db.add(row)
        db.flush()
        return Outcome("accepted", "transaction", it.id, version=1, server_seq=row.server_seq)

    manual = row.source == "MANUAL"
    if it.source != row.source:
        return Outcome("rejected", "transaction", it.id, reason="Transaction source cannot change")
    if not manual and any(getattr(row, f) != getattr(it, f) for f in TX_CORE):
        return Outcome("rejected", "transaction", it.id, reason="Fields of an M-Pesa transaction cannot be changed")
    editable = TX_ALL if manual else TX_EDITABLE
    if all(getattr(row, f) == getattr(it, f) for f in editable):
        # Retry of an already-applied change: safe and idempotent.
        return Outcome("accepted", "transaction", it.id, version=row.version, server_seq=row.server_seq)
    if it.base_version != row.version:
        return Outcome("conflict", "transaction", it.id, server_state=tx_to_dict(row))
    if it.deleted and not manual:
        return Outcome("rejected", "transaction", it.id, reason="Transactions imported from M-Pesa SMS cannot be deleted")
    for f in editable:
        setattr(row, f, getattr(it, f))
    row.version += 1
    row.server_seq = next_seq(db, uid)
    row.updated_at = it.updated_at
    db.flush()
    return Outcome("accepted", "transaction", it.id, version=row.version, server_seq=row.server_seq)


# ---------- budgets / goals / rules ----------
def _apply_simple(db: Session, uid: str, model: Any, entity: str, item_id: str, values: dict[str, Any],
                  base_version: int, updated_at: int, to_dict: Any) -> Outcome:
    row = db.get(model, (uid, item_id))
    if row is None:
        row = model(user_id=uid, id=item_id, version=1, server_seq=next_seq(db, uid), updated_at=updated_at, **values)
        db.add(row)
        db.flush()
        return Outcome("accepted", entity, item_id, version=1, server_seq=row.server_seq)
    if all(getattr(row, k) == v for k, v in values.items()):
        return Outcome("accepted", entity, item_id, version=row.version, server_seq=row.server_seq)
    if base_version != row.version:
        return Outcome("conflict", entity, item_id, server_state=to_dict(row))
    for k, v in values.items():
        setattr(row, k, v)
    row.version += 1
    row.server_seq = next_seq(db, uid)
    row.updated_at = updated_at
    db.flush()
    return Outcome("accepted", entity, item_id, version=row.version, server_seq=row.server_seq)


def apply_budget(db: Session, uid: str, it: BudgetIn) -> Outcome:
    values = {"category_id": it.category_id, "period": it.period, "limit_cents": it.limit_cents, "archived": it.archived}
    return _apply_simple(db, uid, BudgetRow, "budget", it.id, values, it.base_version, it.updated_at, budget_to_dict)


def apply_goal(db: Session, uid: str, it: GoalIn) -> Outcome:
    values = {
        "name": it.name, "target_cents": it.target_cents, "start_epoch_day": it.start_epoch_day,
        "target_epoch_day": it.target_epoch_day, "archived": it.archived,
        "contributions_json": canonical_contributions([c.model_dump() for c in it.contributions]),
    }
    return _apply_simple(db, uid, GoalRow, "goal", it.id, values, it.base_version, it.updated_at, goal_to_dict)


def apply_rule(db: Session, uid: str, it: RuleIn) -> Outcome:
    values = {"field": it.field, "pattern": it.pattern, "category_id": it.category_id, "deleted": it.deleted}
    return _apply_simple(db, uid, CategoryRuleRow, "rule", it.id, values, it.base_version, it.updated_at, rule_to_dict)


# ---------- pull ----------
def pull(db: Session, uid: str, cursor: int, limit: int) -> dict[str, Any]:
    """Changes after [cursor], oldest first. Sequence numbers are unique per user across all entity types."""
    collected: list[tuple[int, str, dict]] = []
    for kind, model, ser in (
        ("transactions", TransactionRow, tx_to_dict),
        ("budgets", BudgetRow, budget_to_dict),
        ("goals", GoalRow, goal_to_dict),
        ("rules", CategoryRuleRow, rule_to_dict),
    ):
        rows = db.scalars(
            select(model).where(model.user_id == uid, model.server_seq > cursor).order_by(model.server_seq).limit(limit + 1)
        ).all()
        collected += [(r.server_seq, kind, ser(r)) for r in rows]
    collected.sort(key=lambda x: x[0])
    has_more = len(collected) > limit
    page = collected[:limit]
    out: dict[str, list] = {"transactions": [], "budgets": [], "goals": [], "rules": []}
    for _, kind, d in page:
        out[kind].append(d)
    return {"items": out, "cursor": page[-1][0] if page else cursor, "has_more": has_more}

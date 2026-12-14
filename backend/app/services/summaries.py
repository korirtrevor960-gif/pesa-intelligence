from collections import defaultdict
from datetime import date, datetime, timedelta, timezone
from typing import Any, Iterable

from app.models import TransactionRow

NAIROBI = timezone(timedelta(hours=3))  # Africa/Nairobi: UTC+3, no daylight saving


def local_date(ms: int) -> date:
    return datetime.fromtimestamp(ms / 1000, NAIROBI).date()


def flow_of(r: TransactionRow) -> str:
    """INCOME, EXPENSE, TRANSFER_IN or TRANSFER_OUT (moving your own money is neither income nor spending)."""
    if r.source == "MANUAL":
        return "INCOME" if r.direction == "IN" else "EXPENSE"
    t = r.type
    if t in ("MONEY_RECEIVED", "REFUND"):
        return "INCOME"
    if t in ("AGENT_DEPOSIT", "FULIZA_BORROW", "REVERSAL"):
        return "TRANSFER_IN"
    if t == "BANK_TRANSFER":
        return "TRANSFER_IN" if r.direction == "IN" else "EXPENSE"
    if t in ("AGENT_WITHDRAWAL", "ATM_WITHDRAWAL", "FULIZA_REPAYMENT"):
        return "TRANSFER_OUT"
    return "INCOME" if r.direction == "IN" else "EXPENSE"


def neutralised_ids(rows: Iterable[TransactionRow]) -> set[str]:
    """A reversal and the transaction it reverses cancel out."""
    rows = list(rows)
    by_ref = {r.reference: r for r in rows if r.reference}
    out: set[str] = set()
    for r in rows:
        if r.type == "REVERSAL" and r.original_reference in by_ref:
            out.add(r.id)
            out.add(by_ref[r.original_reference].id)
    return out


PERSON_SENDS = {"MONEY_SENT", "SEND_MONEY_REGISTERED", "SEND_MONEY_UNREGISTERED"}


def totals(rows: Iterable[TransactionRow], neutral: set[str]) -> dict[str, int]:
    received = sent = expenditure = fees = withdrawn = count = 0
    for r in rows:
        count += 1
        fees += r.fee_cents or 0
        if r.id in neutral:
            continue
        flow = flow_of(r)
        if flow == "INCOME":
            received += r.amount_cents
        elif flow == "EXPENSE":
            expenditure += r.amount_cents
            if r.source == "SMS" and r.type in PERSON_SENDS:
                sent += r.amount_cents
        elif flow == "TRANSFER_OUT" and r.type.endswith("WITHDRAWAL"):
            withdrawn += r.amount_cents
    return {
        "received_cents": received, "sent_cents": sent, "expenditure_cents": expenditure, "fees_cents": fees,
        "cash_withdrawn_cents": withdrawn, "net_cash_flow_cents": received - expenditure - fees, "transaction_count": count,
    }


def bucket_start(d: date, period: str) -> date:
    if period == "day":
        return d
    if period == "week":
        return d - timedelta(days=d.weekday())
    if period == "month":
        return d.replace(day=1)
    return d.replace(month=1, day=1)


def summarise(all_rows: list[TransactionRow], from_ms: int, to_ms: int, period: str) -> dict[str, Any]:
    """[from_ms, to_ms) over non-deleted rows. All history is needed so reversals find their originals."""
    rows = [r for r in all_rows if not r.deleted]
    neutral = neutralised_ids(rows)
    in_range = [r for r in rows if from_ms <= r.occurred_at < to_ms]

    cats: dict[str, list[int]] = defaultdict(lambda: [0, 0])
    for r in in_range:
        if r.id not in neutral and flow_of(r) == "EXPENSE":
            c = cats[r.category_id or "other"]
            c[0] += r.amount_cents
            c[1] += 1
    grand = sum(v[0] for v in cats.values())
    by_category = sorted(
        ({"category_id": k, "total_cents": v[0], "count": v[1], "percent": (v[0] * 100 // grand) if grand else 0}
         for k, v in cats.items()),
        key=lambda x: -x["total_cents"],
    )

    result: dict[str, Any] = {"from_ms": from_ms, "to_ms": to_ms, **totals(in_range, neutral), "by_category": by_category}
    if period != "none":
        groups: dict[date, list[TransactionRow]] = defaultdict(list)
        for r in in_range:
            groups[bucket_start(local_date(r.occurred_at), period)].append(r)
        result["buckets"] = [{"start": d.isoformat(), **totals(g, neutral)} for d, g in sorted(groups.items())]
    return result

import re
from typing import Literal

from pydantic import BaseModel, Field, field_validator

ID_PATTERN = r"^[A-Za-z0-9_-]{8,64}$"
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")

TX_TYPES = {
    "MONEY_RECEIVED", "MONEY_SENT", "SEND_MONEY_REGISTERED", "SEND_MONEY_UNREGISTERED", "LIPA_NA_MPESA",
    "BUY_GOODS", "PAYBILL", "ATM_WITHDRAWAL", "AGENT_WITHDRAWAL", "AGENT_DEPOSIT", "BANK_TRANSFER", "AIRTIME",
    "TRANSACTION_CHARGE", "FULIZA_BORROW", "FULIZA_REPAYMENT", "REVERSAL", "REFUND", "OTHER",
}
CATEGORY_IDS = [
    "food", "transport", "shopping", "education", "rent", "utilities", "entertainment",
    "health", "airtime", "business", "family", "savings", "banking", "other",
]
MAX_MONEY = 10**13


# ---------- auth ----------
class RegisterIn(BaseModel):
    email: str = Field(max_length=254)
    password: str = Field(min_length=10, max_length=128)

    @field_validator("email")
    @classmethod
    def _email(cls, v: str) -> str:
        v = v.strip().lower()
        if not EMAIL_RE.match(v):
            raise ValueError("Enter a valid email address")
        return v


class LoginIn(BaseModel):
    email: str = Field(max_length=254)
    password: str = Field(min_length=1, max_length=128)
    device_id: str = Field(pattern=ID_PATTERN)
    device_name: str = Field(min_length=1, max_length=80)
    platform: str = Field(default="android", max_length=32)

    @field_validator("email")
    @classmethod
    def _email(cls, v: str) -> str:
        return v.strip().lower()


class TokenOut(BaseModel):
    access_token: str
    refresh_token: str
    token_type: str = "bearer"
    expires_in: int
    device_id: str


class RefreshIn(BaseModel):
    refresh_token: str = Field(min_length=10, max_length=200)


class DeviceIn(BaseModel):
    device_uid: str = Field(pattern=ID_PATTERN)
    name: str = Field(min_length=1, max_length=80)
    platform: str = Field(default="android", max_length=32)


# ---------- sync ----------
class TxIn(BaseModel):
    id: str = Field(pattern=ID_PATTERN)
    source: Literal["SMS", "MANUAL"]
    reference: str | None = Field(default=None, max_length=32)
    type: str
    direction: Literal["IN", "OUT", "NEUTRAL"]
    amount_cents: int = Field(ge=0, le=MAX_MONEY)
    fee_cents: int | None = Field(default=None, ge=0, le=MAX_MONEY)
    occurred_at: int = Field(ge=0)
    time_estimated: bool = False
    counterparty_name: str | None = Field(default=None, max_length=120)
    counterparty_phone: str | None = Field(default=None, max_length=20)
    merchant_name: str | None = Field(default=None, max_length=120)
    account_ref: str | None = Field(default=None, max_length=60)
    reported_balance_cents: int | None = Field(default=None, ge=-MAX_MONEY, le=MAX_MONEY)
    fuliza_outstanding_cents: int | None = Field(default=None, ge=0, le=MAX_MONEY)
    original_reference: str | None = Field(default=None, max_length=32)
    category_id: str | None = Field(default=None, max_length=32)
    note: str | None = Field(default=None, max_length=500)
    fingerprint: str = Field(min_length=8, max_length=80)
    deleted: bool = False
    updated_at: int = Field(ge=0)
    base_version: int = Field(default=0, ge=0)

    @field_validator("type")
    @classmethod
    def _type(cls, v: str) -> str:
        if v not in TX_TYPES:
            raise ValueError("Unknown transaction type")
        return v


class BudgetIn(BaseModel):
    id: str = Field(pattern=ID_PATTERN)
    category_id: str | None = Field(default=None, max_length=32)
    period: Literal["WEEK", "MONTH"]
    limit_cents: int = Field(ge=0, le=MAX_MONEY)
    archived: bool = False
    updated_at: int = Field(ge=0)
    base_version: int = Field(default=0, ge=0)


class ContributionIn(BaseModel):
    amount_cents: int = Field(ge=0, le=MAX_MONEY)
    at: int = Field(ge=0)
    note: str | None = Field(default=None, max_length=200)


class GoalIn(BaseModel):
    id: str = Field(pattern=ID_PATTERN)
    name: str = Field(min_length=1, max_length=120)
    target_cents: int = Field(ge=0, le=MAX_MONEY)
    start_epoch_day: int
    target_epoch_day: int | None = None
    archived: bool = False
    contributions: list[ContributionIn] = Field(default_factory=list, max_length=2000)
    updated_at: int = Field(ge=0)
    base_version: int = Field(default=0, ge=0)


class RuleIn(BaseModel):
    id: str = Field(pattern=ID_PATTERN)
    field: Literal["MERCHANT", "COUNTERPARTY_NAME", "COUNTERPARTY_PHONE", "ACCOUNT_REF", "ANY_TEXT"]
    pattern: str = Field(min_length=1, max_length=120)
    category_id: str = Field(max_length=32)
    deleted: bool = False
    updated_at: int = Field(ge=0)
    base_version: int = Field(default=0, ge=0)


class PushIn(BaseModel):
    transactions: list[TxIn] = Field(default_factory=list, max_length=500)
    budgets: list[BudgetIn] = Field(default_factory=list, max_length=200)
    goals: list[GoalIn] = Field(default_factory=list, max_length=200)
    rules: list[RuleIn] = Field(default_factory=list, max_length=500)


# ---------- resources ----------
class TxPatch(BaseModel):
    category_id: str | None = Field(default=None, max_length=32)
    note: str | None = Field(default=None, max_length=500)
    expected_version: int | None = Field(default=None, ge=1)


class RuleCreate(BaseModel):
    field: Literal["MERCHANT", "COUNTERPARTY_NAME", "COUNTERPARTY_PHONE", "ACCOUNT_REF", "ANY_TEXT"]
    pattern: str = Field(min_length=1, max_length=120)
    category_id: str = Field(max_length=32)


class BudgetPut(BaseModel):
    category_id: str | None = Field(default=None, max_length=32)
    period: Literal["WEEK", "MONTH"]
    limit_cents: int = Field(ge=0, le=MAX_MONEY)
    expected_version: int | None = Field(default=None, ge=1)


class GoalPut(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    target_cents: int = Field(ge=0, le=MAX_MONEY)
    start_epoch_day: int
    target_epoch_day: int | None = None
    expected_version: int | None = Field(default=None, ge=1)


class ContributionCreate(BaseModel):
    amount_cents: int = Field(gt=0, le=MAX_MONEY)
    at: int = Field(ge=0)
    note: str | None = Field(default=None, max_length=200)


class WebhookMeta(BaseModel):
    name: str = Field(min_length=1, max_length=80)
    url: str = Field(min_length=8, max_length=500)
    enabled: bool = True
    types: list[str] = Field(default_factory=list, max_length=18)
    categories: list[str] = Field(default_factory=list, max_length=14)
    payload_format: Literal["STANDARD", "TEMPLATE"] = "STANDARD"
    include_raw_message: bool = False

    @field_validator("types")
    @classmethod
    def _types(cls, v: list[str]) -> list[str]:
        if any(t not in TX_TYPES for t in v):
            raise ValueError("Unknown transaction type")
        return v


class DeliveryLogIn(BaseModel):
    outbox_id: str = Field(min_length=1, max_length=64)
    at: int = Field(ge=0)
    attempt: int = Field(ge=1, le=1000)
    http_status: int | None = Field(default=None, ge=100, le=599)
    failure_class: str = Field(max_length=24)
    duration_ms: int = Field(default=0, ge=0)
    note: str | None = Field(default=None, max_length=200)


class DeliveryBatchIn(BaseModel):
    deliveries: list[DeliveryLogIn] = Field(max_length=500)

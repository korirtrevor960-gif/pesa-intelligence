import uuid
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Response, status
from sqlalchemy import select, update
from sqlalchemy.orm import Session

from app.api.deps import AuthContext, current_auth, rate_limited, record
from app.db.session import get_db
from app.models import Device, RefreshToken
from app.schemas.api import DeviceIn

router = APIRouter(prefix="/devices", tags=["devices"], dependencies=[Depends(rate_limited("api"))])


def _out(d: Device, current_id: str) -> dict[str, Any]:
    return {
        "id": d.id, "device_uid": d.device_uid, "name": d.name, "platform": d.platform,
        "registered_at": d.registered_at, "last_seen_at": d.last_seen_at, "last_sync_at": d.last_sync_at,
        "revoked": d.revoked, "current": d.id == current_id,
    }


@router.post("", status_code=status.HTTP_200_OK)
def register_device(body: DeviceIn, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    """Registers (or renames) a device for the signed-in user. Login also registers the device it uses."""
    device = db.scalar(select(Device).where(Device.user_id == ctx.user.id, Device.device_uid == body.device_uid))
    if device is not None and device.revoked:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "This device has been revoked")
    if device is None:
        device = Device(id=str(uuid.uuid4()), user_id=ctx.user.id, device_uid=body.device_uid,
                        name=body.name, platform=body.platform)
        db.add(device)
        record(db, ctx, "device_registered", body.name)
    else:
        device.name = body.name
    db.commit()
    return _out(device, ctx.device.id)


@router.get("")
def list_devices(ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> dict:
    rows = db.scalars(select(Device).where(Device.user_id == ctx.user.id).order_by(Device.registered_at)).all()
    return {"devices": [_out(d, ctx.device.id) for d in rows]}


@router.delete("/{device_id}", status_code=status.HTTP_204_NO_CONTENT)
def revoke_device(device_id: str, ctx: AuthContext = Depends(current_auth), db: Session = Depends(get_db)) -> Response:
    device = db.get(Device, device_id)
    if device is None or device.user_id != ctx.user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Device not found")
    device.revoked = True
    db.execute(update(RefreshToken).where(RefreshToken.device_id == device.id).values(revoked=True))
    record(db, ctx, "device_revoked", device.name)
    db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)

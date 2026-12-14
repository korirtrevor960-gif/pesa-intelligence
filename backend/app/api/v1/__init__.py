from fastapi import APIRouter

from app.api.v1 import auth, devices, health, resources, sync, transactions

api_router = APIRouter()
api_router.include_router(health.router)
api_router.include_router(auth.router)
api_router.include_router(devices.router)
api_router.include_router(sync.router)
api_router.include_router(transactions.router)
api_router.include_router(resources.categories)
api_router.include_router(resources.summaries)
api_router.include_router(resources.budgets)
api_router.include_router(resources.goals)
api_router.include_router(resources.webhooks)
api_router.include_router(resources.backups)
api_router.include_router(resources.audit_router)

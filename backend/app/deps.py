from decimal import Decimal
import time

from fastapi import Depends, Header, HTTPException, status
from sqlalchemy.orm import Session

from app.config import get_settings
from app.database import get_db
from app.models import Portfolio, RiskProfile, User, UserSetting

settings = get_settings()
_rate_bucket: dict[str, list[float]] = {}
_uid_email_cache: dict[str, str] = {}


def verify_firebase_token(authorization: str = Header(default="")) -> str:
    if not authorization.startswith("Bearer "):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing Firebase Bearer token",
        )
    token = authorization.removeprefix("Bearer ").strip()
    if not token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Empty token")

    try:
        from firebase_admin import auth as fb_auth
        import firebase_admin

        if not firebase_admin._apps:
            firebase_admin.initialize_app()
        decoded = fb_auth.verify_id_token(token)
        uid = str(decoded["uid"])
        email = decoded.get("email")
        if isinstance(email, str) and email.strip():
            _uid_email_cache[uid] = email.strip()
        return uid
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail=f"Firebase token verification failed: {exc}",
        ) from exc


def verify_app_check_token(
    x_firebase_appcheck: str = Header(default="", alias="X-Firebase-AppCheck"),
) -> str | None:
    token = x_firebase_appcheck.strip()
    if not token:
        if settings.enforce_app_check:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Missing Firebase App Check token (X-Firebase-AppCheck header required).",
            )
        return None
    try:
        import firebase_admin
        from firebase_admin import app_check as fb_app_check

        if not firebase_admin._apps:
            firebase_admin.initialize_app()
        claims = fb_app_check.verify_token(token)
        return str(claims.get("app_id", "verified"))
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Invalid Firebase App Check token (HTTP 403).",
        ) from exc


def rate_limit_guard(
    user_id: str = Depends(verify_firebase_token),
    _app_check: str | None = Depends(verify_app_check_token),
) -> str:
    now = time.monotonic()
    hits = [t for t in _rate_bucket.get(user_id, []) if now - t < 60.0]
    if len(hits) >= 120:
        raise HTTPException(status_code=429, detail="Rate limit exceeded (120 req/min)")
    hits.append(now)
    _rate_bucket[user_id] = hits
    return user_id


def ensure_user_workspace(
    db: Session,
    user_id: str,
    email: str | None = None,
) -> tuple[User, Portfolio, RiskProfile]:
    resolved_email = (email or _uid_email_cache.get(user_id) or "").strip() or None
    admin_email = settings.admin_email.strip().lower()
    is_admin_email = bool(resolved_email and resolved_email.lower() == admin_email)

    user = db.get(User, user_id)
    if user is None:
        user = User(
            id=user_id,
            email=resolved_email,
            display_name="Nexus Trader",
            role="admin" if is_admin_email else "user",
        )
        db.add(user)
        db.add(UserSetting(user_id=user_id, timezone=settings.default_timezone))
    else:
        if resolved_email and not user.email:
            user.email = resolved_email
        if is_admin_email and user.role != "admin":
            user.role = "admin"

    portfolio = db.query(Portfolio).filter(Portfolio.user_id == user_id).first()
    if portfolio is None:
        portfolio = Portfolio(
            id=f"pf_{user_id[:16]}",
            user_id=user_id,
            is_virtual=True,
            starting_balance_usd=Decimal("10000.0000"),
            virtual_balance_usd=Decimal("10000.0000"),
        )
        db.add(portfolio)
    risk = db.get(RiskProfile, user_id)
    if risk is None:
        risk = RiskProfile(user_id=user_id)
        db.add(risk)
    db.commit()
    return user, portfolio, risk


def require_admin_user(
    user_id: str = Depends(rate_limit_guard),
    db: Session = Depends(get_db),
) -> str:
    # Ensure workspace/role sync if this uid has a verified admin email in cache
    user = db.get(User, user_id)
    cached_email = _uid_email_cache.get(user_id)
    admin_email = settings.admin_email.strip().lower()
    effective_email = ((user.email if user else None) or cached_email or "").strip().lower()

    if (user is not None and user.role == "admin") or (effective_email and effective_email == admin_email):
        return user_id
    raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Admin role required")

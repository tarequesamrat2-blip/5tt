from abc import ABC, abstractmethod
import asyncio
from dataclasses import dataclass
import json
import os
import re
from typing import Any, Callable
from urllib.error import HTTPError
from urllib.request import Request as UrlRequest, urlopen

try:
    import httpx
except ImportError:
    httpx = None  # type: ignore[assignment]

from app.config import Settings
from app.services.indicators import TechnicalSnapshot


from datetime import datetime, timezone


_KEY_REDACTION_RE = re.compile(
    r"(AIza[0-9A-Za-z\-_]{10,}|key=[^&\s]+|Bearer\s+[A-Za-z0-9\-_\.]+)",
    re.IGNORECASE,
)


def sanitize_ai_error(text: str) -> str:
    return _KEY_REDACTION_RE.sub("[REDACTED]", text)[:300]


def is_auth_error_text(text: str) -> bool:
    lower = text.lower()
    if any(k in lower for k in ("app check", "missing gemini_api_key", "invalid api key", "api_key_invalid", "permission_denied", "permission denied", "unauthorized", "forbidden", "service_disabled")):
        return True
    return bool(re.search(r"\b(?:401|403)\b", lower))


class AiServiceUnavailableError(RuntimeError):
    """Raised when live Gemini AI service cannot be reached or lacks valid credentials."""

    def __init__(self, message: str, is_auth_error: bool | None = None) -> None:
        safe = sanitize_ai_error(message)
        super().__init__(safe)
        self.is_auth_error = is_auth_error_text(safe) if is_auth_error is None else is_auth_error


def build_trade_levels(action: str, market_price: float, tech: TechnicalSnapshot) -> tuple[float, float, float]:
    if market_price <= 0.0 or action not in ("SIMULATE_BUY", "SIMULATE_SELL"):
        return 0.0, 0.0, 0.0
    atr = max(float(tech.atr14 or 0.0), market_price * 0.002)
    if action == "SIMULATE_BUY":
        sl = round(max(0.0001, market_price - atr * 1.5), 6)
        tp = round(market_price + atr * 2.5, 6)
    else:
        sl = round(market_price + atr * 1.5, 6)
        tp = round(max(0.0001, market_price - atr * 2.5), 6)
    return round(market_price, 6), sl, tp


@dataclass(frozen=True)
class AiResearchResult:
    symbol: str
    timeframe: str
    bias: str
    trend: str
    volatility_state: str
    confidence_score: int
    calibration_note: str
    indicator_summary: str
    suggested_action: str
    data_source: str
    market_price: float = 0.0
    analysis_timestamp_utc: str = ""
    reasoning: str = ""
    confidence_basis: str = ""
    entry_price: float = 0.0
    stop_loss: float = 0.0
    take_profit: float = 0.0


class AiProvider(ABC):
    @abstractmethod
    async def analyze(
        self,
        symbol: str,
        timeframe: str,
        tech: TechnicalSnapshot,
        data_source: str,
        extra_context: str = "",
    ) -> AiResearchResult:
        raise NotImplementedError

    @abstractmethod
    async def chat(
        self,
        prompt: str,
        history: list[dict[str, str]],
        market_context: str = "",
    ) -> str:
        raise NotImplementedError


class RuleCalibratedResearchProvider(AiProvider):
    """Explicit offline quantitative rule provider for deterministic testing when AI_PROVIDER=offline_rules."""

    async def analyze(
        self,
        symbol: str,
        timeframe: str,
        tech: TechnicalSnapshot,
        data_source: str,
        extra_context: str = "",
    ) -> AiResearchResult:
        if tech.trend_label == "UPTREND" and tech.rsi14 < 70:
            bias = "BULLISH"
            action = "SIMULATE_BUY"
            conf = 68 if tech.macd_histogram > 0 else 58
        elif tech.trend_label == "DOWNTREND" and tech.rsi14 > 30:
            bias = "BEARISH"
            action = "SIMULATE_SELL"
            conf = 66 if tech.macd_histogram < 0 else 56
        else:
            bias = "NEUTRAL"
            action = "HOLD_WAIT"
            conf = 48

        entry_p, sl, tp = build_trade_levels(action, market_price := float(tech.ema20 or 0.0), tech)
        return AiResearchResult(
            symbol=symbol,
            timeframe=timeframe,
            bias=bias,
            trend=tech.trend_label,
            volatility_state=tech.volatility_label,
            confidence_score=conf,
            calibration_note="Empirical indicator-confluence estimate only; no profit guarantee.",
            indicator_summary=(
                f"RSI(14)={tech.rsi14}, EMA20={tech.ema20}, EMA50={tech.ema50}, "
                f"MACD hist={tech.macd_histogram}, ATR(14)={tech.atr14}"
            ),
            suggested_action=action,
            data_source=data_source,
            market_price=market_price,
            analysis_timestamp_utc=datetime.now(timezone.utc).isoformat(),
            reasoning=f"Rule-calibrated {action} from trend={tech.trend_label}, RSI={tech.rsi14}, MACD hist={tech.macd_histogram}.",
            confidence_basis=f"Multi-indicator alignment (EMA20/EMA50 trend={tech.trend_label}, RSI14={tech.rsi14}, volatility={tech.volatility_label}).",
            entry_price=entry_p,
            stop_loss=sl,
            take_profit=tp,
        )

    async def chat(
        self,
        prompt: str,
        history: list[dict[str, str]],
        market_context: str = "",
    ) -> str:
        raise AiServiceUnavailableError(
            "Conversational AI assistant requires live Gemini integration (GEMINI_API_KEY)."
        )


class GeminiRestAiProvider(AiProvider):
    """Live Google Gemini REST API provider with multi-model failover and explicit outage errors."""

    def __init__(
        self,
        api_key: str,
        models: tuple[str, ...] | None = None,
        client: Any = None,
        http_post: Callable[..., Any] | None = None,
    ) -> None:
        self.api_key = api_key.strip()
        env_models = tuple(m.strip() for m in os.getenv("GEMINI_MODELS", "").split(",") if m.strip())
        self.models = models or env_models or ("gemini-2.5-flash", "gemini-2.5-pro")
        self._client = client
        self._http_post = http_post

    async def _post_json(self, url: str, payload: dict) -> dict:
        if self._http_post is not None:
            return await self._http_post(url, payload)
        if self._client is not None and httpx is not None:
            resp = await self._client.post(url, json=payload)
            if resp.status_code >= 400:
                raise RuntimeError(f"HTTP {resp.status_code}: {resp.text[:220]}")
            return resp.json()
        if httpx is not None:
            async with httpx.AsyncClient(timeout=20.0) as local_client:
                resp = await local_client.post(url, json=payload)
                if resp.status_code >= 400:
                    raise RuntimeError(f"HTTP {resp.status_code}: {resp.text[:220]}")
                return resp.json()

        data = json.dumps(payload).encode("utf-8")

        def _sync_post() -> dict:
            req = UrlRequest(url, data=data, headers={"Content-Type": "application/json"}, method="POST")
            try:
                with urlopen(req, timeout=20.0) as resp:
                    return json.loads(resp.read().decode("utf-8"))
            except HTTPError as exc:
                err_body = ""
                try:
                    err_body = exc.read().decode("utf-8", errors="replace")[:260]
                except Exception:
                    pass
                raise RuntimeError(f"HTTP {exc.code}: {err_body or exc.reason}") from exc

        return await asyncio.to_thread(_sync_post)

    async def _generate_content(self, payload: dict) -> str:
        if not self.api_key:
            raise AiServiceUnavailableError(
                "Gemini AI service is not configured on backend (missing GEMINI_API_KEY).",
                is_auth_error=True,
            )

        last_error: str = "Unknown AI transport error"
        saw_auth_error = False
        for model in self.models:
            url = (
                f"https://generativelanguage.googleapis.com/v1beta/models/"
                f"{model}:generateContent?key={self.api_key}"
            )
            try:
                body = await self._post_json(url, payload)
                candidates = body.get("candidates") or []
                if not candidates:
                    last_error = f"{model} returned no candidates"
                    continue
                parts = candidates[0].get("content", {}).get("parts", [])
                text = "".join(p.get("text", "") for p in parts if isinstance(p, dict)).strip()
                if text:
                    return text
                last_error = f"{model} returned empty text payload"
            except Exception as exc:
                safe_exc = sanitize_ai_error(str(exc))
                if is_auth_error_text(safe_exc):
                    saw_auth_error = True
                    last_error = f"{model}: authorization error ({safe_exc})"
                    break
                last_error = f"{model}: {safe_exc}"
        raise AiServiceUnavailableError(
            f"Gemini AI unavailable: {last_error}",
            is_auth_error=saw_auth_error,
        )

    @staticmethod
    def _extract_json_object(raw_text: str) -> dict:
        cleaned = re.sub(r"^```(?:json)?|```$", "", raw_text.strip(), flags=re.MULTILINE).strip()
        try:
            return json.loads(cleaned)
        except json.JSONDecodeError:
            match = re.search(r"\{.*\}", cleaned, flags=re.DOTALL)
            if not match:
                raise
            return json.loads(match.group(0))

    async def analyze(
        self,
        symbol: str,
        timeframe: str,
        tech: TechnicalSnapshot,
        data_source: str,
        extra_context: str = "",
    ) -> AiResearchResult:
        prompt = (
            f"Analyze live market telemetry for {symbol} ({timeframe}) from {data_source}.\n"
            f"Indicators: SMA20={tech.sma20}, EMA20={tech.ema20}, EMA50={tech.ema50}, EMA200={tech.ema200}, "
            f"RSI14={tech.rsi14}, MACD={tech.macd_line} (signal={tech.macd_signal}, hist={tech.macd_histogram}), "
            f"BB=[{tech.bb_lower}, {tech.bb_middle}, {tech.bb_upper}], ATR14={tech.atr14}, "
            f"Stoch K={tech.stochastic_k} D={tech.stochastic_d}, Support={tech.support_level}, "
            f"Resistance={tech.resistance_level}, Trend={tech.trend_label}, Volatility={tech.volatility_label}.\n"
            f"{extra_context}\n"
            "Return ONLY valid JSON with keys: "
            "bias ('BULLISH'|'BEARISH'|'NEUTRAL'), "
            "confidence_score (integer 15..88, calibrated below 90, never claim guaranteed profit), "
            "calibration_note (concise disclaimer/risk note), "
            "indicator_summary (concise quantitative multi-indicator explanation), "
            "suggested_action ('SIMULATE_BUY'|'SIMULATE_SELL'|'HOLD_WAIT')."
        )
        payload = {
            "contents": [{"role": "user", "parts": [{"text": prompt}]}],
            "generationConfig": {
                "temperature": 0.25,
                "responseMimeType": "application/json",
            },
        }
        raw = await self._generate_content(payload)
        try:
            parsed = self._extract_json_object(raw)
        except Exception as exc:
            raise AiServiceUnavailableError(f"Gemini returned invalid structured JSON: {exc}") from exc

        bias = str(parsed.get("bias", "NEUTRAL")).upper()
        if bias not in ("BULLISH", "BEARISH", "NEUTRAL"):
            bias = "NEUTRAL"

        action = str(parsed.get("suggested_action", "HOLD_WAIT")).upper()
        if action not in ("SIMULATE_BUY", "SIMULATE_SELL", "HOLD_WAIT"):
            action = "HOLD_WAIT"

        conf_raw = parsed.get("confidence_score", 50)
        try:
            conf = max(0, min(88, int(conf_raw)))
        except (TypeError, ValueError):
            conf = 50

        inferred_price = float(tech.ema20 or 0.0)
        entry_p, sl, tp = build_trade_levels(action, inferred_price, tech)
        indicator_summary = str(
            parsed.get(
                "indicator_summary",
                f"RSI(14)={tech.rsi14}, EMA20={tech.ema20}, EMA50={tech.ema50}, ATR={tech.atr14}",
            )
        )[:1500]
        reasoning = str(parsed.get("reasoning", "")).strip() or indicator_summary
        return AiResearchResult(
            symbol=symbol,
            timeframe=timeframe,
            bias=bias,
            trend=tech.trend_label,
            volatility_state=tech.volatility_label,
            confidence_score=conf,
            calibration_note=str(
                parsed.get(
                    "calibration_note",
                    "Calibrated research estimate based on live market telemetry; no profit guarantee.",
                )
            )[:500],
            indicator_summary=indicator_summary,
            suggested_action=action,
            data_source=data_source,
            market_price=inferred_price,
            analysis_timestamp_utc=datetime.now(timezone.utc).isoformat(),
            reasoning=reasoning[:800],
            confidence_basis=f"Indicator confluence across RSI(14)={tech.rsi14}, MACD hist={tech.macd_histogram}, trend={tech.trend_label}, volatility={tech.volatility_label}.",
            entry_price=entry_p,
            stop_loss=sl,
            take_profit=tp,
        )

    async def chat(
        self,
        prompt: str,
        history: list[dict[str, str]],
        market_context: str = "",
    ) -> str:
        contents: list[dict] = []
        for item in history[-10:]:
            role = "model" if item.get("role") in ("model", "assistant") else "user"
            text = str(item.get("text", "")).strip()
            if text:
                contents.append({"role": role, "parts": [{"text": text}]})

        user_block = prompt.strip()
        if market_context:
            user_block = f"[LIVE MARKET CONTEXT]\n{market_context}\n\n[USER REQUEST]\n{user_block}"
        contents.append({"role": "user", "parts": [{"text": user_block}]})

        payload = {
            "systemInstruction": {
                "parts": [
                    {
                        "text": (
                            "You are NEXUS AI, a disciplined institutional Forex & Crypto market research "
                            "and simulated paper-trading assistant. Ground answers strictly in the live telemetry "
                            "provided. Never fabricate prices, never claim guaranteed profits, and clearly remind "
                            "users that signals are for simulation and research only."
                        )
                    }
                ]
            },
            "contents": contents,
            "generationConfig": {"temperature": 0.35},
        }
        return await self._generate_content(payload)


def get_ai_provider(settings: Settings) -> AiProvider:
    if settings.ai_provider.lower() == "offline_rules":
        return RuleCalibratedResearchProvider()
    return GeminiRestAiProvider(api_key=settings.gemini_api_key)

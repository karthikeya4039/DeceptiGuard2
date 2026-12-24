from __future__ import annotations

import asyncio
import ipaddress
import logging
import re
import tempfile
from contextlib import asynccontextmanager
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any, AsyncIterator
from urllib.parse import parse_qs, urlparse

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from pydantic import BaseModel, Field, model_validator

from ml.call_transcription import (
    AudioTranscriptionError,
    AudioTranscriptionResult,
    STTUnavailableError,
    load_model as load_whisper_model,
    transcribe_audio,
)

hybrid_engine: Any = None


def _create_hybrid_engine() -> Any:
    from ml.hybrid_engine import HybridFraudEngine

    return HybridFraudEngine()


@asynccontextmanager
async def lifespan(_: FastAPI) -> AsyncIterator[None]:
    global hybrid_engine

    try:
        hybrid_engine = await asyncio.to_thread(_create_hybrid_engine)
    except Exception:
        hybrid_engine = None
        logging.getLogger(__name__).exception(
            "Could not initialize hybrid fraud engine; using deterministic analysis"
        )

    await asyncio.to_thread(load_whisper_model)
    yield


app = FastAPI(
    title="DeceptiGuard Threat Intelligence API",
    version="2.2.0",
    lifespan=lifespan,
)

NO_CLEAR_SPEECH_MESSAGE = (
    "No clear speech detected — audio appears to be music or background noise"
)


class SmsAnalyzeRequest(BaseModel):
    sender: str = Field(default="Unknown", max_length=128)
    message: str = Field(min_length=1, max_length=4000)
    channel: str = Field(default="SMS", max_length=32)


class TextAnalyzeRequest(BaseModel):
    text: str = Field(min_length=1, max_length=4000)
    source: str = Field(default="MANUAL", max_length=64)
    sender: str = Field(default="ManualInput", max_length=128)


class LinkAnalyzeRequest(BaseModel):
    url: str = Field(min_length=1, max_length=2048)
    context: str = Field(default="URL", max_length=64)


class QrAnalyzeRequest(BaseModel):
    payload: str = Field(min_length=1, max_length=4000)
    context: str = Field(default="QR", max_length=64)

    @model_validator(mode="before")
    @classmethod
    def accept_android_payload_names(cls, value: Any) -> Any:
        if isinstance(value, dict) and "payload" not in value:
            for field_name in ("qr_payload", "url", "message"):
                if value.get(field_name) is not None:
                    value = {**value, "payload": value[field_name]}
                    break
        return value


class ThreatAnalysisResponse(BaseModel):
    score: int = Field(ge=0, le=100)
    threat_score: int = Field(ge=0, le=100)
    severity: str
    reasons: list[str]
    signals: dict[str, int] = Field(default_factory=dict)
    normalized_target: str | None = None


class TextThreatAnalysisResponse(ThreatAnalysisResponse):
    action: str | None = None
    supervised_prob: float | None = Field(default=None, ge=0, le=1)
    anomaly_flag: bool | None = None
    model_version: str | None = None


class CallRecordingAnalysisResponse(TextThreatAnalysisResponse):
    transcript: str
    caller_label: str | None = None


SHORTENERS = {
    "bit.ly",
    "tinyurl.com",
    "t.co",
    "goo.gl",
    "ow.ly",
    "is.gd",
    "buff.ly",
    "cutt.ly",
    "rb.gy",
    "shorturl.at",
    "tiny.cc",
    "lnkd.in",
    "rebrand.ly",
}

HIGH_RISK_TLDS = {
    ".xyz",
    ".top",
    ".click",
    ".gq",
    ".tk",
    ".ml",
    ".ga",
    ".cf",
    ".zip",
    ".mov",
    ".loan",
    ".work",
    ".support",
    ".rest",
}

MAX_CALL_RECORDING_BYTES = 25 * 1024 * 1024
ALLOWED_AUDIO_MIME_TYPES = {
    ".aac": {"audio/aac", "audio/aacp"},
    ".flac": {"audio/flac", "audio/x-flac"},
    ".m4a": {"audio/mp4", "audio/x-m4a"},
    ".mp3": {"audio/mpeg", "audio/mp3"},
    ".ogg": {"audio/ogg", "application/ogg"},
    ".wav": {"audio/wav", "audio/x-wav", "audio/vnd.wave"},
    ".webm": {"audio/webm"},
}

BRAND_KEYWORDS = {
    "sbi",
    "hdfc",
    "icici",
    "axis",
    "pnb",
    "kotak",
    "paytm",
    "phonepe",
    "gpay",
    "bhim",
    "upi",
    "irs",
    "epfo",
    "income tax",
    "aadhaar",
    "pan",
    "dhl",
    "fedex",
    "india post",
    "amazon",
    "flipkart",
}

OFFICIAL_BRAND_DOMAINS = {
    "onlinesbi.sbi",
    "sbi.co.in",
    "hdfcbank.com",
    "icicibank.com",
    "axisbank.com",
    "pnbindia.in",
    "kotak.com",
    "paytm.com",
    "phonepe.com",
    "pay.google.com",
    "indiapost.gov.in",
    "epfindia.gov.in",
    "incometax.gov.in",
    "uidai.gov.in",
    "amazon.in",
    "amazon.com",
    "flipkart.com",
}

CREDENTIAL_PATTERNS = [
    r"\bshare\s+(?:your\s+)?(?:otp|pin|mpin|cvv|password)\b",
    r"\benter\s+(?:your\s+)?(?:otp|pin|mpin|cvv|card\s*no|account\s*no)\b",
    r"\b(?:otp|pin|mpin|cvv)\s*(?:is|:|-)?\s*\d{3,8}\b",
    r"\b(?:up[i]?\s*pin|atm\s*pin|netbanking\s*password)\b",
]

URGENCY_PATTERNS = [
    r"\b(?:urgent|immediately|within\s+\d+\s*(?:hours?|hrs?|mins?|minutes?)|last\s+chance|final\s+notice)\b",
    r"\b(?:account|card|upi|wallet|sim)\s+(?:will\s+be\s+|is\s+)?(?:blocked|suspended|deactivated|frozen|closed)\b",
    r"\b(?:kyc|pan|aadhaar|e-?kyc)\s+(?:expired|pending|verification|update|suspended)\b",
]

REWARD_PATTERNS = [
    r"\b(?:won|winner|prize|lottery|jackpot|cashback|reward|refund|claim\s+now|free\s+gift)\b",
    r"(?:₹|\brs\.?|inr|\$)\s*\d[\d,]*(?:\.\d{1,2})?\s*(?:cashback|refund|reward|bonus|prize)",
]

DELIVERY_PAYMENT_PATTERNS = [
    r"\b(?:parcel|package|courier|shipment|delivery|customs|undelivered|reschedule)\b",
    r"\b(?:payment\s+failed|due\s+amount|scan\s+qr|collect\s+money|request\s+money)\b",
]

REMOTE_AND_APK_PATTERNS = [
    r"\b(?:\.apk|install\s+(?:app|apk|file)|sideload|enable\s+unknown\s+sources)\b",
    r"\b(?:anydesk|teamviewer|quicksupport|rustdesk|screen\s*share|share\s*screen)\b",
]

QR_SCAM_PATTERNS = [
    r"\b(?:scan\s+(?:this\s+)?qr\s+(?:to\s+)?(?:receive|get|claim|refund|collect))\b",
    r"\b(?:upi\s+pin\s+(?:to\s+)?(?:receive|credit|get\s+money))\b",
]

URL_REGEX = re.compile(r"(?i)\b(?:https?://|www\.)[^\s<>\"\')]+")
UPI_URI_REGEX = re.compile(r"(?i)\bupi://[^\s<>\"\')]+")
VPA_REGEX = re.compile(r"^[A-Z0-9._-]{2,256}@[A-Z0-9.-]{2,64}$", re.IGNORECASE)
UPI_PIN_CUE = re.compile(
    r"\b(?:enter|share|tell|provide|submit)\s+(?:your\s+)?(?:upi\s+)?(?:pin|otp)\b"
    r"|\b(?:upi\s+)?pin\s+(?:to\s+)?(?:receive|claim|get|credit)\b"
    r"|\b(?:receive|get|claim|credit)\s+(?:money|funds)\s+by\s+(?:entering|sharing)\s+(?:your\s+)?(?:upi\s+)?pin\b"
)
REMOTE_TOOL_INSTRUCTION = re.compile(
    r"\b(?:install|download|open|connect|grant|allow|share|run)\b.{0,50}"
    r"\b(?:anydesk|teamviewer|quicksupport|rustdesk)\b"
    r"|\b(?:anydesk|teamviewer|quicksupport|rustdesk)\b.{0,60}"
    r"\b(?:bank|account|refund|payment|otp|pin|control|access)\b"
)
UPI_LURE_CUE = re.compile(
    r"\b(?:receive|get|claim|collect)\b.{0,32}\b(?:money|funds|refund|cashback|prize|reward)\b"
    r"|\b(?:refund|cashback|prize|reward)\b.{0,32}\b(?:claim|receive|collect)\b"
)


def _severity_for_score(score: int) -> str:
    if score >= 90:
        return "CRITICAL"
    if score >= 80:
        return "HIGH"
    if score >= 60:
        return "MEDIUM"
    if score >= 50:
        return "LOW"
    return "SAFE"


def _normalize_url(raw_url: str) -> str:
    cleaned = raw_url.strip().rstrip(".,);!?]")
    if not cleaned:
        return ""
    if cleaned.lower().startswith("www."):
        return f"https://{cleaned}"
    if "://" not in cleaned:
        return f"https://{cleaned}"
    return cleaned


def _is_ip_host(host: str) -> bool:
    clean_host = host.strip("[]")
    try:
        ipaddress.ip_address(clean_host)
        return True
    except ValueError:
        return False


def _is_official_domain(host: str) -> bool:
    h = host.lower().strip(".")
    if not h:
        return False
    for official in OFFICIAL_BRAND_DOMAINS:
        if h == official or h.endswith(f".{official}"):
            return True
    return False


def _score_url(raw_url: str) -> tuple[int, list[str], dict[str, int], str]:
    normalized = _normalize_url(raw_url)
    if not normalized:
        return 0, ["Empty or invalid URL"], {"url_signals": 0}, ""

    try:
        parsed = urlparse(normalized)
        scheme = (parsed.scheme or "").lower()
        raw_host = (parsed.hostname or "").lower().rstrip(".")
        parsed.port
        if raw_host and not _is_ip_host(raw_host):
            host = raw_host.encode("idna").decode("ascii").lower()
        else:
            host = raw_host
    except (UnicodeError, ValueError):
        return 60, ["Malformed URL host or port"], {"malformed_url": 1}, normalized

    path_and_query = f"{parsed.path or ''}?{parsed.query or ''}".lower()

    if scheme not in {"http", "https"} or not host:
        return 60, ["Non-standard or malformed URL scheme/host"], {"malformed_url": 1}, normalized

    score = 0
    reasons: list[str] = []
    signals: dict[str, int] = {
        "unencrypted_http": 0,
        "ip_host": 0,
        "shortener": 0,
        "high_risk_tld": 0,
        "brand_impersonation": 0,
        "punycode": 0,
        "suspicious_path": 0,
        "apk_or_installer_link": 0,
        "embedded_credentials": 0,
    }

    if scheme == "http":
        score += 18
        signals["unencrypted_http"] = 1
        reasons.append("Unencrypted HTTP link instead of HTTPS")

    if _is_ip_host(host):
        score += 35
        signals["ip_host"] = 1
        reasons.append(f"Direct IP address host ({host}) instead of a registered domain")

    if any(label.startswith("xn--") for label in host.split(".")):
        score += 40
        signals["punycode"] = 1
        reasons.append(f"Punycode / internationalized lookalike domain ({host})")

    if any(host == shortener or host.endswith(f".{shortener}") for shortener in SHORTENERS):
        score += 32
        signals["shortener"] = 1
        reasons.append(f"URL shortener ({host}) masks final destination")

    tld = f".{host.rsplit('.', 1)[-1]}" if "." in host else ""
    if tld in HIGH_RISK_TLDS:
        score += 30
        signals["high_risk_tld"] = 1
        reasons.append(f"High-risk top-level domain ({tld}) commonly abused in phishing")

    if not _is_official_domain(host):
        matched_brands = [
            b
            for b in BRAND_KEYWORDS
            if re.search(rf"(?<![a-z0-9]){re.escape(b)}(?![a-z0-9])", host)
        ]
        if matched_brands:
            score += 38
            signals["brand_impersonation"] = 1
            reasons.append(
                f"Brand impersonation signal ({', '.join(sorted(set(matched_brands)))}) on unverified host {host}"
            )
        elif re.search(r"-(?:login|verify|update|kyc|secure|auth|support|claim|pay)", host):
            score += 24
            signals["suspicious_path"] = 1
            reasons.append(f"Lookalike keyword structure in host ({host})")

    if any(tok in path_and_query for tok in ("login", "verify", "kyc", "update-account", "signin", "wallet", "claim")):
        if not _is_official_domain(host):
            score += 14
            signals["suspicious_path"] = 1
            reasons.append("Sensitive login/KYC/verification path on non-official domain")

    if ".apk" in (parsed.path or "").lower() or (
        "download" in path_and_query and "apk" in path_and_query
    ):
        score += 55
        signals["apk_or_installer_link"] = 1
        reasons.append("Link points to an Android APK / sideloaded installer package")

    if parsed.username is not None or parsed.password is not None:
        score += 25
        signals["embedded_credentials"] = 1
        reasons.append("URL embeds user-info before the host, which can disguise the destination")

    if not reasons:
        reasons.append(f"No high-risk URL indicators detected for {host}")

    clamped = min(score, 100)
    return clamped, reasons, signals, normalized


def _score_upi_uri(raw_uri: str) -> tuple[int, list[str], dict[str, int], str]:
    normalized = raw_uri.strip().rstrip(".,);!?]")
    signals = {
        "upi_payment": 1,
        "upi_payee_present": 0,
        "upi_payee_name_present": 0,
        "upi_amount_present": 0,
        "upi_note_present": 0,
        "upi_vpa_suspicious": 0,
        "upi_collect_or_pin": 0,
        "upi_note_risk": 0,
    }

    try:
        parsed = urlparse(normalized)
        action = (parsed.netloc or parsed.path.lstrip("/")).lower()
        if parsed.scheme.lower() != "upi" or action not in {"pay", "collect"}:
            raise ValueError("Unsupported UPI payment action")
        query = parse_qs(parsed.query, keep_blank_values=True, max_num_fields=16)
    except (UnicodeError, ValueError):
        return 60, ["Malformed or unsupported UPI payment URI"], {"malformed_upi_uri": 1}, normalized

    values = {key.lower(): entries[-1].strip() for key, entries in query.items() if entries}
    vpa = values.get("pa", "")
    payee = values.get("pn", "")
    amount = values.get("am", "")
    note = values.get("tn", "")
    reasons = ["UPI payment URI parsed"]
    score = 0

    if vpa:
        signals["upi_payee_present"] = 1
        reasons.append("UPI payee/VPA is present")
        if not VPA_REGEX.fullmatch(vpa):
            score += 22
            signals["upi_vpa_suspicious"] = 1
            reasons.append("UPI payee/VPA has an unexpected format")
    else:
        score += 22
        signals["upi_vpa_suspicious"] = 1
        reasons.append("UPI payment URI is missing its payee/VPA")

    if payee:
        signals["upi_payee_name_present"] = 1
        reasons.append("UPI payee name is specified")

    if re.search(r"\b(?:refund|claim|reward|verify|kyc|collect|receive)\b", f"{vpa} {payee}", re.IGNORECASE):
        score += 24
        signals["upi_vpa_suspicious"] = 1
        reasons.append("UPI payee/VPA contains a payment-lure or verification term")

    if amount:
        signals["upi_amount_present"] = 1
        reasons.append(f"UPI amount specified ({amount})")
        try:
            parsed_amount = Decimal(amount)
            if not parsed_amount.is_finite() or parsed_amount <= 0:
                raise InvalidOperation("Amount must be finite and positive")
        except InvalidOperation:
            score += 18
            reasons.append("UPI amount is not a valid positive number")

    if note:
        signals["upi_note_present"] = 1
        reasons.append("UPI transaction note is present")

    cue_text = " ".join((normalized, payee, note)).lower()
    if action == "collect" or UPI_PIN_CUE.search(cue_text):
        score += 65
        signals["upi_collect_or_pin"] = 1
        reasons.append("UPI collect/PIN cue could trick the recipient into authorizing a debit")
    elif UPI_LURE_CUE.search(cue_text):
        score += 35
        signals["upi_note_risk"] = 1
        reasons.append("UPI note uses a receive-money, refund, or reward lure")

    return min(score, 100), reasons, signals, normalized


def _make_response(
    score: int,
    reasons: list[str],
    signals: dict[str, int],
    normalized_target: str | None = None,
) -> ThreatAnalysisResponse:
    return ThreatAnalysisResponse(
        score=score,
        threat_score=score,
        severity=_severity_for_score(score),
        reasons=list(dict.fromkeys(reasons)),
        signals=signals,
        normalized_target=normalized_target,
    )


def _analyze_text_payload(text: str) -> ThreatAnalysisResponse:
    content = text.strip()
    lower = content.lower()
    score = 0
    reasons: list[str] = []
    signals: dict[str, int] = {
        "credential_requests": 0,
        "urgency_cues": 0,
        "reward_lures": 0,
        "delivery_or_payment": 0,
        "remote_or_apk": 0,
        "remote_access_instruction": 0,
        "qr_payment_trap": 0,
        "urls_found": 0,
        "upi_payment": 0,
        "upi_payee_present": 0,
        "upi_payee_name_present": 0,
        "upi_amount_present": 0,
        "upi_note_present": 0,
        "upi_vpa_suspicious": 0,
        "upi_collect_or_pin": 0,
        "upi_note_risk": 0,
    }

    if any(re.search(pat, lower) for pat in CREDENTIAL_PATTERNS):
        score += 38
        signals["credential_requests"] = 1
        reasons.append("Requests or exposes sensitive credentials (OTP, PIN, CVV, or password)")

    if any(re.search(pat, lower) for pat in URGENCY_PATTERNS):
        score += 28
        signals["urgency_cues"] = 1
        reasons.append("Uses urgent account suspension, freeze, or KYC deadline pressure")

    if any(re.search(pat, lower) for pat in REWARD_PATTERNS):
        score += 26
        signals["reward_lures"] = 1
        reasons.append("Contains prize, lottery, refund, or cashback lure language")

    if any(re.search(pat, lower) for pat in DELIVERY_PAYMENT_PATTERNS):
        score += 20
        signals["delivery_or_payment"] = 1
        reasons.append("References parcel delivery or payment/QR action")

    if any(re.search(pat, lower) for pat in REMOTE_AND_APK_PATTERNS):
        score += 50
        signals["remote_or_apk"] = 1
        reasons.append("Push for APK installation, sideloading, or remote screen/device control")

    if REMOTE_TOOL_INSTRUCTION.search(lower):
        score += 32
        signals["remote_access_instruction"] = 1
        reasons.append("Instructs the recipient to use a remote-access tool in a payment or account context")

    if any(re.search(pat, lower) for pat in QR_SCAM_PATTERNS):
        score += 32
        signals["qr_payment_trap"] = 1
        reasons.append("Classic QR/UPI reversal lure (claiming you must scan or enter PIN to receive funds)")

    urls = URL_REGEX.findall(content)
    signals["urls_found"] = len(urls)
    for raw_u in urls:
        u_score, u_reasons, u_signals, _ = _score_url(raw_u)
        for key, value in u_signals.items():
            if value:
                signals[f"url_{key}"] = max(signals.get(f"url_{key}", 0), value)
        if u_score > 0:
            score = max(score, min(100, score + max(20, u_score // 2)))
            reasons.extend(u_reasons)

    upi_uris = UPI_URI_REGEX.findall(content)
    for raw_uri in upi_uris:
        upi_score, upi_reasons, upi_signals, _ = _score_upi_uri(raw_uri)
        score = min(100, score + upi_score)
        reasons.extend(upi_reasons)
        for key, value in upi_signals.items():
            signals[key] = max(signals[key], value)

    active_categories = sum(
        1
        for k in (
            "credential_requests",
            "urgency_cues",
            "reward_lures",
            "delivery_or_payment",
            "remote_or_apk",
            "qr_payment_trap",
        )
        if signals[k] > 0
    )
    if active_categories >= 2 and urls:
        score = min(100, score + 14)
        reasons.append("Combines social-engineering pressure with an external link")

    if not reasons:
        reasons.append("No phishing or scam indicators detected")

    clamped = min(score, 100)
    target = _normalize_url(urls[0]) if urls else (
        upi_uris[0].strip().rstrip(".,);!?]") if upi_uris else None
    )
    return _make_response(clamped, reasons, signals, target)


def _score_with_hybrid_ml(
    text: str,
    heuristic_score: int,
    heuristic_reasons: list[str],
    channel: str | None = None,
) -> tuple[int, list[str], dict[str, Any] | None]:
    score = min(100, max(0, int(heuristic_score)))
    reasons = list(dict.fromkeys(heuristic_reasons))
    if hybrid_engine is None:
        return score, reasons, None

    prediction_text = f"{channel}: {text}" if channel else text
    prediction = hybrid_engine.predict(prediction_text)
    ml_score = min(100, max(0, int(prediction["risk_score"])))
    merged_reasons = list(dict.fromkeys([*reasons, *prediction["reasons"]]))
    # Keep borderline model scores from raising deterministic safe classifications.
    if ml_score >= 70:
        score = max(score, ml_score)
    return score, merged_reasons, prediction


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok", "service": "deceptiguard-backend", "version": "2.2.0"}


@app.get("/")
def root() -> dict[str, str]:
    return health()


@app.post("/analyze/sms", response_model=ThreatAnalysisResponse)
def analyze_sms(payload: SmsAnalyzeRequest) -> ThreatAnalysisResponse:
    if not payload.message.strip():
        raise HTTPException(status_code=400, detail="Message must not be empty")
    heuristic = _analyze_text_payload(payload.message)
    score, reasons, _ = _score_with_hybrid_ml(
        payload.message,
        heuristic.score,
        heuristic.reasons,
    )
    return _make_response(
        score,
        reasons,
        heuristic.signals,
        heuristic.normalized_target,
    )


@app.post(
    "/analyze/text",
    response_model=TextThreatAnalysisResponse,
    response_model_exclude_unset=True,
)
def analyze_text(payload: TextAnalyzeRequest) -> TextThreatAnalysisResponse:
    if not payload.text.strip():
        raise HTTPException(status_code=400, detail="Text must not be empty")
    heuristic = _analyze_text_payload(payload.text)
    score, reasons, prediction = _score_with_hybrid_ml(
        payload.text,
        heuristic.score,
        heuristic.reasons,
    )
    response = _make_response(
        score,
        reasons,
        heuristic.signals,
        heuristic.normalized_target,
    )
    if prediction is None:
        return TextThreatAnalysisResponse(**response.model_dump())
    return TextThreatAnalysisResponse(
        **response.model_dump(),
        action=prediction["action"],
        supervised_prob=prediction["supervised_prob"],
        anomaly_flag=prediction["anomaly_flag"],
        model_version=prediction["model_version"],
    )


@app.post("/analyze/link", response_model=ThreatAnalysisResponse)
def analyze_link(payload: LinkAnalyzeRequest) -> ThreatAnalysisResponse:
    if not payload.url.strip():
        raise HTTPException(status_code=400, detail="URL must not be empty")
    score, reasons, signals, normalized = _score_url(payload.url)
    score, reasons, _ = _score_with_hybrid_ml(
        normalized or payload.url,
        score,
        reasons,
    )
    return _make_response(score, reasons, signals, normalized or None)


@app.post("/analyze/qr", response_model=ThreatAnalysisResponse)
def analyze_qr(payload: QrAnalyzeRequest) -> ThreatAnalysisResponse:
    raw = payload.payload.strip()
    if not raw:
        raise HTTPException(status_code=400, detail="QR payload must not be empty")

    lower = raw.lower()
    if lower.startswith("upi://"):
        score, reasons, signals, normalized = _score_upi_uri(raw)
        score, reasons, _ = _score_with_hybrid_ml(raw, score, reasons)
        return _make_response(score, reasons, signals, normalized or None)

    if lower.startswith(("http://", "https://", "www.")):
        score, reasons, signals, normalized = _score_url(raw)
        score, reasons, _ = _score_with_hybrid_ml(
            normalized or raw,
            score,
            reasons,
        )
        return _make_response(score, reasons, signals, normalized or None)

    heuristic = _analyze_text_payload(raw)
    score, reasons, _ = _score_with_hybrid_ml(
        raw,
        heuristic.score,
        heuristic.reasons,
    )
    return _make_response(
        score,
        reasons,
        heuristic.signals,
        heuristic.normalized_target,
    )


@app.post(
    "/analyze/call-recording",
    response_model=CallRecordingAnalysisResponse,
    response_model_exclude_unset=True,
)
async def analyze_call_recording(
    file: UploadFile = File(...),
    caller_label: str | None = Form(default=None, max_length=128),
) -> CallRecordingAnalysisResponse:
    suffix = Path(file.filename or "").suffix.lower()
    content_type = (file.content_type or "").split(";", 1)[0].strip().lower()
    if suffix not in ALLOWED_AUDIO_MIME_TYPES:
        raise HTTPException(status_code=415, detail="Unsupported audio file extension")
    if content_type not in ALLOWED_AUDIO_MIME_TYPES[suffix]:
        raise HTTPException(status_code=415, detail="Unsupported audio MIME type")

    temp_path: Path | None = None
    try:
        total_bytes = 0
        with tempfile.NamedTemporaryFile(
            mode="wb",
            suffix=suffix,
            delete=False,
        ) as temp_file:
            temp_path = Path(temp_file.name)
            while True:
                chunk = await file.read(64 * 1024)
                if not chunk:
                    break
                total_bytes += len(chunk)
                if total_bytes > MAX_CALL_RECORDING_BYTES:
                    raise HTTPException(
                        status_code=413,
                        detail="Audio file exceeds the 25 MB limit",
                    )
                temp_file.write(chunk)

        if total_bytes == 0:
            raise HTTPException(status_code=400, detail="Audio file must not be empty")

        try:
            transcript = await asyncio.to_thread(transcribe_audio, temp_path)
        except STTUnavailableError as exc:
            raise HTTPException(status_code=503, detail=str(exc)) from exc
        except AudioTranscriptionError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except Exception as exc:
            logging.getLogger(__name__).exception("Call recording transcription failed")
            raise HTTPException(
                status_code=502,
                detail="Could not transcribe the uploaded call recording",
            ) from exc

        if isinstance(transcript, AudioTranscriptionResult):
            if not transcript.has_clear_speech:
                response = _make_response(
                    0,
                    [NO_CLEAR_SPEECH_MESSAGE],
                    {"speech_detected": 0, "non_speech_audio": 1},
                )
                return CallRecordingAnalysisResponse(
                    **response.model_dump(),
                    transcript="",
                    caller_label=caller_label,
                )
            transcript = transcript.transcript

        transcript = transcript.strip()
        if not transcript:
            response = _make_response(
                0,
                [NO_CLEAR_SPEECH_MESSAGE],
                {"speech_detected": 0, "non_speech_audio": 1},
            )
            return CallRecordingAnalysisResponse(
                **response.model_dump(),
                transcript="",
                caller_label=caller_label,
            )

        caller_context = (
            f" Caller label: {caller_label.strip()}."
            if caller_label and caller_label.strip()
            else ""
        )
        analysis_text = f"{transcript}{caller_context}"
        heuristic = _analyze_text_payload(analysis_text)
        score, reasons, prediction = await asyncio.to_thread(
            _score_with_hybrid_ml,
            analysis_text,
            heuristic.score,
            heuristic.reasons,
            channel="call",
        )
        response = _make_response(
            score,
            reasons,
            heuristic.signals,
            heuristic.normalized_target,
        )
        metadata = {}
        if prediction is not None:
            metadata = {
                "action": prediction["action"],
                "supervised_prob": prediction["supervised_prob"],
                "anomaly_flag": prediction["anomaly_flag"],
                "model_version": prediction["model_version"],
            }
        return CallRecordingAnalysisResponse(
            **response.model_dump(),
            transcript=transcript,
            caller_label=caller_label,
            **metadata,
        )
    finally:
        if temp_path is not None:
            try:
                temp_path.unlink(missing_ok=True)
            except OSError:
                logging.getLogger(__name__).exception(
                    "Could not remove temporary call recording"
                )
        await file.close()
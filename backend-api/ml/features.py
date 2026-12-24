import re
from urllib.parse import urlparse

SHORTENERS = ("bit.ly", "tinyurl.com", "t.co", "rb.gy", "is.gd", "goo.gl", "ow.ly")
SUSPICIOUS_TLDS = (".xyz", ".top", ".click", ".loan", ".work", ".zip", ".gq", ".tk")
SCAM_KEYWORDS = (
    "urgent",
    "blocked",
    "kyc",
    "otp",
    "verify",
    "suspended",
    "claim",
    "reward",
    "refund",
    "pin",
    "arrest",
    "customs",
)

URL_RE = re.compile(r"https?://[^\s]+", re.IGNORECASE)


def extract_features(text: str) -> dict:
    lower = text.lower()
    urls = URL_RE.findall(text)
    has_url = int(len(urls) > 0)

    shortener_flag = 0
    suspicious_tld_flag = 0
    punycode_flag = 0
    url_len = 0

    if urls:
        url_len = len(urls[0])
        try:
            host = (urlparse(urls[0]).hostname or "").lower()
        except (UnicodeError, ValueError):
            host = ""
        shortener_flag = int(any(s in host for s in SHORTENERS))
        suspicious_tld_flag = int(host.endswith(SUSPICIOUS_TLDS))
        punycode_flag = int("xn--" in host)

    keyword_hits = sum(1 for kw in SCAM_KEYWORDS if kw in lower)
    digit_ratio = sum(c.isdigit() for c in text) / max(len(text), 1)

    return {
        "has_url": has_url,
        "url_len": url_len,
        "shortener_flag": shortener_flag,
        "suspicious_tld_flag": suspicious_tld_flag,
        "punycode_flag": punycode_flag,
        "keyword_hits": keyword_hits,
        "text_len": len(text),
        "digit_ratio": round(digit_ratio, 4),
        "upi_uri_flag": int("upi://" in lower),
        "upi_payee_flag": int("pa=" in lower),
        "upi_amount_flag": int("am=" in lower),
        "upi_collect_flag": int("collect" in lower),
        "anydesk_flag": int("anydesk" in lower),
        "teamviewer_flag": int("teamviewer" in lower),
        "arrest_flag": int("arrest" in lower),
        "impersonation_flag": int("impersonat" in lower),
    }


def feature_vector(text: str) -> list[float]:
    f = extract_features(text)
    return [
        float(f["has_url"]),
        float(f["url_len"]),
        float(f["shortener_flag"]),
        float(f["suspicious_tld_flag"]),
        float(f["punycode_flag"]),
        float(f["keyword_hits"]),
        float(f["text_len"]),
        float(f["digit_ratio"]),
        float(f["upi_uri_flag"]),
        float(f["upi_payee_flag"]),
        float(f["upi_amount_flag"]),
        float(f["upi_collect_flag"]),
        float(f["anydesk_flag"]),
        float(f["teamviewer_flag"]),
        float(f["arrest_flag"]),
        float(f["impersonation_flag"]),
    ]
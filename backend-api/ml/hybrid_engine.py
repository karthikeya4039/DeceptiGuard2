from pathlib import Path
import joblib
import numpy as np

from ml.features import extract_features, feature_vector

ARTIFACT_DIR = Path(__file__).resolve().parent / "artifacts"
ACTIONS = ("ALLOW", "WARN", "BLOCK")
HIGH_SUPERVISED_PROBABILITY = 0.8


class HybridFraudEngine:
    def __init__(self, artifact_dir: Path | None = None) -> None:
        base = artifact_dir or ARTIFACT_DIR
        self.sup_model = joblib.load(base / "supervised.joblib")
        self.unsup_model = joblib.load(base / "unsupervised.joblib")
        self.q_table = joblib.load(base / "rl_policy.joblib")

    def predict(self, text: str) -> dict:
        x = np.array([feature_vector(text)], dtype=np.float64)
        feats = extract_features(text)

        # Stage 1: Supervised probability [0.0, 1.0]
        p_sup = float(self.sup_model.predict_proba(x)[0][1])

        # Stage 2: Unsupervised anomaly detection (-1 = anomaly, 1 = normal)
        iso_pred = int(self.unsup_model.predict(x)[0])
        anomaly_flag = 1 if iso_pred == -1 else 0

        # Stage 3: RL action selection from Q-table
        sup_bin = 0 if p_sup < 0.35 else (1 if p_sup < 0.70 else 2)
        action_idx = int(np.argmax(self.q_table[sup_bin, anomaly_flag]))
        action = ACTIONS[action_idx]

        # Blended 0-100 risk score (clamped)
        raw_score = (p_sup * 85.0) + (anomaly_flag * 15.0)
        risk_score = max(0, min(100, int(round(raw_score))))
        scam_indicators = any(
            feats[name]
            for name in (
                "shortener_flag",
                "suspicious_tld_flag",
                "punycode_flag",
                "upi_uri_flag",
                "upi_payee_flag",
                "upi_amount_flag",
                "upi_collect_flag",
                "anydesk_flag",
                "teamviewer_flag",
                "arrest_flag",
                "impersonation_flag",
            )
        ) or feats["keyword_hits"] > 0
        if (
            anomaly_flag
            and p_sup < HIGH_SUPERVISED_PROBABILITY
            and not scam_indicators
        ):
            risk_score = min(risk_score, 79)

        if risk_score < 50:
            severity = "SAFE"
        elif risk_score < 60:
            severity = "LOW"
        elif risk_score < 80:
            severity = "MEDIUM"
        elif risk_score < 90:
            severity = "HIGH"
        else:
            severity = "CRITICAL"

        reasons: list[str] = []
        if feats["shortener_flag"]:
            reasons.append("Shortened URL detected")
        if feats["suspicious_tld_flag"]:
            reasons.append("Suspicious top-level domain detected")
        if feats["punycode_flag"]:
            reasons.append("Punycode / lookalike domain detected")
        if feats["keyword_hits"] > 0:
            reasons.append(f"{feats['keyword_hits']} scam keyword(s) found")
        if anomaly_flag:
            reasons.append("Unsupervised anomaly detected vs normal baseline")

        return {
            "risk_score": risk_score,
            "severity": severity,
            "action": action,
            "supervised_prob": round(p_sup, 4),
            "anomaly_flag": bool(anomaly_flag),
            "reasons": reasons or ["No strong fraud signals detected"],
            "model_version": "hybrid-v1",
        }
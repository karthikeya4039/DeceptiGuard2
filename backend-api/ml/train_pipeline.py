from pathlib import Path
import joblib
import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

from ml.features import feature_vector

ARTIFACT_DIR = Path(__file__).resolve().parent / "artifacts"
ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)

# Replace or expand with your labeled SMS/URL dataset (1 = scam/phishing, 0 = safe)
SAMPLES = [
    ("Your OTP for login is 482910. Do not share with anyone.", 0),
    ("Meeting moved to 4 PM tomorrow in room 204.", 0),
    ("Your order has been delivered by Amazon India.", 0),
    ("SBI statement for May is ready on the official portal.", 0),
    ("Lunch at 1:30 PM near the library?", 0),
    ("upi://pay?pa=merchant%40okaxis&pn=Local%20Store&am=125.50&tn=Coffee", 0),
    ("Visit the official SBI portal at https://onlinesbi.sbi/retail/login.htm", 0),
    ("Secure SBI account page: https://secure.accounts.sbi.co.in/retail/login", 0),
    ("URGENT! Your bank KYC is blocked. Verify at http://bit.ly/3xFake", 1),
    ("Account suspended! Claim reward now http://sbi-update.xyz/login", 1),
    ("Share OTP immediately to avoid card block http://tinyurl.com/kyc9", 1),
    ("Refund pending! Enter PIN at http://xn--bnk-4sa.top/claim", 1),
    ("Police customs notice: pay fine now via http://rb.gy/payfine", 1),
    ("UPI collect request: enter your PIN to receive a refund at upi://collect?pa=refund-claim%40unknown", 1),
    ("Install AnyDesk and TeamViewer so we can reverse your bank charge.", 1),
    ("Police arrest warning: an impersonating officer demands an immediate fine payment.", 1),
]


def main() -> None:
    X = np.array([feature_vector(text) for text, _ in SAMPLES], dtype=np.float64)
    y = np.array([label for _, label in SAMPLES], dtype=np.int64)

    # 1. Supervised Learning: scaled Logistic Regression classifier
    sup_model = make_pipeline(
        StandardScaler(),
        LogisticRegression(max_iter=1000, random_state=42),
    )
    sup_model.fit(X, y)
    joblib.dump(sup_model, ARTIFACT_DIR / "supervised.joblib")

    # 2. Unsupervised Learning: Isolation Forest fitted on legitimate samples
    X_normal = X[y == 0]
    unsup_model = IsolationForest(contamination=0.1, random_state=42)
    unsup_model.fit(X_normal)
    joblib.dump(unsup_model, ARTIFACT_DIR / "unsupervised.joblib")

    # 3. Reinforcement Learning: Q-table policy over (sup_bin, anomaly_flag)
    # Actions: 0 = ALLOW, 1 = WARN, 2 = BLOCK
    q_table = np.zeros((3, 2, 3), dtype=np.float64)
    rewards = {
        (0, 0): [2.0, -0.5, -2.0],
        (0, 1): [0.0, 1.5, -1.0],
        (1, 0): [-1.0, 2.0, -0.5],
        (1, 1): [-3.0, 1.5, 1.0],
        (2, 0): [-8.0, 1.0, 3.0],
        (2, 1): [-10.0, 0.5, 4.0],
    }
    for (risk_bin, anomaly_flag), r_vec in rewards.items():
        q_table[risk_bin, anomaly_flag] = r_vec

    joblib.dump(q_table, ARTIFACT_DIR / "rl_policy.joblib")
    print(f"Saved ML artifacts to {ARTIFACT_DIR}")


if __name__ == "__main__":
    main()
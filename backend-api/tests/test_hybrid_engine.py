import numpy as np

from ml.hybrid_engine import HybridFraudEngine


class FixedProbabilityModel:
    def __init__(self, probability: float):
        self.probability = probability

    def predict_proba(self, features):
        return [[1 - self.probability, self.probability]]


class AnomalyModel:
    def predict(self, features):
        return [-1]


def make_engine(probability: float) -> HybridFraudEngine:
    engine = HybridFraudEngine.__new__(HybridFraudEngine)
    engine.sup_model = FixedProbabilityModel(probability)
    engine.unsup_model = AnomalyModel()
    engine.q_table = np.zeros((3, 2, 3))
    return engine


def test_anomaly_alone_does_not_make_benign_text_high_risk():
    result = make_engine(0.79).predict("A quiet afternoon at the park.")

    assert result["anomaly_flag"] is True
    assert result["risk_score"] == 79
    assert result["severity"] == "MEDIUM"


def test_scam_indicator_can_combine_with_anomaly_for_high_risk():
    result = make_engine(0.79).predict("URGENT: account blocked.")

    assert result["anomaly_flag"] is True
    assert result["risk_score"] >= 80

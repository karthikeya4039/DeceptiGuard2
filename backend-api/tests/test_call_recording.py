from pathlib import Path

import pytest
from fastapi.testclient import TestClient

import main
import ml.call_transcription as call_transcription
from ml.call_transcription import AudioTranscriptionResult, STTUnavailableError

client = TestClient(main.app)


def test_call_recording_uses_transcript_and_caller_context_then_deletes_temp_file(
    monkeypatch,
):
    observed_paths: list[Path] = []
    predictions: list[str] = []

    def fake_transcriber(path: Path) -> str:
        observed_paths.append(path)
        assert path.exists()
        return "The police will arrest you unless you pay immediately."

    class FakeHybridEngine:
        def predict(self, text: str) -> dict:
            predictions.append(text)
            return {
                "risk_score": 85,
                "action": "BLOCK",
                "supervised_prob": 0.9,
                "anomaly_flag": True,
                "reasons": ["Model detected vishing"],
                "model_version": "test",
            }

    monkeypatch.setattr(main, "transcribe_audio", fake_transcriber)
    monkeypatch.setattr(main, "hybrid_engine", FakeHybridEngine())

    response = client.post(
        "/analyze/call-recording",
        files={"file": ("call.wav", b"test audio", "audio/wav")},
        data={"caller_label": "Unknown bank officer"},
    )

    assert response.status_code == 200
    result = response.json()
    assert result["transcript"] == "The police will arrest you unless you pay immediately."
    assert result["caller_label"] == "Unknown bank officer"
    assert result["score"] == result["threat_score"] == 85
    assert result["action"] == "BLOCK"
    assert predictions and predictions[0].startswith("call:")
    assert "Unknown bank officer" in predictions[0]
    assert len(observed_paths) == 1
    assert not observed_paths[0].exists()


def test_call_recording_reports_unavailable_stt_and_deletes_temp_file(monkeypatch):
    observed_paths: list[Path] = []

    def unavailable_transcriber(path: Path) -> str:
        observed_paths.append(path)
        raise STTUnavailableError("STT provider is not installed")

    monkeypatch.setattr(main, "transcribe_audio", unavailable_transcriber)

    response = client.post(
        "/analyze/call-recording",
        files={"file": ("call.wav", b"test audio", "audio/wav")},
    )

    assert response.status_code == 503
    assert response.json()["detail"] == "STT provider is not installed"
    assert len(observed_paths) == 1
    assert not observed_paths[0].exists()


def test_call_recording_rejects_non_audio_upload():
    response = client.post(
        "/analyze/call-recording",
        files={"file": ("notes.txt", b"not audio", "text/plain")},
    )

    assert response.status_code == 415


def test_call_recording_returns_safe_information_when_speech_is_unclear(monkeypatch):
    class UnexpectedHybridEngine:
        def predict(self, text: str) -> dict:
            raise AssertionError("Unclear speech must not be sent to fraud scoring")

    monkeypatch.setattr(
        main,
        "transcribe_audio",
        lambda path: AudioTranscriptionResult(
            transcript="hallucinated song lyrics",
            average_speech_length_seconds=0.2,
            average_no_speech_probability=0.95,
            speech_duration_seconds=0.2,
            has_clear_speech=False,
        ),
    )
    monkeypatch.setattr(main, "hybrid_engine", UnexpectedHybridEngine())

    response = client.post(
        "/analyze/call-recording",
        files={"file": ("music.wav", b"song audio", "audio/wav")},
    )

    assert response.status_code == 200
    result = response.json()
    assert result["score"] == result["threat_score"] == 0
    assert result["severity"] == "SAFE"
    assert result["transcript"] == ""
    assert result["reasons"] == [main.NO_CLEAR_SPEECH_MESSAGE]


def test_transcriber_enables_vad_and_filters_high_no_speech_segments(monkeypatch):
    options: dict = {}

    class FakeModel:
        def transcribe(self, audio_path: str, **kwargs):
            options.update(kwargs)
            return (
                [
                    type(
                        "Segment",
                        (),
                        {
                            "start": 0.0,
                            "end": 0.4,
                            "text": "song lyric hallucination",
                            "no_speech_prob": 0.95,
                        },
                    )(),
                    type(
                        "Segment",
                        (),
                        {
                            "start": 0.4,
                            "end": 0.7,
                            "text": "unclear",
                            "no_speech_prob": 0.2,
                        },
                    )(),
                ],
                None,
            )

    monkeypatch.setattr(call_transcription, "_model", FakeModel())
    result = call_transcription.transcribe_audio(Path("unused.wav"))

    assert options["vad_filter"] is True
    assert result.transcript == "unclear"
    assert result.speech_duration_seconds == pytest.approx(0.3)
    assert result.has_clear_speech is False

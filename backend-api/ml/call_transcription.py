import logging
import os
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Any


class STTUnavailableError(RuntimeError):
    pass


class AudioTranscriptionError(RuntimeError):
    pass


@dataclass(frozen=True)
class AudioTranscriptionResult:
    transcript: str
    average_speech_length_seconds: float
    average_no_speech_probability: float
    speech_duration_seconds: float
    has_clear_speech: bool


WHISPER_MODEL_SIZE = os.environ.get("WHISPER_MODEL_SIZE", "base").strip() or "base"
NO_SPEECH_PROBABILITY_THRESHOLD = 0.6
MIN_SPEECH_DURATION_SECONDS = 1.0
MIN_AVERAGE_SPEECH_LENGTH_SECONDS = 0.5

_logger = logging.getLogger(__name__)
_model: Any = None
_model_error: STTUnavailableError | None = None
_model_initialization_attempted = False
_model_lock = threading.Lock()


def load_model() -> None:
    global _model, _model_error, _model_initialization_attempted

    with _model_lock:
        if _model_initialization_attempted:
            return
        _model_initialization_attempted = True

        try:
            from faster_whisper import WhisperModel
        except ImportError as exc:
            detail = f"Missing STT dependency 'faster-whisper': {type(exc).__name__}: {exc}"
            _model_error = STTUnavailableError(detail)
            _logger.exception(detail)
            return

        try:
            _model = WhisperModel(
                WHISPER_MODEL_SIZE,
                device="cpu",
                compute_type="int8",
                local_files_only=True,
            )
        except Exception as exc:
            detail = (
                f"faster-whisper could not initialize the local "
                f"{WHISPER_MODEL_SIZE!r} model with local_files_only=True: "
                f"{type(exc).__name__}: {exc}"
            )
            _model_error = STTUnavailableError(detail)
            _logger.exception(detail)


def transcribe_audio(audio_path: Path) -> AudioTranscriptionResult:
    model = _model
    if model is None:
        detail = str(
            _model_error
            or STTUnavailableError(
                "faster-whisper model has not been initialized; "
                "FastAPI startup did not complete."
            )
        )
        raise STTUnavailableError(detail)

    try:
        segments, _ = model.transcribe(
            str(audio_path),
            beam_size=1,
            vad_filter=True,
        )
        transcript_parts: list[str] = []
        speech_lengths: list[float] = []
        no_speech_probabilities: list[float] = []
        for segment in segments:
            no_speech_probability = float(
                getattr(segment, "no_speech_prob", 1.0)
            )
            no_speech_probabilities.append(no_speech_probability)
            duration = max(0.0, float(segment.end) - float(segment.start))
            segment_text = segment.text.strip()
            if (
                segment_text
                and duration > 0
                and no_speech_probability <= NO_SPEECH_PROBABILITY_THRESHOLD
            ):
                transcript_parts.append(segment_text)
                speech_lengths.append(duration)

        speech_duration = sum(speech_lengths)
        average_speech_length = (
            speech_duration / len(speech_lengths) if speech_lengths else 0.0
        )
        average_no_speech_probability = (
            sum(no_speech_probabilities) / len(no_speech_probabilities)
            if no_speech_probabilities
            else 1.0
        )
        has_clear_speech = (
            speech_duration >= MIN_SPEECH_DURATION_SECONDS
            and average_speech_length >= MIN_AVERAGE_SPEECH_LENGTH_SECONDS
        )
        return AudioTranscriptionResult(
            transcript=" ".join(transcript_parts).strip(),
            average_speech_length_seconds=average_speech_length,
            average_no_speech_probability=average_no_speech_probability,
            speech_duration_seconds=speech_duration,
            has_clear_speech=has_clear_speech,
        )
    except Exception as exc:
        detail = (
            f"faster-whisper failed to transcribe the audio: {type(exc).__name__}: {exc}"
        )
        logging.getLogger(__name__).exception(detail)
        raise AudioTranscriptionError(detail) from exc

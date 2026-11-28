# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["faster-whisper>=1.2,<2","huggingface-hub>=0.27,<1"]
# ///
"""Transcribe PCM on the wearer's computer. Only model downloads use the network."""
import io
import sys
import wave
import numpy as np
from faster_whisper import WhisperModel
from huggingface_hub import snapshot_download

if __name__ == "__main__":
    audio = sys.stdin.buffer.read()
    folder = snapshot_download("Systran/faster-whisper-tiny", revision="d90ca5fe260221311c53c58e660288d3deb8d356",
                               allow_patterns=["config.json","model.bin","tokenizer.json","vocabulary.*"],
                               local_files_only=False)
    model = WhisperModel(folder, device="cpu", compute_type="int8")
    with wave.open(io.BytesIO(audio)) as wav:
        if wav.getnchannels()!=1 or wav.getsampwidth()!=2 or wav.getframerate()!=8000:
            raise ValueError("Expected mono 8 kHz Halo PCM.")
        pcm = np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2").astype(np.float32) / 32768
    samples = np.interp(np.arange(len(pcm)*2) / 2, np.arange(len(pcm)), pcm).astype(np.float32)
    segments, _ = model.transcribe(samples, beam_size=3)
    print(" ".join(segment.text.strip() for segment in segments).strip())

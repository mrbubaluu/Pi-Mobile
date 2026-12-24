"""One local recognizer per worker. Input is length-prefixed 16 kHz, mono, signed PCM."""
import json
import os
from pathlib import Path
import struct
import sys
import numpy as np


def load():
    if os.getenv("PI_SPEECH_ENGINE") != "whisper":
        try:
            import onnx_asr
            import onnxruntime as ort
            opts = ort.SessionOptions()
            opts.intra_op_num_threads = 3
            opts.inter_op_num_threads = 1
            opts.add_session_config_entry("session.intra_op.allow_spinning", "0")
            path = Path(os.environ.get("PI_MOBILE_HOME", Path.home()/".config/pi-mobile"))/"parakeet"
            model = onnx_asr.load_model("nemo-parakeet-tdt-0.6b-v3", path=path, quantization="int8",
                                        providers=["CPUExecutionProvider"], sess_options=opts)
            return "Parakeet v3", model.recognize
        except Exception:
            print("Parakeet no está disponible. Se usará Whisper local.", file=sys.stderr)
    from faster_whisper import WhisperModel
    whisper = WhisperModel(os.getenv("WHISPER_MODEL","small"), device="cpu", compute_type="int8",
                           cpu_threads=3, local_files_only=True)
    def transcribe(samples):
        segments, _ = whisper.transcribe(samples, language="es",beam_size=3,vad_filter=True)
        return " ".join(s.text.strip() for s in segments)
    return "Whisper", transcribe


def precise(samples):
    from faster_whisper import WhisperModel
    path = Path(os.environ.get("PI_MOBILE_HOME",Path.home()/".config/pi-mobile"))/"turbo"
    model = WhisperModel(str(path),device="cpu",compute_type="int8",cpu_threads=3,local_files_only=True)
    return " ".join(s.text.strip() for s in model.transcribe(samples,language="es",beam_size=3,vad_filter=True)[0])


engine, recognize = load()
if "--warm" in sys.argv:
    recognize(np.zeros(16000,dtype=np.float32))
while header := sys.stdin.buffer.read(4):
    length, = struct.unpack("<I",header)
    quality = bool(length & 0x80000000)
    length &= 0x7fffffff
    if not 8000 <= length <= 3840000 or length % 2:
        break
    pcm = sys.stdin.buffer.read(length)
    if len(pcm) != length:
        break
    try:
        samples = np.frombuffer(pcm,dtype="<i2").astype(np.float32)/32768
        result = (precise if quality else recognize)(samples).strip() if np.max(np.abs(samples)) > 0.0007 else ""
        print(json.dumps(dict(text=result,engine="Whisper Turbo" if quality else engine)),flush=True)
    except Exception:
        print('{"error":true}',flush=True)
    finally:
        del pcm, samples

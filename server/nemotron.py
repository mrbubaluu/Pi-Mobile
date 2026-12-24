"""320 ms ONNX RNN-T. One set of weights, fresh caches per utterance."""
import json
from pathlib import Path
import re

import numpy as np
import onnxruntime as ort

BLOCK = 5120  # 32 mel frames at 16 kHz
HALF_FFT = 256
BLANK = 13087
CACHES = ('pre_cache', 'cache_last_channel', 'cache_last_time', 'cache_last_channel_len')


def mel_filters():
    # Slaney scale: linear to 1 kHz, logarithmic above; unit-area triangles.
    step = np.log(6.4) / 27
    mel = np.linspace(0, 15 + np.log(8) / step, 130)
    hz = np.where(mel < 15, mel * 1000 / 15, 1000 * np.exp((mel - 15) * step))
    freq = np.fft.rfftfreq(512, 1 / 16000)
    left, center, right = hz[:-2, None], hz[1:-1, None], hz[2:, None]
    slopes = np.minimum((freq-left)/(center-left), (right-freq)/(right-center))
    return (np.maximum(slopes, 0) * 2 / (right-left)).astype(np.float32)


class Model:
    def __init__(self, directory, threads=2):
        root = Path(directory)
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = threads
        opts.inter_op_num_threads = 1
        opts.add_session_config_entry('session.intra_op.allow_spinning', '0')
        opts.enable_cpu_mem_arena = False
        self.encoder, self.decoder, self.joint = (
            ort.InferenceSession(str(root / (name + '.onnx')), opts, providers=['CPUExecutionProvider'])
            for name in ('encoder', 'decoder', 'joint'))
        self.vocab = json.loads((root / 'vocab.json').read_text())
        self.languages = json.loads((root / 'languages.json').read_text())['promptDictionary']
        self.filters = mel_filters()
        self.window = np.pad(np.hanning(400), 56).astype(np.float32)


class Stream:
    def __init__(self, model, language='auto'):
        self.model = model
        mask = np.zeros((1, 128), np.float32)
        mask[0, model.languages[language]] = 1
        self.inputs = dict(language_mask=mask, audio_length=np.array([32], np.int32))
        for entry in model.encoder.get_inputs():
            if entry.name in CACHES:
                dtype = np.int32 if entry.name.endswith('_len') else np.float32
                self.inputs[entry.name] = np.zeros(entry.shape, dtype)
        state = np.zeros((2, 1, 640), np.float32)
        self.prediction = self._predict(BLANK, state, state)
        self.buffer = np.zeros(HALF_FFT, np.float32)
        self.previous = 0.0
        self.peak = 0.0
        self.pieces = []
        self.closed = False

    def _predict(self, token, h, c):
        return self.model.decoder.run(None, dict(token=np.array([[token]], np.int64), h=h, c=c))

    def _step(self):
        # Level only the recognizer input, never the microphone signal used for barge-in.
        # Fast attack/release for speaker changes. Independent of transport packet size.
        raw = self.buffer[:BLOCK + 512]
        self.peak = max(float(np.max(np.abs(raw))), self.peak * .12)
        gain = min(32.0, .5 / self.peak) if self.peak >= .003 else 1.0
        filtered = raw.copy()
        filtered[1:] -= .97 * raw[:-1]
        filtered[0] -= .97 * self.previous
        self.previous = raw[BLOCK-1]
        filtered *= gain
        frames = np.lib.stride_tricks.sliding_window_view(filtered, 512)[::160][:32]
        power = np.abs(np.fft.rfft(frames * self.model.window)) ** 2
        mel = np.log(self.model.filters @ power.T + 2**-24)
        self.inputs['audio_signal'] = mel[None].astype(np.float32, copy=False)
        encoded, length, *updated = self.model.encoder.run(None, self.inputs)
        self.inputs.update(zip(CACHES, updated, strict=True))
        self.buffer = self.buffer[BLOCK:].copy()
        for frame in encoded[0, :int(length[0])]:
            for _ in range(10):  # bound work even on pathological output
                pred, h, c = self.prediction
                logits, = self.model.joint.run(None, dict(encoder_output=frame[None, None], decoder_output=pred))
                token = int(logits.argmax())
                if token == BLANK:
                    break
                self.pieces.append(self.model.vocab[str(token)])
                self.prediction = self._predict(token, h, c)

    def feed(self, pcm, final=False):
        """Accept up to 320 ms of little-endian PCM16. A partial is never a command."""
        if self.closed or len(pcm) % 2 or len(pcm) > BLOCK * 2:
            raise ValueError('Bloque de voz no válido')
        if pcm:
            samples = np.frombuffer(pcm, '<i2').astype(np.float32) / 32768
            self.buffer = np.concatenate((self.buffer, samples))
        self.closed = final
        if final:
            # Keep the 256-sample STFT context at each boundary.
            samples_left = len(self.buffer) - HALF_FFT
            self.buffer = np.pad(self.buffer, (0, (-samples_left) % BLOCK + HALF_FFT))
        while len(self.buffer) >= BLOCK + 512:
            self._step()
        text = re.sub(r'<[a-z]{2}-[A-Z]{2}>', '', ''.join(self.pieces)).replace('▁', ' ')
        return ' '.join(text.split())

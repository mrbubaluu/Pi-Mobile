"""One local recognizer. One length-prefixed PCM16 packet -> one JSON reply."""
import json
import os
from pathlib import Path
import struct
import sys

import numpy as np

HOME = Path(os.environ.get('PI_MOBILE_HOME', Path.home()/'.config/pi-mobile'))
DATA, FINISH, CANCEL, PRECISE = 1, 2, 3, 4


def precise(pcm):
    from faster_whisper import WhisperModel
    model = WhisperModel(str(HOME/'turbo'), device='cpu', compute_type='int8', cpu_threads=3,
                         local_files_only=True)
    audio = np.frombuffer(pcm, '<i2').astype(np.float32)/32768
    segments, _ = model.transcribe(audio, language='es', beam_size=3, vad_filter=True)
    return ' '.join(s.text.strip() for s in segments)


def main():
    turbo = '--turbo' in sys.argv
    if not turbo:
        from nemotron import Model, Stream, BLOCK
        model = Model(HOME/'nemotron')
        Stream(model).feed(bytes(BLOCK * 2), final=True)
    stream = None
    total = 0
    signal = False
    while header := sys.stdin.buffer.read(4):
        length, = struct.unpack('<I', header)
        op, length = length >> 24, length & 0xffffff
        if length > 3840000 or length % 2:
            break
        pcm = sys.stdin.buffer.read(length)
        if len(pcm) != length:
            break
        try:
            text = ''
            if pcm and not signal:
                samples = np.frombuffer(pcm, '<i2')
                signal = samples.max() > 23 or samples.min() < -23
                del samples
            if turbo:
                if op != PRECISE or length < 8000:
                    raise ValueError()
                if signal:
                    text = precise(pcm)
            elif op == DATA:
                total += length
                if not 0 < length <= 20480 or total > 3840000:
                    raise ValueError()
                if stream is None:
                    stream = Stream(model)
                for i in range(0, length, BLOCK * 2):
                    text = stream.feed(pcm[i:i+BLOCK * 2])
            elif op == FINISH:
                if stream is None or total < 8000:
                    raise ValueError()
                if signal:
                    text = stream.feed(b'', final=True)
            elif op == 0:  # complete recording from an older client
                if length < 8000 or stream is not None:
                    raise ValueError()
                if signal:
                    stream = Stream(model)
                    for i in range(0, length, BLOCK * 2):
                        stream.feed(pcm[i:i+BLOCK * 2])
                    text = stream.feed(b'', final=True)
            elif op != CANCEL:
                raise ValueError()
            if op != DATA:
                stream, total, signal = None, 0, False
            elif not signal:
                text = ''
            print(json.dumps(dict(text=text.strip())), flush=True)
        except Exception:
            stream, total, signal = None, 0, False
            print('{"error":true}', flush=True)
        finally:
            del pcm
        if turbo:
            break  # release the entire process before warming the fast model again


if __name__ == '__main__':
    main()

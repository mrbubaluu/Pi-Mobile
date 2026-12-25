"""Compare one CPU recognizer at a time. Input: mono 16 kHz PCM16LE files, no header."""
import argparse
import os
from pathlib import Path
import resource
import sys
import time

os.environ['OPENBLAS_NUM_THREADS'] = '1'
os.environ['HF_HUB_OFFLINE'] = '1'
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'server'))
from nemotron import Model, Stream


def memory():
    return round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)


def main():
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('engine', choices=['parakeet', 'nemotron'])
    args.add_argument('model', type=Path)
    args.add_argument('clips', nargs='+', type=Path)
    args.add_argument('--realtime', action='store_true', help='Pace packets at microphone speed')
    args.add_argument('--text', action='store_true', help='Print final transcripts (public fixtures only)')
    args.add_argument('--threads', choices=[1, 2, 3], type=int, default=2)
    opt = args.parse_args()
    start = time.monotonic()
    if opt.engine == 'nemotron':
        model = Model(opt.model, opt.threads)
        Stream(model).feed(bytes(10240), final=True)
    else:
        import onnx_asr
        import onnxruntime as ort
        options = ort.SessionOptions()
        options.intra_op_num_threads = opt.threads
        options.inter_op_num_threads = 1
        options.add_session_config_entry('session.intra_op.allow_spinning', '0')
        model = onnx_asr.load_model('nemo-parakeet-tdt-0.6b-v3', path=opt.model, quantization='int8',
                                    providers=['CPUExecutionProvider'], sess_options=options)
        model.recognize(np.zeros(16000, np.float32))
    print(f'{opt.engine} warm_s={time.monotonic()-start:.2f} peak_MiB={memory()}')
    for index, file in enumerate(opt.clips):
        size = file.stat().st_size
        if not 0 < size <= 60 * 32000 or size % 2:
            raise ValueError('Se espera PCM16 mono de hasta 60 s')
        data = file.read_bytes()
        start = time.monotonic()
        stream = Stream(model) if opt.engine == 'nemotron' else None
        elapsed = []
        for offset in range(0, size, 2560):  # 80 ms packets, no future samples
            packet = data[offset:offset+2560]
            if opt.realtime:
                due = start + (offset + len(packet)) / 32000
                time.sleep(max(0, due - time.monotonic()))
            if stream:
                before = time.monotonic()
                stream.feed(packet)
                elapsed.append(time.monotonic()-before)
        end = time.monotonic()
        if stream:
            text = stream.feed(b'', final=True)
        else:
            text = model.recognize(np.frombuffer(data, '<i2').astype(np.float32) / 32768)
        done = time.monotonic()
        duration = size / 32000
        rtf = (sum(elapsed) + (done-end)) / duration
        tail = done - (start + duration if opt.realtime else end)
        print(f'{index+1}: audio_s={duration:.2f} rtf={rtf:.3f} '
              f'packet_max_ms={1000*max(elapsed, default=0):.0f} '
              f'{"tail" if opt.realtime else "flush"}_ms={tail*1000:.0f} peak_MiB={memory()}')
        if opt.text:
            print(text)


if __name__ == '__main__':
    main()

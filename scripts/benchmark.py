"""Run from a directory containing Spanish FLEURS dev.tsv, dev/, parakeet/ and turbo/."""
import sys, csv, re, time, unicodedata, statistics, subprocess
from pathlib import Path
import numpy as np


def norm(text):
    return re.findall(r"\w+", unicodedata.normalize("NFC", text).casefold())


def edits(a, b):
    row = list(range(len(b)+1))
    for i, x in enumerate(a):
        prev, row = row, [i+1]
        for j, y in enumerate(b):
            row.append(min(row[-1]+1, prev[j+1]+1, prev[j]+(x != y)))
    return row[-1]


clips = {}
with open("dev.tsv") as data:
    for key, name, reference, *_ in csv.reader(data, delimiter="\t", quoting=csv.QUOTE_NONE):
        if key in clips:
            continue
        pcm = subprocess.check_output(["ffmpeg","-v","error","-i","dev/"+name,"-f","s16le","-"])
        clips[key] = (name, norm(reference), np.frombuffer(pcm, "<i2").astype("float32") / 32768)
        if len(clips) == 20:
            break

started = time.perf_counter()
name = sys.argv[1]
if name == "parakeet":
    import onnx_asr
    import onnxruntime as ort
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=3
    opts.inter_op_num_threads=1
    model=onnx_asr.load_model("nemo-parakeet-tdt-0.6b-v3",path="parakeet",quantization="int8",
                             sess_options=opts,providers=["CPUExecutionProvider"])
    transcribe = model.recognize
else:
    from faster_whisper import WhisperModel
    model = WhisperModel(str(Path(name).resolve()) if name == "turbo" else name, device="cpu",
                         compute_type="int8", cpu_threads=3, local_files_only=True)
    def transcribe(x):
        return " ".join(s.text for s in model.transcribe(x, language="es",beam_size=3,vad_filter=True)[0])
print(name, "load", round(time.perf_counter()-started,3))
times, errors, words, duration = [],0,0,0
for file, reference, samples in clips.values():
    started = time.perf_counter()
    hyp = norm(transcribe(samples))
    times.append(time.perf_counter()-started)
    n = edits(reference,hyp)
    print(file, round(times[-1], 3), n, len(reference))
    errors += n
    words += len(reference)
    duration += len(samples)/16000
print(name,"seconds",round(duration,2),"WER",round(100*errors/words,2),errors,words,
      "total",round(sum(times),2),"median",round(statistics.median(times),2),"rtf",round(sum(times)/duration,3))


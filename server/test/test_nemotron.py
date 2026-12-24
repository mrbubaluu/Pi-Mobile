"""Exercise the incremental recognizer with no downloads or live service."""
from pathlib import Path
import sys
import unittest
from types import SimpleNamespace
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from nemotron import BLANK, BLOCK, CACHES, Model, Stream, mel_filters


class FakeEncoder:
    def __init__(self):
        self.frames = []

    def get_inputs(self):
        return [SimpleNamespace(name=name, shape=(1,)) for name in CACHES]

    def run(self, _, inputs):
        self.frames.append(inputs['audio_signal'])
        return np.ones((1, 1, 1)), [1], *(inputs[key] + 1 for key in CACHES)


def fake_model():
    model = Model.__new__(Model)
    model.encoder = FakeEncoder()
    model.languages = {'auto': 101}
    model.vocab = {'0': '▁Hola'}
    model.filters = mel_filters()
    model.window = np.pad(np.hanning(400), 56).astype(np.float32)
    model.decoder = SimpleNamespace(run=lambda _, args: (args['token'], args['h'], args['c']))
    model.joint = SimpleNamespace(run=lambda _, args: [np.eye(1, BLANK + 1, 0 if args['decoder_output'].item() == BLANK else BLANK)])
    return model


class StreamingTest(unittest.TestCase):
    def test_packets_do_not_change_mels_or_predictor(self):
        pcm = np.random.default_rng(42).integers(-30000, 30000, BLOCK * 3 + 1, dtype='<i2').tobytes()
        runs = []
        for size in (1280, 2560, BLOCK * 2):
            model = fake_model()
            stream = Stream(model)
            for i in range(0, len(pcm), size):
                partial = stream.feed(pcm[i:i+size])
                self.assertLess(len(stream.buffer), BLOCK + 512)
            self.assertEqual(partial, 'Hola')
            self.assertEqual(stream.feed(b'', final=True), partial)
            self.assertEqual(len(model.encoder.frames), 4)
            for key in CACHES:
                self.assertEqual(stream.inputs[key].item(), 4)
            runs.append(model.encoder.frames)
        for run in runs[1:]:
            np.testing.assert_allclose(run, runs[0], atol=1e-5)

    def test_boundaries_and_reset(self):
        model = fake_model()
        for samples in (1, BLOCK - 1, BLOCK):
            stream = Stream(model)
            self.assertEqual(stream.feed(bytes(samples * 2), final=True), 'Hola')
            self.assertEqual(stream.inputs[CACHES[0]].item(), 1)
            with self.assertRaises(ValueError):
                stream.feed(b'')
        self.assertEqual(Stream(model).feed(b'', final=True), '')
        self.assertEqual(len(model.encoder.frames), 3)

    def test_bad_packet(self):
        stream = Stream(fake_model())
        for data in (b'x', bytes(BLOCK * 2 + 2)):
            with self.assertRaises(ValueError):
                stream.feed(data)


if __name__ == '__main__':
    unittest.main()

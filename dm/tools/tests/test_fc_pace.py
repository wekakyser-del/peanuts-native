"""Capture the denominator, cap changes and matching of per-frame diagnostics."""
from importlib.util import module_from_spec, spec_from_file_location
from pathlib import Path
import unittest

spec = spec_from_file_location('fc_pace', Path(__file__).resolve().parents[1] / 'fc_pace.py')
fc = module_from_spec(spec)
spec.loader.exec_module(fc)


class Pace(unittest.TestCase):
    def test_floor_requests(self):
        def pace(n, fps, floor):
            return (f'pace up to frame {n} (5.0 s): interval 1 100 %; {fps} fps; GPU busy p50/p90 11/23 ms; '
                    f'GPU clock floor {floor}')

        _, rows = fc.analyze([
            '[fc-mode] scene=play target=40', pace(180, 36, 'KGSL 0 %'),
            pace(370, 35, 'KGSL 100 %'), pace(570, 40, 'not available'),
            '[fc-mode] scene=menu target=30', pace(700, 22, 'KGSL 100 %'),
            '[fc-mode] scene=play target=60', pace(900, 58, 'KGSL 100 %'), pace(1100, 57.9, 'KGSL 100 %'),
        ], 0)
        report = fc.describe(rows['40'])
        self.assertIn('KGSL 100% requests=1/2', report)
        self.assertIn('below 90% of cap=1/3', report)
        self.assertNotIn('at least 58', report)
        self.assertIn('at least 58 fps=1/2 (50.0%)', fc.describe(rows['60']))

    def test_panel_samples(self):
        def pace(n):
            return f'pace up to frame {n} (5.0 s): interval 1 100 %; 40 fps; GPU busy p50/p90 9/12 ms'

        def panel(n, hz):
            return (f'panel up to frame {n}: refresh 8.33 ms ({hz} Hz, measured); on-screen for 1 / 2 / 3 / 4+ '
                    'refreshes: 0 / 3 / 290 / 4 frames, no timing 2, discarded 1')

        _, samples = fc.analyze([
            '[fc-mode] scene=play target=40', pace(100), panel(300, 120), pace(400),
            '[fc-mode] scene=play target=40', panel(500, 120), pace(600), panel(650, 90),
            '[fc-mode] scene=menu target=30', panel(800, 120),
            '[fc-mode] scene=play target=40', pace(900), panel(1100, 120),
        ], 0)
        self.assertEqual([s['panel'] for s in samples['40'] if 'panel' in s], [(0, 3, 290, 4)])
        self.assertIn('=0/3/290/4', fc.describe(samples['40']))

    def test_match_by_cap(self):
        def pace(frame, fps):
            return f'pace up to frame {frame} (5.0 s): interval 1 100 %; {fps} fps; GPU busy p50/p90 9/12 ms'

        meta, samples = fc.analyze([
            'env DM_RES_SCALE=0.75', 'settings: Upscaler sgsr1 (yours)',
            '[fc-mode] scene=play target=40 battery=36.0C', pace(100, 15),
            '[fc-mode] scene=menu target=30', pace(200, 20),
            '[fc-mode] scene=play target=40', pace(300, 20),
            'pace cost up to frame 300, texture prepare 4.2 ms, waited for a core 2.3 ms',
            '[texture-cost] frame=300 gpu_writes_ms=1.5', '[texture-cost] frame=301 gpu_writes_ms=5.5',
            '[fc-present] linear_trial=1', pace(400, 25),
            '[fc-mode] scene=play target=45', pace(500, 44),
            '[fc-temp] battery=41.5C charging=no'
        ], .1)
        self.assertEqual(set(samples), {'40', '45'})
        self.assertEqual(len(samples['40']), 2)
        self.assertEqual(samples['40'][0]['gpu_writes_ms'], 1.5)
        self.assertEqual(samples['40'][0]['wait'], 2.3)
        self.assertIn('1 (50.00%)', fc.describe(samples['40']))
        self.assertEqual(meta['peak_C'], 41.5)
        self.assertEqual(meta['trials'], 1)
        self.assertEqual(meta['scale'], '0.75')
        self.assertEqual(meta['upscaler'], 'sgsr1')

"""Exercise the production GPU floor against synthetic completion windows."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class Governor(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'C compiler required')
    def test_paced_governor(self):
        src = (Path(__file__).resolve().parents[3] / 'dm/gfx/vk_android/vka_dev.c').read_text()
        inputs = src[src.index('enum { FSPAN ='):src.index('// The period the floor aims at')]
        floor = src[src.index('void vka_floor_span('):src.index('void vka_floor_stats(')]
        program = r"""
#include <assert.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#define VLOG(...) ((void)0)
#define VKA_ENV(key, value) (value)
#define VKA_ENVF(key, value) (value)
static struct { int perf_hint; } V;
static int64_t period = 25000000;
static int64_t vka_floor_period_ns(void) { return period; }
""" + inputs + floor + r"""
static int window(uint64_t f, int med, int high, int misses, int hints, int ceiling) {
    for (int i = 0; i < 30; ++i) {
        int ms = i < misses ? 28 : i >= 25 ? high : med;
        vka_floor_span(f - 3 - i, ms * 1000000ull);
    }
    atomic_store(&vka_fc_hints, hints);
    return floor_auto(ceiling, f);
}
int main(void) {
    g_kg_host = 1;
    assert(window(60, 19, 23, 0, 0, 100) == 100);
    assert(window(120, 22, 23, 0, 32, 100) == 100);
    assert(window(180, 19, 25, 0, 32, 100) == 100);
    assert(window(240, 19, 23, 0, 32, 100) == 0);
    assert(window(300, 19, 23, 1, 32, 100) == 0);
    // The last two are slow, even though p90 is still 23 ms.
    vka_floor_span(298, 28000000);
    assert(floor_auto(100, 301) == 100);
    assert(window(700, 19, 23, 0, 32, 100) == 100);
    assert(window(1201, 19, 23, 0, 32, 100) == 0);
    assert(window(1261, 19, 23, 0, 0, 100) == 100);
    period = 22222222;
    assert(window(2200, 18, 21, 0, 32, 100) == 0);
    assert(window(2260, 18, 24, 0, 32, 100) == 100);
    assert(window(4200, 18, 21, 0, 32, 0) == 0);
    period = 16666667;
    assert(window(4500, 13, 20, 0, 32, 100) == 100);
    assert(window(5100, 13, 16, 0, 32, 100) == 100);
    period = 25000000;
    V.perf_hint = 1;
    assert(window(7200, 19, 23, 0, 32, 100) == 100);
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            exe = Path(tmp) / 'floor'
            subprocess.run(['cc', '-std=c11', '-Wall', '-Werror', '-O2', '-x', 'c', '-', '-o', str(exe)],
                           input=program, text=True, check=True)
            subprocess.run([str(exe)], cwd=tmp, check=True)

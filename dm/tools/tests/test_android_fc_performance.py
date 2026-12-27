"""Exercise FC 27's temporary caps with simulated Android readings and the host's actual rate mask format."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

SRC = Path(__file__).resolve().parents[3] / 'android/app/src'
JAVA = SRC / 'main/java/dev/nxnative/android'
TEST = SRC / 'jvmtest/java/dev/nxnative/android/FcPerformanceJvmTest.java'


@unittest.skipUnless(shutil.which('javac') and shutil.which('java'), 'no JDK')
class FcPerformanceTest(unittest.TestCase):
    def test_heat_and_recovery(self):
        with tempfile.TemporaryDirectory() as d:
            stub = Path(d) / 'BuildConfig.java'
            stub.write_text('package dev.nxnative.android; public final class BuildConfig { public static final String NX_PROFILES = ""; }')
            sources = [JAVA / name for name in ('Profile.java', 'FrameRateCaps.java', 'FcScene.java', 'FcWorkers.java', 'FcLoad.java', 'FcPerformance.java')]
            subprocess.run(['javac', '-Xlint:all', '-Werror', '-encoding', 'UTF-8', '-d', d, *sources, stub, TEST], check=True)
            subprocess.run(['java', '-ea', '-cp', d, 'dev.nxnative.android.FcPerformanceJvmTest'], check=True)

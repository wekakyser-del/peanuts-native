"""Check natural and in-pass boundaries in the production replay chunker."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class Handoff(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'C compiler required')
    def test_first_part(self):
        src = (Path(__file__).resolve().parents[2] / 'gfx/vk_android/vka_exec.c').read_text()
        begin = src[src.index('    extern _Atomic int vka_fc_hints;'):src.index('    g_t_begin +=', src.index('    extern _Atomic int vka_fc_hints;'))]
        check = src[src.index('#define VKA_CHUNK_PASS_DEFAULT'):src.index('static uint64_t g_cur_fence;', src.index('static inline void chunk_check'))]
        program = r"""
#include <assert.h>
#include <stdatomic.h>
#include <stdint.h>
#include <string.h>
#define NCHUNK 32
#define VLOG(...) ((void)0)
#define vka_gp_split() 0
#define vka_rp_open_for(...) (!natural)
#define vka_rp_split_ok(...) natural
#define vka_rp_end() ((void)0)
#define vka_rp_depth(w,h) 0
static int natural, g_cb=1, g_nx, g_chunk_draws, g_first_draws, g_early_credit, g_heavy_pass;
static uint64_t g_stat_draws, g_chunk_d0, vka_n_rp;
static int normal=-1, pass=-1;
static int setting(const char *name, int def) {
    int v=!strcmp(name,"DM_VK_CHUNK") ? normal : !strcmp(name,"DM_VK_CHUNK_PASS") ? pass : -1;
    return v>=0?v:def;
}
#define VKA_ENV(key,def) setting(key,def)
static void chunk(void) { ++g_nx; g_chunk_d0=g_stat_draws; }
_Atomic int vka_fc_hints;
static void begin(int hint) {
    g_stat_draws=0;
    vka_fc_hints=hint;
""" + begin + "\n}\n" + check + r"""
static void draw(int count, int boundary, int expected) {
    g_stat_draws=count;
    natural=boundary;
    chunk_check();
    assert(g_nx==expected);
}
int main(void) {
    begin(0); draw(100,1,0); draw(150,1,1);
    begin(64); draw(95,1,0); draw(96,0,0); draw(110,1,1);
    draw(260,0,1); draw(299,1,1); draw(300,1,2); draw(450,0,3);
    begin(64); draw(149,0,0); draw(150,0,1); draw(300,1,2);
    begin(16); draw(150,0,1); draw(300,0,1); draw(450,0,2);
    normal=0; pass=0; begin(64); draw(500,1,0); draw(501,0,0);
    normal=120; pass=140; begin(64); draw(100,1,0); draw(120,1,1); draw(260,0,2);
    normal=-1; pass=150; begin(64); draw(96,1,1); draw(246,0,2);
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / 'part'
            subprocess.run(['cc', '-std=c11', '-O2', '-Werror', '-x', 'c', '-', '-o', binary],
                           input=program, text=True, check=True)
            subprocess.run([binary], cwd=tmp, check=True)

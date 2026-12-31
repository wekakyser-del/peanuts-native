"""Check production vertex record handling against unconditional application."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

GFX = Path(__file__).resolve().parents[2] / 'gfx'


class VertexRebind(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'C compiler required')
    def test_rebind(self):
        obj = (GFX / 'nvn/nvn_obj.h').read_text()
        src = (GFX / 'vk_android/vka_draw.c').read_text()
        records = obj[obj.index('typedef struct { int32_t first, n; uint32_t st[16];'):
                      obj.index('typedef struct { int32_t stage, index; uint64_t addr, size; } p_bind_buf;')]
        state = src[src.index('    case OP_BIND_VATTR:'):src.index('    case OP_BIND_UBO:')]
        code = r'''
#include <stdint.h>
#include <assert.h>
#include <string.h>
enum { OP_BIND_VATTR, OP_BIND_VSTREAM, OP_BIND_VBUF, OP_BIND_VBUF1 };
typedef struct { uint32_t stride, divisor; } vs_st;
typedef struct { uint64_t address, size; } NVNbufferRange;
''' + records + r'''
typedef struct {
    uint32_t attr[16]; int nattr; vs_st stream[16]; int nstream; NVNbufferRange vbuf[16];
    uint64_t s_vfmt, s_vbuf;
} State;
static int g_vin_skip, g_vattr_clear;
static uint64_t stamp;
static uint64_t vka_stamp(void) { return ++stamp; }
static void apply(State *d, uint32_t op, const void *a) {
    switch (op) {
''' + state + r'''
    }
}
static State cached, plain;
static void check(uint32_t op, const void *a) {
    State before = cached;
    g_vin_skip = 0; apply(&plain, op, a);
    g_vin_skip = 1; apply(&cached, op, a);
    if (cached.s_vfmt == before.s_vfmt) {
        assert(cached.nattr == before.nattr && cached.nstream == before.nstream);
        assert(!memcmp(cached.attr, before.attr, sizeof cached.attr));
        assert(!memcmp(cached.stream, before.stream, sizeof cached.stream));
    }
    if (cached.s_vbuf == before.s_vbuf) assert(!memcmp(cached.vbuf, before.vbuf, sizeof cached.vbuf));
    plain.s_vfmt = cached.s_vfmt; plain.s_vbuf = cached.s_vbuf;
    assert(!memcmp(&cached, &plain, sizeof plain));
}
int main(void) {
    g_vattr_clear = 1;
    p_bind_vattr a = {0, 3, {1, 2, 3}};
    p_bind_vstream s = {0, 2, {{4, 0}, {8, 1}}};
    p_bind_vbuf1 b = {1, 64, 0x123456780000ull};
    p_bind_vbuf many = {1, 1, {{b.addr, b.size}}};
    check(OP_BIND_VATTR, &a); check(OP_BIND_VSTREAM, &s); check(OP_BIND_VBUF1, &b);
    State first = cached;
    for (int i = 0; i < 2000; ++i) {
        check(OP_BIND_VATTR, &a); check(OP_BIND_VSTREAM, &s); check(OP_BIND_VBUF, &many);
    }
    assert(!memcmp(&cached, &first, sizeof first));
    a.n = 1; check(OP_BIND_VATTR, &a); assert(cached.nattr == 1 && !cached.attr[2]);
    a.first = 2; check(OP_BIND_VATTR, &a); assert(!cached.attr[0] && cached.attr[2] == 1);
    g_vattr_clear = 0; a.first = 1; check(OP_BIND_VATTR, &a); assert(cached.attr[2] == 1);
    s.st[1].divisor = 2; check(OP_BIND_VSTREAM, &s);
    b.addr += 1ull << 32; check(OP_BIND_VBUF1, &b); assert(cached.vbuf[1].address == b.addr);
    b.size--; check(OP_BIND_VBUF1, &b); assert(cached.vbuf[1].size == b.size);
    State prior = cached;
    a.first = -1; s.n = 17; b.index = 16;
    check(OP_BIND_VATTR, &a); check(OP_BIND_VSTREAM, &s); check(OP_BIND_VBUF1, &b);
    assert(!memcmp(&cached, &prior, sizeof prior));
}
'''
        with tempfile.TemporaryDirectory() as tmp:
            exe = Path(tmp) / 'bind'
            subprocess.run(['cc', '-std=c11', '-Wall', '-Werror', '-O2', '-x', 'c', '-', '-o', exe],
                           input=code, text=True, check=True)
            subprocess.run([exe], check=True)

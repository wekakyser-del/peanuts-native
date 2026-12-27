"""Compare replay's cached graphics segments with the binding walker's full fill."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

DM = Path(__file__).resolve().parents[2]
VK = DM / 'gfx/vk_android'


class DrawMemo(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'needs a C compiler')
    def test_rebound_c0(self):
        src = (VK / 'vka_draw.c').read_text()
        types = src[src.index('typedef struct { VkBuffer buf; VkDeviceSize off; } c0_at;'):
                    src.index('static struct { int valid; vka_gmem_gen_t gen;')]
        segment = src[src.index('static void drv_key('):src.index("// Raw global memory's table")]
        code = r'''
        #include <assert.h>
        #include <string.h>
        #include <vulkan/vulkan_core.h>
        #include "vka_bind.h"
        typedef struct {
            vka_bstate b;
            uint64_t s_ssbo[VKA_NSTAGE], s_tex[VKA_NSTAGE], s_push;
        } vka_dstate;
        typedef struct { VkBuffer buf; VkDeviceSize off; void *ptr; } vka_span;
        static struct { unsigned ub_align; } V;
        static int g_drv_memo = 1, g_drv_stamp, fail;
        static uint64_t g_dm_hit, g_dm_miss, g_dm_stamp;
        static unsigned char data[128][DMSH_DRV_SIZE];
        static unsigned used;
        static int vka_scratch(size_t size, size_t align, vka_span *s) {
            if (fail) return 0;
            assert(size <= DMSH_DRV_SIZE && used < 128);
            *s = (vka_span){(VkBuffer)1, used, data[used]};
            used++;
            return 1;
        }
        ''' + types + segment + r'''
        static void check(vka_dstate *d, int stage, int bank) {
            VkDescriptorBufferInfo bi;
            unsigned char reference[DMSH_DRV_SIZE];
            vka_drv_fill(&d->b, stage, bank, 0, reference);
            assert(drv_seg(d, stage, bank, 0, &bi, NULL));
            assert(bi.range == vka_drv_size(bank) && bi.offset < used);
            assert(!memcmp(reference, data[bi.offset], bi.range));
        }
        int main(void) {
            for (int stamps = 0; stamps <= 1; stamps++) {
                g_drv_stamp = stamps;
                for (int st = 0; st < VKA_NSTAGE; st++) {
                    memset(g_dm, 0, sizeof g_dm);
                    used = 0;
                    vka_dstate d = {0};
                    d.b.samples = 1;
                    check(&d, st, 0);
                    d.s_ssbo[st]++;
                    check(&d, st, 0);
                    assert(used == (st == 5 ? 2 : 1));
                    for (unsigned i = 0; i < 16; i++) {
                        d.b.ssbo[st][i] = (vka_range){0x100000004ULL + i, i + 8};
                        d.s_ssbo[st]++;
                        check(&d, st, 0);
                        d.s_ssbo[st]++;
                        check(&d, st, 0);
                    }
                    d.b.base_instance = 13;
                    check(&d, st, 0);
                    d.b.samples = 4;
                    check(&d, st, 0);
                    check(&d, st, 2);
                    check(&d, st, DMSH_PUSH_BANK);
                    if (st == 5) continue;
                    VkDescriptorBufferInfo bi;
                    fail = 1;
                    d.b.base_instance++;
                    assert(!drv_seg(&d, st, 0, 0, &bi, NULL));
                    fail = 0;
                    check(&d, st, 0);
                }
            }
        }
        '''
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / 'memo'
            subprocess.run(['cc', '-std=gnu11', '-O2', '-Werror', '-I', VK,
                            '-I', DM / 'third_party/vulkan-headers/include',
                            '-x', 'c', '-', VK / 'vka_bind.c', '-o', binary],
                           input=code, text=True, check=True)
            subprocess.run([binary], check=True)

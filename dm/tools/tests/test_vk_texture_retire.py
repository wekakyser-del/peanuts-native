"""Exercise the production texture queue with mock images, fences and upload calls."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class TextureRetire(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'needs a C compiler')
    def test_pending_retired_and_overlapping(self):
        source = (Path(__file__).resolve().parents[2] / 'gfx/vk_android/vka_tex.c').read_text()
        start = source.index('    if (g_ngw) {', source.index('void vka_tex_prepare('))
        block = source[start:source.index('    phase = tex_phase(2', start)]
        slots = source[source.index('enum { TEX_SLOTS'):source.index('static vka_img *live_first(')]
        code = r'''
        #include <assert.h>
        #include <stdint.h>
        #include <stdlib.h>
        #include <stdatomic.h>
        #define VLOG(...) ((void)0)
        #define VKA_ENV(k,d) cache
        #define GWIX_N 1
        #define GW_OPAQUE 1
        #define vksx_clear(x) ((void)0)
        #define gwix_index_from(i) (++rebuild)
        #define gwf_clear(f) (*(f)=0)
        #define gwf_add(f,a,b) (++*(f))
        #define img_pool_dead(im) ((im)->dead)
        #define upload_tracked(im,t,cb) (++(im)->uploads)
        #define upload_fill(im,t,cb) (++(im)->uploads)
        typedef struct { uint64_t size; } layout;
        typedef struct vka_img {
            uint8_t *mem; layout L; int serial,d,track,dead,uploads,from_mem,gpu_owned,vpool,gw_seen;
            int live_ix;
            struct vka_img *mnext;
        } vka_img;
        typedef vka_img tex_t;
        typedef struct { uint64_t lo,hi,fence,seq,kind,value; void *data; } gw_t;
        #define VKA_LIVE_T vka_img
        #include "vka_livemap.h"
        static vkl_index g_lvx;
        static vka_img images[100], **g_live;
        static int g_livecap, g_nlive, g_ngw, g_gwf, g_gwtbf, rebuild, cache;
        static _Atomic int g_ngw_atom, g_gw_tb;
        static uint64_t g_live_gen, g_gw_done, g_gw_late, completed;
        static gw_t g_gw[4];
        static uint64_t vka_done(void) { return completed; }
        static int img_by_mem(const void *a,const void *b) {
            uintptr_t x=(uintptr_t)(*(vka_img *const *)a)->mem, y=(uintptr_t)(*(vka_img *const *)b)->mem;
            return (x>y)-(x<y);
        }
        ''' + slots + r'''
        static void prepare(void) {
        ''' + block + r'''
        }
        int main(void) {
            for (int n=0;n<100;n++) {
                int at = 99-n;
                images[at].mem=(uint8_t *)(uintptr_t)(100+at*10);
                images[at].L.size=at==0 ? 1000 : 8;
                live_add(&images[at]);
                images[at].from_mem=1;
                storage_note(&images[at]);
            }
            for (int r=0;r<4;r++) {
                cache=(r!=0); if (r==3) g_live_gen++;
                images[50].gpu_owned=(r==2);
                for (int n=0;n<100;n++) images[n].uploads=0;
                g_ngw=g_ngw_atom=g_gwf=4; g_gwtbf=g_gw_tb=1; rebuild=0;
                g_gw[0]=(gw_t){500,501,0,1};
                g_gw[1]=(gw_t){600,610,2,2};
                g_gw[2]=(gw_t){700,710,4,3,1,1};
                g_gw[3]=(gw_t){608,610,2,4};
                completed=1; prepare();
                assert(g_ngw==4 && !rebuild && g_gwf==4 && g_gwtbf==1);
                completed=2; prepare();
                assert(g_ngw==2 && g_ngw_atom==2 && rebuild==1 && g_gwf==2 && g_gwtbf==1);
                assert(g_gw[0].seq==1 && g_gw[1].seq==3);
                assert(images[0].uploads==2 && images[50].uploads==(r==2?0:1) && !images[51].uploads);
                completed=4; prepare();
                assert(g_ngw==1 && g_gwf==1 && !g_gwtbf && !g_gw_tb && images[60].uploads==1);
                g_gw[0].fence=4; prepare();
                assert(!g_ngw && !g_ngw_atom && !g_gwf && images[40].uploads==1);
            }
            // A non-storage addition does not invalidate the sorted list.
            vka_img extra={.mem=(uint8_t *)(uintptr_t)600, .L={10}};
            uint64_t gen=g_live_gen;
            live_add(&extra);
            assert(g_live_gen==gen);
            extra.from_mem=1;
            storage_note(&extra);
            assert(g_live_gen>gen);
            g_gw[0]=(gw_t){600,610,2,5}; g_ngw=1; prepare();
            assert(extra.uploads==1);
            live_del(&extra);
            g_gw[0]=(gw_t){600,610,2,6}; g_ngw=1; prepare();
            assert(extra.uploads==1);
            for (int j=0;j<100;j++) slot_mark(&g_refresh_slots,j,0);
            live_del(&images[98]); // last image took slot 1
            assert(slot_next(&g_refresh_slots,0,g_nlive)==1);
            assert(g_live[1]==&images[0]);
            assert(slot_next(&g_refresh_slots,2,g_nlive)==g_nlive);
            refresh_note(&images[35]);
            assert(slot_next(&g_refresh_slots,2,g_nlive)==64);
            assert(slot_next(NULL,2,g_nlive)==2);
            assert(slot_next(&g_refresh_slots,TEX_SLOTS-2,TEX_SLOTS+1)==TEX_SLOTS);
            assert(slot_next(&g_refresh_slots,TEX_SLOTS+1,TEX_SLOTS+2)==TEX_SLOTS+1);
            free(g_live); free(g_lvx.b);
        }
        '''
        with tempfile.TemporaryDirectory() as temp:
            binary = Path(temp) / 'retire'
            subprocess.run(['cc', '-std=gnu11', '-O2', '-Werror', '-I',
                            Path(__file__).resolve().parents[2] / 'gfx/vk_android',
                            '-x', 'c', '-', '-o', binary],
                           input=code, text=True, check=True)
            subprocess.run([binary], check=True)

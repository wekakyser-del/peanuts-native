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
        typedef struct { uint8_t *mem; layout L; int serial,d,track,dead,uploads,from_mem,gpu_owned,vpool,gw_seen; } vka_img;
        typedef vka_img tex_t;
        typedef struct { uint64_t lo,hi,fence,seq,kind,value; void *data; } gw_t;
        static vka_img images[100], *g_live[100];
        static int g_nlive=100, g_ngw, g_gwf, g_gwtbf, rebuild, cache;
        static _Atomic int g_ngw_atom, g_gw_tb;
        static uint64_t g_live_gen, g_gw_done, g_gw_late, completed;
        static gw_t g_gw[4];
        static uint64_t vka_done(void) { return completed; }
        static int img_by_mem(const void *a,const void *b) {
            uintptr_t x=(uintptr_t)(*(vka_img *const *)a)->mem, y=(uintptr_t)(*(vka_img *const *)b)->mem;
            return (x>y)-(x<y);
        }
        static void prepare(void) {
        ''' + block + r'''
        }
        int main(void) {
            for (int n=0;n<100;n++) {
                g_live[99-n]=&images[n];
                images[n].mem=(uint8_t *)(uintptr_t)(100+n*10);
                images[n].L.size=n==0 ? 1000 : 8;
                images[n].from_mem=1;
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
        }
        '''
        with tempfile.TemporaryDirectory() as temp:
            binary = Path(temp) / 'retire'
            subprocess.run(['cc', '-std=gnu11', '-O2', '-Werror', '-x', 'c', '-', '-o', binary],
                           input=code, text=True, check=True)
            subprocess.run([binary], check=True)

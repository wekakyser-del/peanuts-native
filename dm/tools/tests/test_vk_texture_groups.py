"""Check the production texture indexes against independent linear scans."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

GFX = Path(__file__).resolve().parents[2] / 'gfx'


@unittest.skipUnless(shutil.which('cc'), 'C compiler required')
class TextureGroups(unittest.TestCase):
    def run_c(self, code):
        with tempfile.TemporaryDirectory() as temp:
            out = Path(temp) / 'check'
            subprocess.run(['cc', '-O2', '-std=gnu11', '-Werror', '-pthread', '-I', GFX / 'nvn',
                            '-I', GFX / 'vk_android', '-x', 'c', '-', '-o', out],
                           input=code, text=True, check=True)
            subprocess.run([out], check=True)

    def test_pages(self):
        # Stub only host diagnostics and hook installation. Protection, writes,
        # slot recycling, generation publication and clipped bounds are real.
        source = (GFX / 'nvn/nvn_dirty.c').read_text().replace('#include "../../host/dm.h"', r'''
#include <assert.h>
typedef struct { unsigned numer, denom; } plat_timebase_t;
typedef struct { char *name; uint8_t *base; } module_t;
#define module_of(p) NULL
#define plat_abs_time() 1ull
#define plat_timebase(t) (*(t)=(plat_timebase_t){1,1})
#define die(...) abort()
#define LOG(...) ((void)0)
#define dm_fault_explain_register(x) ((void)0)
#define dm_fault_hook_register(x) ((void)0)
#define dm_guest_write_prep_register(x) ((void)0)
''')
        self.run_c(source + r'''
static void *writer(void *arg) {
    uintptr_t start = (uintptr_t)arg;
    for (unsigned i=0;i<10000;i++) stamp_page(rg(0), start + (i%8)*4);
    return NULL;
}
int main(void) {
    const size_t page=getpagesize(), len=257*page;
    uint8_t *m=mmap(NULL,len,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
    assert(m!=MAP_FAILED);
    nvn_dirty_add_range(m,len);
    range_t *r=find_span((uintptr_t)m,len);
    assert(r && r->peaks);
    uint64_t base=nvn_dirty_now();
    nvn_dirty_protect(m,len);
    prep_write(m+64*page,1);
    assert(nvn_dirty_since_span(r,m,len,base));
    assert(!nvn_dirty_since_span(r,m,32*page,base));
    * (m+64*page)=1;
    pthread_t threads[4];
    for (uintptr_t i=0;i<4;i++) assert(!pthread_create(&threads[i],NULL,writer,(void *)i));
    for (int i=0;i<4;i++) pthread_join(threads[i],NULL);
    for (int i=0;i<32;i++) assert(r->peaks[0]>=r->gen[i]);
    publish_page(r,127,GEN_UNPROT);
    assert(nvn_dirty_since_span(r,m,len,nvn_dirty_now()));
    stamp_page(r,127);
    assert(!nvn_dirty_since_span(r,m,len,nvn_dirty_now()));
    _Atomic uint64_t *peaks=r->peaks;
    for (int iter=0;iter<30000;iter++) {
        if (iter%7==0) stamp_page(r,rand()%257);
        if (iter==25000) r->peaks=NULL;
        size_t a=rand()%len, b=a+1+rand()%(len-a), lo,hi;
        uint64_t s=nvn_dirty_now()-rand()%180;
        size_t first=b,last=0;
        for (size_t i=a/page;i<=(b-1)/page;i++) if (r->gen[i]>s) {
            size_t x=i*page, y=x+page;
            if (first==b) first=x<a?a:x;
            last=y>b?b:y;
        }
        assert(nvn_dirty_since_span(r,m+a,b-a,s)==(last!=0));
        assert(nvn_dirty_bounds_since(r,m+a,b-a,s,&lo,&hi)==(last!=0));
        if (last) assert(lo==first-a && hi==last-a);
    }
    r->peaks=peaks;
    nvn_dirty_remove_range(m);
    nvn_dirty_add_range(m,len-page);
    assert(nvn_dirty_since_span(r,m,len-page,base));
    assert(!nvn_dirty_since_span(r,m,len-page,nvn_dirty_now()));
    assert(!nvn_dirty_since_span(r,m,0,0));
    nvn_dirty_remove_range(m);
    assert(nvn_dirty_since_span(r,m,len,base));
    munmap(m,len);
}
''')

    def test_sparse_reset(self):
        self.run_c(r'''
#include "vka_spanix.h"
#include <assert.h>
int main(void) {
    vksx ix={.shift=12,.max_cells=16};
    uint64_t lo[2048],hi[2048],bits[32];
    for (int cycle=0;cycle<240;cycle++) {
        int n=cycle%30==0?2048:1+rand()%80;
        for (int i=0;i<n;i++) {
            lo[i]=(uint64_t)rand()%0x10000000;
            hi[i]=lo[i]+1+rand()%16384;
            if (i%19==0) hi[i]+=65536;
            vksx_insert(&ix,i,lo[i],hi[i]);
            if (i%7==0) vksx_remove(&ix,i,lo[i],hi[i]);
        }
        for (int j=0;j<80;j++) {
            uint64_t a=lo[rand()%n], b=a+(j%5==0?0x20000000:1024);
            vksx_query(&ix,a,b,n,bits);
            for (int i=0;i<n;i++) if (i%7 && lo[i]<b && a<hi[i])
                assert(bits[i/64] & (1ull<<(i%64)));
        }
        vksx_clear(&ix);
        assert(!ix.tn && !ix.nwide);
        for (uint32_t i=0;i<ix.tcap;i++) assert(ix.t[i].cell==VKSX_FREE && ix.t[i].n==0);
    }
    vksx_free(&ix);
}
''')

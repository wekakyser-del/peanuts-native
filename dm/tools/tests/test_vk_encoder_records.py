"""Round-trip actual encoder records with fake Vulkan driver callbacks."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

DM = Path(__file__).resolve().parents[2]


class EncoderRecords(unittest.TestCase):
    @unittest.skipUnless(shutil.which('cc'), 'needs a C compiler')
    def test_record_values(self):
        src = (DM / 'gfx/vk_android/vka_enc.c').read_text()
        # Only replace the Android wakeup/queue operations and driver entry points.
        code = r'''
        #include <assert.h>
        #include <string.h>
        #include <stdatomic.h>
        #include <vulkan/vulkan_core.h>
        ''' + src[src.index('#define ENC_FNS(X)'):src.index('static long fwait(')] + r'''
        static _Alignas(8) uint8_t storage[16384];
        static struct { PFN_vkCmdPushDescriptorSetKHR vkCmdPushDescriptorSetKHR; } vk;
        static size_t used;
        static int syncs;
        static uint64_t g_n_total;
        static void vka_enc_sync(void) { syncs++; }
        static void *rec_alloc(uint32_t id, size_t n) {
            assert(n <= sizeof storage && n % 8 == 0);
            hdr *h = (hdr *)storage;
            h->id = id; h->size = n;
            return h;
        }
        static void rec_done(size_t n) { used = n; }
        ''' + src[src.index('// ---------- The records:'):src.index('void vka_perf_thread(int nice);')] + r'''
        static int flags, calls, direct;
        static void vertex(VkCommandBuffer cb, uint32_t first, uint32_t n, const VkBuffer *b,
                const VkDeviceSize *o, const VkDeviceSize *s, const VkDeviceSize *t) {
            assert(cb == g_ecb && first == 4 && n == 3 && !!s == (flags & 1) && !!t == (flags >> 1));
            for (int i=0; i<3; ++i) {
                assert((uintptr_t)b[i] == 10+i && o[i] == 20+i);
                if (s) assert(s[i] == 30+i);
                if (t) assert(t[i] == 40+i);
            }
            calls++;
        }
        static void push(VkCommandBuffer cb, VkPipelineBindPoint bp, VkPipelineLayout l, uint32_t set,
                uint32_t n, const VkWriteDescriptorSet *w) {
            assert(cb == g_ecb && bp == VK_PIPELINE_BIND_POINT_GRAPHICS && (uintptr_t)l == 9 && set == (direct ? 0 : 2) && n == 3);
            for (int i=0; i<3; ++i) {
                assert(w[i].sType == VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET && !w[i].dstSet);
                assert(w[i].dstBinding == 100+i && w[i].dstArrayElement == 7);
            }
            assert(w[0].descriptorType == VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER);
            assert(w[0].descriptorCount == (flags == 2 ? 2 : 1));
            assert(w[0].pBufferInfo[0].offset == 1024 && w[0].pBufferInfo[0].range == 256);
            if (flags == 2) assert(w[0].pBufferInfo[1].range == 512);
            assert(w[1].descriptorType == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER);
            assert((uintptr_t)w[1].pImageInfo->sampler == 11 && (uintptr_t)w[1].pImageInfo->imageView == 12);
            assert(w[1].pImageInfo->imageLayout == VK_IMAGE_LAYOUT_GENERAL);
            assert(w[2].descriptorType == VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER && (uintptr_t)*w[2].pTexelBufferView == 55);
            calls++;
        }
        int main(void) {
            R.vkCmdBindVertexBuffers2 = vertex;
            R.vkCmdPushDescriptorSetKHR = push;
            g_ecb = (VkCommandBuffer)1;
            for (flags=0; flags<4; flags++) {
                VkBuffer b[] = {(VkBuffer)10,(VkBuffer)11,(VkBuffer)12};
                VkDeviceSize o[]={20,21,22}, s[]={30,31,32}, t[]={40,41,42};
                e_vkCmdBindVertexBuffers2(g_ecb,4,3,b,o,flags&1?s:NULL,flags&2?t:NULL);
                memset(b,0,sizeof b); memset(o,0,sizeof o); memset(s,0,sizeof s); memset(t,0,sizeof t);
                run((hdr *)storage);
            }
            size_t full=0;
            for (flags=0; flags<4; flags++) {
                VkDescriptorBufferInfo b[2]={{(VkBuffer)2,1024,256},{(VkBuffer)3,2048,512}};
                VkDescriptorImageInfo i={(VkSampler)11,(VkImageView)12,VK_IMAGE_LAYOUT_GENERAL};
                VkBufferView v=(VkBufferView)55;
                VkWriteDescriptorSet w[3]={0};
                for (int k=0;k<3;k++) {
                    w[k].sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
                    w[k].dstBinding=100+k; w[k].dstArrayElement=7; w[k].descriptorCount=1;
                }
                w[0].descriptorType=VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER; w[0].pBufferInfo=b;
                w[1].descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER; w[1].pImageInfo=&i;
                w[2].descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_TEXEL_BUFFER; w[2].pTexelBufferView=&v;
                if (flags==2) w[0].descriptorCount=2;
                if (flags==3) w[0].pNext=&i;
                if (flags == 0) {
                    VkWriteDescriptorSet permuted[6] = {0};
                    uint16_t indices[] = {5, 1, 3};
                    for (int k=0;k<3;k++) permuted[indices[k]]=w[k];
                    direct = 1; g_compact = 1;
                    VkPipelineBindPoint bp = VK_PIPELINE_BIND_POINT_GRAPHICS;
                    VkPipelineLayout layout = (VkPipelineLayout)9;
                    assert(!vka_enc_push_draw(g_ecb,bp,layout,3,w,NULL)); // no encoder hook
                    vk.vkCmdPushDescriptorSetKHR = e_vkCmdPushDescriptorSetKHR;
                    assert(!vka_enc_push_draw((VkCommandBuffer)2,bp,layout,3,w,NULL));
                    assert(!vka_enc_push_draw(g_ecb,bp,layout,33,w,NULL));
                    assert(vka_enc_push_draw(g_ecb,bp,layout,3,w,NULL));
                    run((hdr *)storage);
                    assert(vka_enc_push_draw(g_ecb,bp,layout,3,permuted,indices));
                    memset(permuted,0,sizeof permuted); memset(indices,0,sizeof indices);
                    run((hdr *)storage);
                    g_compact = 0;
                    assert(!vka_enc_push_draw(g_ecb,bp,layout,3,w,NULL));
                    direct = 0;
                }
                g_compact=flags!=0;
                used=0;
                e_vkCmdPushDescriptorSetKHR(g_ecb,VK_PIPELINE_BIND_POINT_GRAPHICS,(VkPipelineLayout)9,2,3,w);
                if (flags==3) { assert(!used && syncs==1); continue; }
                memset(w,0,sizeof w); memset(b,0,sizeof b); memset(&i,0,sizeof i); v=NULL;
                if (!flags) full=used;
                if (flags==1) assert(used<full);
                if (flags==2) assert(used>full);
                g_compact=!g_compact;
                run((hdr *)storage);
            }
            assert(calls==10);
        }
        '''
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / 'records'
            subprocess.run(['cc', '-std=gnu11', '-O2', '-Werror', '-I', DM / 'third_party/vulkan-headers/include',
                            '-x', 'c', '-', '-o', binary], input=code, text=True, check=True)
            subprocess.run([binary], check=True)

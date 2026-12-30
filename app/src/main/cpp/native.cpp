#include <jni.h>
#include <string>
#include <mutex>
#include <algorithm>
#include <cmath>
#include <android/log.h>
#include "net.h"
#include "gpu.h"
#include "realesrgan.h"
#include "rife.h"

static std::string g_dir;
static int g_gpu = -1;
static std::mutex g_mu;
static RealESRGAN* g_esr = nullptr;
static int g_esr_model = -1;
static RIFE* g_rife = nullptr;

static const char* kModels[] = {"realesr-animevideov3-x2", "realesr-animevideov3-x4", "realesrgan-x4plus-anime"};
static const int kScales[] = {2, 4, 4};


static bool cpu_upscale(const unsigned char* in, int w, int h, int model, std::vector<unsigned char>& outbuf) {
    int scale = kScales[model];
    ncnn::Net net;
    net.opt.use_vulkan_compute = false;
    net.opt.num_threads = 4;
    net.opt.use_fp16_storage = true;
    net.opt.use_bf16_storage = false;
    std::string param = g_dir + "/" + kModels[model] + ".param";
    std::string bin = g_dir + "/" + kModels[model] + ".bin";
    if (net.load_param(param.c_str()) != 0) return false;
    if (net.load_model(bin.c_str()) != 0) return false;
    const int tile = 64, pad = 10;
    for (int ty = 0; ty < h; ty += tile) {
        for (int tx = 0; tx < w; tx += tile) {
            int x0 = std::max(0, tx - pad), y0 = std::max(0, ty - pad);
            int x1 = std::min(w, tx + tile + pad), y1 = std::min(h, ty + tile + pad);
            int tw = x1 - x0, th = y1 - y0;
            ncnn::Mat inmat(tw, th, 3);
            for (int c = 0; c < 3; c++) {
                float* ptr = inmat.channel(c);
                for (int y = 0; y < th; y++)
                    for (int x = 0; x < tw; x++)
                        ptr[y * tw + x] = in[((y0 + y) * w + (x0 + x)) * 3 + c] / 255.0f;
            }
            ncnn::Extractor ex = net.create_extractor();
            ex.input("data", inmat);
            ncnn::Mat outmat;
            if (ex.extract("output", outmat) != 0) return false;
            int ow = w * scale;
            int cx0 = (tx - x0) * scale, cy0 = (ty - y0) * scale;
            int cw = std::min(tile, w - tx) * scale, ch = std::min(tile, h - ty) * scale;
            for (int c = 0; c < 3; c++) {
                const float* ptr = outmat.channel(c);
                for (int y = 0; y < ch; y++)
                    for (int x = 0; x < cw; x++) {
                        float v = ptr[(cy0 + y) * outmat.w + (cx0 + x)] * 255.0f;
                        v = std::max(0.0f, std::min(255.0f, v));
                        outbuf[((ty * scale + y) * ow + (tx * scale + x)) * 3 + c] = (unsigned char)std::lround(v);
                    }
            }
        }
    }
    return true;
}

extern "C" JNIEXPORT jstring JNICALL
Java_cn_alh_android_Native_init(JNIEnv* env, jclass, jstring dir) {
    const char* d = env->GetStringUTFChars(dir, nullptr);
    g_dir = d;
    env->ReleaseStringUTFChars(dir, d);
    int count = ncnn::get_gpu_count();
    g_gpu = count > 0 ? 0 : -1;
    std::string msg = count > 0 ? ("GPU: " + std::string(ncnn::get_gpu_info(0).device_name()))
                                : "未检测到 Vulkan GPU，将用 CPU（很慢）";
    return env->NewStringUTF(msg.c_str());
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_cn_alh_android_Native_upscale(JNIEnv* env, jclass, jbyteArray rgb, jint w, jint h, jint model) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (model < 0 || model > 2) return nullptr;
    if (!g_esr || g_esr_model != model) {
        delete g_esr;
        g_esr = new RealESRGAN(g_gpu < 0 ? 0 : g_gpu, false);
        g_esr->scale = kScales[model];
        g_esr->tilesize = 64;
        g_esr->prepadding = 10;
        std::string param = g_dir + "/" + kModels[model] + ".param";
        std::string bin = g_dir + "/" + kModels[model] + ".bin";
        if (g_esr->load(param, bin) != 0) { delete g_esr; g_esr = nullptr; return nullptr; }
        g_esr_model = model;
    }
    jbyte* in = env->GetByteArrayElements(rgb, nullptr);
    int scale = kScales[model];
    ncnn::Mat inmat(w, h, (unsigned char*)in, (size_t)3, 1);
    std::vector<unsigned char> outbuf((size_t)w * scale * h * scale * 3);
    ncnn::Mat outmat(w * scale, h * scale, outbuf.data(), (size_t)3, 1);
    int ret = g_esr->process(inmat, outmat);
    bool black = true;
    for (size_t i = 0; i < outbuf.size(); i += 997) if (outbuf[i] != 0) { black = false; break; }
    if (ret != 0 || black) {
        __android_log_print(ANDROID_LOG_WARN, "ALH", "GPU upscale black/failed, CPU fallback");
        std::fill(outbuf.begin(), outbuf.end(), 0);
        bool ok = cpu_upscale((unsigned char*)in, w, h, model, outbuf);
        env->ReleaseByteArrayElements(rgb, in, JNI_ABORT);
        if (!ok) return nullptr;
    } else {
        env->ReleaseByteArrayElements(rgb, in, JNI_ABORT);
    }
    jbyteArray out = env->NewByteArray((jsize)outbuf.size());
    env->SetByteArrayRegion(out, 0, (jsize)outbuf.size(), (jbyte*)outbuf.data());
    return out;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_cn_alh_android_Native_interpolate(JNIEnv* env, jclass, jbyteArray a, jbyteArray b, jint w, jint h) {
    std::lock_guard<std::mutex> lock(g_mu);
    if (!g_rife) {
        g_rife = new RIFE(g_gpu, false, false, false, 4, false, true);
        std::string dir = g_dir + "/rife-v4.6";
        if (g_rife->load(dir) != 0) { delete g_rife; g_rife = nullptr; return nullptr; }
    }
    jbyte* pa = env->GetByteArrayElements(a, nullptr);
    jbyte* pb = env->GetByteArrayElements(b, nullptr);
    ncnn::Mat ma(w, h, (unsigned char*)pa, (size_t)3, 1);
    ncnn::Mat mb(w, h, (unsigned char*)pb, (size_t)3, 1);
    std::vector<unsigned char> outbuf((size_t)w * h * 3);
    ncnn::Mat mo(w, h, outbuf.data(), (size_t)3, 1);
    int ret = g_rife->process(ma, mb, 0.5f, mo);
    env->ReleaseByteArrayElements(a, pa, JNI_ABORT);
    env->ReleaseByteArrayElements(b, pb, JNI_ABORT);
    if (ret != 0) return nullptr;
    jbyteArray out = env->NewByteArray((jsize)outbuf.size());
    env->SetByteArrayRegion(out, 0, (jsize)outbuf.size(), (jbyte*)outbuf.data());
    return out;
}

#include <jni.h>
#include <string>
#include <mutex>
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
        g_esr->tilesize = 100;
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
    env->ReleaseByteArrayElements(rgb, in, JNI_ABORT);
    if (ret != 0) return nullptr;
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

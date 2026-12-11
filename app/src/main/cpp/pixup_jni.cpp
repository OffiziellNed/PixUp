// PixUp JNI bridge: Android Bitmap <-> Real-ESRGAN (ncnn + Vulkan)
#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstring>

#include "gpu.h"
#include "cpu.h"
#include "realesrgan.h"

#define TAG "PixUp"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static JavaVM* g_vm = nullptr;
static bool g_gpu_ready = false;

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*)
{
    g_vm = vm;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNI_OnUnload(JavaVM*, void*)
{
    if (g_gpu_ready) ncnn::destroy_gpu_instance();
}

struct ProgressCtx
{
    JNIEnv* env;
    jobject listener;
    jmethodID method;
};

static void on_progress(void* user, int done, int total)
{
    ProgressCtx* ctx = (ProgressCtx*)user;
    if (!ctx || !ctx->listener) return;
    ctx->env->CallVoidMethod(ctx->listener, ctx->method, (jint)done, (jint)total);
    if (ctx->env->ExceptionCheck()) ctx->env->ExceptionClear();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_offiziellned_pixup_Native_gpuCount(JNIEnv*, jclass)
{
    if (!g_gpu_ready)
    {
        ncnn::create_gpu_instance();
        g_gpu_ready = true;
    }
    return ncnn::get_gpu_count();
}

// returns 0 on success
extern "C" JNIEXPORT jint JNICALL
Java_com_offiziellned_pixup_Native_upscale(JNIEnv* env, jclass,
                                           jstring jparam, jstring jmodel,
                                           jint scale, jint prepadding, jint maxTile,
                                           jobject inBitmap, jobject outBitmap,
                                           jobject listener)
{
    if (!g_gpu_ready)
    {
        ncnn::create_gpu_instance();
        g_gpu_ready = true;
    }
    if (ncnn::get_gpu_count() == 0) return -10;

    AndroidBitmapInfo ii, oi;
    if (AndroidBitmap_getInfo(env, inBitmap, &ii) < 0) return -1;
    if (AndroidBitmap_getInfo(env, outBitmap, &oi) < 0) return -1;
    if (ii.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || oi.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return -2;
    if ((int)oi.width != (int)ii.width * scale || (int)oi.height != (int)ii.height * scale) return -3;

    const char* p = env->GetStringUTFChars(jparam, nullptr);
    const char* m = env->GetStringUTFChars(jmodel, nullptr);
    std::string paramPath(p), modelPath(m);
    env->ReleaseStringUTFChars(jparam, p);
    env->ReleaseStringUTFChars(jmodel, m);

    const int w = ii.width, h = ii.height;
    const int ow = oi.width, oh = oi.height;

    int gpuid = ncnn::get_default_gpu_index();
    uint32_t heap_budget = ncnn::get_gpu_device(gpuid)->get_heap_budget();
    // tile size by GPU memory; heavy models get a cap so the screen keeps getting GPU time
    int tilesize;
    if (heap_budget > 1900) tilesize = 200;
    else if (heap_budget > 550) tilesize = 100;
    else if (heap_budget > 190) tilesize = 64;
    else tilesize = 32;
    if (maxTile > 0 && tilesize > maxTile) tilesize = maxTile;

    // leave CPU cores free for the UI thread
    ncnn::set_omp_num_threads(2);

    RealESRGAN* r = new RealESRGAN(gpuid, false);
    r->scale = scale;
    r->tilesize = tilesize;
    r->prepadding = prepadding;
    if (r->load(paramPath, modelPath) != 0)
    {
        delete r;
        return -4;
    }

    ProgressCtx ctx;
    ctx.env = env;
    ctx.listener = listener;
    ctx.method = nullptr;
    if (listener)
    {
        jclass cls = env->GetObjectClass(listener);
        ctx.method = env->GetMethodID(cls, "onProgress", "(II)V");
        if (ctx.method)
        {
            r->progress_cb = on_progress;
            r->progress_user = &ctx;
        }
    }

    void* inPixels = nullptr;
    void* outPixels = nullptr;
    if (AndroidBitmap_lockPixels(env, inBitmap, &inPixels) < 0) { delete r; return -5; }
    if (AndroidBitmap_lockPixels(env, outBitmap, &outPixels) < 0)
    {
        AndroidBitmap_unlockPixels(env, inBitmap);
        delete r;
        return -5;
    }

    // make tightly packed copies when the bitmap rows are padded
    std::vector<unsigned char> inPacked, outPacked;
    unsigned char* inData = (unsigned char*)inPixels;
    unsigned char* outData = (unsigned char*)outPixels;
    if ((int)ii.stride != w * 4)
    {
        inPacked.resize((size_t)w * h * 4);
        for (int y = 0; y < h; y++)
            memcpy(&inPacked[(size_t)y * w * 4], (unsigned char*)inPixels + (size_t)y * ii.stride, (size_t)w * 4);
        inData = inPacked.data();
    }
    if ((int)oi.stride != ow * 4)
    {
        outPacked.resize((size_t)ow * oh * 4);
        outData = outPacked.data();
    }

    ncnn::Mat inimage(w, h, (void*)inData, (size_t)4u, 4);
    ncnn::Mat outimage(ow, oh, (void*)outData, (size_t)4u, 4);

    int ret = r->process(inimage, outimage);

    if (!outPacked.empty())
    {
        for (int y = 0; y < oh; y++)
            memcpy((unsigned char*)outPixels + (size_t)y * oi.stride, &outPacked[(size_t)y * ow * 4], (size_t)ow * 4);
    }

    AndroidBitmap_unlockPixels(env, outBitmap);
    AndroidBitmap_unlockPixels(env, inBitmap);
    delete r;
    return ret == 0 ? 0 : -6;
}

// panvk-launcher "EGL" present path: X window drawables live in AHardwareBuffers that the compositor samples through an
// EGLImage (no glTexSubImage2D upload per frame). Pixels stay X11 BGRA in an RGBA8 buffer; Texture swizzles R/B.
#include <jni.h>
#include <string.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#define EGL_EGLEXT_PROTOTYPES
#define GL_GLEXT_PROTOTYPES
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>

#define TAG "PanPlayEGL"
#define USAGE (AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN)

// AHB*, or 0 when allocation fails or the row stride is unusable.
JNIEXPORT jlong JNICALL
Java_com_winlator_xserver_Drawable_ahbAllocate(JNIEnv *env, jclass cls, jint width, jint height) {
    AHardwareBuffer_Desc d = { .width = (uint32_t)width, .height = (uint32_t)height, .layers = 1,
                               .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM, .usage = USAGE };
    AHardwareBuffer *b = NULL;
    if (AHardwareBuffer_allocate(&d, &b) != 0 || !b) return 0;
    AHardwareBuffer_describe(b, &d);
    if (d.stride < (uint32_t)width || d.stride > 32767u) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "%dx%d unsupported stride %u: CPU drawable", width, height, d.stride);
        AHardwareBuffer_release(b);
        return 0;
    }
    return (jlong)b;
}

JNIEXPORT jshort JNICALL
Java_com_winlator_xserver_Drawable_ahbGetStride(JNIEnv *env, jclass cls, jlong ahb) {
    AHardwareBuffer_Desc d;
    AHardwareBuffer_describe((AHardwareBuffer *)ahb, &d);
    return (jshort)d.stride;
}

// Locks for CPU access and wraps the mapping; null on failure.
JNIEXPORT jobject JNICALL
Java_com_winlator_xserver_Drawable_ahbLock(JNIEnv *env, jclass cls, jlong ahb) {
    AHardwareBuffer *b = (AHardwareBuffer *)ahb;
    AHardwareBuffer_Desc d;
    AHardwareBuffer_describe(b, &d);
    void *p = NULL;
    if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &p) != 0 || !p) return NULL;
    const size_t total = (size_t)d.stride * d.height * 4;
    memset(p, 0, total); // heap drawables start zeroed too
    return (*env)->NewDirectByteBuffer(env, p, (jlong)total);
}

// Unlock (cache clean, so the GPU sees the CPU writes) and lock again. Returns null when the mapping stayed put
// (gralloc keeps it), else a buffer for the new address (or for nothing: capacity 0 when the relock failed).
JNIEXPORT jobject JNICALL
Java_com_winlator_xserver_Drawable_ahbSync(JNIEnv *env, jclass cls, jlong ahb, jobject data) {
    AHardwareBuffer *b = (AHardwareBuffer *)ahb;
    void *old = (*env)->GetDirectBufferAddress(env, data), *p = NULL;
    AHardwareBuffer_unlock(b, NULL);
    if (AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN | AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &p) != 0 || !p) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "relock failed");
        return NULL;
    }
    if (p == old) return NULL;
    __android_log_print(ANDROID_LOG_WARN, TAG, "mapping moved %p -> %p", old, p);
    return (*env)->NewDirectByteBuffer(env, p, (*env)->GetDirectBufferCapacity(env, data));
}

JNIEXPORT void JNICALL
Java_com_winlator_xserver_Drawable_ahbRelease(JNIEnv *env, jclass cls, jlong ahb) {
    AHardwareBuffer *b = (AHardwareBuffer *)ahb;
    AHardwareBuffer_unlock(b, NULL);
    AHardwareBuffer_release(b);
}

// Binds [ahb] to the GL_TEXTURE_2D currently bound; returns the EGLImage (0 on failure). GL thread only.
JNIEXPORT jlong JNICALL
Java_com_winlator_renderer_Texture_bindAhb(JNIEnv *env, jclass cls, jlong ahb) {
    EGLDisplay dpy = eglGetCurrentDisplay();
    EGLClientBuffer cb = eglGetNativeClientBufferANDROID((AHardwareBuffer *)ahb);
    if (!cb) return 0;
    const EGLint attrs[] = { EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE };
    EGLImageKHR img = eglCreateImageKHR(dpy, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, cb, attrs);
    if (img == EGL_NO_IMAGE_KHR) {
        __android_log_print(ANDROID_LOG_WARN, TAG, "eglCreateImageKHR failed 0x%x", eglGetError());
        return 0;
    }
    glEGLImageTargetTexture2DOES(GL_TEXTURE_2D, (GLeglImageOES)img);
    return (jlong)img;
}

// The texture is bound. Specifying the image again makes the driver drop what it cached of the old content.
JNIEXPORT void JNICALL
Java_com_winlator_renderer_Texture_targetImage(JNIEnv *env, jclass cls, jlong img) {
    glEGLImageTargetTexture2DOES(GL_TEXTURE_2D, (GLeglImageOES)img);
}

// Signals when the GPU has finished all commands so far. 0: no fence support, the commands are already finished.
JNIEXPORT jlong JNICALL
Java_com_winlator_renderer_FrameFence_createSync(JNIEnv *env, jclass cls, jboolean flush) {
    EGLSyncKHR s = eglCreateSyncKHR(eglGetCurrentDisplay(), EGL_SYNC_FENCE_KHR, NULL);
    if (s == EGL_NO_SYNC_KHR) {
        glFinish();
        return 0;
    }
    if (flush) glFlush();
    return (jlong)s;
}

// Any thread, no context needed: all of the app uses the default display.
JNIEXPORT jboolean JNICALL
Java_com_winlator_renderer_FrameFence_waitSync(JNIEnv *env, jclass cls, jlong sync, jlong timeoutNs) {
    return eglClientWaitSyncKHR(eglGetDisplay(EGL_DEFAULT_DISPLAY), (EGLSyncKHR)sync, 0, (EGLTimeKHR)timeoutNs) == EGL_CONDITION_SATISFIED_KHR;
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_FrameFence_destroySync(JNIEnv *env, jclass cls, jlong sync) {
    eglDestroySyncKHR(eglGetDisplay(EGL_DEFAULT_DISPLAY), (EGLSyncKHR)sync);
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_Texture_destroyImage(JNIEnv *env, jclass cls, jlong img) {
    eglDestroyImageKHR(eglGetCurrentDisplay(), (EGLImageKHR)img);
}

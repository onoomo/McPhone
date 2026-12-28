#include <jni.h>
#include <unistd.h>
#include <android/log.h>

static const char* kTag = "PageSizeProbe";

extern "C" JNIEXPORT jint JNICALL
Java_com_mcserverdroid_runtime_PageSizeProbe_nativePageSize(JNIEnv* /*env*/, jclass /*clazz*/) {
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "sysconf(_SC_PAGESIZE) failed: %ld", page_size);
        return 4096;
    }
    return static_cast<jint>(page_size);
}

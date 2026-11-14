#include <jni.h>
#include <string>
#include "needle/needle.h"

// Puente JNI sobre el motor C de Needle 2 (arm64). El modelo va incrustado en
// libneedle.a, así que no hay que cargar pesos desde el APK.

extern "C" JNIEXPORT jint JNICALL
Java_com_nexus_voice_local_Needle_nativeInit(JNIEnv* env, jobject, jstring tools) {
    const char* toolsJson = env->GetStringUTFChars(tools, nullptr);
    int rc = needle_init("", toolsJson, nullptr);
    env->ReleaseStringUTFChars(tools, toolsJson);
    return rc;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nexus_voice_local_Needle_nativeComplete(JNIEnv* env, jobject, jstring input, jint maxTokens) {
    const char* text = env->GetStringUTFChars(input, nullptr);
    std::string out(16384, '\0');
    int n = needle_complete(text, maxTokens, out.data(), static_cast<int>(out.size()));
    env->ReleaseStringUTFChars(input, text);
    if (n < 0) return env->NewStringUTF("");
    out.resize(out.find('\0') == std::string::npos ? out.size() : out.find('\0'));
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_nexus_voice_local_Needle_nativeReset(JNIEnv*, jobject) {
    needle_reset();
}

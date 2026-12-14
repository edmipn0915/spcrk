#include <jni.h>

// 32-bit ARM (armeabi-v7a) placeholder: no inference engine is shipped for this ABI.
// The app blocks local models on 32-bit devices, so these symbols are never invoked.

extern "C" JNIEXPORT jboolean JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_isSupported(JNIEnv *, jclass) {
    return JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_backendInit(JNIEnv *, jclass) {
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_loadModel(JNIEnv *, jclass, jstring, jint, jint, jint) {
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_applyChatTemplate(JNIEnv * env, jclass, jlong, jobjectArray, jobjectArray, jboolean) {
    return env->NewStringUTF("");
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_generate(JNIEnv *, jclass, jlong, jstring, jint, jfloat, jint, jfloat, jfloat, jobject) {
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_stop(JNIEnv *, jclass, jlong) {
}

extern "C" JNIEXPORT void JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_freeModel(JNIEnv *, jclass, jlong) {
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_spcrk_app_ai_engine_LlamaNative_modelInfo(JNIEnv * env, jclass, jlong) {
    return env->NewLongArray(3);
}

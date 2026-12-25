/*
 * KHANDAQ (task 48): a stand-in for <jni.h> in C, for the C tests of this folder that build functions of
 * jni-c-toxcore.c (extract_jni.py) or all of it (tox_use_test.c). The types are those of the JDK's jni.h for C, where
 * every reference is a void pointer; JNIEnv and JavaVM are pointers to tables of functions as there, with only the
 * members the tested code calls, which the test fills in, and AttachCurrentThread as Android's jni.h has it. A member
 * the code calls and the table lacks fails the build, so the tables grow with the code.
 */
#ifndef KHANDAQ_JNI_STAND_IN_H
#define KHANDAQ_JNI_STAND_IN_H

#include <stdint.h>

#define JNIEXPORT __attribute__((visibility("default")))
#define JNICALL

#define JNI_OK 0
#define JNI_ERR (-1)
#define JNI_EDETACHED (-2)
#define JNI_ABORT 2
#define JNI_VERSION_1_6 0x00010006

typedef uint8_t jboolean;
typedef int8_t jbyte;
typedef int32_t jint;
typedef int64_t jlong;
typedef jint jsize;

typedef void *jobject;
typedef jobject jclass;
typedef jobject jstring;
typedef jobject jarray;
typedef jarray jbyteArray;
typedef jarray jlongArray;
typedef struct jmethodID_stand_in *jmethodID;

struct JNINativeInterface;
typedef const struct JNINativeInterface *JNIEnv;
struct JNIInvokeInterface;
typedef const struct JNIInvokeInterface *JavaVM;

typedef struct JavaVMAttachArgs
{
    jint version;
    const char *name;
    jobject group;
} JavaVMAttachArgs;

struct JNINativeInterface
{
    jclass (*FindClass)(JNIEnv *env, const char *name);
    jboolean (*ExceptionCheck)(JNIEnv *env);
    void (*ExceptionClear)(JNIEnv *env);
    jobject (*NewGlobalRef)(JNIEnv *env, jobject obj);
    void (*DeleteLocalRef)(JNIEnv *env, jobject obj);
    jclass (*GetObjectClass)(JNIEnv *env, jobject obj);
    jmethodID (*GetMethodID)(JNIEnv *env, jclass clazz, const char *name, const char *sig);
    jobject (*CallObjectMethod)(JNIEnv *env, jobject obj, jmethodID method, ...);
    void (*CallVoidMethod)(JNIEnv *env, jobject obj, jmethodID method, ...);
    jmethodID (*GetStaticMethodID)(JNIEnv *env, jclass clazz, const char *name, const char *sig);
    jobject (*CallStaticObjectMethod)(JNIEnv *env, jclass clazz, jmethodID method, ...);
    void (*CallStaticVoidMethod)(JNIEnv *env, jclass clazz, jmethodID method, ...);
    jstring (*NewStringUTF)(JNIEnv *env, const char *bytes);
    const char *(*GetStringUTFChars)(JNIEnv *env, jstring string, jboolean *is_copy);
    void (*ReleaseStringUTFChars)(JNIEnv *env, jstring string, const char *chars);
    jsize (*GetArrayLength)(JNIEnv *env, jarray array);
    jbyteArray (*NewByteArray)(JNIEnv *env, jsize length);
    jlongArray (*NewLongArray)(JNIEnv *env, jsize length);
    jbyte *(*GetByteArrayElements)(JNIEnv *env, jbyteArray array, jboolean *is_copy);
    void (*ReleaseByteArrayElements)(JNIEnv *env, jbyteArray array, jbyte *elements, jint mode);
    void (*GetByteArrayRegion)(JNIEnv *env, jbyteArray array, jsize start, jsize length, jbyte *buffer);
    void (*SetByteArrayRegion)(JNIEnv *env, jbyteArray array, jsize start, jsize length, const jbyte *buffer);
    void (*SetLongArrayRegion)(JNIEnv *env, jlongArray array, jsize start, jsize length, const jlong *buffer);
    void *(*GetDirectBufferAddress)(JNIEnv *env, jobject buffer);
    jlong (*GetDirectBufferCapacity)(JNIEnv *env, jobject buffer);
};

struct JNIInvokeInterface
{
    jint (*DetachCurrentThread)(JavaVM *vm);
    jint (*GetEnv)(JavaVM *vm, void **env, jint version);
    jint (*AttachCurrentThread)(JavaVM *vm, JNIEnv **env, void *args);
};

#endif

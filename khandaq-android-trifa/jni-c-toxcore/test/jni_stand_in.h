/*
 * KHANDAQ (task 48): a stand-in for <jni.h> in C, for the C tests of this folder that build functions of
 * jni-c-toxcore.c (extract_jni.py). The types are those of the JDK's jni.h for C, where every reference is a void
 * pointer; JNIEnv is a pointer to a table of functions as there, with only the members the tested code calls, which
 * the test fills in. A member the code calls and the table lacks fails the build, so the table grows with the code.
 */
#ifndef KHANDAQ_JNI_STAND_IN_H
#define KHANDAQ_JNI_STAND_IN_H

#include <stdint.h>

#define JNIEXPORT __attribute__((visibility("default")))
#define JNICALL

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

struct JNINativeInterface;
typedef const struct JNINativeInterface *JNIEnv;

struct JNINativeInterface
{
    void (*DeleteLocalRef)(JNIEnv *env, jobject obj);
    jstring (*NewStringUTF)(JNIEnv *env, const char *bytes);
    jlongArray (*NewLongArray)(JNIEnv *env, jsize length);
    void (*SetLongArrayRegion)(JNIEnv *env, jlongArray array, jsize start, jsize length, const jlong *buffer);
};

#endif

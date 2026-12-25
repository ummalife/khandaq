/*
 * KHANDAQ (task 48, docs/NETWORK.md rule 64): tox_kill and the calls of other threads that take the tox instance, its
 * ToxAV and the coders (tox_use.h), on all of jni-c-toxcore.c as it is, built with stand-ins of toxcore, JNI and the
 * other libraries. toxcore's stand-in instances are never freed: tox_kill and the others mark them freed, and a call
 * of toxcore with one so marked, or with none, is counted, as AddressSanitizer would see a use after free and toxcore
 * the NULL it never checks. Each case runs in a process of its own:
 *
 *   under way   a call inside toxcore when tox_kill begins: freed only once it has ended
 *   counted     a call held between its second read of the instance and its use: tox_kill finds it counted
 *   uncounted   a call held between its first read and its count: tox_kill does not wait for it, the call does not
 *               use what it read, and the next session ends as any
 *   through     8 threads calling wrappers of the four, while tox_kill runs and after it: freed once, at once
 *   hangs       a call that has not ended after TOX_USE_WAIT_MS: nothing freed, a line in the log; the next session
 *               starts and ends as any
 *   peer list   the list of a group's peers once tox_kill has run, as the send thread of a group file reads it: NULL,
 *               and toxcore not called with nothing, whose bounded read takes the lock of the instance
 *   after       each function of tox_use_wrappers.txt once tox_kill has run: what the list says, and toxcore not
 *               called with nothing
 *
 * POSIX; run_tox_use_test.sh builds and runs it, design/check.sh runs that.
 *
 *   tox_use_test                   the cases
 *   tox_use_test <case> [times]    that case alone, as "through", times times (1), each in a process of its own
 *   tox_use_test --list            what each wrapper returns once tox_kill has run, in the lines of
 *                                  tox_use_wrappers.txt
 */
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

/*
 * The take's pauses, between its second read and its use, and between its first read and its count: tox_use.h calls
 * them where a test defines them, code without them never.
 */
static void tox_use_test_pause(void) __attribute__((unused));
#define TOX_USE_TEST_PAUSE() tox_use_test_pause()
static void tox_use_test_pause_uncounted(void) __attribute__((unused));
#define TOX_USE_TEST_PAUSE_UNCOUNTED() tox_use_test_pause_uncounted()

/* What the stand-ins of toxcore tell of each call (gen_tox_use.py writes them). */
static void tox_use_stand_in_called(const char *name, const char *kind, const void *instance);

/* All of it, found as a system header (run_tox_use_test.sh): the Android build checks the warnings of its code. */
#include <jni-c-toxcore.c>

/* How long tox_kill waits for the calls under way, as tox_use.h says (TOX_USE_WAIT_MS). */
#define KILL_WAIT_MS 2000
#if defined(TOX_USE_WAIT_MS) && (TOX_USE_WAIT_MS != KILL_WAIT_MS)
#error "tox_use.h waits another time than this test says"
#endif
/* How long the call of the case hangs takes, from the start of tox_kill. */
#define HANG_MS (KILL_WAIT_MS + 1000)

static int failures;

#define CHECK(cond, ...)                                                    \
    do                                                                      \
    {                                                                       \
        if (!(cond))                                                        \
        {                                                                   \
            failures++;                                                     \
            fprintf(stderr, "FAIL: %s:%d: ", __func__, __LINE__);           \
            fprintf(stderr, __VA_ARGS__);                                   \
            fprintf(stderr, "\n");                                          \
        }                                                                   \
    } while (0)

static long long now_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (long long)t.tv_sec * 1000LL + (long long)(t.tv_nsec / 1000000L);
}

static void sleep_ms(int ms)
{
    struct timespec t = {ms / 1000, (long)(ms % 1000) * 1000000L};
    while (nanosleep(&t, &t) != 0)
    {
    }
}

/* Waits for *flag to be 1: false after timeout_ms. */
static bool wait_for(const int *flag, int timeout_ms)
{
    const long long until = now_ms() + timeout_ms;
    while (__atomic_load_n(flag, __ATOMIC_SEQ_CST) == 0)
    {
        if (now_ms() > until)
        {
            return false;
        }
        usleep(200);
    }
    return true;
}

/* --- toxcore's instances, never freed: marked so --- */

#define INSTANCE_MAGIC 0x70C5E11Du

struct tox_use_instance
{
    unsigned magic;
    int freed;
    char what[16];
};

static int null_calls;
static int freed_calls;
static char first_bad[256];
static pthread_mutex_t bad_lock = PTHREAD_MUTEX_INITIALIZER;
/* How long each stand-in of toxcore takes, in microseconds: the calls of a case overlap tox_kill. */
static int stand_in_us;

static void bad_call(int *counter, const char *name, const char *kind, const char *what)
{
    __atomic_add_fetch(counter, 1, __ATOMIC_SEQ_CST);
    pthread_mutex_lock(&bad_lock);
    if (first_bad[0] == '\0')
    {
        snprintf(first_bad, sizeof(first_bad), "%s with %s %s", name, what, kind);
    }
    pthread_mutex_unlock(&bad_lock);
}

static void tox_use_stand_in_called(const char *name, const char *kind, const void *instance)
{
    if (kind == NULL)
    {
        return;
    }
    if (instance == NULL)
    {
        bad_call(&null_calls, name, kind, "no");
        return;
    }
    const struct tox_use_instance *i = instance;
    if (i->magic != INSTANCE_MAGIC)
    {
        bad_call(&freed_calls, name, kind, "a stranger as");
        return;
    }
    if (__atomic_load_n(&i->freed, __ATOMIC_SEQ_CST))
    {
        bad_call(&freed_calls, name, kind, "a freed");
        return;
    }
    const int us = __atomic_load_n(&stand_in_us, __ATOMIC_SEQ_CST);
    if (us > 0)
    {
        usleep((useconds_t)us);
    }
    if (__atomic_load_n(&i->freed, __ATOMIC_SEQ_CST))
    {
        bad_call(&freed_calls, name, kind, "a freed");
    }
}

static void *new_instance(const char *what)
{
    struct tox_use_instance *i = calloc(1, sizeof(*i));
    if (i == NULL)
    {
        abort();
    }
    i->magic = INSTANCE_MAGIC;
    snprintf(i->what, sizeof(i->what), "%s", what);
    return i;
}

static int freed_tox;
static int freed_av;
static int freed_vcoders;
static int freed_acoders;
static long long freed_at_ms;

static void free_instance(void *instance, int *counter, const char *name, const char *kind)
{
    if (instance == NULL)
    {
        return;
    }
    struct tox_use_instance *i = instance;
    if (__atomic_exchange_n(&i->freed, 1, __ATOMIC_SEQ_CST))
    {
        bad_call(&freed_calls, name, kind, "a freed");
        return;
    }
    __atomic_add_fetch(counter, 1, __ATOMIC_SEQ_CST);
    __atomic_store_n(&freed_at_ms, now_ms(), __ATOMIC_SEQ_CST);
}

void tox_kill(Tox *tox)
{
    free_instance(tox, &freed_tox, "tox_kill", "tox");
}

void tox_utils_kill(Tox *tox)
{
    free_instance(tox, &freed_tox, "tox_utils_kill", "tox");
}

void toxav_kill(ToxAV *av)
{
    free_instance(av, &freed_av, "toxav_kill", "av");
}

void toxav_ngc_video_kill(void *vngc)
{
    free_instance(vngc, &freed_vcoders, "toxav_ngc_video_kill", "vcoders");
}

void toxav_ngc_audio_kill(void *angc)
{
    free_instance(angc, &freed_acoders, "toxav_ngc_audio_kill", "acoders");
}

/* The call a case holds: it says it has begun, waits for tox_kill to begin, then takes hold_ms more. */
static int hold_ms;
static int held_began;
static int kill_began;
static long long held_ended_ms;

Tox_Connection tox_self_get_connection_status(const Tox *tox)
{
    tox_use_stand_in_called("tox_self_get_connection_status", "tox", tox);
    if ((tox != NULL) && (__atomic_load_n(&hold_ms, __ATOMIC_SEQ_CST) > 0))
    {
        __atomic_store_n(&held_began, 1, __ATOMIC_SEQ_CST);
        (void)wait_for(&kill_began, 5000);
        sleep_ms(hold_ms);
        tox_use_stand_in_called("tox_self_get_connection_status", "tox", tox);
        __atomic_store_n(&held_ended_ms, now_ms(), __ATOMIC_SEQ_CST);
    }
    return TOX_CONNECTION_UDP;
}

static int pause_armed;
static int pause_reached;

static void tox_use_test_pause(void)
{
    if (__atomic_exchange_n(&pause_armed, 0, __ATOMIC_SEQ_CST))
    {
        __atomic_store_n(&pause_reached, 1, __ATOMIC_SEQ_CST);
        (void)wait_for(&kill_began, 5000);
        sleep_ms(100);
    }
}

/* The take held before its count, until tox_kill has returned. */
static int uncounted_armed;
static int uncounted_reached;
static int kill_ended;

static void tox_use_test_pause_uncounted(void)
{
    if (__atomic_exchange_n(&uncounted_armed, 0, __ATOMIC_SEQ_CST))
    {
        __atomic_store_n(&uncounted_reached, 1, __ATOMIC_SEQ_CST);
        (void)wait_for(&kill_ended, 5000);
    }
}

#include "tox_use_stubs.c"

/* --- the other libraries --- */

static void unexpected(const char *name)
{
    fprintf(stderr, "FAIL: %s called, which no case calls\n", name);
    _exit(3);
}

int sodium_init(void)
{
    return 0;
}

const char *sodium_version_string(void)
{
    return "stand-in";
}

void *sodium_malloc(const size_t size)
{
    return malloc(size);
}

void sodium_free(void *ptr)
{
    free(ptr);
}

void sodium_memzero(void *const pnt, const size_t len)
{
    memset(pnt, 0, len);
}

int sodium_memcmp(const void *const b1_, const void *const b2_, size_t len)
{
    return memcmp(b1_, b2_, len) == 0 ? 0 : -1;
}

char *sodium_bin2hex(char *const hex, const size_t hex_maxlen, const unsigned char *const bin, const size_t bin_len)
{
    (void)hex_maxlen;
    (void)bin;
    (void)bin_len;
    unexpected("sodium_bin2hex");
    return hex;
}

int sodium_hex2bin(unsigned char *const bin, const size_t bin_maxlen, const char *const hex, const size_t hex_len,
                   const char *const ignore, size_t *const bin_len, const char **const hex_end)
{
    (void)bin;
    (void)bin_maxlen;
    (void)hex;
    (void)hex_len;
    (void)ignore;
    (void)bin_len;
    (void)hex_end;
    unexpected("sodium_hex2bin");
    return -1;
}

int crypto_aead_xchacha20poly1305_ietf_encrypt(unsigned char *c, unsigned long long *clen_p, const unsigned char *m,
                                               unsigned long long mlen, const unsigned char *ad,
                                               unsigned long long adlen, const unsigned char *nsec,
                                               const unsigned char *npub, const unsigned char *k)
{
    (void)c;
    (void)clen_p;
    (void)m;
    (void)mlen;
    (void)ad;
    (void)adlen;
    (void)nsec;
    (void)npub;
    (void)k;
    unexpected("crypto_aead_xchacha20poly1305_ietf_encrypt");
    return -1;
}

int crypto_aead_xchacha20poly1305_ietf_decrypt(unsigned char *m, unsigned long long *mlen_p, unsigned char *nsec,
                                               const unsigned char *c, unsigned long long clen,
                                               const unsigned char *ad, unsigned long long adlen,
                                               const unsigned char *npub, const unsigned char *k)
{
    (void)m;
    (void)mlen_p;
    (void)nsec;
    (void)c;
    (void)clen;
    (void)ad;
    (void)adlen;
    (void)npub;
    (void)k;
    unexpected("crypto_aead_xchacha20poly1305_ietf_decrypt");
    return -1;
}

int crypto_pwhash(unsigned char *const out, unsigned long long outlen, const char *const passwd,
                  unsigned long long passwdlen, const unsigned char *const salt, unsigned long long opslimit,
                  size_t memlimit, int alg)
{
    (void)out;
    (void)outlen;
    (void)passwd;
    (void)passwdlen;
    (void)salt;
    (void)opslimit;
    (void)memlimit;
    (void)alg;
    unexpected("crypto_pwhash");
    return -1;
}

int crypto_sign_detached(unsigned char *sig, unsigned long long *siglen_p, const unsigned char *m,
                         unsigned long long mlen, const unsigned char *sk)
{
    (void)sig;
    (void)siglen_p;
    (void)m;
    (void)mlen;
    (void)sk;
    unexpected("crypto_sign_detached");
    return -1;
}

int crypto_sign_keypair(unsigned char *pk, unsigned char *sk)
{
    (void)pk;
    (void)sk;
    unexpected("crypto_sign_keypair");
    return -1;
}

int crypto_sign_verify_detached(const unsigned char *sig, const unsigned char *m, unsigned long long mlen,
                                const unsigned char *pk)
{
    (void)sig;
    (void)m;
    (void)mlen;
    (void)pk;
    unexpected("crypto_sign_verify_detached");
    return -1;
}

const char *vpx_codec_version_str(void)
{
    return "stand-in";
}

const char *opus_get_version_string(void)
{
    return "stand-in";
}

int av_jni_set_java_vm(void *vm, void *log_ctx)
{
    (void)vm;
    (void)log_ctx;
    return 0;
}

/* --- Java: objects with bytes, and the log that jni-c-toxcore.c writes through it --- */

#define OBJECT_MAGIC 0x0B1EC7EDu

struct tox_use_java_object
{
    unsigned magic;
    bool allocated;
    jsize length;
    char *bytes;
};

static char room[65536];
static struct tox_use_java_object argument = {OBJECT_MAGIC, false, 16, room};
/* What each wrapper gets for each reference: an object of 16 bytes. */
static jobject tox_use_object = &argument;
struct jmethodID_stand_in
{
    int unused;
};
static struct jmethodID_stand_in logger_stand_in;
static struct jmethodID_stand_in safe_string_stand_in;
static struct jmethodID_stand_in other_method_stand_in;

/* The lines the library logged. The calls of other threads through a kill may log more than it holds before the line
   of its wait, so the last KILL_LOG_ROOM bytes are kept for the lines of tox_kill. */
static char log_text[1 << 20];
#define KILL_LOG_ROOM 4096
static size_t log_used;
static pthread_mutex_t log_lock = PTHREAD_MUTEX_INITIALIZER;

static struct tox_use_java_object *object_of(jobject o)
{
    struct tox_use_java_object *obj = o;
    return ((obj != NULL) && (obj->magic == OBJECT_MAGIC)) ? obj : NULL;
}

static jobject new_object(const char *bytes, jsize length)
{
    struct tox_use_java_object *obj = calloc(1, sizeof(*obj));
    char *b = calloc(1, (size_t)(length > 0 ? length : 0) + 1);
    if ((obj == NULL) || (b == NULL))
    {
        abort();
    }
    if ((bytes != NULL) && (length > 0))
    {
        memcpy(b, bytes, (size_t)length);
    }
    obj->magic = OBJECT_MAGIC;
    obj->allocated = true;
    obj->length = length;
    obj->bytes = b;
    return obj;
}

static jclass find_class(JNIEnv *env, const char *name)
{
    (void)env;
    (void)name;
    return tox_use_object;
}

static jboolean exception_check(JNIEnv *env)
{
    (void)env;
    return 0;
}

static void exception_clear(JNIEnv *env)
{
    (void)env;
}

static jobject new_global_ref(JNIEnv *env, jobject obj)
{
    (void)env;
    return obj;
}

static void delete_local_ref(JNIEnv *env, jobject o)
{
    (void)env;
    struct tox_use_java_object *obj = object_of(o);
    if ((obj != NULL) && obj->allocated)
    {
        obj->magic = 0;
        free(obj->bytes);
        free(obj);
    }
}

static jclass get_object_class(JNIEnv *env, jobject obj)
{
    (void)env;
    (void)obj;
    return tox_use_object;
}

static jmethodID get_method_id(JNIEnv *env, jclass clazz, const char *name, const char *sig)
{
    (void)env;
    (void)clazz;
    (void)name;
    (void)sig;
    return &other_method_stand_in;
}

static jobject call_object_method(JNIEnv *env, jobject o, jmethodID method, ...)
{
    (void)env;
    (void)method;
    const struct tox_use_java_object *obj = object_of(o);
    return new_object(obj != NULL ? obj->bytes : NULL, obj != NULL ? obj->length : 0);
}

static void call_void_method(JNIEnv *env, jobject obj, jmethodID method, ...)
{
    (void)env;
    (void)obj;
    (void)method;
}

static jobject call_static_object_method(JNIEnv *env, jclass clazz, jmethodID method, ...)
{
    (void)env;
    (void)clazz;
    if (method != &safe_string_stand_in)
    {
        return new_object(NULL, 0);
    }
    va_list ap;
    va_start(ap, method);
    const struct tox_use_java_object *data = object_of(va_arg(ap, jobject));
    va_end(ap);
    return new_object(data != NULL ? data->bytes : NULL, data != NULL ? data->length : 0);
}

static void call_static_void_method(JNIEnv *env, jclass clazz, jmethodID method, ...)
{
    (void)env;
    (void)clazz;
    if (method != &logger_stand_in)
    {
        return;
    }
    va_list ap;
    va_start(ap, method);
    (void)va_arg(ap, jint);
    const struct tox_use_java_object *line = object_of(va_arg(ap, jobject));
    va_end(ap);
    if (line == NULL)
    {
        return;
    }
    pthread_mutex_lock(&log_lock);
    const size_t room = sizeof(log_text) - ((strstr(line->bytes, "tox_kill") != NULL) ? 0 : KILL_LOG_ROOM);
    if (log_used + 1 < room)
    {
        const int n = snprintf(log_text + log_used, room - log_used, "%s\n", line->bytes);
        if (n > 0)
        {
            log_used += ((size_t)n < room - log_used) ? (size_t)n : room - log_used - 1;
        }
    }
    pthread_mutex_unlock(&log_lock);
}

static jstring new_string_utf(JNIEnv *env, const char *bytes)
{
    (void)env;
    return new_object(bytes, (jsize)strlen(bytes));
}

static const char *get_string_utf_chars(JNIEnv *env, jstring string, jboolean *is_copy)
{
    (void)env;
    if (is_copy != NULL)
    {
        *is_copy = 0;
    }
    const struct tox_use_java_object *obj = object_of(string);
    return obj != NULL ? obj->bytes : "";
}

static void release_string_utf_chars(JNIEnv *env, jstring string, const char *chars)
{
    (void)env;
    (void)string;
    (void)chars;
}

static jsize get_array_length(JNIEnv *env, jarray array)
{
    (void)env;
    const struct tox_use_java_object *obj = object_of(array);
    return obj != NULL ? obj->length : 0;
}

static jbyteArray new_byte_array(JNIEnv *env, jsize length)
{
    (void)env;
    return new_object(NULL, length);
}

static jlongArray new_long_array(JNIEnv *env, jsize length)
{
    (void)env;
    return new_object(NULL, length * (jsize)sizeof(jlong));
}

static jbyte *get_byte_array_elements(JNIEnv *env, jbyteArray array, jboolean *is_copy)
{
    (void)env;
    if (is_copy != NULL)
    {
        *is_copy = 0;
    }
    struct tox_use_java_object *obj = object_of(array);
    return (jbyte *)(obj != NULL ? obj->bytes : room);
}

static void release_byte_array_elements(JNIEnv *env, jbyteArray array, jbyte *elements, jint mode)
{
    (void)env;
    (void)array;
    (void)elements;
    (void)mode;
}

static void copy_region(jobject array, jsize start, jsize length, void *to, const void *from)
{
    struct tox_use_java_object *obj = object_of(array);
    if ((obj == NULL) || (start < 0) || (length < 0) || (start + length > obj->length))
    {
        return;
    }
    memcpy(to != NULL ? to : obj->bytes + start, from != NULL ? from : obj->bytes + start, (size_t)length);
}

static void get_byte_array_region(JNIEnv *env, jbyteArray array, jsize start, jsize length, jbyte *buffer)
{
    (void)env;
    copy_region(array, start, length, buffer, NULL);
}

static void set_byte_array_region(JNIEnv *env, jbyteArray array, jsize start, jsize length, const jbyte *buffer)
{
    (void)env;
    copy_region(array, start, length, NULL, buffer);
}

static void set_long_array_region(JNIEnv *env, jlongArray array, jsize start, jsize length, const jlong *buffer)
{
    (void)env;
    copy_region(array, start * (jsize)sizeof(jlong), length * (jsize)sizeof(jlong), NULL, buffer);
}

static void *get_direct_buffer_address(JNIEnv *env, jobject buffer)
{
    (void)env;
    (void)buffer;
    return room;
}

static jlong get_direct_buffer_capacity(JNIEnv *env, jobject buffer)
{
    (void)env;
    (void)buffer;
    return (jlong)sizeof(room);
}

static const struct JNINativeInterface java_functions = {
    .FindClass = find_class,
    .ExceptionCheck = exception_check,
    .ExceptionClear = exception_clear,
    .NewGlobalRef = new_global_ref,
    .DeleteLocalRef = delete_local_ref,
    .GetObjectClass = get_object_class,
    .GetMethodID = get_method_id,
    .CallObjectMethod = call_object_method,
    .CallVoidMethod = call_void_method,
    .GetStaticMethodID = get_method_id,
    .CallStaticObjectMethod = call_static_object_method,
    .CallStaticVoidMethod = call_static_void_method,
    .NewStringUTF = new_string_utf,
    .GetStringUTFChars = get_string_utf_chars,
    .ReleaseStringUTFChars = release_string_utf_chars,
    .GetArrayLength = get_array_length,
    .NewByteArray = new_byte_array,
    .NewLongArray = new_long_array,
    .GetByteArrayElements = get_byte_array_elements,
    .ReleaseByteArrayElements = release_byte_array_elements,
    .GetByteArrayRegion = get_byte_array_region,
    .SetByteArrayRegion = set_byte_array_region,
    .SetLongArrayRegion = set_long_array_region,
    .GetDirectBufferAddress = get_direct_buffer_address,
    .GetDirectBufferCapacity = get_direct_buffer_capacity,
};
static JNIEnv tox_use_env = &java_functions;

static jint detach_current_thread(JavaVM *vm)
{
    (void)vm;
    return JNI_OK;
}

static jint get_env(JavaVM *vm, void **env, jint version)
{
    (void)vm;
    (void)version;
    *env = &tox_use_env;
    return JNI_OK;
}

static jint attach_current_thread(JavaVM *vm, JNIEnv **env, void *args)
{
    (void)vm;
    (void)args;
    *env = &tox_use_env;
    return JNI_OK;
}

static const struct JNIInvokeInterface vm_functions = {
    .DetachCurrentThread = detach_current_thread,
    .GetEnv = get_env,
    .AttachCurrentThread = attach_current_thread,
};
static JavaVM tox_use_vm = &vm_functions;

static bool log_has(const char *text)
{
    pthread_mutex_lock(&log_lock);
    const bool has = strstr(log_text, text) != NULL;
    pthread_mutex_unlock(&log_lock);
    return has;
}

/* How long the last tox_kill waited, as its line of the log says: -1 without that line. */
static long logged_wait_ms(void)
{
    static const char line[] = "tox_kill:no call under way after ";
    long ms = -1;
    pthread_mutex_lock(&log_lock);
    for (const char *at = strstr(log_text, line); at != NULL; at = strstr(at + 1, line))
    {
        ms = strtol(at + sizeof(line) - 1, NULL, 10);
    }
    pthread_mutex_unlock(&log_lock);
    return ms;
}

/* --- a session: the four as init leaves them, and tox_kill --- */

static void *av_thread(void *unused)
{
    (void)unused;
    return NULL;
}

static void *instance_tox;
static void *instance_av;
static void *instance_vcoders;
static void *instance_acoders;

/* The four as init gives them to the calls, the threads of ToxAV that tox_kill joins, the lock it destroys. */
static void session(void)
{
    instance_tox = new_instance("tox");
    instance_av = new_instance("av");
    instance_vcoders = new_instance("vcoders");
    instance_acoders = new_instance("acoders");
    __atomic_store_n(&tox_global, (Tox *)instance_tox, __ATOMIC_SEQ_CST);
    __atomic_store_n(&tox_av_global, (ToxAV *)instance_av, __ATOMIC_SEQ_CST);
    __atomic_store_n(&tox_av_ngc_vcoders_global, instance_vcoders, __ATOMIC_SEQ_CST);
    __atomic_store_n(&tox_av_ngc_acoders_global, instance_acoders, __ATOMIC_SEQ_CST);
    __atomic_store_n(&global_toxav_valid, true, __ATOMIC_SEQ_CST);
    toxav_iterate_thread_stop = 0;
    toxav_video_thread_stop = 0;
    toxav_audio_thread_stop = 0;
    for (int i = 0; i < 3; i++)
    {
        if (pthread_create(&tid[i], NULL, av_thread, NULL) != 0)
        {
            abort();
        }
    }
    if (pthread_mutex_init(&group_audio___mutex, NULL) != 0)
    {
        abort();
    }
}

static void process(void)
{
    cachedJVM = &tox_use_vm;
    TrifaToxService_class = tox_use_object;
    logger_method = &logger_stand_in;
    safe_string_method = &safe_string_stand_in;
}

static void kill_session(void)
{
    Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(&tox_use_env, tox_use_object);
}

static bool freed_all(int times)
{
    return (__atomic_load_n(&freed_tox, __ATOMIC_SEQ_CST) == times) &&
           (__atomic_load_n(&freed_av, __ATOMIC_SEQ_CST) == times) &&
           (__atomic_load_n(&freed_vcoders, __ATOMIC_SEQ_CST) == times) &&
           (__atomic_load_n(&freed_acoders, __ATOMIC_SEQ_CST) == times);
}

static int held_status;

static void *call_held(void *unused)
{
    (void)unused;
    held_status = Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1connection_1status(&tox_use_env,
                  tox_use_object);
    return NULL;
}

static int end_case(const char *name)
{
    CHECK(null_calls == 0, "%s: %d calls of toxcore with no instance, the first %s", name, null_calls, first_bad);
    CHECK(freed_calls == 0, "%s: %d calls of toxcore with a freed instance, the first %s", name, freed_calls,
          first_bad);
    return failures == 0 ? 0 : 1;
}

/* --- the cases --- */

static int case_under_way(void)
{
    session();
    __atomic_store_n(&hold_ms, 150, __ATOMIC_SEQ_CST);
    pthread_t w;
    if (pthread_create(&w, NULL, call_held, NULL) != 0)
    {
        abort();
    }
    CHECK(wait_for(&held_began, 5000), "the call did not begin");
    __atomic_store_n(&kill_began, 1, __ATOMIC_SEQ_CST);
    const long long began = now_ms();
    kill_session();
    const long long waited = now_ms() - began;
    pthread_join(w, NULL);
    CHECK(held_status == TOX_CONNECTION_UDP, "the call under way got %d", held_status);
    CHECK(freed_all(1), "freed tox %d, av %d, video coders %d, audio coders %d times, not once each", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    CHECK(freed_at_ms >= held_ended_ms, "freed %lld ms before the call under way ended", held_ended_ms - freed_at_ms);
    CHECK(waited >= 100, "tox_kill took %lld ms, with a call of 150 ms under way", waited);
    CHECK(log_has("tox_kill:no call under way after "), "no line of the wait in the log:\n%s", log_text);
    return end_case("under way");
}

static int case_counted(void)
{
    session();
    __atomic_store_n(&pause_armed, 1, __ATOMIC_SEQ_CST);
    pthread_t w;
    if (pthread_create(&w, NULL, call_held, NULL) != 0)
    {
        abort();
    }
    const bool reached = wait_for(&pause_reached, 3000);
    CHECK(reached, "the take never stopped between its second read and its use (TOX_USE_TEST_PAUSE)");
    __atomic_store_n(&kill_began, 1, __ATOMIC_SEQ_CST);
    kill_session();
    pthread_join(w, NULL);
    CHECK(held_status == TOX_CONNECTION_UDP, "the call held after its read got %d", held_status);
    CHECK(freed_all(1), "freed tox %d, av %d, video coders %d, audio coders %d times, not once each", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    return end_case("counted");
}

static int case_uncounted(void)
{
    session();
    __atomic_store_n(&uncounted_armed, 1, __ATOMIC_SEQ_CST);
    pthread_t w;
    if (pthread_create(&w, NULL, call_held, NULL) != 0)
    {
        abort();
    }
    const bool reached = wait_for(&uncounted_reached, 3000);
    CHECK(reached, "the take never stopped between its first read and its count (TOX_USE_TEST_PAUSE_UNCOUNTED)");
    const long long began = now_ms();
    kill_session();
    const long long waited = now_ms() - began;
    __atomic_store_n(&kill_ended, 1, __ATOMIC_SEQ_CST);
    pthread_join(w, NULL);
    CHECK(freed_all(1), "freed tox %d, av %d, video coders %d, audio coders %d times, not once each", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    CHECK(waited < 1000, "tox_kill took %lld ms, with a call that had read the instance and not counted itself",
          waited);
    CHECK(held_status == TOX_CONNECTION_NONE, "the call that counted itself once tox_kill had run got %d",
          held_status);
    /* The next session, as a login after it: the call counted itself out, so its tox_kill frees at once. */
    session();
    const long long next = now_ms();
    kill_session();
    const long long next_waited = now_ms() - next;
    CHECK(freed_all(2), "the next session: freed tox %d, av %d, video coders %d, audio coders %d times, not twice",
          freed_tox, freed_av, freed_vcoders, freed_acoders);
    CHECK(next_waited < 1000, "the next session: tox_kill took %lld ms with no call under way", next_waited);
    return end_case("uncounted");
}

#define THROUGH_THREADS 8
#define THROUGH_MS 400

static int through_stop;
static int through_calls;
static int through_none;

static void *call_through(void *arg)
{
    const intptr_t k = (intptr_t)arg;
    JNIEnv *env = &tox_use_env;
    jobject o = tox_use_object;
    long long n = 0;
    while (!__atomic_load_n(&through_stop, __ATOMIC_SEQ_CST))
    {
        long long r = 0;
        bool none = false;
        switch ((k + n) % 6)
        {
            case 0:
                r = Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1connection_1status(env, o);
                none = (r == TOX_CONNECTION_NONE);
                break;
            case 1:
                Java_com_zoffcc_applications_trifa_MainActivity_tox_1iterate__real(env, o);
                break;
            case 2:
            {
                jlongArray peers = Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peerlist(env, o, 1);
                none = (peers == NULL);
                delete_local_ref(env, peers);
                break;
            }
            case 3:
                r = Java_com_zoffcc_applications_trifa_MainActivity_toxav_1call_1control(env, o, 1, 1);
                none = (r == -99);
                break;
            case 4:
                r = Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1video_1encode(env, o, 1, 1, 1, 1, o, 1,
                        o, 1, o, 1, o);
                none = (r == -99);
                break;
            default:
                r = Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1audio_1encode(env, o, o, 1, o);
                none = (r == -99);
                break;
        }
        __atomic_add_fetch(&through_calls, 1, __ATOMIC_SEQ_CST);
        if (none)
        {
            __atomic_add_fetch(&through_none, 1, __ATOMIC_SEQ_CST);
        }
        n++;
    }
    return NULL;
}

static int case_through(void)
{
    session();
    __atomic_store_n(&stand_in_us, 300, __ATOMIC_SEQ_CST);
    pthread_t w[THROUGH_THREADS];
    for (intptr_t k = 0; k < THROUGH_THREADS; k++)
    {
        if (pthread_create(&w[k], NULL, call_through, (void *)k) != 0)
        {
            abort();
        }
    }
    sleep_ms(THROUGH_MS / 4);
    const int before = __atomic_load_n(&through_calls, __ATOMIC_SEQ_CST);
    kill_session();
    const int at_kill = __atomic_load_n(&through_calls, __ATOMIC_SEQ_CST);
    sleep_ms(THROUGH_MS / 2);
    __atomic_store_n(&through_stop, 1, __ATOMIC_SEQ_CST);
    for (int k = 0; k < THROUGH_THREADS; k++)
    {
        pthread_join(w[k], NULL);
    }
    CHECK(before > 0, "no call before tox_kill");
    CHECK(through_calls > at_kill, "no call after tox_kill");
    CHECK(through_none > 0, "no call found the instance gone");
    CHECK(freed_all(1), "freed tox %d, av %d, video coders %d, audio coders %d times, not once each", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    printf("through: %d calls, %d before tox_kill and %d when it returned, %d found nothing; tox_kill waited %ld ms\n",
           through_calls, before, at_kill, through_none, logged_wait_ms());
    return end_case("through");
}

static int case_hangs(void)
{
    session();
    void *const first_tox = instance_tox;
    __atomic_store_n(&hold_ms, HANG_MS, __ATOMIC_SEQ_CST);
    pthread_t w;
    if (pthread_create(&w, NULL, call_held, NULL) != 0)
    {
        abort();
    }
    CHECK(wait_for(&held_began, 5000), "the call did not begin");
    __atomic_store_n(&kill_began, 1, __ATOMIC_SEQ_CST);
    const long long began = now_ms();
    kill_session();
    const long long waited = now_ms() - began;
    CHECK(freed_all(0), "freed tox %d, av %d, video coders %d, audio coders %d times with a call under way", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    CHECK((waited >= KILL_WAIT_MS) && (waited < KILL_WAIT_MS + 800), "tox_kill took %lld ms, not about %d", waited,
          KILL_WAIT_MS);
    CHECK(log_has("tox_kill:ERROR:1 calls still under way after ") && log_has("ms, toxcore not freed"),
          "no line of the call under way in the log:\n%s", log_text);
    /* No call takes the instance any more. */
    CHECK(Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1connection_1status(&tox_use_env,
            tox_use_object) == TOX_CONNECTION_NONE, "a call after tox_kill got an instance");
    pthread_join(w, NULL);
    CHECK(held_status == TOX_CONNECTION_UDP, "the call under way got %d", held_status);
    /* The next session, as a login after it: made and ended as any, the first instance still not freed. */
    __atomic_store_n(&hold_ms, 0, __ATOMIC_SEQ_CST);
    session();
    kill_session();
    CHECK(freed_all(1), "the next session: freed tox %d, av %d, video coders %d, audio coders %d times, not once",
          freed_tox, freed_av, freed_vcoders, freed_acoders);
    CHECK(!((struct tox_use_instance *)first_tox)->freed, "the instance of the call that hung was freed");
    printf("hangs: tox_kill gave up after %lld ms; the next session freed its own\n", waited);
    return end_case("hangs");
}

static int case_peer_list(void)
{
    session();
    kill_session();
    jlongArray peers = Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peerlist(&tox_use_env,
                       tox_use_object, 0);
    CHECK(peers == NULL, "the list of a group's peers once tox_kill had run was no NULL");
    delete_local_ref(&tox_use_env, peers);
    return end_case("peer list");
}

/* --- after: each function once tox_kill has run --- */

struct tox_use_wrapper
{
    const char *name;
    bool (*call)(void);
};

static bool listing;

static bool returned(const char *name, bool as_listed, const char *got)
{
    if (listing)
    {
        printf("%s %s\n", name, got);
        return true;
    }
    CHECK(as_listed, "%s returned %s once tox_kill had run, not what tox_use_wrappers.txt says", name, got);
    return as_listed;
}

static bool tox_use_returned_void(const char *name)
{
    return returned(name, true, "void");
}

static bool tox_use_returned_reference(const char *name, jobject r)
{
    const bool none = (r == NULL);
    delete_local_ref(&tox_use_env, r);
    return returned(name, none, none ? "NULL" : "a reference");
}

static bool tox_use_returned_number(const char *name, long long r, long long listed)
{
    char got[32];
    snprintf(got, sizeof(got), "%lld", r);
    return returned(name, r == listed, got);
}

#include "tox_use_calls.c"

static int case_after(void)
{
    session();
    kill_session();
    CHECK(freed_all(1), "freed tox %d, av %d, video coders %d, audio coders %d times, not once each", freed_tox,
          freed_av, freed_vcoders, freed_acoders);
    if (failures != 0)
    {
        return 1;
    }
    const size_t count = sizeof(tox_use_wrappers) / sizeof(tox_use_wrappers[0]);
    int failed = 0;
    for (size_t i = 0; i < count; i++)
    {
        fflush(stdout);
        fflush(stderr);
        const pid_t pid = fork();
        if (pid < 0)
        {
            perror("fork");
            return 1;
        }
        if (pid == 0)
        {
            const bool ok = tox_use_wrappers[i].call();
            if (!listing)
            {
                CHECK(null_calls == 0, "%s called toxcore with no instance: %s", tox_use_wrappers[i].name, first_bad);
                CHECK(freed_calls == 0, "%s called toxcore with a freed instance: %s", tox_use_wrappers[i].name,
                      first_bad);
            }
            fflush(stdout);
            _exit((ok && failures == 0) ? 0 : 1);
        }
        int status = 0;
        if (waitpid(pid, &status, 0) != pid)
        {
            perror("waitpid");
            return 1;
        }
        if (!WIFEXITED(status) || (WEXITSTATUS(status) != 0))
        {
            failed++;
            if (WIFSIGNALED(status))
            {
                fprintf(stderr, "FAIL: %s stopped by signal %d once tox_kill had run\n", tox_use_wrappers[i].name,
                        WTERMSIG(status));
            }
            fprintf(stderr, "after: %s failed\n", tox_use_wrappers[i].name);
        }
    }
    if (!listing)
    {
        printf("after: %d of %d wrappers as tox_use_wrappers.txt says, none calling toxcore with nothing\n",
               (int)count - failed, (int)count);
    }
    return failed == 0 ? 0 : 1;
}

static int run_case(const char *name, int (*fn)(void))
{
    fflush(stdout);
    fflush(stderr);
    const pid_t pid = fork();
    if (pid < 0)
    {
        perror("fork");
        return 1;
    }
    if (pid == 0)
    {
        process();
        const int failed = fn();
        /* _exit flushes nothing: what the case printed would be lost when stdout is a file or a pipe. */
        fflush(stdout);
        _exit(failed);
    }
    int status = 0;
    if (waitpid(pid, &status, 0) != pid)
    {
        perror("waitpid");
        return 1;
    }
    if (WIFEXITED(status) && (WEXITSTATUS(status) == 0))
    {
        printf("ok: %s\n", name);
        return 0;
    }
    if (WIFSIGNALED(status))
    {
        fprintf(stderr, "FAIL: %s: stopped by signal %d\n", name, WTERMSIG(status));
    }
    else
    {
        fprintf(stderr, "FAIL: %s\n", name);
    }
    return 1;
}

static const struct
{
    const char *name;
    int (*fn)(void);
} cases[] =
{
    {"under way", case_under_way},
    {"counted", case_counted},
    {"uncounted", case_uncounted},
    {"through", case_through},
    {"hangs", case_hangs},
    {"peer list", case_peer_list},
    {"after", case_after},
};

int main(int argc, char **argv)
{
    if ((argc == 2) && (strcmp(argv[1], "--list") == 0))
    {
        listing = true;
        process();
        return case_after();
    }
    const int all = (int)(sizeof(cases) / sizeof(cases[0]));
    if (argc > 3)
    {
        fprintf(stderr, "tox_use_test [<case> [times]] | --list\n");
        return 2;
    }
    const int times = (argc == 3) ? atoi(argv[2]) : 1;
    if (times < 1)
    {
        fprintf(stderr, "tox_use_test: times must be 1 or more, not %s\n", argv[2]);
        return 2;
    }
    int failed = 0;
    int ran = 0;
    for (int i = 0; i < all; i++)
    {
        if ((argc >= 2) && (strcmp(argv[1], cases[i].name) != 0))
        {
            continue;
        }
        for (int n = 0; n < times; n++)
        {
            ran++;
            failed += run_case(cases[i].name, cases[i].fn);
        }
    }
    if (ran == 0)
    {
        fprintf(stderr, "tox_use_test: no case %s\n", argv[1]);
        return 2;
    }
    if (failed != 0)
    {
        fprintf(stderr, "tox_use_test: %d of %d runs failed\n", failed, ran);
        return 1;
    }
    printf("tox_use_test: %d runs passed\n", ran);
    return 0;
}

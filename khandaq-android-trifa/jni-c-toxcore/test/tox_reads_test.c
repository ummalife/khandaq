/*
 * KHANDAQ (task 48, docs/NETWORK.md rules 62 and 63): what the JNI library reads of toxcore that toxcore sizes in one
 * call and writes in another, in the functions of jni-c-toxcore.c as they are (extract_jni.py writes them into
 * jni_extracted.c), on a stand-in toxcore whose state changes between two calls, as the tox thread's tox_iterate or a
 * call of another thread changes it: the 11 texts, the 4 lists and the save. Each is read whole while the state holds
 * still, a text in room for the most toxcore keeps of it; read again at its new size when the state changed between the
 * size and the copy, and never written past its buffer, which AddressSanitizer sees (run_tox_reads_test.sh builds with
 * it); and given up after READS reads, with a line in the log, when the state changes at every call, with what Java got
 * before when toxcore failed. Each place runs in a process of its own, so that one written past its buffer is told
 * apart from the others.
 * Standard C and POSIX; run_tox_reads_test.sh builds and runs it, design/check.sh runs that.
 *
 *   tox_reads_test <an empty folder for the saves>
 */
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

#include "jni_stand_in.h"
#include "tox.h"
#include "toxencryptsave.h"

/* The reads of a size and its copy at most, as tox_reads.h makes them (TOX_READS). */
#define READS 3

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

/* --- jni-c-toxcore.c's log, each line kept to be checked --- */

static char log_text[16384];
static size_t log_used;

void dbg(int level, const char *fmt, ...)
{
    (void)level;
    va_list ap;
    va_start(ap, fmt);
    const int n = vsnprintf(log_text + log_used, sizeof(log_text) - log_used - 1, fmt, ap);
    va_end(ap);
    if (n > 0)
    {
        log_used += ((size_t)n < sizeof(log_text) - log_used - 1) ? (size_t)n : sizeof(log_text) - log_used - 1;
    }
    if (log_used < sizeof(log_text) - 1)
    {
        log_text[log_used++] = '\n';
    }
    log_text[log_used] = '\0';
}

static void log_clear(void)
{
    log_used = 0;
    log_text[0] = '\0';
}

static bool logged(const char *words)
{
    return strstr(log_text, words) != NULL;
}

/* --- Java: a string is its bytes, an array its numbers --- */

typedef struct Stand_In_String
{
    size_t length;
    char bytes[];
} Stand_In_String;

typedef struct Stand_In_Long_Array
{
    jsize length;
    jlong values[];
} Stand_In_Long_Array;

static bool long_array_fails;
static int region_of_null;
static int region_out_of_bounds;

jstring c_safe_string_from_java(const char *instr, size_t len)
{
    Stand_In_String *s = malloc(sizeof(Stand_In_String) + len + 1);
    if (s == NULL)
    {
        abort();
    }
    s->length = len;
    memcpy(s->bytes, instr, len);
    s->bytes[len] = '\0';
    return s;
}

static void stand_in_delete_local_ref(JNIEnv *env, jobject obj)
{
    (void)env;
    free(obj);
}

static jstring stand_in_new_string_utf(JNIEnv *env, const char *bytes)
{
    (void)env;
    return c_safe_string_from_java(bytes, strlen(bytes));
}

static jlongArray stand_in_new_long_array(JNIEnv *env, jsize length)
{
    (void)env;
    if (long_array_fails || length < 0)
    {
        return NULL;
    }
    Stand_In_Long_Array *a = calloc(1, sizeof(Stand_In_Long_Array) + (size_t)length * sizeof(jlong));
    if (a == NULL)
    {
        abort();
    }
    a->length = length;
    return a;
}

static void stand_in_set_long_array_region(JNIEnv *env, jlongArray array, jsize start, jsize length,
                                           const jlong *buffer)
{
    (void)env;
    Stand_In_Long_Array *a = array;
    if (a == NULL)
    {
        /* A crash on a phone: the JVM's array is NULL. */
        region_of_null++;
        return;
    }
    if (start < 0 || length < 0 || start > a->length - length)
    {
        region_out_of_bounds++;
        return;
    }
    memcpy(a->values + start, buffer, (size_t)length * sizeof(jlong));
}

static const struct JNINativeInterface stand_in_functions = {
    .DeleteLocalRef = stand_in_delete_local_ref,
    .NewStringUTF = stand_in_new_string_utf,
    .NewLongArray = stand_in_new_long_array,
    .SetLongArrayRegion = stand_in_set_long_array_region,
};

static JNIEnv java_env = &stand_in_functions;

/* --- savedata_key.h and toxencryptsave: a save sealed in the stand-in's own way, its plaintext wiped --- */

#define SEALED_MAGIC "toxEsave"

static bool savedata_key_encrypt(const uint8_t *passphrase, size_t passphrase_len, const uint8_t *plaintext,
                                 size_t plaintext_len, uint8_t *ciphertext)
{
    (void)passphrase;
    (void)passphrase_len;
    memset(ciphertext, 0, TOX_PASS_ENCRYPTION_EXTRA_LENGTH);
    memcpy(ciphertext, SEALED_MAGIC, strlen(SEALED_MAGIC));
    memcpy(ciphertext + TOX_PASS_ENCRYPTION_EXTRA_LENGTH, plaintext, plaintext_len);
    return true;
}

/* AddressSanitizer's own count of the bytes of an allocation (the test is built with it): the wipe covers them all. */
size_t __sanitizer_get_allocated_size(const volatile void *p);
static int wiped_short;

static void savedata_plaintext_free(void *plaintext, size_t allocated)
{
    if (plaintext != NULL)
    {
        if (allocated != __sanitizer_get_allocated_size(plaintext))
        {
            wiped_short++;
        }
        memset(plaintext, 0, allocated);
        free(plaintext);
    }
}

bool tox_is_data_encrypted(const uint8_t *data)
{
    return memcmp(data, SEALED_MAGIC, strlen(SEALED_MAGIC)) == 0;
}

/* --- toxcore: one text, one list and one save, which change between two calls as the test says --- */

struct Tox
{
    int unused;
};

static Tox stand_in_tox;

/* The bounded calls the fix gives toxcore (patches/apply_khandaq_bounded_reads.py), as tox.h declares them then. */
size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, size_t capacity);
size_t tox_khandaq_self_get_friend_list_bounded(const Tox *tox, uint32_t *friend_list, size_t capacity);
size_t tox_khandaq_conference_get_chatlist_bounded(const Tox *tox, uint32_t *chatlist, size_t capacity);
uint32_t tox_khandaq_group_get_peerlist_bounded(const Tox *tox, uint32_t group_number, uint32_t *peerlist,
        uint32_t capacity, Tox_Err_Group_Peer_Query *error);
uint32_t tox_khandaq_group_get_grouplist_bounded(const Tox *tox, uint32_t *grouplist, uint32_t capacity);

/* How a state changes after each call that sizes it: by change, so many times, never past what toxcore keeps. */
typedef struct Change
{
    long by;
    int times;
} Change;

static size_t changed(size_t now, Change *change, size_t most)
{
    if (change->times <= 0)
    {
        return now;
    }
    change->times--;
    long next = (long)now + change->by;
    if (next < 0)
    {
        next = 0;
    }
    return ((size_t)next > most) ? most : (size_t)next;
}

#define TEXT_ROOM 2048
static uint8_t text[TEXT_ROOM];
static size_t text_length;
static unsigned text_generation;
static size_t text_most;
static Change text_change;
/* What a size call says on top of what toxcore has: a toxcore that says more than it keeps. */
static size_t text_says_more;
/* No such friend, peer or group: the size and the copy fail. */
static bool text_not_found;
/* The copy alone fails, as when a peer goes between the size and the copy. */
static bool text_copy_fails;
static int text_sizes;
static int text_copies;

static void text_fill(void)
{
    for (size_t i = 0; i < text_length; i++)
    {
        text[i] = (uint8_t)('a' + (i + 3 * text_generation) % 26);
    }
}

static void text_set(size_t length, size_t most, long by, int times)
{
    text_length = length;
    text_generation = 0;
    text_most = most;
    text_change = (Change){by, times};
    text_says_more = 0;
    text_not_found = false;
    text_copy_fails = false;
    text_sizes = 0;
    text_copies = 0;
    text_fill();
    log_clear();
}

/* What toxcore says of the size; then the text changes, as it may before the next call. */
static size_t text_size(void)
{
    text_sizes++;
    const size_t said = text_length + text_says_more;
    const size_t next = changed(text_length, &text_change, text_most);
    if (next != text_length)
    {
        text_length = next;
        text_generation++;
        text_fill();
    }
    return said;
}

static bool text_copy(uint8_t *out)
{
    text_copies++;
    if (text_not_found || text_copy_fails)
    {
        return false;
    }
    memcpy(out, text, text_length);
    return true;
}

#define SET_ERROR(error, value) \
    do                          \
    {                           \
        if ((error) != NULL)    \
        {                       \
            *(error) = (value); \
        }                       \
    } while (0)

size_t tox_self_get_name_size(const Tox *tox)
{
    (void)tox;
    return text_size();
}

void tox_self_get_name(const Tox *tox, uint8_t *name)
{
    (void)tox;
    text_copy(name);
}

size_t tox_self_get_status_message_size(const Tox *tox)
{
    (void)tox;
    return text_size();
}

void tox_self_get_status_message(const Tox *tox, uint8_t *status_message)
{
    (void)tox;
    text_copy(status_message);
}

size_t tox_friend_get_name_size(const Tox *tox, uint32_t friend_number, Tox_Err_Friend_Query *error)
{
    (void)tox;
    (void)friend_number;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_FRIEND_QUERY_OK);
    return text_size();
}

bool tox_friend_get_name(const Tox *tox, uint32_t friend_number, uint8_t *name, Tox_Err_Friend_Query *error)
{
    (void)tox;
    (void)friend_number;
    const bool copied = text_copy(name);
    SET_ERROR(error, copied ? TOX_ERR_FRIEND_QUERY_OK : TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND);
    return copied;
}

size_t tox_friend_get_status_message_size(const Tox *tox, uint32_t friend_number, Tox_Err_Friend_Query *error)
{
    return tox_friend_get_name_size(tox, friend_number, error);
}

bool tox_friend_get_status_message(const Tox *tox, uint32_t friend_number, uint8_t *status_message,
                                   Tox_Err_Friend_Query *error)
{
    return tox_friend_get_name(tox, friend_number, status_message, error);
}

size_t tox_conference_peer_get_name_size(const Tox *tox, uint32_t conference_number, uint32_t peer_number,
        Tox_Err_Conference_Peer_Query *error)
{
    (void)tox;
    (void)conference_number;
    (void)peer_number;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_CONFERENCE_PEER_QUERY_OK);
    return text_size();
}

bool tox_conference_peer_get_name(const Tox *tox, uint32_t conference_number, uint32_t peer_number, uint8_t *name,
                                  Tox_Err_Conference_Peer_Query *error)
{
    (void)tox;
    (void)conference_number;
    (void)peer_number;
    const bool copied = text_copy(name);
    SET_ERROR(error, copied ? TOX_ERR_CONFERENCE_PEER_QUERY_OK : TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND);
    return copied;
}

size_t tox_conference_offline_peer_get_name_size(const Tox *tox, uint32_t conference_number,
        uint32_t offline_peer_number, Tox_Err_Conference_Peer_Query *error)
{
    return tox_conference_peer_get_name_size(tox, conference_number, offline_peer_number, error);
}

bool tox_conference_offline_peer_get_name(const Tox *tox, uint32_t conference_number, uint32_t offline_peer_number,
        uint8_t *name, Tox_Err_Conference_Peer_Query *error)
{
    return tox_conference_peer_get_name(tox, conference_number, offline_peer_number, name, error);
}

size_t tox_conference_get_title_size(const Tox *tox, uint32_t conference_number, Tox_Err_Conference_Title *error)
{
    (void)tox;
    (void)conference_number;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_CONFERENCE_TITLE_OK);
    return text_size();
}

bool tox_conference_get_title(const Tox *tox, uint32_t conference_number, uint8_t *title,
                              Tox_Err_Conference_Title *error)
{
    (void)tox;
    (void)conference_number;
    const bool copied = text_copy(title);
    SET_ERROR(error, copied ? TOX_ERR_CONFERENCE_TITLE_OK : TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND);
    return copied;
}

size_t tox_group_self_get_name_size(const Tox *tox, uint32_t group_number, Tox_Err_Group_Self_Query *error)
{
    (void)tox;
    (void)group_number;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_GROUP_SELF_QUERY_GROUP_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_GROUP_SELF_QUERY_OK);
    return text_size();
}

bool tox_group_self_get_name(const Tox *tox, uint32_t group_number, uint8_t *name, Tox_Err_Group_Self_Query *error)
{
    (void)tox;
    (void)group_number;
    const bool copied = text_copy(name);
    SET_ERROR(error, copied ? TOX_ERR_GROUP_SELF_QUERY_OK : TOX_ERR_GROUP_SELF_QUERY_GROUP_NOT_FOUND);
    return copied;
}

size_t tox_group_peer_get_name_size(const Tox *tox, uint32_t group_number, uint32_t peer_id,
                                    Tox_Err_Group_Peer_Query *error)
{
    (void)tox;
    (void)group_number;
    (void)peer_id;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_PEER_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_OK);
    return text_size();
}

bool tox_group_peer_get_name(const Tox *tox, uint32_t group_number, uint32_t peer_id, uint8_t *name,
                             Tox_Err_Group_Peer_Query *error)
{
    (void)tox;
    (void)group_number;
    (void)peer_id;
    const bool copied = text_copy(name);
    SET_ERROR(error, copied ? TOX_ERR_GROUP_PEER_QUERY_OK : TOX_ERR_GROUP_PEER_QUERY_PEER_NOT_FOUND);
    return copied;
}

size_t tox_group_get_name_size(const Tox *tox, uint32_t group_number, Tox_Err_Group_State_Queries *error)
{
    (void)tox;
    (void)group_number;
    if (text_not_found)
    {
        SET_ERROR(error, TOX_ERR_GROUP_STATE_QUERIES_GROUP_NOT_FOUND);
        return SIZE_MAX;
    }
    SET_ERROR(error, TOX_ERR_GROUP_STATE_QUERIES_OK);
    return text_size();
}

bool tox_group_get_name(const Tox *tox, uint32_t group_number, uint8_t *group_name,
                        Tox_Err_Group_State_Queries *error)
{
    (void)tox;
    (void)group_number;
    const bool copied = text_copy(group_name);
    SET_ERROR(error, copied ? TOX_ERR_GROUP_STATE_QUERIES_OK : TOX_ERR_GROUP_STATE_QUERIES_GROUP_NOT_FOUND);
    return copied;
}

size_t tox_group_get_topic_size(const Tox *tox, uint32_t group_number, Tox_Err_Group_State_Queries *error)
{
    return tox_group_get_name_size(tox, group_number, error);
}

bool tox_group_get_topic(const Tox *tox, uint32_t group_number, uint8_t *topic, Tox_Err_Group_State_Queries *error)
{
    return tox_group_get_name(tox, group_number, topic, error);
}

#define LIST_ROOM 4096
static uint32_t list[LIST_ROOM];
static uint32_t list_count;
static unsigned list_generation;
static Change list_change;
/* No such group. */
static bool list_not_found;
/* The calls that counted the list, and those that wrote it. */
static int list_calls;
static int list_writes;

static void list_fill(void)
{
    for (uint32_t i = 0; i < list_count; i++)
    {
        list[i] = (uint32_t)(1000 * list_generation + i + 1);
    }
}

static void list_set(uint32_t count, long by, int times)
{
    list_count = count;
    list_generation = 0;
    list_change = (Change){by, times};
    list_not_found = false;
    list_calls = 0;
    list_writes = 0;
    long_array_fails = false;
    region_of_null = 0;
    region_out_of_bounds = 0;
    list_fill();
    log_clear();
}

static void list_changes(void)
{
    const size_t next = changed(list_count, &list_change, LIST_ROOM);
    if (next != list_count)
    {
        list_count = (uint32_t)next;
        list_generation++;
        list_fill();
    }
}

/* As toxcore's call that counts: how many there are; then the list changes, as it may before the next call. */
static uint32_t list_counted(void)
{
    list_calls++;
    const uint32_t count = list_count;
    list_changes();
    return count;
}

/* As toxcore's call that writes: all there are now. */
static void list_written(uint32_t *out)
{
    list_writes++;
    memcpy(out, list, list_count * sizeof(uint32_t));
}

/* As the bounded call: counted and written at once, written only into room for all; then the list changes. */
static uint32_t list_bounded(uint32_t *out, size_t capacity)
{
    list_calls++;
    const uint32_t count = list_count;
    if (out != NULL && count <= capacity)
    {
        list_writes++;
        memcpy(out, list, count * sizeof(uint32_t));
    }
    list_changes();
    return count;
}

size_t tox_self_get_friend_list_size(const Tox *tox)
{
    (void)tox;
    return list_counted();
}

void tox_self_get_friend_list(const Tox *tox, uint32_t *friend_list)
{
    (void)tox;
    list_written(friend_list);
}

size_t tox_khandaq_self_get_friend_list_bounded(const Tox *tox, uint32_t *friend_list, size_t capacity)
{
    (void)tox;
    return list_bounded(friend_list, capacity);
}

size_t tox_conference_get_chatlist_size(const Tox *tox)
{
    (void)tox;
    return list_counted();
}

void tox_conference_get_chatlist(const Tox *tox, uint32_t *chatlist)
{
    (void)tox;
    list_written(chatlist);
}

size_t tox_khandaq_conference_get_chatlist_bounded(const Tox *tox, uint32_t *chatlist, size_t capacity)
{
    (void)tox;
    return list_bounded(chatlist, capacity);
}

uint32_t tox_group_get_number_groups(const Tox *tox)
{
    (void)tox;
    return list_counted();
}

void tox_group_get_grouplist(const Tox *tox, uint32_t *grouplist)
{
    (void)tox;
    list_written(grouplist);
}

uint32_t tox_khandaq_group_get_grouplist_bounded(const Tox *tox, uint32_t *grouplist, uint32_t capacity)
{
    (void)tox;
    return list_bounded(grouplist, capacity);
}

uint32_t tox_group_peer_count(const Tox *tox, uint32_t group_number, Tox_Err_Group_Peer_Query *error)
{
    (void)tox;
    (void)group_number;
    if (list_not_found)
    {
        list_calls++;
        SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_GROUP_NOT_FOUND);
        return UINT32_MAX;
    }
    SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_OK);
    return list_counted();
}

void tox_group_get_peerlist(const Tox *tox, uint32_t group_number, uint32_t *peerlist, Tox_Err_Group_Peer_Query *error)
{
    (void)tox;
    (void)group_number;
    if (list_not_found)
    {
        SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_GROUP_NOT_FOUND);
        return;
    }
    list_written(peerlist);
    SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_OK);
}

uint32_t tox_khandaq_group_get_peerlist_bounded(const Tox *tox, uint32_t group_number, uint32_t *peerlist,
        uint32_t capacity, Tox_Err_Group_Peer_Query *error)
{
    (void)tox;
    (void)group_number;
    if (list_not_found)
    {
        list_calls++;
        SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_GROUP_NOT_FOUND);
        return 0;
    }
    SET_ERROR(error, TOX_ERR_GROUP_PEER_QUERY_OK);
    return list_bounded(peerlist, capacity);
}

#define SAVE_ROOM 65536
static uint8_t save[SAVE_ROOM];
static size_t save_size;
static unsigned save_generation;
static Change save_change;
static int save_calls;
static int save_writes;

static void save_fill(void)
{
    for (size_t i = 0; i < save_size; i++)
    {
        save[i] = (uint8_t)(i * 7 + 11 * save_generation + 1);
    }
}

static void save_set(size_t size, long by, int times)
{
    save_size = size;
    save_generation = 0;
    save_change = (Change){by, times};
    save_calls = 0;
    save_writes = 0;
    save_fill();
    log_clear();
}

static void save_changes(void)
{
    const size_t next = changed(save_size, &save_change, SAVE_ROOM);
    if (next != save_size)
    {
        save_size = next;
        save_generation++;
        save_fill();
    }
}

size_t tox_get_savedata_size(const Tox *tox)
{
    (void)tox;
    save_calls++;
    const size_t size = save_size;
    save_changes();
    return size;
}

void tox_get_savedata(const Tox *tox, uint8_t *savedata)
{
    (void)tox;
    /* toxcore clears as much as the save has now, and writes it. */
    save_writes++;
    memcpy(savedata, save, save_size);
}

size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, size_t capacity)
{
    (void)tox;
    save_calls++;
    const size_t size = save_size;
    if (savedata != NULL && size <= capacity)
    {
        save_writes++;
        memcpy(savedata, save, size);
    }
    save_changes();
    return size;
}

/* --- the library's own functions, as they are --- */

#define TRACE_LOGGER()
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-parameter"
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-variable"
#include "jni_extracted.c"
#pragma GCC diagnostic pop

/* --- the texts --- */

static jstring self_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1name(&java_env, NULL);
}

static jstring self_status(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1status_1message(&java_env, NULL);
}

static jstring friend_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1name(&java_env, NULL, 3);
}

static jstring friend_status(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1status_1message(&java_env, NULL, 3);
}

static jstring conference_peer_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1get_1name(&java_env, NULL, 2, 5);
}

static jstring conference_offline_peer_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1name(&java_env,
            NULL, 2, 5);
}

static jstring conference_title(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1title(&java_env, NULL, 2);
}

static jstring group_self_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1name(&java_env, NULL, 4);
}

static jstring group_peer_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1name(&java_env, NULL, 4, 6);
}

static jstring group_name(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1name(&java_env, NULL, 4);
}

static jstring group_topic(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1topic(&java_env, NULL, 4);
}

typedef enum Copy_Failed
{
    /* toxcore never fails the copy. */
    COPY_NEVER_FAILS,
    /* Java gets no text. */
    COPY_FAILED_NULL,
    /* Java gets "-1". */
    COPY_FAILED_MINUS_ONE,
} Copy_Failed;

typedef struct Text_Site
{
    /* The call of toxcore, as the log says it. */
    const char *what;
    jstring (*read)(void);
    /* The most toxcore keeps of the text. */
    size_t most;
    Copy_Failed copy_failed;
} Text_Site;

static const Text_Site TEXTS[] = {
    {"tox_self_get_name", self_name, TOX_MAX_NAME_LENGTH, COPY_NEVER_FAILS},
    {"tox_self_get_status_message", self_status, TOX_MAX_STATUS_MESSAGE_LENGTH, COPY_NEVER_FAILS},
    {"tox_friend_get_name", friend_name, TOX_MAX_NAME_LENGTH, COPY_FAILED_NULL},
    {"tox_friend_get_status_message", friend_status, TOX_MAX_STATUS_MESSAGE_LENGTH, COPY_FAILED_NULL},
    {"tox_conference_peer_get_name", conference_peer_name, TOX_MAX_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_conference_offline_peer_get_name", conference_offline_peer_name, TOX_MAX_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_conference_get_title", conference_title, TOX_MAX_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_group_self_get_name", group_self_name, TOX_MAX_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_group_peer_get_name", group_peer_name, TOX_MAX_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_group_get_name", group_name, TOX_GROUP_MAX_GROUP_NAME_LENGTH, COPY_FAILED_MINUS_ONE},
    {"tox_group_get_topic", group_topic, TOX_GROUP_MAX_TOPIC_LENGTH, COPY_FAILED_MINUS_ONE},
};

/* The string is the text of that generation and length, and nothing else. */
static bool is_text(jstring s, unsigned generation, size_t length)
{
    const Stand_In_String *string = s;
    if (string == NULL || string->length != length)
    {
        return false;
    }
    for (size_t i = 0; i < length; i++)
    {
        if ((uint8_t)string->bytes[i] != (uint8_t)('a' + (i + 3 * generation) % 26))
        {
            return false;
        }
    }
    return true;
}

static bool is_minus_one(jstring s)
{
    const Stand_In_String *string = s;
    return string != NULL && string->length == 2 && memcmp(string->bytes, "-1", 2) == 0;
}

static void a_text(const Text_Site *site)
{
    const char *what = site->what;
    char gave_up[160];
    snprintf(gave_up, sizeof(gave_up), "%s:ERROR:its size changed in each of %d reads, not read", what, READS);
    jstring s;

    /* As toxcore has it. */
    text_set(7, site->most, 0, 0);
    s = site->read();
    CHECK(is_text(s, 0, 7), "%s: the text as toxcore has it", what);
    CHECK(log_used == 0, "%s: a line in the log of a read that held: %s", what, log_text);
    free(s);

    /* Empty. */
    text_set(0, site->most, 0, 0);
    s = site->read();
    CHECK(is_text(s, 0, 0), "%s: the empty text", what);
    free(s);

    /* The most toxcore keeps of it: whole. */
    text_set(site->most, site->most, 0, 0);
    s = site->read();
    CHECK(is_text(s, 0, site->most), "%s: %d bytes, the most toxcore keeps, whole", what, (int)site->most);
    free(s);

    /* Longer after the size than the size said: read again at its new size, never past the buffer. */
    text_set(10, site->most, 5, 1);
    s = site->read();
    CHECK(is_text(s, 1, 15), "%s: the text that grew after its size, at its new size", what);
    CHECK(text_copies == 2, "%s: read %d times, not twice", what, text_copies);
    free(s);

    /* Up to the most toxcore keeps after the size. */
    text_set(site->most - 3, site->most, 3, 1);
    s = site->read();
    CHECK(is_text(s, 1, site->most), "%s: the text that grew to the most toxcore keeps", what);
    free(s);

    /* Shorter after the size: read again at its new size, without the bytes it had. */
    text_set(10, site->most, -4, 1);
    s = site->read();
    CHECK(is_text(s, 1, 6), "%s: the text that got shorter after its size, at its new size", what);
    CHECK(text_copies == 2, "%s: read %d times, not twice", what, text_copies);
    free(s);

    /* Its size changes at every call: given up after READS reads, with a line in the log. */
    text_set(10, site->most, 1, 1000);
    s = site->read();
    CHECK(s == NULL, "%s: a text whose size never held, read", what);
    CHECK(text_copies == READS, "%s: copied %d times, not %d", what, text_copies, READS);
    CHECK(logged(gave_up), "%s: no \"%s\" in the log: %s", what, gave_up, log_text);
    free(s);

    /* A size beyond what toxcore keeps: not copied, with a line in the log. */
    text_set(site->most, site->most, 0, 0);
    text_says_more = 1;
    s = site->read();
    char beyond[160];
    snprintf(beyond, sizeof(beyond), "%s:ERROR:%d bytes, more than the %d toxcore keeps, not read", what,
             (int)site->most + 1, (int)site->most);
    CHECK(s == NULL, "%s: a size beyond the most toxcore keeps, read", what);
    CHECK(text_copies == 0, "%s: copied %d times past what it keeps", what, text_copies);
    CHECK(logged(beyond), "%s: no \"%s\" in the log: %s", what, beyond, log_text);
    free(s);

    if (site->copy_failed == COPY_NEVER_FAILS)
    {
        return;
    }

    /* No such friend, peer or group: no text, as before. */
    text_set(7, site->most, 0, 0);
    text_not_found = true;
    s = site->read();
    CHECK(s == NULL, "%s: a text of nobody", what);
    CHECK(text_copies == 0, "%s: copied with no size", what);
    CHECK(log_used == 0, "%s: a line in the log of a text of nobody: %s", what, log_text);
    free(s);

    /* toxcore fails the copy after the size: what Java got before. */
    text_set(7, site->most, 0, 0);
    text_copy_fails = true;
    s = site->read();
    if (site->copy_failed == COPY_FAILED_MINUS_ONE)
    {
        CHECK(is_minus_one(s), "%s: a failed copy is not \"-1\"", what);
    }
    else
    {
        CHECK(s == NULL, "%s: a failed copy gives a text", what);
    }
    free(s);
}

/* --- the lists --- */

static jlongArray friends(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1friend_1list(&java_env, NULL);
}

static jlongArray conferences(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1chatlist(&java_env, NULL);
}

static jlongArray groups(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1grouplist(&java_env, NULL);
}

static jlongArray peers(void)
{
    return Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peerlist(&java_env, NULL, 4);
}

typedef struct List_Site
{
    const char *what;
    jlongArray (*read)(void);
    /* No such group fails it. */
    bool can_fail;
} List_Site;

static const List_Site LISTS[] = {
    {"tox_self_get_friend_list", friends, false},
    {"tox_conference_get_chatlist", conferences, false},
    {"tox_group_get_grouplist", groups, false},
    {"tox_group_get_peerlist", peers, true},
};

static bool is_list(jlongArray a, unsigned generation, uint32_t count)
{
    const Stand_In_Long_Array *array = a;
    if (array == NULL || array->length != (jsize)count || region_out_of_bounds != 0)
    {
        return false;
    }
    for (uint32_t i = 0; i < count; i++)
    {
        if (array->values[i] != (jlong)(1000 * generation + i + 1))
        {
            return false;
        }
    }
    return true;
}

static void a_list(const List_Site *site)
{
    const char *what = site->what;
    char gave_up[160];
    snprintf(gave_up, sizeof(gave_up), "%s:ERROR:it grew in each of %d reads, not read", what, READS);
    jlongArray a;

    /* As toxcore has it. */
    list_set(5, 0, 0);
    a = site->read();
    CHECK(is_list(a, 0, 5), "%s: the list as toxcore has it", what);
    CHECK(log_used == 0, "%s: a line in the log of a read that held: %s", what, log_text);
    free(a);

    /* Longer after the count: read again with room for all, never past the buffer. */
    list_set(5, 3, 1);
    a = site->read();
    CHECK(is_list(a, 1, 8), "%s: the list that grew after its count, at its new length", what);
    CHECK(list_calls == 3, "%s: %d calls, not 3: the count, one with too little room, one with room", what,
          list_calls);
    free(a);

    /* Shorter after the count: at its new length, without the entries it had. */
    list_set(8, -3, 1);
    a = site->read();
    CHECK(is_list(a, 1, 5), "%s: the list that got shorter after its count, at its new length", what);
    CHECK(list_calls == 2, "%s: %d calls, not 2: the count and the read", what, list_calls);
    free(a);

    /* It grows at every call: given up after READS reads with room, with a line in the log. */
    list_set(5, 1, 1000);
    a = site->read();
    CHECK(a == NULL, "%s: a list that never held, read", what);
    CHECK(list_calls == 1 + READS, "%s: %d calls, not the count and %d reads", what, list_calls, READS);
    CHECK(list_writes == 0, "%s: written %d times with too little room", what, list_writes);
    CHECK(logged(gave_up), "%s: no \"%s\" in the log: %s", what, gave_up, log_text);
    free(a);

    /* No array from Java: no list, and nothing written into no array. */
    list_set(5, 0, 0);
    long_array_fails = true;
    a = site->read();
    CHECK(a == NULL && region_of_null == 0, "%s: an array Java could not make, written", what);
    free(a);

    if (site->can_fail)
    {
        /* No such group: no list, as before. */
        list_set(5, 0, 0);
        list_not_found = true;
        a = site->read();
        CHECK(a == NULL, "%s: the list of no group", what);
        CHECK(list_writes == 0, "%s: written with no group", what);
        free(a);
    }

    /* Empty. */
    list_set(0, 0, 0);
    a = site->read();
    CHECK(is_list(a, 0, 0), "%s: the empty list", what);
    free(a);
}

/* --- the save --- */

static char folder[512];

static size_t file_bytes(const char *path, uint8_t *out, size_t room)
{
    FILE *f = fopen(path, "rb");
    if (f == NULL)
    {
        return SIZE_MAX;
    }
    const size_t n = fread(out, 1, room, f);
    fclose(f);
    return n;
}

static uint8_t file[SAVE_ROOM + 2 * TOX_PASS_ENCRYPTION_EXTRA_LENGTH];

/* The file is the save of that generation and size, sealed when it should be, and nothing else. */
static bool is_save(const char *path, unsigned generation, size_t size, bool sealed)
{
    const size_t n = file_bytes(path, file, sizeof(file));
    const size_t head = sealed ? TOX_PASS_ENCRYPTION_EXTRA_LENGTH : 0;
    if (n != head + size || (sealed && !tox_is_data_encrypted(file)))
    {
        return false;
    }
    for (size_t i = 0; i < size; i++)
    {
        if (file[head + i] != (uint8_t)(i * 7 + 11 * generation + 1))
        {
            return false;
        }
    }
    return true;
}

static void write_previous(const char *path)
{
    FILE *f = fopen(path, "wb");
    if (f == NULL || fwrite("previous", 1, 8, f) != 8 || fclose(f) != 0)
    {
        fprintf(stderr, "cannot write %s\n", path);
        exit(2);
    }
}

static bool is_previous(const char *path)
{
    const size_t n = file_bytes(path, file, sizeof(file));
    return n == 8 && memcmp(file, "previous", 8) == 0;
}

typedef struct Save_Site
{
    const char *what;
    /* The save of the profile, else the export. */
    bool profile;
} Save_Site;

static const Save_Site SAVES[] = {
    {"update_savedata_file", true},
    {"export_savedata_file_unsecure", false},
};

static void one_save(const Save_Site *site, const char *path, bool sealed)
{
    if (site->profile)
    {
        if (sealed)
        {
            update_savedata_file(&stand_in_tox, (const uint8_t *)"a passphrase", 12);
        }
        else
        {
            update_savedata_file(&stand_in_tox, NULL, 0);
        }
    }
    else
    {
        export_savedata_file_unsecure(&stand_in_tox, (const uint8_t *)"_", 1, path);
    }
}

static void a_save(const Save_Site *site)
{
    const char *what = site->what;
    char gave_up[160];
    snprintf(gave_up, sizeof(gave_up), "tox_get_savedata:ERROR:the save grew in each of %d reads, not read", READS);
    char path[700];
    snprintf(path, sizeof(path), "%s/%s", folder, site->profile ? "savedata.tox" : "export.tox");

    for (int sealed = 0; sealed <= (site->profile ? 1 : 0); sealed++)
    {
        const char *how = sealed ? "sealed" : "plain";

        /* As toxcore has it. */
        save_set(300, 0, 0);
        one_save(site, path, sealed);
        CHECK(is_save(path, 0, 300, sealed), "%s (%s): the save as toxcore has it", what, how);

        /* Longer after its size: read again with room for all, never past the buffer. */
        save_set(300, 40, 1);
        one_save(site, path, sealed);
        CHECK(is_save(path, 1, 340, sealed), "%s (%s): the save that grew after its size, at its new size", what,
              how);
        CHECK(save_calls == 3, "%s (%s): %d calls, not 3: the size, too little room, room", what, how, save_calls);

        /* Shorter after its size: at its new size, without the bytes it had. */
        save_set(300, -40, 1);
        one_save(site, path, sealed);
        CHECK(is_save(path, 1, 260, sealed), "%s (%s): the save that got shorter after its size, at its new size",
              what, how);

        /* It grows at every call: nothing written over what was, and a line in the log. */
        write_previous(path);
        save_set(300, 1, 1000);
        one_save(site, path, sealed);
        CHECK(is_previous(path), "%s (%s): a save that never held, written", what, how);
        CHECK(save_calls == 1 + READS, "%s (%s): %d calls, not the size and %d reads", what, how, save_calls,
              READS);
        CHECK(save_writes == 0, "%s (%s): written %d times with too little room", what, how, save_writes);
        CHECK(logged(gave_up), "%s (%s): no \"%s\" in the log: %s", what, how, gave_up, log_text);

        /* toxcore says the save is empty: nothing written, as the save of the profile never was; the export emptied
         * its file. */
        write_previous(path);
        save_set(0, 0, 0);
        one_save(site, path, sealed);
        CHECK(is_previous(path), "%s (%s): an empty save, written", what, how);
        CHECK(logged("tox_get_savedata:ERROR:the save is empty, not read"), "%s (%s): no line of the empty save: %s",
              what, how, log_text);

        /* Empty by the time it is written: nothing written either, an empty save would be no profile. */
        write_previous(path);
        save_set(300, -300, 1);
        one_save(site, path, sealed);
        CHECK(is_previous(path), "%s (%s): a save empty at its write, written", what, how);
        CHECK(logged("tox_get_savedata:ERROR:the save is empty, not read"), "%s (%s): no line of the empty save: %s",
              what, how, log_text);

        /* Each plaintext was wiped whole, all that was allocated for it, also when the save got shorter. */
        CHECK(wiped_short == 0, "%s (%s): %d plaintexts wiped short of what was allocated", what, how, wiped_short);
        wiped_short = 0;
    }
}

/* --- each place in a process of its own --- */

static int places;
static int places_ok;

static void run(const char *what, void (*place)(const void *), const void *site)
{
    fflush(stdout);
    fflush(stderr);
    places++;
    const pid_t pid = fork();
    if (pid < 0)
    {
        perror("fork");
        exit(2);
    }
    if (pid == 0)
    {
        failures = 0;
        place(site);
        fflush(stderr);
        _exit(failures == 0 ? 0 : 1);
    }
    int status = 0;
    if (waitpid(pid, &status, 0) != pid)
    {
        perror("waitpid");
        exit(2);
    }
    if (WIFEXITED(status) && WEXITSTATUS(status) == 0)
    {
        places_ok++;
        printf("ok    %s\n", what);
    }
    else if (WIFEXITED(status))
    {
        printf("FAIL  %s: exit %d\n", what, WEXITSTATUS(status));
    }
    else
    {
        printf("FAIL  %s: signal %d\n", what, WIFSIGNALED(status) ? WTERMSIG(status) : 0);
    }
}

static void text_place(const void *site)
{
    a_text(site);
}

static void list_place(const void *site)
{
    a_list(site);
}

static void save_place(const void *site)
{
    a_save(site);
}

int main(int argc, char **argv)
{
    if (argc != 2 || strlen(argv[1]) >= sizeof(folder) - 64)
    {
        fprintf(stderr, "usage: tox_reads_test <an empty folder for the saves>\n");
        return 2;
    }
    snprintf(folder, sizeof(folder), "%s", argv[1]);
    app_data_dir = folder;
    tox_global = &stand_in_tox;

    const int asked = (int)(sizeof(TEXTS) / sizeof(TEXTS[0]) + sizeof(LISTS) / sizeof(LISTS[0])
                            + sizeof(SAVES) / sizeof(SAVES[0]));
    for (size_t i = 0; i < sizeof(TEXTS) / sizeof(TEXTS[0]); i++)
    {
        run(TEXTS[i].what, text_place, &TEXTS[i]);
    }
    for (size_t i = 0; i < sizeof(LISTS) / sizeof(LISTS[0]); i++)
    {
        run(LISTS[i].what, list_place, &LISTS[i]);
    }
    for (size_t i = 0; i < sizeof(SAVES) / sizeof(SAVES[0]); i++)
    {
        run(SAVES[i].what, save_place, &SAVES[i]);
    }
    if (places != asked || places_ok != places)
    {
        fprintf(stderr, "tox reads: %d of %d places as tox_reads.h should (asked %d)\n", places_ok, places, asked);
        return 1;
    }
    printf("tox reads: %d places of %d, each as tox_reads.h should\n", places_ok, asked);
    return 0;
}

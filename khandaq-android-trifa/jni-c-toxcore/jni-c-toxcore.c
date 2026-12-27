/**
 * [TRIfA], JNI part of Tox Reference Implementation for Android
 * Copyright (C) 2017 - 2020 Zoff <zoff@zoff.cc>
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

#define _GNU_SOURCE

#include <ctype.h>
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>
#include <time.h>
#include <dirent.h>
#include <math.h>

#include <sys/types.h>
#include <sys/stat.h>

#include <unistd.h>

#include <fcntl.h>
#include <errno.h>

#include <tox/tox.h>

#ifdef TOX_HAVE_TOXUTIL
#include <tox/toxutil.h>
#endif

#include <tox/toxav.h>
#include <tox/toxencryptsave.h>
// KHANDAQ (NET-09, docs/NETWORK.md rule 65): Tox_System, through which toxcore takes its clock (boot_clock.h).
#include <tox/tox_private.h>

#include <sodium/utils.h>

#include <pthread.h>

#include <vpx/vpx_image.h>
#include <vpx/vpx_codec.h>

#define AV_MEDIACODEC 1

#ifdef AV_MEDIACODEC
#include <libavcodec/jni.h>
#endif

#include <libavutil/avutil.h>
#include <x264.h>
#include <opus/opus.h>
#include <sodium.h>

#ifdef __APPLE__
#include <mach/clock.h>
#include <mach/mach.h>
#endif

#ifndef OS_WIN32
#include <sys/time.h>
#endif


// ------- Android/JNI stuff -------
// #include <android/log.h>
#include <jni.h>
// ------- Android/JNI stuff -------

// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): the save without the nodes of the last run.
#include "own_nodes_save.h"
#include "savedata_key.h"
// KHANDAQ (task 48, docs/NETWORK.md rules 62 and 63): what toxcore sizes in one call and writes in another, read so
// that a text, a list or the save that grows between the two is never written past its buffer.
#include "tox_reads.h"
// KHANDAQ (task 48, docs/NETWORK.md rule 64): the instance each call takes once, and tox_kill frees only once no call
// that took it is under way.
#include "tox_use.h"
// KHANDAQ (NET-09, docs/NETWORK.md rule 65): the clock toxcore runs on, which counts the time the device sleeps.
#include "boot_clock.h"


// ----------- version -----------
// ----------- version -----------
#define VERSION_MAJOR 0
#define VERSION_MINOR 99
#define VERSION_PATCH 96
static const char global_version_string[] = "0.99.96";
static const char global_version_asan_string[] = "0.99.96-ASAN";
// ----------- version -----------
// ----------- version -----------





/*
 * ------------------------------------------------------------
 * TOXCORE compatibility layer --------------------------------
 * ------------------------------------------------------------
 */
#ifndef TOXCOMPAT_H_
#define TOXCOMPAT_H_

#if TOX_VERSION_IS_API_COMPATIBLE(0, 2, 0)
#else
// no need to fake the function
#endif

#endif
/*
 * ------------------------------------------------------------
 * TOXCORE compatibility layer --------------------------------
 * ------------------------------------------------------------
 */




/*
 *
 * NGC flag
 *
 */
#define HAVE_TOX_NGC 1
/*
 *
 * NGC flag
 *
 */




#define CLEAR(x) memset(&(x), 0, sizeof(x))
#define c_sleep(x) usleep(1000*x)

#define max(a,b) \
   ({ __typeof__ (a) _a = (a); \
       __typeof__ (b) _b = (b); \
     _a > _b ? _a : _b; })

#define min(a,b) \
   ({ __typeof__ (a) _a = (a); \
       __typeof__ (b) _b = (b); \
     _a < _b ? _a : _b; })


// KHANDAQ (audit A22): full verbosity leaks metadata (pubkeys, message flow) in production logs.
// Release builds (NDEBUG) log warnings-and-above only; debug builds keep full verbosity.
#ifdef NDEBUG
#define CURRENT_LOG_LEVEL 1 // release: 0 -> error, 1 -> warn
#else
#define CURRENT_LOG_LEVEL 9 // debug: 0 -> error, 1 -> warn, 2 -> info, 9 -> debug
#endif
#define MAX_LOG_LINE_LENGTH 1000
#define MAX_FULL_PATH_LENGTH 1000

#define DEFAULT_FPS_SLEEP_MS 160 // default video fps (sleep in msecs. !!)

typedef struct
{
    bool incoming;
    uint32_t state;
    uint32_t audio_bit_rate;
    uint32_t video_bit_rate;
} CallControl;


static const char *savedata_filename = "savedata.tox";
static const char *savedata_tmp_filename = "savedata.tox.tmp";
// KHANDAQ (#244): smallest byte count that can plausibly hold a real profile (a bare Tox save is
// well past this; anything shorter is truncated-write debris). Kept in sync with
// MainActivity.MIN_USABLE_SAVEDATA_BYTES on the Java side.
#define TOX_SAVEDATA_MIN_USABLE_BYTES 32
static int toxav_video_thread_stop = 0;
static int toxav_audio_thread_stop = 0;
static int toxav_iterate_thread_stop = 0;
// KHANDAQ (power, task 10, P5): with no call, t_v_iter and t_a_iter woke every 300 ms to find nothing
// (toxav_iterate and toxav_audio_iterate return at once while there is no call) and t_av every 200 ms to do
// nothing at all: about 12 wake-ups a second for the life of the process. They wait on this condition instead,
// which set_av_call_status (the Java call state, 1 from ringing to hang-up) and tox_kill signal.
static pthread_mutex_t av_threads_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t av_threads_cond = PTHREAD_COND_INITIALIZER;

TOX_CONNECTION my_connection_status = TOX_CONNECTION_NONE;
// KHANDAQ (task 48, docs/NETWORK.md rule 64): the tox instance, its ToxAV and the coders are tox_use.h's. tox_kill
// clears this flag first while the calls of ToxAV of other threads check it: it is read and written by sequentially
// consistent atomics alone.
bool global_toxav_valid = false;
CallControl mytox_CC;
pthread_t tid[3]; // 0 -> toxav_iterate thread, 1 -> video iterate thread, 2 -> audio iterate thread

uint8_t filteraudio_active = 1;
uint8_t filteraudio_incompatible_1 = 1;
uint8_t filteraudio_incompatible_2 = 1;


// ----- JNI stuff -----
JNIEnv *jnienv;
JavaVM *cachedJVM = NULL;
jobject *android_activity;

char *app_data_dir = NULL;
jclass MainActivity = NULL;
jclass TrifaToxService_class = NULL;
jmethodID logger_method = NULL;
jmethodID safe_string_method = NULL;

uint8_t *video_buffer_1 = NULL;
uint8_t *video_buffer_1_u = NULL;
uint8_t *video_buffer_1_v = NULL;
long video_buffer_1_size = 0;
int video_buffer_1_width = 0;
int video_buffer_1_height = 0;
int video_buffer_1_y_size = 0;
int video_buffer_1_u_size = 0;
int video_buffer_1_v_size = 0;

uint8_t *video_buffer_2 = NULL;
uint8_t *video_buffer_2_u = NULL;
uint8_t *video_buffer_2_v = NULL;
long video_buffer_2_size = 0;
int video_buffer_2_y_size = 0;
int video_buffer_2_u_size = 0;
int video_buffer_2_v_size = 0;

uint8_t *audio_buffer_pcm_1 = NULL;
long audio_buffer_pcm_1_size = 0;

uint8_t *audio_buffer_pcm_2 = NULL;
long audio_buffer_pcm_2_size = 0;

uint8_t global_av_call_active = 0;

int audio_play_volume_percent_c = 10;
float volumeMultiplier = -20.0f;

// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): Only my nodes as the Java side read it right before the start
// (MainActivity.khandaq_set_own_nodes_only); while it is on, create_tox hands toxcore the save without the DHT
// nodes, the TCP relays and the onion path nodes of the last run.
static int khandaq_own_nodes_only = 0;

#define PROCESS_GROUP_INCOMING_AUDIO_EVERY_MS 40
long global_group_audio_acitve_num = -1;
long global_videocall_audio_acitve_num = -1;
int global_videocall_audio_sample_rate = 48000;
int global_videocall_audio_channels = 1;
long global_group_audio_peerbuffers = 0;
uint64_t global_call_audio_last_pts = 0;
uint64_t global_group_audio_last_process_incoming = 0;
int16_t *global_group_audio_peerbuffers_buffer = NULL;
size_t *global_group_audio_peerbuffers_buffer_start_pos = NULL; // byte position inside the buffer where valid data starts
size_t *global_group_audio_peerbuffers_buffer_end_pos = NULL; // byte position inside the buffer where valid can be added at
int16_t *global___audio_group_ret_buf = NULL;
int16_t *global___audio_group_temp_buf = NULL;
pthread_mutex_t group_audio___mutex;

#define GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES (48000*(PROCESS_GROUP_INCOMING_AUDIO_EVERY_MS * 20)/1000) // XY ms PCM16 buffer @48kHz mono int16_t values

// -------- _callbacks_ --------
jmethodID android_tox_callback_self_connection_status_cb_method = NULL;
jmethodID android_tox_callback_friend_name_cb_method = NULL;
jmethodID android_tox_callback_friend_status_message_cb_method = NULL;
jmethodID android_tox_callback_friend_lossless_packet_cb_method = NULL;
jmethodID android_tox_callback_friend_status_cb_method = NULL;
jmethodID android_tox_callback_friend_connection_status_cb_method = NULL;
jmethodID android_tox_callback_friend_typing_cb_method = NULL;
jmethodID android_tox_callback_friend_read_receipt_cb_method = NULL;
jmethodID android_tox_callback_friend_request_cb_method = NULL;
jmethodID android_tox_callback_friend_message_cb_method = NULL;
jmethodID android_tox_callback_friend_message_v2_cb_method = NULL;
jmethodID android_tox_callback_friend_sync_message_v2_cb_method = NULL;
jmethodID android_tox_callback_friend_read_receipt_message_v2_cb_method = NULL;
jmethodID android_tox_callback_file_recv_control_cb_method = NULL;
jmethodID android_tox_callback_file_chunk_request_cb_method = NULL;
jmethodID android_tox_callback_file_recv_cb_method = NULL;
jmethodID android_tox_callback_file_recv_chunk_cb_method = NULL;
jmethodID android_tox_callback_conference_invite_cb_method = NULL;
jmethodID android_tox_callback_conference_connected_cb_method = NULL;
jmethodID android_tox_callback_conference_message_cb_method = NULL;
jmethodID android_tox_callback_conference_title_cb_method = NULL;
jmethodID android_tox_callback_conference_peer_name_cb_method = NULL;
jmethodID android_tox_callback_conference_peer_list_changed_cb_method = NULL;
jmethodID android_tox_callback_conference_namelist_change_cb_method = NULL;
jmethodID android_tox_log_cb_method = NULL;
// -------- _newGroup-callbacks_ -----
jmethodID android_tox_callback_group_message_cb_method = NULL;
jmethodID android_tox_callback_group_private_message_cb_method = NULL;
jmethodID android_tox_callback_group_invite_cb_method = NULL;
jmethodID android_tox_callback_group_peer_join_cb_method = NULL;
jmethodID android_tox_callback_group_peer_exit_cb_method = NULL;
jmethodID android_tox_callback_group_peer_name_cb_method = NULL;
jmethodID android_tox_callback_group_moderation_cb_method = NULL;
jmethodID android_tox_callback_group_connection_status_cb_method = NULL;
jmethodID android_tox_callback_group_join_fail_cb_method = NULL;
jmethodID android_tox_callback_group_self_join_cb_method = NULL;
jmethodID android_tox_callback_group_topic_cb_method = NULL;
jmethodID android_tox_callback_group_privacy_state_cb_method = NULL;
jmethodID android_tox_callback_group_password_cb_method = NULL;
jmethodID android_tox_callback_group_custom_packet_cb_method = NULL;
jmethodID android_tox_callback_group_custom_private_packet_cb_method = NULL;
// -------- _newGroup-callbacks_ -----
// -------- _AV-callbacks_ -----
jmethodID android_toxav_callback_call_cb_method = NULL;
jmethodID android_toxav_callback_video_receive_frame_cb_method = NULL;
jmethodID android_toxav_callback_video_receive_frame_pts_cb_method = NULL;
jmethodID android_toxav_callback_video_receive_frame_h264_cb_method = NULL;
jmethodID android_toxav_callback_call_state_cb_method = NULL;
jmethodID android_toxav_callback_bit_rate_status_cb_method = NULL;
jmethodID android_toxav_callback_audio_receive_frame_cb_method = NULL;
jmethodID android_toxav_callback_audio_receive_frame_pts_cb_method = NULL;
jmethodID android_toxav_callback_group_audio_receive_frame_cb_method = NULL;
jmethodID android_toxav_callback_call_comm_cb_method = NULL;
// -------- _AV-callbacks_ -----
// -------- _callbacks_ --------

// ----- JNI stuff -----



typedef struct DHT_node
{
    const char *ip;
    uint16_t port;
    const char key_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
    unsigned char key_bin[TOX_PUBLIC_KEY_SIZE];
} DHT_node;




// functions -----------
// functions -----------
// functions -----------
void self_connection_status_cb(Tox *tox, TOX_CONNECTION connection_status, void *user_data);

void friend_name_cb(Tox *tox, uint32_t friend_number, const uint8_t *name, size_t length, void *user_data);
void friend_status_message_cb(Tox *tox, uint32_t friend_number, const uint8_t *message, size_t length, void *user_data);
void friend_lossless_packet_cb(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length, void *user_data);
void friend_status_cb(Tox *tox, uint32_t friend_number, TOX_USER_STATUS status, void *user_data);
void friend_connection_status_cb(Tox *tox, uint32_t friend_number, TOX_CONNECTION connection_status, void *user_data);
void friend_typing_cb(Tox *tox, uint32_t friend_number, bool is_typing, void *user_data);
void friend_read_receipt_cb(Tox *tox, uint32_t friend_number, uint32_t message_id, void *user_data);
void friend_request_cb(Tox *tox, const uint8_t *public_key, const uint8_t *message, size_t length, void *user_data);
void friend_message_cb(Tox *tox, uint32_t friend_number, TOX_MESSAGE_TYPE type, const uint8_t *message, size_t length,
                       void *user_data);
void friend_message_v2_cb(Tox *tox, uint32_t friend_number, const uint8_t *raw_message, size_t raw_message_len);
void friend_sync_message_v2_cb(Tox *tox, uint32_t friend_number, const uint8_t *raw_message, size_t raw_message_len);
void friend_read_receipt_message_v2_cb(Tox *tox, uint32_t friend_number, uint32_t ts_sec, const uint8_t *msgid);

void file_recv_control_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, TOX_FILE_CONTROL control,
                          void *user_data);
void file_chunk_request_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint64_t position, size_t length,
                           void *user_data);
void file_recv_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint32_t kind, uint64_t file_size,
                  const uint8_t *filename, size_t filename_length, void *user_data);
void file_recv_chunk_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint64_t position, const uint8_t *data,
                        size_t length, void *user_data);

void conference_invite_cb(Tox *tox, uint32_t friend_number, TOX_CONFERENCE_TYPE type, const uint8_t *cookie,
                          size_t length, void *user_data);
void conference_connected_cb(Tox *tox, uint32_t conference_number, void *user_data);
void conference_message_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number, TOX_MESSAGE_TYPE type,
                           const uint8_t *message, size_t length, void *user_data);
void conference_title_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number, const uint8_t *title,
                         size_t length, void *user_data);

void conference_peer_name_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number,
                             const uint8_t *name, size_t length, void *user_data);

void change_audio_volume_pcm_null(int16_t *buf, size_t buf_size_bytes);
void change_audio_volume_pcm(int16_t *buf, size_t num_samples);

static void group_audio_callback_func(void *tox, uint32_t groupnumber, uint32_t peernumber,
                                      const int16_t *pcm, unsigned int samples, uint8_t channels, uint32_t
                                      sample_rate, void *userdata);

// ------- new Group Callback forward defintions -------
void group_message_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                      const uint8_t *message, size_t length, uint32_t message_id, void *user_data);

void group_private_message_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                      const uint8_t *message, size_t length, void *user_data);

void group_invite_cb(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                                 const uint8_t *group_name, size_t group_name_length, void *user_data);

void group_peer_join_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data);

void group_peer_exit_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type,
                        const uint8_t *name, size_t name_length, const uint8_t *part_message, size_t length, void *user_data);

void group_custom_packet_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data,
                        size_t length, void *user_data);

void group_custom_private_packet_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data,
                        size_t length, void *user_data);

void group_peer_name_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *name,
                                    size_t length, void *user_data);
void group_moderation_cb(Tox *tox, uint32_t group_number, uint32_t source_peer_id, uint32_t target_peer_id,
                                     Tox_Group_Mod_Event mod_type, void *user_data);
void group_connection_status_cb(Tox *tox, uint32_t group_number, int32_t status,
                                          void *user_data);

void group_join_fail_cb(Tox *tox, uint32_t group_number, Tox_Group_Join_Fail fail_type, void *user_data);

void group_self_join_cb(Tox *tox, uint32_t group_number, void *user_data);

void group_topic_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *topic, size_t length,
                        void *user_data);

void group_privacy_state_cb(Tox *tox, uint32_t group_number, Tox_Group_Privacy_State privacy_state,
                            void *user_data);

void group_password_cb(Tox *tox, uint32_t group_number, const uint8_t *password, size_t length, void *user_data);
// ------- new Group Callback forward defintions -------


#if TOX_VERSION_IS_API_COMPATIBLE(0, 2, 0)
void conference_peer_list_changed_cb(Tox *tox, uint32_t conference_number, void *user_data);
#else
void conference_namelist_change_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number,
                                   TOX_CONFERENCE_STATE_CHANGE change, void *user_data);
#endif

void tox_log_cb__custom(Tox *tox, TOX_LOG_LEVEL level, const char *file, uint32_t line, const char *func,
                        const char *message, void *user_data);

void android_logger(int level, const char *logtext);
jstring c_safe_string_from_java(const char *instr, size_t len);

void videocall_audio_alloc_peer_buffer();
void videocall_audio_free_peer_buffer();
void videocall_audio_clear_peer_buffer();
uint32_t videocall_audio_get_samples_in_buffer();
uint32_t videocall_audio_any_have_sample_count_in_buffer_count(uint32_t sample_count);
void videocall_audio_add_buffer(const int16_t *pcm, uint32_t num_samples);
void videocall_audio_read_buffer(uint32_t num_samples, int16_t *ret_buffer);
int process_incoming_videocall_audio_on_iterate(int delta_new, int want_ms_output, int channles, int sample_rate, int send_empty_buffer);

int16_t *upsample_to_48khz(int16_t *pcm, size_t sample_count, uint8_t channels, uint32_t sampling_rate, uint32_t *sample_count_new);
void group_audio_alloc_peer_buffer(uint32_t global_group_audio_acitve_number);
void group_audio_free_peer_buffer();
uint32_t group_audio_get_samples_in_buffer(uint32_t peernumber);
void group_audio_add_buffer(uint32_t peernumber, int16_t *pcm, uint32_t num_samples);
int16_t *group_audio_get_mixed_output_buffer(uint32_t num_samples);
void group_audio_read_buffer(uint32_t peernumber, uint32_t num_samples, int16_t *ret_buffer);
uint32_t group_audio_any_have_sample_count_in_buffer_count(uint32_t sample_count);
int process_incoming_group_audio_on_iterate(int delta_new, int want_ms_output);

void Pipe_updateIndex(size_t *index, size_t bytes);
size_t Pipe_getUsed(size_t *_rptr, size_t *_wptr);
size_t Pipe_write(const char* data, size_t bytes, void *_buf, size_t *_rptr, size_t *_wptr);
size_t Pipe_read(char* data, size_t bytes, void * check_buf, void *_buf, size_t *_rptr, size_t *_wptr);
size_t Pipe_getFree(size_t *_rptr, size_t *_wptr);
void Pipe_reset(size_t *_rptr, size_t *_wptr);
void Pipe_dump(void *_buf);

// functions -----------
// functions -----------
// functions -----------

#ifdef ANDROID_MEDIACODEC_LOGGING
#include <android/log.h>
static void ff_log_callback(void *ptr, int level, const char *fmt, va_list vl)
{

    switch (level) {
    case AV_LOG_DEBUG:
        __android_log_vprint(ANDROID_LOG_DEBUG, "FFMPEG", fmt, vl);
        break;
    case AV_LOG_VERBOSE:
        __android_log_vprint(ANDROID_LOG_VERBOSE, "FFMPEG", fmt, vl);
        break;
    case AV_LOG_INFO:
        __android_log_vprint(ANDROID_LOG_INFO, "FFMPEG", fmt, vl);
        break;
    case AV_LOG_WARNING:
        __android_log_vprint(ANDROID_LOG_WARN, "FFMPEG", fmt, vl);
        break;
    case AV_LOG_ERROR:
        __android_log_vprint(ANDROID_LOG_ERROR, "FFMPEG", fmt, vl);
        break;
    default:
        __android_log_vprint(ANDROID_LOG_DEBUG, "FFMPEG", fmt, vl);
        break;
    }
}
#endif

void dbg(int level, const char *fmt, ...)
{
    char *level_and_format = NULL;
    char *fmt_copy = NULL;
    char *log_line_str = NULL;

    if(fmt == NULL)
    {
        return;
    }

    if(strlen(fmt) < 1)
    {
        return;
    }

    if((level < 0) || (level > 9))
    {
        level = 0;
    }

    level_and_format = malloc(strlen(fmt) + 3);

    if(!level_and_format)
    {
        return;
    }

    fmt_copy = level_and_format + 2;
    strcpy(fmt_copy, fmt);
    level_and_format[1] = ':';

    if(level == 0)
    {
        level_and_format[0] = 'E';
    }
    else if(level == 1)
    {
        level_and_format[0] = 'W';
    }
    else if(level == 2)
    {
        level_and_format[0] = 'I';
    }
    else
    {
        level_and_format[0] = 'D';
    }

    if(level <= CURRENT_LOG_LEVEL)
    {
        log_line_str = malloc((size_t)MAX_LOG_LINE_LENGTH);
        // memset(log_line_str, 0, (size_t)MAX_LOG_LINE_LENGTH);
        va_list ap;
        va_start(ap, fmt);
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wformat-nonliteral"
        vsnprintf(log_line_str, (size_t)MAX_LOG_LINE_LENGTH, level_and_format, ap);
#pragma GCC diagnostic pop
        // send "log_line_str" to android
        android_logger(level, log_line_str);
        va_end(ap);
        free(log_line_str);
    }

    if(level_and_format)
    {
        free(level_and_format);
    }
}

#ifdef DEBUG_ENABLE_TRACE_LOGGING
#define TRACE_LOGGER() trace_logger(__FILE__, __LINE__, __func__)
void trace_logger(const char *file, int line, const char *func)
{

    // Only pass the file name, not the entire file path, for privacy reasons.
    // The full path may contain PII of the person compiling toxcore (their
    // username and directory layout).
    const char *filename = strrchr(file, '/');
    file = filename != NULL ? filename + 1 : file;
#if defined(_WIN32) || defined(__CYGWIN__)
    // On Windows, the path separator *may* be a backslash, so we look for that
    // one too.
    const char *windows_filename = strrchr(file, '\\');
    file = windows_filename != nullptr ? windows_filename + 1 : file;
#endif

    dbg(9, "JNI-TRACE:%s:%d:%s", file, line, func);
}
#else
#define TRACE_LOGGER()
#endif

// gives the time in SECONDS sind the epoch (1.1.1970)
time_t get_unix_time(void)
{
    return time(NULL);
}

// gives a counter value that increaes every millisecond
static uint64_t current_time_monotonic_default()
{
    uint64_t time = 0;
#ifdef OS_WIN32
    /* Must hold mono_time->last_clock_lock here */

    /* GetTickCount provides only a 32 bit counter, but we can't use
     * GetTickCount64 for backwards compatibility, so we handle wraparound
     * ourselves.
     */
    uint32_t ticks = GetTickCount();

    /* the higher 32 bits count the number of wrap arounds */
    uint64_t old_ovf = mono_time->time & ~((uint64_t)UINT32_MAX);

    /* Check if time has decreased because of 32 bit wrap from GetTickCount() */
    if (ticks < mono_time->last_clock_mono) {
        /* account for overflow */
        old_ovf += UINT32_MAX + UINT64_C(1);
    }

    if (mono_time->last_clock_update) {
        mono_time->last_clock_mono = ticks;
        mono_time->last_clock_update = false;
    }

    /* splice the low and high bits back together */
    time = old_ovf + ticks;
#else
    struct timespec clock_mono;
#if defined(__APPLE__)
    clock_serv_t muhclock;
    mach_timespec_t machtime;

    host_get_clock_service(mach_host_self(), SYSTEM_CLOCK, &muhclock);
    clock_get_time(muhclock, &machtime);
    mach_port_deallocate(mach_task_self(), muhclock);

    clock_mono.tv_sec = machtime.tv_sec;
    clock_mono.tv_nsec = machtime.tv_nsec;
#else
    clock_gettime(CLOCK_MONOTONIC, &clock_mono);
#endif
    time = 1000ULL * clock_mono.tv_sec + (clock_mono.tv_nsec / 1000000ULL);
#endif
    return time;
}

size_t xnet_pack_u16(uint8_t *bytes, uint16_t v)
{
    bytes[0] = (v >> 8) & 0xff;
    bytes[1] = v & 0xff;
    return sizeof(v);
}

size_t xnet_pack_u32(uint8_t *bytes, uint32_t v)
{
    uint8_t *p = bytes;
    p += xnet_pack_u16(p, (v >> 16) & 0xffff);
    p += xnet_pack_u16(p, v & 0xffff);
    return p - bytes;
}

size_t xnet_unpack_u16(const uint8_t *bytes, uint16_t *v)
{
    uint8_t hi = bytes[0];
    uint8_t lo = bytes[1];
    *v = ((uint16_t)hi << 8) | lo;
    return sizeof(*v);
}

size_t xnet_unpack_u32(const uint8_t *bytes, uint32_t *v)
{
    const uint8_t *p = bytes;
    uint16_t hi;
    uint16_t lo;
    p += xnet_unpack_u16(p, &hi);
    p += xnet_unpack_u16(p, &lo);
    *v = ((uint32_t)hi << 16) | lo;
    return p - bytes;
}

Tox *create_tox(int udp_enabled, int orbot_enabled, const char *proxy_host, uint16_t proxy_port,
                int local_discovery_enabled_, const uint8_t *passphrase, size_t passphrase_len,
                int enable_ipv6, int force_udp_mode)
{
    // KHANDAQ (task 48, PWR-03): a session starts with no key of the one before: its load derives one from the salt
    // of its save, and a profile without a save derives its own at its first save (savedata_key.h).
    savedata_key_forget();

    if (pthread_mutex_init(&group_audio___mutex, NULL) != 0)
    {
        return NULL;
    }

    Tox *tox = NULL;
    TOX_ERR_NEW error;
    struct Tox_Options options;
    CLEAR(options);
    dbg(9, "create_tox:1006");
    tox_options_default(&options);
    // KHANDAQ (NET-09, docs/NETWORK.md rule 65): toxcore runs on CLOCK_BOOTTIME (boot_clock.h), which counts the
    // time the device sleeps, as its friends' clocks do; by itself it reads CLOCK_MONOTONIC, which stops then, so
    // that its timeouts missed a sleep. Before each tox_new below, which copies what it needs of it.
    Tox_System khandaq_system = tox_default_system();
    khandaq_system.mono_time_callback = khandaq_boot_clock_ms;
    khandaq_system.mono_time_user_data = NULL;
    options.operating_system = &khandaq_system;
    dbg(2, "create_tox:toxcore clock counts the sleep=%d", khandaq_boot_clock_counts_sleep());
    // uint16_t tcp_port = 33776;
    if (enable_ipv6 == 1)
    {
        options.ipv6_enabled = true;
    }
    else
    {
        options.ipv6_enabled = false;
    }

    if(orbot_enabled == 1)
    {
        options.proxy_type = TOX_PROXY_TYPE_SOCKS5;
        options.proxy_host = proxy_host;
        options.proxy_port = proxy_port;
    }
    else
    {
        options.proxy_type = TOX_PROXY_TYPE_NONE;
    }

    // KHANDAQ (NET-03, NET-04, docs/PARITY-settings.md, batch 0.2.112): Use UDP and Find contacts on the local
    // network of Settings > Network, read as the core starts, as the desktop reads them (toxoptions.cpp): UDP as set,
    // and never through a proxy (Orbot or the person's own), which carries TCP alone: UDP beside it would leave from
    // the real interface and give the real address away (audit #9); LAN discovery only with UDP, a limit of toxcore.
    // Until this build UDP and LAN discovery were on whenever no proxy was, whatever the switches said.
    const bool udp_on = (udp_enabled == 1) && (orbot_enabled != 1);
    options.udp_enabled = udp_on;
    options.local_discovery_enabled = udp_on && (local_discovery_enabled_ == 1);
    options.hole_punching_enabled = udp_on;
    dbg(2, "create_tox:udp=%d ipv6=%d local_discovery=%d proxy=%d", (int)options.udp_enabled,
        (int)options.ipv6_enabled, (int)options.local_discovery_enabled, (int)(orbot_enabled == 1));
    options.dht_announcements_enabled = true;
    // options.tcp_port = tcp_port;
    options.tcp_port = 0; // TCP relay is disabled !!
    // ------------------------------------------------------------
    // set our own handler for c-toxcore logging messages!!
    options.log_callback = tox_log_cb__custom;
    // ------------------------------------------------------------
    dbg(9, "create_tox:1007");
    char *full_path_filename = calloc(1, MAX_FULL_PATH_LENGTH);
    if (full_path_filename == NULL)
    {
        pthread_mutex_destroy(&group_audio___mutex);
        return NULL;
    }
    dbg(9, "create_tox:1008");

#ifdef __MINGW32__
    snprintf(full_path_filename, (size_t)MAX_FULL_PATH_LENGTH, "%s\\%s", app_data_dir, savedata_filename);
#else
    snprintf(full_path_filename, (size_t)MAX_FULL_PATH_LENGTH, "%s/%s", app_data_dir, savedata_filename);
#endif

    dbg(9, "create_tox:1009");
    FILE *f = fopen(full_path_filename, "rb");

    if(f)
    {
        fseek(f, 0, SEEK_END);
        long fsize = ftell(f);
        dbg(0, "create_tox:1009:1:ftell:savedata size=%ld", fsize);
        fseek(f, 0, SEEK_SET);

        // KHANDAQ (#244): a file too small to hold a profile is the debris of an interrupted write,
        // never a profile. Loading it anyway is actively dangerous: an 8-byte unencrypted file still
        // carries a valid state cookie, so tox_load() SUCCEEDS with zero sections and hands back a
        // freshly generated keypair — the identity silently changes and every contact is orphaned.
        // Refuse instead, so the Java side can restore a parked copy (or fail loudly).
        if (fsize < (long)TOX_SAVEDATA_MIN_USABLE_BYTES)
        {
            dbg(0, "create_tox:ERROR:savedata too small (%ld bytes), refusing to load", fsize);
            fclose(f);
            free(full_path_filename);
            pthread_mutex_destroy(&group_audio___mutex);
            return NULL;
        }

        uint8_t *savedata_enc = calloc(1, fsize);
        if (savedata_enc == NULL)
        {
            fclose(f);
            free(full_path_filename);
            pthread_mutex_destroy(&group_audio___mutex);
            return NULL;
        }

        size_t dummy = fread(savedata_enc, fsize, 1, f);

        if(dummy != 1)
        {
            dbg(0, "create_tox:ERROR:reading savedata_enc failed");
        }

        fclose(f);
        uint8_t *savedata = NULL;
        // KHANDAQ (task 48): what was allocated for the plaintext, all of which is wiped: Only my nodes below cuts the
        // save in place and leaves the rest of it behind its end.
        size_t savedata_allocated = 0;
        bool res1 = false;

        if(fsize < TOX_PASS_ENCRYPTION_EXTRA_LENGTH)
        {
        }
        else
        {
            res1 = tox_is_data_encrypted(savedata_enc);
        }

        dbg(9, "create_tox:tox_is_data_encrypted=%d", (int)res1);

        if(res1 == true)
        {
            size_t savedata_len = (size_t)(fsize - TOX_PASS_ENCRYPTION_EXTRA_LENGTH);
            savedata = malloc(savedata_len);
            savedata_allocated = savedata_len;
            // KHANDAQ (task 48, PWR-03): with a key derived once, from the salt of the save, and kept for the saves
            // of the session (savedata_key.h).
            bool res_decrypt = (savedata != NULL)
                               && savedata_key_decrypt(passphrase, passphrase_len, savedata_enc, (size_t)fsize,
                                                       savedata);
            dbg(9, "create_tox:savedata_key_decrypt:res=%d", (int)res_decrypt);

            if(savedata_enc)
            {
                free(savedata_enc);
            }

            if(res_decrypt != true)
            {
                dbg(0, "create_tox:ERROR:the save did not open, refusing to create a new Tox profile");
                savedata_plaintext_free(savedata, savedata_allocated);
                free(full_path_filename);
                pthread_mutex_destroy(&group_audio___mutex);
                return NULL;
            }

            fsize = (long)savedata_len;
        }
        else
        {
            // save data is not encrypted (yet) !
            savedata = savedata_enc;
            savedata_allocated = (size_t)fsize;
        }

        // KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): under Only my nodes toxcore gets the save without the
        // nodes of the last run, which it would go to before any pass and which may be built-in ones. Only what it
        // is handed changes: the file stays as it is until the next save, which holds what this run learns. A save
        // that cannot be read goes as it is. The log says sizes alone, never a node.
        if (khandaq_own_nodes_only == 1)
        {
            int save_read = 0;
            const long whole = fsize;
            fsize = (long)khandaq_save_without_nodes(savedata, (size_t)fsize, &save_read);
            dbg(2, "create_tox:own nodes only:save read=%d bytes=%ld kept=%ld", save_read, whole, fsize);
        }

        options.savedata_type = TOX_SAVEDATA_TYPE_TOX_SAVE;
        options.savedata_data = savedata;
        options.savedata_length = (size_t)fsize;
        dbg(9, "create_tox:1009:2");
#ifdef TOX_HAVE_TOXUTIL
        tox = tox_utils_new(&options, &error);
#else
        tox = tox_new(&options, &error);
#endif
        dbg(9, "create_tox:1009:3 tox=%p error=%d", tox, error);
        int j = 0;

        while(error != 0)
        {
            j++;

            if(j > 100)
            {
                break;
            }

            // could not allocate network port, sleep and try again ...
            c_sleep(150);
#ifdef TOX_HAVE_TOXUTIL
            tox = tox_utils_new(&options, &error);
#else
            tox = tox_new(&options, &error);
#endif
            dbg(9, "create_tox:1009:4 tox=%p error=%d", tox, error);
        }

        // KHANDAQ (task 48): tox_new copied what it keeps of the save and holds no pointer into it, so its plaintext,
        // the Tox secret key among it, is wiped whole once the last tox_new is done.
        savedata_plaintext_free(savedata, savedata_allocated);
    }
    else
    {
        dbg(9, "create_tox:1010");
#ifdef TOX_HAVE_TOXUTIL
        tox = tox_utils_new(&options, NULL);
#else
        tox = tox_new(&options, NULL);
#endif
        dbg(9, "create_tox:1011 tox=%p", tox);
    }

    bool local_discovery_enabled = tox_options_get_local_discovery_enabled(&options);
    dbg(9, "create_tox:local discovery enabled = %d", (int)local_discovery_enabled);
    free(full_path_filename);
    return tox;
}

void update_savedata_file(const Tox *tox, const uint8_t *passphrase, size_t passphrase_len)
{
    if (tox == NULL)
    {
        dbg(9, "update_savedata_file:ERROR:tox ptr is NULL");
        return;
    }

    bool save_unencrypted = false;
    size_t size_enc = 0;
    uint8_t *savedata_enc = NULL;

    // KHANDAQ (task 48, docs/NETWORK.md rule 63): sized and written by one call of toxcore's (tox_reads.h). Its
    // plaintext, the Tox secret key among it, is wiped whole on each way out, after the encryption and the write
    // (savedata_plaintext_free, all that was allocated for it).
    size_t size = 0;
    size_t allocated = 0;
    char *savedata = (char *)tox_savedata_read(tox, &size, &allocated);
    if (savedata == NULL)
    {
        dbg(9, "update_savedata_file:ERROR:no save read, not saved");
        return;
    }
    char *full_path_filename = calloc(1, MAX_FULL_PATH_LENGTH);

#ifdef __MINGW32__
    snprintf(full_path_filename, (size_t)MAX_FULL_PATH_LENGTH, "%s\\%s", app_data_dir, savedata_filename);
#else
    snprintf(full_path_filename, (size_t)MAX_FULL_PATH_LENGTH, "%s/%s", app_data_dir, savedata_filename);
#endif

    char *full_path_filename_tmp = malloc(MAX_FULL_PATH_LENGTH);

#ifdef __MINGW32__
    snprintf(full_path_filename_tmp, (size_t)MAX_FULL_PATH_LENGTH, "%s\\%s", app_data_dir, savedata_tmp_filename);
#else
    snprintf(full_path_filename_tmp, (size_t)MAX_FULL_PATH_LENGTH, "%s/%s", app_data_dir, savedata_tmp_filename);
#endif

    if ((passphrase == NULL) || (passphrase_len == 0))
    {
        // HINT: caller wants to save UN-encrypted
        dbg(9, "update_savedata_file:!!!!!!! saving UN-encrypted !!!!!!!");
        save_unencrypted = true;
    }
    else
    {
        size_enc = size + TOX_PASS_ENCRYPTION_EXTRA_LENGTH;
        // dbg(9, "update_savedata_file:size_enc=%d", (int)size_enc);
        savedata_enc = calloc(1, size_enc);
        // dbg(9, "update_savedata_file:savedata_enc=%p", savedata_enc);
        // KHANDAQ (task 48, PWR-03): with the key of the session (savedata_key.h), no scrypt at each save.
        const bool encrypted = (savedata_enc != NULL)
                               && savedata_key_encrypt(passphrase, passphrase_len, (const uint8_t *)savedata, size,
                                                       savedata_enc);

        if ((size_enc < TOX_PASS_ENCRYPTION_EXTRA_LENGTH) || (!encrypted))
        {
            dbg(9, "update_savedata_file:ERROR:size_enc too small or the save was not encrypted");
            savedata_plaintext_free(savedata, allocated);
            free(savedata_enc);
            free(full_path_filename);
            free(full_path_filename_tmp);
            return;
        }
        else
        {
            bool res = false;
            res = tox_is_data_encrypted((const uint8_t *)savedata_enc);
            if (!res)
            {
                dbg(9, "update_savedata_file:ERROR:savedata_enc is corrupted");
                savedata_plaintext_free(savedata, allocated);
                free(savedata_enc);
                free(full_path_filename);
                free(full_path_filename_tmp);
                return;
            }
        }
    }

    // KHANDAQ (#244): this write publishes the user's identity — a partial or unflushed one that
    // reaches savedata.tox makes the profile unloadable on the next start, and an unloadable
    // profile used to end in a brand-new keypair (all contacts orphaned). Every step is therefore
    // checked, the bytes are forced to disk before the rename makes them visible, and the temp file
    // is per-thread so two concurrent writers cannot truncate each other's file and then rename the
    // debris over a healthy profile (the tmp path used to be a single fixed name for all threads).
    snprintf(full_path_filename_tmp, (size_t)MAX_FULL_PATH_LENGTH,
#ifdef __MINGW32__
             "%s\\%s.%d.%ld",
#else
             "%s/%s.%d.%ld",
#endif
             app_data_dir, savedata_tmp_filename, (int)getpid(), (long)pthread_self());

    const void *write_buf = save_unencrypted ? (const void *)savedata : (const void *)savedata_enc;
    const size_t write_len = save_unencrypted ? size : size_enc;

    FILE *f = fopen(full_path_filename_tmp, "wb");
    if (f == NULL)
    {
        dbg(0, "update_savedata_file:ERROR:cannot open tmp file for writing");
        savedata_plaintext_free(savedata, allocated);
        free(savedata_enc);
        free(full_path_filename);
        free(full_path_filename_tmp);
        return;
    }

    const size_t written = fwrite(write_buf, write_len, 1, f);
    const int flush_res = fflush(f);
    int sync_res = 0;
#ifndef __MINGW32__
    sync_res = fsync(fileno(f));
#endif
    fseek(f, 0, SEEK_END);
    long fsize = ftell(f);
    fseek(f, 0, SEEK_SET);
    const int close_res = fclose(f);

    if ((written != 1) || (flush_res != 0) || (sync_res != 0) || (close_res != 0)
        || (fsize < (long)write_len))
    {
        dbg(0, "update_savedata_file:ERROR:incomplete write (written=%d flush=%d sync=%d close=%d size=%ld/%d)"
               " - keeping the previous savedata",
            (int)written, flush_res, sync_res, close_res, fsize, (int)write_len);
        unlink(full_path_filename_tmp);
        savedata_plaintext_free(savedata, allocated);
        free(savedata_enc);
        free(full_path_filename);
        free(full_path_filename_tmp);
        return;
    }

    // dbg(9, "update_savedata_file:rename src=%s dst=%s", full_path_filename_tmp, full_path_filename);

#ifdef __MINGW32__
    // HINT: rename() will refuse to overwrite existing files with WIN32 mingw
    unlink(full_path_filename);
#endif

    const int res_rename = rename(full_path_filename_tmp, full_path_filename);

    if (res_rename != 0)
    {
        // The identity was never published: the profile on disk is still the previous one. Say so —
        // a silent failure here means later starts load stale state while the app believes it saved.
        dbg(0, "update_savedata_file:ERROR:rename failed (errno=%d), savedata NOT updated", errno);
        unlink(full_path_filename_tmp);
    }

    savedata_plaintext_free(savedata, allocated);
    free(savedata_enc);
    free(full_path_filename);
    free(full_path_filename_tmp);
}


// KHANDAQ (deep review follow-up 2026-08-23): `passphrase` and `passphrase_len` are ACCEPTED AND
// IGNORED. This function writes the raw savedata — the Tox private key — and encrypts nothing; the
// name is the honest part of the contract and the parameters are not.
//
// Left in place rather than removed because every caller already passes a placeholder ("_" or ""),
// so nothing today is fooled, and changing the signature means rebuilding libjni-c-toxcore.so.
// Noted because the next person to want an encrypted export will read the signature, pass a real
// passphrase, and get a plaintext private key on disk with no error. If you need that, use
// tox_pass_encrypt, or savedata_key_encrypt for the profile's own passphrase as update_savedata_file
// above does (savedata_key.h) — do not extend this one silently.
void export_savedata_file_unsecure(const Tox *tox, const uint8_t *passphrase, size_t passphrase_len,
                                   const char *export_full_path_of_file)
{
    // KHANDAQ (task 48, docs/NETWORK.md rule 63): sized and written by one call of toxcore's (tox_reads.h).
    size_t size = 0;
    size_t allocated = 0;
    char *savedata = (char *)tox_savedata_read(tox, &size, &allocated);
    dbg(9, "export_savedata_file_unsecure:tox_get_savedata_size=%d", (int)size);
    if(savedata == NULL)
    {
        return;
    }
    // KHANDAQ (audit A23): the savedata contains the Tox PRIVATE KEY. Write it 0600 (owner-only — the
    // export target may be outside the app sandbox), and wipe the plaintext from heap before free so it
    // doesn't linger in freed memory.
    int fd = open(export_full_path_of_file, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if(fd >= 0)
    {
        size_t off = 0;
        while(off < size)
        {
            ssize_t w = write(fd, savedata + off, size - off);
            if(w <= 0) { break; }
            off += (size_t)w;
        }
        fsync(fd);
        close(fd);
    }
    savedata_plaintext_free(savedata, allocated);
}


// fill string with toxid in upper case hex.
// size of toxid_str needs to be: [TOX_ADDRESS_SIZE*2 + 1] !!
void get_my_toxid(Tox *tox, char *toxid_str)
{
    uint8_t tox_id_bin[TOX_ADDRESS_SIZE];
    tox_self_get_address(tox, tox_id_bin);
    char tox_id_hex_local[TOX_ADDRESS_SIZE*2 + 1];
    CLEAR(tox_id_hex_local);
    sodium_bin2hex(tox_id_hex_local, (TOX_ADDRESS_SIZE * 2 + 1), tox_id_bin, TOX_ADDRESS_SIZE);

    for(size_t i = 0; i < (TOX_ADDRESS_SIZE * 2); i ++)
    {
        tox_id_hex_local[i] = toupper(tox_id_hex_local[i]);
    }

    snprintf(toxid_str, (size_t)(TOX_ADDRESS_SIZE*2 + 1), "%s", (const char *)tox_id_hex_local);
}

void toxpk_hex_to_bin(unsigned char *public_key, const char *public_key_str)
{
    sodium_hex2bin(public_key, TOX_PUBLIC_KEY_SIZE, public_key_str, (TOX_PUBLIC_KEY_SIZE*2), NULL, NULL, NULL);
}

void toxid_hex_to_bin(unsigned char *toxid, const char *toxid_str)
{
    sodium_hex2bin(toxid, TOX_ADDRESS_SIZE, toxid_str, (TOX_ADDRESS_SIZE*2), NULL, NULL, NULL);
}

void toxid_bin_to_hex(const uint8_t *toxid, char *toxid_str)
{
    char tox_id_hex_local[TOX_ADDRESS_SIZE*2 + 1];
    CLEAR(tox_id_hex_local);
    sodium_bin2hex(tox_id_hex_local, (TOX_ADDRESS_SIZE * 2 + 1), toxid, TOX_ADDRESS_SIZE);

    for(size_t i = 0; i < (TOX_ADDRESS_SIZE * 2); i ++)
    {
        tox_id_hex_local[i] = toupper(tox_id_hex_local[i]);
    }

    snprintf(toxid_str, (size_t)(TOX_ADDRESS_SIZE*2 + 1), "%s", (const char *)tox_id_hex_local);
}

void toxpk_bin_to_hex(const uint8_t *public_key, char *public_key_str)
{
    char tox_pk_hex_local[TOX_PUBLIC_KEY_SIZE*2 + 1];
    CLEAR(tox_pk_hex_local);
    sodium_bin2hex(tox_pk_hex_local, (TOX_PUBLIC_KEY_SIZE * 2 + 1), public_key, TOX_PUBLIC_KEY_SIZE);

    for(size_t i = 0; i < (TOX_PUBLIC_KEY_SIZE * 2); i ++)
    {
        tox_pk_hex_local[i] = toupper(tox_pk_hex_local[i]);
    }

    snprintf(public_key_str, (size_t)(TOX_PUBLIC_KEY_SIZE*2 + 1), "%s", (const char *)tox_pk_hex_local);
}

void toxgppk_bin_to_hex(const uint8_t *public_key, char *public_key_str)
{
    char tox_pk_hex_local[TOX_GROUP_PEER_PUBLIC_KEY_SIZE*2 + 1];
    CLEAR(tox_pk_hex_local);
    sodium_bin2hex(tox_pk_hex_local, (TOX_GROUP_PEER_PUBLIC_KEY_SIZE * 2 + 1), public_key, TOX_GROUP_PEER_PUBLIC_KEY_SIZE);

    for(size_t i = 0; i < (TOX_GROUP_PEER_PUBLIC_KEY_SIZE * 2); i ++)
    {
        tox_pk_hex_local[i] = toupper(tox_pk_hex_local[i]);
    }

    snprintf(public_key_str, (size_t)(TOX_GROUP_PEER_PUBLIC_KEY_SIZE*2 + 1), "%s", (const char *)tox_pk_hex_local);
}

void print_tox_id(Tox *tox)
{
    char tox_id_hex[TOX_ADDRESS_SIZE*2 + 1];
    CLEAR(tox_id_hex);
    get_my_toxid(tox, tox_id_hex);
    // dbg(2, "MyToxID:%s", tox_id_hex);
}

void init_tox_callbacks()
{
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return;
    }
#ifdef TOX_HAVE_TOXUTIL
    // -------- _callbacks_ --------
    tox_callback_friend_name(tox, friend_name_cb);
    tox_callback_friend_status_message(tox, friend_status_message_cb);
    tox_callback_friend_status(tox, friend_status_cb);
    tox_callback_friend_typing(tox, friend_typing_cb);
    tox_callback_friend_read_receipt(tox, friend_read_receipt_cb);
    tox_callback_friend_request(tox, friend_request_cb);
    tox_callback_friend_message(tox, friend_message_cb);
    tox_callback_conference_invite(tox, conference_invite_cb);
    tox_callback_conference_connected(tox, conference_connected_cb);
    tox_callback_conference_message(tox, conference_message_cb);
    tox_callback_conference_title(tox, conference_title_cb);
    tox_callback_conference_peer_name(tox, conference_peer_name_cb);
#if TOX_VERSION_IS_API_COMPATIBLE(0, 2, 0)
    tox_callback_conference_peer_list_changed(tox, conference_peer_list_changed_cb);
#else
    tox_callback_conference_namelist_change(tox, conference_namelist_change_cb);
#endif
    // --------------------
    tox_utils_callback_self_connection_status(tox, self_connection_status_cb);
    tox_callback_self_connection_status(tox, tox_utils_self_connection_status_cb);
    tox_utils_callback_friend_connection_status(tox, friend_connection_status_cb);
    tox_callback_friend_connection_status(tox, tox_utils_friend_connection_status_cb);
    // ----------- custom packets -----------
    // tox_utils_callback_friend_lossless_packet(tox_global, friend_lossless_packet_cb);
    // tox_callback_friend_lossless_packet(tox_global, tox_utils_friend_lossless_packet_cb);
    tox_utils_callback_friend_lossless_packet(tox, friend_lossless_packet_cb);
    tox_callback_friend_lossless_packet_per_pktid(tox, tox_utils_friend_lossless_packet_cb, 170);
    tox_callback_friend_lossless_packet_per_pktid(tox, friend_lossless_packet_cb, 176);
    tox_callback_friend_lossless_packet_per_pktid(tox, friend_lossless_packet_cb, 181);
    tox_callback_friend_lossless_packet_per_pktid(tox, friend_lossless_packet_cb, 182);
    tox_callback_friend_lossless_packet_per_pktid(tox, friend_lossless_packet_cb, 183);
    // ----------- custom packets -----------
    tox_utils_callback_file_recv_control(tox, file_recv_control_cb);
    tox_callback_file_recv_control(tox, tox_utils_file_recv_control_cb);
    tox_utils_callback_file_chunk_request(tox, file_chunk_request_cb);
    tox_callback_file_chunk_request(tox, tox_utils_file_chunk_request_cb);
    tox_utils_callback_file_recv(tox, file_recv_cb);
    tox_callback_file_recv(tox, tox_utils_file_recv_cb);
    tox_utils_callback_file_recv_chunk(tox, file_recv_chunk_cb);
    tox_callback_file_recv_chunk(tox, tox_utils_file_recv_chunk_cb);
    tox_utils_callback_friend_message_v2(tox, friend_message_v2_cb);
    tox_utils_callback_friend_sync_message_v2(tox, friend_sync_message_v2_cb);
    tox_utils_callback_friend_read_receipt_message_v2(tox, friend_read_receipt_message_v2_cb);
    // -------- _callbacks_ --------
#else
    // -------- _callbacks_ --------
    tox_callback_self_connection_status(tox, self_connection_status_cb);
    tox_callback_friend_name(tox, friend_name_cb);
    tox_callback_friend_status_message(tox, friend_status_message_cb);
    tox_callback_friend_status(tox, friend_status_cb);
    tox_callback_friend_connection_status(tox, friend_connection_status_cb);
    tox_callback_friend_typing(tox, friend_typing_cb);
    tox_callback_friend_read_receipt(tox, friend_read_receipt_cb);
    tox_callback_friend_request(tox, friend_request_cb);
    tox_callback_friend_message(tox, friend_message_cb);
    tox_callback_file_recv_control(tox, file_recv_control_cb);
    tox_callback_file_chunk_request(tox, file_chunk_request_cb);
    tox_callback_file_recv(tox, file_recv_cb);
    tox_callback_file_recv_chunk(tox, file_recv_chunk_cb);
    tox_callback_conference_invite(tox, conference_invite_cb);
    tox_callback_conference_connected(tox, conference_connected_cb);
    tox_callback_conference_message(tox, conference_message_cb);
    tox_callback_conference_title(tox, conference_title_cb);
    tox_callback_conference_peer_name(tox, conference_peer_name_cb);
#if TOX_VERSION_IS_API_COMPATIBLE(0, 2, 0)
    tox_callback_conference_peer_list_changed(tox, conference_peer_list_changed_cb);
#else
    tox_callback_conference_namelist_change(tox, conference_namelist_change_cb);
#endif
    // tox_callback_friend_lossy_packet(tox_global, friend_lossy_packet_cb);
    // -------- _callbacks_ --------
#endif

    // -------- newGroups _callbacks_ --------
#ifdef HAVE_TOX_NGC
    tox_callback_group_message(tox, group_message_cb);
    tox_callback_group_private_message(tox, group_private_message_cb);
    tox_callback_group_invite(tox, group_invite_cb);
    tox_callback_group_peer_join(tox, group_peer_join_cb);
    tox_callback_group_peer_exit(tox, group_peer_exit_cb);
    tox_callback_group_join_fail(tox, group_join_fail_cb);
    tox_callback_group_self_join(tox, group_self_join_cb);
    tox_callback_group_peer_name(tox, group_peer_name_cb);
    tox_callback_group_moderation(tox, group_moderation_cb);
    tox_callback_group_connection_status(tox, group_connection_status_cb);
    tox_callback_group_topic(tox, group_topic_cb);
    tox_callback_group_privacy_state(tox, group_privacy_state_cb);
    // KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6): Set or None at once when the founder changes the password.
    tox_callback_group_password(tox, group_password_cb);
    tox_callback_group_custom_packet(tox, group_custom_packet_cb);
    tox_callback_group_custom_private_packet(tox, group_custom_private_packet_cb);
#endif
    // -------- newGroups _callbacks_ --------

}




// ------------- JNI -------------
// ------------- JNI -------------
// ------------- JNI -------------

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *jvm, void *reserved)
{
    TRACE_LOGGER();
    JNIEnv *env_this;
    cachedJVM = jvm;

    if((*jvm)->GetEnv(jvm, (void **) &env_this, JNI_VERSION_1_6))
    {
        // dbg(0,"Could not get JVM");
        return JNI_ERR;
    }

#ifdef AV_MEDIACODEC

    // Required for MediaCodec HW decoder
    if(av_jni_set_java_vm(jvm, NULL) != 0)
    {
    }

#ifdef ANDROID_MEDIACODEC_LOGGING
    av_log_set_level(AV_LOG_TRACE);
    av_log_set_callback(ff_log_callback);
#endif

#endif
    // dbg(0,"++ Found JVM ++");
    return JNI_VERSION_1_6;
}

JNIEnv *jni_getenv()
{
    JNIEnv *env_this;
    (*cachedJVM)->GetEnv(cachedJVM, (void **) &env_this, JNI_VERSION_1_6);
    return env_this;
}


JNIEnv *AttachJava()
{
    JavaVMAttachArgs args = {JNI_VERSION_1_6, 0, 0};
    JNIEnv *java;
#ifdef JAVA_LINUX
    (*cachedJVM)->AttachCurrentThread(cachedJVM, (void **)&java, &args);
#else
    (*cachedJVM)->AttachCurrentThread(cachedJVM, &java, &args);
#endif
    return java;
}

int android_find_class_global(char *name, jclass *ret)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    *ret = (*jnienv2)->FindClass(jnienv2, name);

    if(!*ret)
    {
        return 0;
    }

    *ret = (*jnienv2)->NewGlobalRef(jnienv2, *ret);
    return 1;
}

int android_find_method(jclass class, char *name, char *args, jmethodID *ret)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    *ret = (*jnienv2)->GetMethodID(jnienv2, class, name, args);

    if(*ret == NULL)
    {
        return 0;
    }

    return 1;
}


int android_find_static_method(jclass class, char *name, char *args, jmethodID *ret)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    *ret = (*jnienv2)->GetStaticMethodID(jnienv2, class, name, args);

    if(*ret == NULL)
    {
        return 0;
    }

    return 1;
}

// -------- _callbacks_ --------
void android_tox_callback_self_connection_status_cb(int a_TOX_CONNECTION)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_self_connection_status_cb_method, (jint)a_TOX_CONNECTION);
}

void self_connection_status_cb(Tox *tox, TOX_CONNECTION connection_status, void *user_data)
{
    switch(connection_status)
    {
        case TOX_CONNECTION_NONE:
            // dbg(2, "Offline");
            my_connection_status = TOX_CONNECTION_NONE;
            android_tox_callback_self_connection_status_cb((int)my_connection_status);
            break;

        case TOX_CONNECTION_TCP:
            // dbg(2, "Online, using TCP");
            my_connection_status = TOX_CONNECTION_TCP;
            android_tox_callback_self_connection_status_cb((int)my_connection_status);
            break;

        case TOX_CONNECTION_UDP:
            // dbg(2, "Online, using UDP");
            my_connection_status = TOX_CONNECTION_UDP;
            android_tox_callback_self_connection_status_cb((int)my_connection_status);
            break;
    }
}

void android_tox_callback_friend_name_cb(uint32_t friend_number, const uint8_t *name, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)name, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_name_cb_method, (jlong)(unsigned long long)friend_number, js1,
                                     (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void friend_name_cb(Tox *tox, uint32_t friend_number, const uint8_t *name, size_t length, void *user_data)
{
    android_tox_callback_friend_name_cb(friend_number, name, length);
}

void android_tox_callback_friend_status_message_cb(uint32_t friend_number, const uint8_t *message, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)message, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_status_message_cb_method, (jlong)(unsigned long long)friend_number, js1,
                                     (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void friend_status_message_cb(Tox *tox, uint32_t friend_number, const uint8_t *message, size_t length, void *user_data)
{
    android_tox_callback_friend_status_message_cb(friend_number, message, length);
}

void android_tox_callback_friend_lossless_packet_cb(uint32_t friend_number, const uint8_t *data, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);

    if(data2 == NULL)
    {
        // TODO: catch this OOM error!!
        // return; // out of memory error thrown
    }

    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)data);
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_lossless_packet_cb_method,
                                     (jlong)(unsigned long long)friend_number,
                                     data2,
                                     (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void friend_lossless_packet_cb(Tox *tox, uint32_t friend_number, const uint8_t *data, size_t length,
                               void *user_data)
{
    android_tox_callback_friend_lossless_packet_cb(friend_number, data, length);
}

void android_tox_callback_friend_status_cb(uint32_t friend_number, TOX_USER_STATUS status)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_status_cb_method, (jlong)(unsigned long long)friend_number, (jint)status);
}

void friend_status_cb(Tox *tox, uint32_t friend_number, TOX_USER_STATUS status, void *user_data)
{
    android_tox_callback_friend_status_cb(friend_number, status);
}

void android_tox_callback_friend_connection_status_cb(uint32_t friend_number, TOX_CONNECTION connection_status)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    switch(connection_status)
    {
        case TOX_CONNECTION_NONE:
            // dbg(2, "friend# %d Offline", (int)friend_number);
            (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                             android_tox_callback_friend_connection_status_cb_method, (jlong)(unsigned long long)friend_number,
                                             (jint)connection_status);
            break;

        case TOX_CONNECTION_TCP:
            // dbg(2, "friend# %d Online, using TCP", (int)friend_number);
            (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                             android_tox_callback_friend_connection_status_cb_method, (jlong)(unsigned long long)friend_number,
                                             (jint)connection_status);
            break;

        case TOX_CONNECTION_UDP:
            // dbg(2, "friend# %d Online, using UDP", (int)friend_number);
            (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                             android_tox_callback_friend_connection_status_cb_method, (jlong)(unsigned long long)friend_number,
                                             (jint)connection_status);
            break;
    }
}

void friend_connection_status_cb(Tox *tox, uint32_t friend_number, TOX_CONNECTION connection_status, void *user_data)
{
    android_tox_callback_friend_connection_status_cb(friend_number, connection_status);
}

void android_tox_callback_friend_typing_cb(uint32_t friend_number, bool is_typing)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_typing_cb_method, (jlong)(unsigned long long)friend_number, (jlong)is_typing);
}

void friend_typing_cb(Tox *tox, uint32_t friend_number, bool is_typing, void *user_data)
{
    android_tox_callback_friend_typing_cb(friend_number, is_typing);
}

void android_tox_callback_friend_read_receipt_cb(uint32_t friend_number, uint32_t message_id)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_read_receipt_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)message_id);
}

void friend_read_receipt_cb(Tox *tox, uint32_t friend_number, uint32_t message_id, void *user_data)
{
    android_tox_callback_friend_read_receipt_cb(friend_number, message_id);
}

void android_tox_callback_friend_request_cb(const uint8_t *public_key, const uint8_t *message, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    char tox_pk_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
    CLEAR(tox_pk_hex);
    toxpk_bin_to_hex(public_key, tox_pk_hex);
    tox_pk_hex[TOX_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
    // dbg(9, "pubkey string=%s", tox_pk_hex);
    jstring js1 = (*jnienv2)->NewStringUTF(jnienv2, tox_pk_hex);
    jstring js2 = c_safe_string_from_java((char *)message, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_request_cb_method, js1, js2, (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
    (*jnienv2)->DeleteLocalRef(jnienv2, js2);
}


void friend_request_cb(Tox *tox, const uint8_t *public_key, const uint8_t *message, size_t length, void *user_data)
{
    android_tox_callback_friend_request_cb(public_key, message, length);
}




void android_tox_callback_friend_read_receipt_message_v2_cb(uint32_t friend_number,
        uint32_t ts_sec, const uint8_t *msgid)
{
#ifdef TOX_MESSAGE_V2_ACTIVE

    if(msgid)
    {
        JNIEnv *jnienv2;
        jnienv2 = jni_getenv();
        jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)TOX_PUBLIC_KEY_SIZE);

        if(data2 == NULL)
        {
            // TODO: catch this OOM error!!
            // return; // out of memory error thrown
        }

        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)TOX_PUBLIC_KEY_SIZE, (const jbyte *)msgid);
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                         android_tox_callback_friend_read_receipt_message_v2_cb_method,
                                         (jlong)(unsigned long long)friend_number,
                                         (jlong)ts_sec,
                                         data2
                                        );
        (*jnienv2)->DeleteLocalRef(jnienv2, data2);
    }

#endif
}

void friend_read_receipt_message_v2_cb(Tox *tox, uint32_t friend_number,
                                       uint32_t ts_sec, const uint8_t *msgid)
{
    android_tox_callback_friend_read_receipt_message_v2_cb(friend_number, ts_sec, msgid);
}


void android_tox_callback_friend_message_v2_cb(uint32_t friend_number, const uint8_t *raw_message,
        size_t raw_message_len)
{
#ifdef TOX_MESSAGE_V2_ACTIVE
    uint8_t *message_text = calloc(1, raw_message_len);

    if(message_text)
    {
        JNIEnv *jnienv2;
        jnienv2 = jni_getenv();
        jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)raw_message_len);

        if(data2 == NULL)
        {
            // TODO: catch this OOM error!!
            // return; // out of memory error thrown
        }

        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)raw_message_len, (const jbyte *)raw_message);
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        uint32_t ts_sec = tox_messagev2_get_ts_sec(raw_message);
        uint16_t ts_ms = tox_messagev2_get_ts_ms(raw_message);
        uint32_t text_length = 0;
        tox_messagev2_get_message_text(raw_message,
                   (uint32_t)raw_message_len,
                   (bool)false, (uint32_t)0,
                   message_text, &text_length);

        if(text_length > 0)
        {
            jstring js1 = c_safe_string_from_java((char *)message_text, text_length);
            // TODO: give back also the raw message bytes!
            (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                             android_tox_callback_friend_message_v2_cb_method,
                                             (jlong)(unsigned long long)friend_number,
                                             js1,
                                             (jlong)(unsigned long long)text_length,
                                             (jlong)ts_sec,
                                             (jlong)ts_ms,
                                             data2,
                                             (jlong)(unsigned long long)raw_message_len
                                            );
            (*jnienv2)->DeleteLocalRef(jnienv2, js1);
        }

        (*jnienv2)->DeleteLocalRef(jnienv2, data2);
        free(message_text);
    }

#endif
}


void friend_message_v2_cb(Tox *tox, uint32_t friend_number, const uint8_t *raw_message, size_t raw_message_len)
{
    android_tox_callback_friend_message_v2_cb(friend_number, raw_message, raw_message_len);
}

void android_tox_callback_friend_sync_message_v2_cb(uint32_t friend_number, const uint8_t *raw_message,
        size_t raw_message_len)
{
    // dbg(9, "friend_sync_message_v2_cb:fn=%d", (int)friend_number);
#ifdef TOX_MESSAGE_V2_ACTIVE
    uint8_t *message_data = calloc(1, raw_message_len);

    if(message_data)
    {
        JNIEnv *jnienv2;
        jnienv2 = jni_getenv();
        jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)raw_message_len);
        jbyteArray data3 = (*jnienv2)->NewByteArray(jnienv2, (int)raw_message_len);

        if(data2 == NULL)
        {
            // TODO: catch this OOM error!!
            // return; // out of memory error thrown
        }

        if(data3 == NULL)
        {
            // TODO: catch this OOM error!!
            // return; // out of memory error thrown
        }

        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)raw_message_len, (const jbyte *)raw_message);
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
        uint32_t ts_sec = tox_messagev2_get_ts_sec(raw_message);
        uint16_t ts_ms = tox_messagev2_get_ts_ms(raw_message);
        uint32_t data_length = 0;
        tox_messagev2_get_sync_message_data(raw_message,
                   (uint32_t)raw_message_len, message_data, &data_length);
        (*jnienv2)->SetByteArrayRegion(jnienv2, data3, 0, (int)data_length, (const jbyte *)message_data);



        if(raw_message_len > 0)
        {
            // TODO: give back also the raw message bytes!
            (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                             android_tox_callback_friend_sync_message_v2_cb_method,
                                             (jlong)(unsigned long long)friend_number,
                                             (jlong)ts_sec,
                                             (jlong)ts_ms,
                                             data2,
                                             (jlong)(unsigned long long)raw_message_len,
                                             data3,
                                             (jlong)(unsigned long long)data_length
                                            );
        }

        (*jnienv2)->DeleteLocalRef(jnienv2, data2);
        (*jnienv2)->DeleteLocalRef(jnienv2, data3);
        free(message_data);
    }

#endif
}


void friend_sync_message_v2_cb(Tox *tox, uint32_t friend_number, const uint8_t *raw_message, size_t raw_message_len)
{
    android_tox_callback_friend_sync_message_v2_cb(friend_number, raw_message, raw_message_len);
}

void android_tox_callback_friend_message_cb(uint32_t friend_number, TOX_MESSAGE_TYPE type, const uint8_t *message,
        size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    uint8_t *message_copy = (uint8_t *)message;
    size_t new_length = length;
    int need_free = 0;
    jbyteArray msgV3_hash_jbuffer = NULL;
    uint32_t msgV3_timestamp = 0;

    //dbg(9, "friend_message_cb:------------- len=%d len2=%d msg=%p", length,
    //        (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD),
    //        message);

    if ((message) && (length > (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD)))
    {
        int pos = length - (TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH + TOX_MSGV3_GUARD);

        // check for guard
        uint8_t g1 = *(message + pos);
        uint8_t g2 = *(message + pos + 1);

        // dbg(9, "friend_message_cb:------------- g1=%d g2=%d", g1, g2);

        // check for the msgv3 guard
        if ((g1 == 0) && (g2 == 0))
        {
            // uint8_t m1 = *(message + 0);
            // uint8_t m2 = *(message + 1);
            // uint8_t m3 = *(message + 2);
            // uint8_t m4 = *(message + 3);
            // uint8_t m5 = *(message + 4);
            // dbg(9, "friend_message_cb:g %d %d : %d %d %d %d %d full len=%d", g1, g2, m1, m2, m3, m4, m5, length);

            message_copy = calloc(1, length);
            if (!message_copy)
            {
                dbg(9, "friend_message_cb:could not allocate buffer: incoming message discarded");
                return;
            }

            msgV3_hash_jbuffer = (*jnienv2)->NewByteArray(jnienv2, (int)TOX_MSGV3_MSGID_LENGTH);
            // dbg(9, "friend_message_cb:msgV3_hash_jbuffer:%p", msgV3_hash_jbuffer);
            if(msgV3_hash_jbuffer != NULL)
            {
                uint8_t *msgV3_hash_buffer_bin = (uint8_t *)(message + pos + 2);
                (*jnienv2)->SetByteArrayRegion(jnienv2, msgV3_hash_jbuffer, 0, (int)TOX_MSGV3_MSGID_LENGTH, (const jbyte *)msgV3_hash_buffer_bin);
                // dbg(9, "friend_message_cb:msgV3_hash_buffer_bin:%p", msgV3_hash_buffer_bin);
            }

            const uint8_t *p = (uint8_t *)(message + pos + 2);
            p = p + 32;
            p += xnet_unpack_u32(p, &msgV3_timestamp);

            new_length = pos;
            memcpy(message_copy, message, new_length);
            // NULL out the extra data
            memset(message_copy + pos, 0, (length - new_length));
            // indicate that we need to free the allocated buffer later
            need_free = 1;
            dbg(9, "friend_message_cb:msgV3 fn=%u text_len=%d ts=%u", friend_number, pos, msgV3_timestamp);
        }
    }

    jstring js1 = c_safe_string_from_java((char *)message_copy, new_length);
    if (js1 == NULL)
    {
        dbg(9, "friend_message_cb:UTF-8 decode failed fn=%u len=%zu", friend_number, new_length);
        if (need_free == 1)
        {
            free(message_copy);
        }
        return;
    }

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_friend_message_cb_method,
                                     (jlong)(unsigned long long)friend_number,
                                     (jint) type,
                                     js1,
                                     (jlong)(unsigned long long)new_length,
                                     msgV3_hash_jbuffer,
                                     (jlong)msgV3_timestamp);

    (*jnienv2)->DeleteLocalRef(jnienv2, js1);

    if(msgV3_hash_jbuffer != NULL)
    {
        (*jnienv2)->DeleteLocalRef(jnienv2, msgV3_hash_jbuffer);
    }

    if (need_free == 1)
    {
        free(message_copy);
    }
}

void friend_message_cb(Tox *tox, uint32_t friend_number, TOX_MESSAGE_TYPE type, const uint8_t *message, size_t length,
                       void *user_data)
{
    android_tox_callback_friend_message_cb(friend_number, type, message, length);
}

void android_tox_callback_file_recv_control_cb(uint32_t friend_number, uint32_t file_number, TOX_FILE_CONTROL control)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_file_recv_control_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)file_number, (jint)control);
}

void file_recv_control_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, TOX_FILE_CONTROL control,
                          void *user_data)
{
    android_tox_callback_file_recv_control_cb(friend_number, file_number, control);
}

void android_tox_callback_file_chunk_request_cb(uint32_t friend_number, uint32_t file_number, uint64_t position,
        size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_file_chunk_request_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)file_number, (jlong)(unsigned long long)position, (jlong)(unsigned long long)length);
}

void file_chunk_request_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint64_t position, size_t length,
                           void *user_data)
{
    android_tox_callback_file_chunk_request_cb(friend_number, file_number, position, length);
}

void android_tox_callback_file_recv_cb(uint32_t friend_number, uint32_t file_number, uint32_t kind, uint64_t file_size,
                                       const uint8_t *filename, size_t filename_length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    char filename_unknown[] = "unknown.png";
    size_t len = filename_length;
    char *mystr = NULL;
    // dbg(9, "file_recv_cb:001:file_number=%d", (int)file_number);
    // dbg(9, "file_recv_cb:filename=%p filename_length=%d", filename, (int)filename_length);
    // dbg(9, "file_recv_cb:002");

    if((! filename)||(filename_length == 0))
    {
        // dbg(9, "file_recv_cb:003");
        // dbg(9, "file_recv_cb:004");
        len = strlen(filename_unknown);
        mystr = filename_unknown;
        // dbg(9, "file_recv_cb:005");
    }
    else
    {
        // dbg(9, "file_recv_cb:006");
        mystr = (char *)filename;
        // dbg(9, "file_recv_cb:007");
    }

    jstring js1 = c_safe_string_from_java(mystr, len);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_file_recv_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)file_number, (jint)kind, (jlong)(unsigned long long)file_size,
                                     js1, (jlong)(unsigned long long)len);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
    // dbg(9, "file_recv_cb:009");
}

jstring c_safe_string_from_java(const char *instr, size_t len)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data = (*jnienv2)->NewByteArray(jnienv2, (int)len);
    (*jnienv2)->SetByteArrayRegion(jnienv2, data, 0, (int)len, (const jbyte *)instr);
    jstring js1 = (jstring)(*jnienv2)->CallStaticObjectMethod(jnienv2, TrifaToxService_class, safe_string_method, data);
    (*jnienv2)->DeleteLocalRef(jnienv2, data);
    return js1;
}

/* KHANDAQ (task 48, docs/NETWORK.md rule 63): a list that tox_list_read read, as Java's long[]; NULL with no memory. */
static jlongArray tox_list_to_java(JNIEnv *env, const uint32_t *list, uint32_t count)
{
    jlongArray result = (*env)->NewLongArray(env, (jsize)count);
    if (result == NULL)
    {
        return NULL;
    }
    jlong *buffer = calloc((count > 0) ? count : 1, sizeof(jlong));
    if (buffer == NULL)
    {
        (*env)->DeleteLocalRef(env, result);
        return NULL;
    }
    for (uint32_t i = 0; i < count; i++)
    {
        buffer[i] = (jlong)list[i];
    }
    (*env)->SetLongArrayRegion(env, result, 0, (jsize)count, buffer);
    free(buffer);
    return result;
}

typedef struct
{
    jbyte *bytes;
    jsize length;
    jbyteArray array;
} JavaUtf8Bytes;

/*
 * Get standard UTF-8 bytes from a Java String, by String.getBytes("UTF-8"). GetStringUTFChars promises only modified
 * UTF-8 by the JNI contract (a character outside the BMP as 6 bytes of CESU-8); Android 13's runtime gave the standard
 * 4 bytes of an emoji all the same (13.12.2026), other versions were not checked.
 * Returns 0 on success, -1 on failure.
 */
static int jni_get_java_utf8_bytes(JNIEnv *env, jstring jstr, JavaUtf8Bytes *out)
{
    if (!env || !jstr || !out)
    {
        return -1;
    }

    memset(out, 0, sizeof(*out));

    const jclass stringClass = (*env)->GetObjectClass(env, jstr);
    if (stringClass == NULL)
    {
        return -1;
    }

    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");
    (*env)->DeleteLocalRef(env, stringClass);
    if (getBytes == NULL)
    {
        return -1;
    }

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    if (charsetName == NULL)
    {
        return -1;
    }

    const jbyteArray stringJbytes = (jbyteArray)(*env)->CallObjectMethod(env, jstr, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);
    if (stringJbytes == NULL)
    {
        return -1;
    }

    out->length = (*env)->GetArrayLength(env, stringJbytes);
    out->bytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);
    out->array = stringJbytes;

    if (out->bytes == NULL)
    {
        (*env)->DeleteLocalRef(env, stringJbytes);
        memset(out, 0, sizeof(*out));
        return -1;
    }

    return 0;
}

static void jni_release_java_utf8_bytes(JNIEnv *env, JavaUtf8Bytes *in)
{
    if (!env || !in || !in->array)
    {
        return;
    }

    if (in->bytes != NULL)
    {
        (*env)->ReleaseByteArrayElements(env, in->array, in->bytes, JNI_ABORT);
    }

    (*env)->DeleteLocalRef(env, in->array);
    memset(in, 0, sizeof(*in));
}

/*
 * KHANDAQ (batch 0.2.111): the bytes of a byte[] that Java made with getBytes(UTF_8), for the text of a group
 * (a password, a message), so that toxcore gets standard UTF-8 whatever the runtime. The bridges read a String with
 * GetStringUTFChars, which the JNI contract makes modified UTF-8 (a character outside the BMP as 6 bytes of CESU-8);
 * Android 13's runtime gave the standard 4 bytes of an emoji there all the same (13.12.2026), other versions were not
 * checked. A null array gives no bytes. The copy is wiped and freed by jni_release_java_bytes.
 * Returns 0 on success, -1 on failure.
 */
typedef struct
{
    uint8_t *bytes;
    size_t length;
} JavaBytes;

static int jni_get_java_bytes(JNIEnv *env, jbyteArray array, JavaBytes *out)
{
    if (!env || !out)
    {
        return -1;
    }

    memset(out, 0, sizeof(*out));
    if (array == NULL)
    {
        return 0;
    }

    const jsize length = (*env)->GetArrayLength(env, array);
    if (length < 0)
    {
        return -1;
    }

    out->bytes = (uint8_t *)malloc((size_t)length + 1);
    if (out->bytes == NULL)
    {
        return -1;
    }

    (*env)->GetByteArrayRegion(env, array, 0, length, (jbyte *)out->bytes);
    if ((*env)->ExceptionCheck(env))
    {
        (*env)->ExceptionClear(env);
        free(out->bytes);
        memset(out, 0, sizeof(*out));
        return -1;
    }

    out->length = (size_t)length;
    return 0;
}

static void jni_release_java_bytes(JavaBytes *in)
{
    if (!in)
    {
        return;
    }

    if (in->bytes != NULL)
    {
        sodium_memzero(in->bytes, in->length);
        free(in->bytes);
    }

    memset(in, 0, sizeof(*in));
}

void file_recv_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint32_t kind, uint64_t file_size,
                  const uint8_t *filename, size_t filename_length, void *user_data)
{
    android_tox_callback_file_recv_cb(friend_number, file_number, kind, file_size, filename, filename_length);
}








// ------------ Conference [2] ------------
// ------------ Conference [2] ------------
// ------------ Conference [2] ------------

#if TOX_VERSION_IS_API_COMPATIBLE(0, 2, 0)

void android_tox_callback_conference_peer_list_changed_cb(uint32_t conference_number)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_peer_list_changed_cb_method,
                                     (jlong)(unsigned long long)conference_number);
}

void conference_peer_list_changed_cb(Tox *tox, uint32_t conference_number, void *user_data)
{
    if (!tox)
    {
        return;
    }

    if (global_group_audio_acitve_num == (long)conference_number)
    {
        TOX_ERR_CONFERENCE_GET_TYPE error;
        TOX_CONFERENCE_TYPE conf_type = tox_conference_get_type(tox, conference_number, &error);

        if ((error == TOX_ERR_CONFERENCE_GET_TYPE_OK) && (conf_type == TOX_CONFERENCE_TYPE_AV))
        {
            pthread_mutex_lock(&group_audio___mutex);
            // dbg(9, "conference_peer_list_changed_cb:START");

            global_group_audio_acitve_num = -1;
            global_group_audio_peerbuffers = 0;
            group_audio_free_peer_buffer();
            // -------------------
            global_group_audio_last_process_incoming = 0;
            group_audio_alloc_peer_buffer(conference_number);
            global_group_audio_acitve_num = conference_number;

            // dbg(9, "conference_peer_list_changed_cb:END");
            pthread_mutex_unlock(&group_audio___mutex);
        }
    }

    android_tox_callback_conference_peer_list_changed_cb(conference_number);
}

#else

void android_tox_callback_conference_namelist_change_cb(uint32_t conference_number, uint32_t peer_number,
        TOX_CONFERENCE_STATE_CHANGE change)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_namelist_change_cb_method, (jlong)(unsigned long long)conference_number,
                                     (jlong)(unsigned long long)peer_number,
                                     (jint)change);
}

void conference_namelist_change_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number,
                                   TOX_CONFERENCE_STATE_CHANGE change, void *user_data)
{
    android_tox_callback_conference_namelist_change_cb(conference_number, peer_number, change);
}

#endif

void android_tox_callback_conference_title_cb(uint32_t conference_number, uint32_t peer_number, const uint8_t *title,
        size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)title, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_title_cb_method, (jlong)(unsigned long long)conference_number,
                                     (jlong)(unsigned long long)peer_number,
                                     js1, (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void conference_title_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number, const uint8_t *title,
                         size_t length, void *user_data)
{
    android_tox_callback_conference_title_cb(conference_number, peer_number, title, length);
}

void android_tox_callback_conference_peer_name_cb(uint32_t conference_number, uint32_t peer_number,
        const uint8_t *name, size_t length)
{
    // TODO: write me
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)name, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_peer_name_cb_method,
                                     (jlong)(unsigned long long)conference_number,
                                     (jlong)(unsigned long long)peer_number,
                                     js1, (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}


/** -----XX-----SPLIT-01-----XX----- */

void conference_peer_name_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number,
                             const uint8_t *name, size_t length, void *user_data)
{
    android_tox_callback_conference_peer_name_cb(conference_number, peer_number,
            name, length);
}

void android_tox_callback_conference_message_cb(uint32_t conference_number, uint32_t peer_number, TOX_MESSAGE_TYPE type,
        const uint8_t *message, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)message, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_message_cb_method, (jlong)(unsigned long long)conference_number,
                                     (jlong)(unsigned long long)peer_number,
                                     (jint) type, js1, (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void conference_message_cb(Tox *tox, uint32_t conference_number, uint32_t peer_number, TOX_MESSAGE_TYPE type,
                           const uint8_t *message, size_t length, void *user_data)
{
    android_tox_callback_conference_message_cb(conference_number, peer_number, type, message, length);
}

void android_tox_callback_conference_invite_cb(uint32_t friend_number, TOX_CONFERENCE_TYPE type, const uint8_t *cookie,
        size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);
    // dbg(9, "android_tox_callback_conference_invite_cb:cookie length=%d", (int)length);
    // dbg(9, "android_tox_callback_conference_invite_cb:byte 0=%d", (int)cookie[0]);
    // dbg(9, "android_tox_callback_conference_invite_cb:byte end=%d", (int)cookie[length - 1]);

    if(data2 == NULL)
    {
        // return NULL; // out of memory error thrown
    }

    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)cookie);
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_invite_cb_method, (jlong)(unsigned long long)friend_number, (jint)type,
                                     data2, (jlong)(unsigned long long)length);
    // delete jobject --------
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void conference_invite_cb(Tox *tox, uint32_t friend_number, TOX_CONFERENCE_TYPE type, const uint8_t *cookie,
                          size_t length, void *user_data)
{
    android_tox_callback_conference_invite_cb(friend_number, type, cookie, length);
}


void android_tox_callback_conference_connected_cb(uint32_t conference_number)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_conference_connected_cb_method,
                                     (jlong)(unsigned long long)conference_number);
}

void conference_connected_cb(Tox *tox, uint32_t conference_number, void *user_data)
{
    android_tox_callback_conference_connected_cb(conference_number);
}


// ------------ Conference [2] ------------
// ------------ Conference [2] ------------
// ------------ Conference [2] ------------






void android_tox_callback_file_recv_chunk_cb(uint32_t friend_number, uint32_t file_number, uint64_t position,
        const uint8_t *data, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);

    if(data2 == NULL)
    {
        // return NULL; // out of memory error thrown
    }

    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)data);
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_file_recv_chunk_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)file_number,
                                     (jlong)(unsigned long long)position, data2, (jlong)(unsigned long long)length);
    // delete jobject --------
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void file_recv_chunk_cb(Tox *tox, uint32_t friend_number, uint32_t file_number, uint64_t position, const uint8_t *data,
                        size_t length, void *user_data)
{
    android_tox_callback_file_recv_chunk_cb(friend_number, file_number, position, data, length);
}

void android_tox_log_cb(TOX_LOG_LEVEL level, const char *file, uint32_t line, const char *func, const char *message)
{
    if(message == NULL)
    {
        return;
    }

    if(file == NULL)
    {
        return;
    }

    if(func == NULL)
    {
        return;
    }

    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    // jstring js1 = (*jnienv2)->NewStringUTF(jnienv2, file);
    jstring js1 = c_safe_string_from_java((const char *)file, strlen(file));
    // jstring js2 = (*jnienv2)->NewStringUTF(jnienv2, func);
    jstring js2 = c_safe_string_from_java((const char *)func, strlen(func));
    // jstring js3 = (*jnienv2)->NewStringUTF(jnienv2, message);
    jstring js3 = c_safe_string_from_java((const char *)message, strlen(message));

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity, android_tox_log_cb_method, (int)level, js1,
                                     (jlong)(unsigned long long)line, js2, js3);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
    (*jnienv2)->DeleteLocalRef(jnienv2, js2);
    (*jnienv2)->DeleteLocalRef(jnienv2, js3);
}

void tox_log_cb__custom(Tox *tox, TOX_LOG_LEVEL level, const char *file, uint32_t line, const char *func,
                        const char *message, void *user_data)
{
    android_tox_log_cb(level, file, line, func, message);
}


// ------------- AV ------------
// ------------- AV ------------
void android_toxav_callback_call_state_cb(uint32_t friend_number, uint32_t state)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_call_state_cb_method, (jlong)(unsigned long long)friend_number, (jint)state);
}
void toxav_call_state_cb_(ToxAV *av, uint32_t friend_number, uint32_t state, void *user_data)
{
    android_toxav_callback_call_state_cb(friend_number, state);
}

void android_toxav_callback_bit_rate_status_cb(uint32_t friend_number, uint32_t audio_bit_rate, uint32_t video_bit_rate)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_bit_rate_status_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)audio_bit_rate, (jlong)(unsigned long long)video_bit_rate);
}

void toxav_bit_rate_status_cb_(ToxAV *av, uint32_t friend_number, uint32_t audio_bit_rate, uint32_t video_bit_rate,
                               void *user_data)
{
    android_toxav_callback_bit_rate_status_cb(friend_number, audio_bit_rate, video_bit_rate);
}

#ifdef TOX_HAVE_TOXAV_CALLBACKS_002
void android_toxav_callback_call_comm_cb(uint32_t friend_number, TOXAV_CALL_COMM_INFO comm_value,
        int64_t comm_number)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_call_comm_cb_method, (jlong)friend_number,
                                     (jlong)comm_value, (jlong)comm_number);
}

void toxav_call_comm_cb_(ToxAV *av, uint32_t friend_number, TOXAV_CALL_COMM_INFO comm_value,
                         int64_t comm_number, void *user_data)
{
    android_toxav_callback_call_comm_cb(friend_number, comm_value, comm_number);
}
#endif

void android_toxav_callback_audio_receive_frame_cb(uint32_t friend_number, size_t sample_count, uint8_t channels,
        uint32_t sampling_rate)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_audio_receive_frame_cb_method,
                                     (jlong)(unsigned long long)friend_number,
                                     (jlong)sample_count, (jint)channels,
                                     (jlong)sampling_rate
                                    );
}

void android_toxav_callback_audio_receive_frame_pts_cb(uint32_t friend_number, size_t sample_count, uint8_t channels,
        uint32_t sampling_rate, uint64_t pts)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_audio_receive_frame_pts_cb_method,
                                     (jlong)(unsigned long long)friend_number,
                                     (jlong)sample_count, (jint)channels,
                                     (jlong)sampling_rate,
                                     (jlong)(unsigned long long)pts
                                    );
}

/**
 * The function type for the audio_receive_frame callback. The callback can be
 * called multiple times per single iteration depending on the amount of queued
 * frames in the buffer. The received format is the same as in send function.
 *
 * @param friend_number The friend number of the friend who sent an audio frame.
 * @param pcm An array of audio samples (sample_count * channels elements).
 * @param sample_count The number of audio samples per channel in the PCM array.
 * @param channels Number of audio channels.
 * @param sampling_rate Sampling rate used in this frame.
 *
 */
void toxav_audio_receive_frame_cb_(ToxAV *av, uint32_t friend_number, const int16_t *pcm, size_t sample_count,
                                   uint8_t channels, uint32_t sampling_rate, void *user_data)
{
    pthread_mutex_lock(&group_audio___mutex);
    if (!global_group_audio_peerbuffers_buffer)
    {
        videocall_audio_alloc_peer_buffer();
    }

    // TODO: check that incoming audio is actually coming from the correct friend!
    //if (global_videocall_audio_acitve_num == -1)
    //{
    global_videocall_audio_acitve_num = friend_number;
    //}
    global_videocall_audio_sample_rate = sampling_rate;
    global_videocall_audio_channels = channels;

    pthread_mutex_unlock(&group_audio___mutex);

    pthread_mutex_lock(&group_audio___mutex);

    // dbg(9, "toxav_audio_receive_frame_cb_:sample_count=%d sampling_rate=%d channels=%d",
    //    sample_count,
    //    sampling_rate,
    //    channels);

    global_call_audio_last_pts = 0;
    videocall_audio_add_buffer(pcm, (sample_count * channels));
    pthread_mutex_unlock(&group_audio___mutex);
#ifdef JAVA_LINUX
    if (sampling_rate > 0)
    {
        int want_ms = (int)((sample_count * 1000) / sampling_rate);
        if ((want_ms > 1) && (want_ms <= 120))
        {
            // dbg(9, "toxav_audio_receive_frame_cb_:want_ms=%d", want_ms);
            process_incoming_videocall_audio_on_iterate(1, want_ms, channels, sampling_rate, 0);
        }
    }
#endif
}

void toxav_audio_receive_frame_pts_cb_(ToxAV *av, uint32_t friend_number, const int16_t *pcm, size_t sample_count,
                                   uint8_t channels, uint32_t sampling_rate, void *user_data, uint64_t pts)
{
    pthread_mutex_lock(&group_audio___mutex);
    if (!global_group_audio_peerbuffers_buffer)
    {
        videocall_audio_alloc_peer_buffer();
    }

    // TODO: check that incoming audio is actually coming from the correct friend!
    //if (global_videocall_audio_acitve_num == -1)
    //{
    global_videocall_audio_acitve_num = friend_number;
    //}
    global_videocall_audio_sample_rate = sampling_rate;
    global_videocall_audio_channels = channels;

    pthread_mutex_unlock(&group_audio___mutex);

    pthread_mutex_lock(&group_audio___mutex);
    
    // dbg(9, "toxav_audio_receive_frame_cb_:sample_count=%d sampling_rate=%d channels=%d",
    //    sample_count,
    //    sampling_rate,
    //    channels);

    global_call_audio_last_pts = pts;
    videocall_audio_add_buffer(pcm, (sample_count * channels));
    pthread_mutex_unlock(&group_audio___mutex);
#ifdef JAVA_LINUX
    if (sampling_rate > 0)
    {
        int want_ms = (int)((sample_count * 1000) / sampling_rate);
        if ((want_ms > 1) && (want_ms <= 120))
        {
            // dbg(9, "toxav_audio_receive_frame_cb_:want_ms=%d", want_ms);
            process_incoming_videocall_audio_on_iterate(1, want_ms, channels, sampling_rate, 0);
        }
    }
#endif
}

void android_toxav_callback_video_receive_frame_cb(uint32_t friend_number, uint16_t width, uint16_t height,
        int32_t ystride, int32_t ustride, int32_t vstride)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_video_receive_frame_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)width, (jlong)(unsigned long long)height,
                                     (jlong)(unsigned long long)ystride,
                                     (jlong)(unsigned long long)ustride, (jlong)(unsigned long long)vstride
                                    );
}

void android_toxav_callback_video_receive_frame_pts_cb(uint32_t friend_number, uint16_t width, uint16_t height,
        int32_t ystride, int32_t ustride, int32_t vstride, uint64_t pts)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_video_receive_frame_pts_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)width, (jlong)(unsigned long long)height,
                                     (jlong)(unsigned long long)ystride,
                                     (jlong)(unsigned long long)ustride, (jlong)(unsigned long long)vstride,
                                     (jlong)(unsigned long long)pts
                                    );
}

void android_toxav_callback_video_receive_frame_h264_cb(uint32_t friend_number, uint32_t buf_size)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_video_receive_frame_h264_cb_method, (jlong)(unsigned long long)friend_number,
                                     (jlong)(unsigned long long)buf_size
                                    );
}


JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1av_1call_1status(JNIEnv *env, jobject thiz, jint status)
{
    TRACE_LOGGER();
    pthread_mutex_lock(&av_threads_lock); // KHANDAQ (power, task 10, P5): seen by av_threads_wait
    global_av_call_active = (uint8_t)status;
    pthread_cond_broadcast(&av_threads_cond);
    pthread_mutex_unlock(&av_threads_lock);
}

// KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): set before every start of Tox, read by create_tox.
JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1set_1own_1nodes_1only(JNIEnv *env, jclass clazz, jint on)
{
    TRACE_LOGGER();
    khandaq_own_nodes_only = (on == 1) ? 1 : 0;
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1audio_1play_1volume_1percent(JNIEnv *env, jclass clazz,
        jint volume_percent)
{
    TRACE_LOGGER();
    if((volume_percent >= 0) && (volume_percent <= 100))
    {
        audio_play_volume_percent_c = volume_percent;
    }

    //volume in dB 0db = unity gain, no attenuation, full amplitude signal
    //           -20db = 10x attenuation, significantly more quiet
    // ** // float volumeLevelDb = -((float)((100 - volume_percent) / 5)) + 0.0001f;
    // ** // const float VOLUME_REFERENCE = 1.0f;
    // ** // volumeMultiplier = (VOLUME_REFERENCE * pow(10, (volumeLevelDb / 20.f)));
    float volumeLevelDb = ((float)volume_percent / 100.0f) - 1.0f;
    volumeMultiplier = powf(20, volumeLevelDb);
    // ** // volumeMultiplier = ((float)audio_play_volume_percent_c / 100.0f);
    // dbg(9, "set_audio_play_volume_percent:vol=%d mul=%f", volume_percent, volumeMultiplier);
}

void change_audio_volume_pcm_null(int16_t *buf, size_t buf_size_bytes)
{
    memset(buf, 0, buf_size_bytes);
}

void change_audio_volume_pcm(int16_t *buf, size_t num_samples)
{
    for(size_t i = 0; i < num_samples; i++)
    {
        buf[i] = buf[i] * volumeMultiplier;
    }
}


// ----- get video buffer from Java -----
// ----- get video buffer from Java -----
// ----- get video buffer from Java -----
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1JNI_1video_1buffer(JNIEnv *env, jobject thiz, jobject buffer,
        jint frame_width_px, jint frame_height_px)
{
    TRACE_LOGGER();
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    // jclass cls = (*jnienv2)->GetObjectClass(jnienv2, buffer);
    // jmethodID mid = (*jnienv2)->GetMethodID(jnienv2, cls, "limit", "(I)Ljava/nio/Buffer;");
    video_buffer_1 = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, buffer);
    jlong capacity = (*jnienv2)->GetDirectBufferCapacity(jnienv2, buffer);
    video_buffer_1_size = (long)capacity;
    video_buffer_1_width = (int)frame_width_px;
    video_buffer_1_height = (int)frame_height_px;
    video_buffer_1_y_size = (int)(frame_width_px * frame_height_px);
    video_buffer_1_u_size = (int)(video_buffer_1_y_size / 4);
    video_buffer_1_v_size = (int)(video_buffer_1_y_size / 4);
    video_buffer_1_u = (uint8_t *)(video_buffer_1 + video_buffer_1_y_size);
    video_buffer_1_v = (uint8_t *)(video_buffer_1 + video_buffer_1_y_size + video_buffer_1_u_size);
    int written = 0;
    // (*jnienv2)->CallObjectMethod(jnienv2, buffer, mid, written);
    return written;
}
// ----- get video buffer from Java -----
// ----- get video buffer from Java -----
// ----- get video buffer from Java -----





// ----- get video buffer 2 from Java -----
// ----- get video buffer 2 from Java -----
// ----- get video buffer 2 from Java -----
JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1JNI_1video_1buffer2(JNIEnv *env, jobject thiz, jobject buffer2,
        jint frame_width_px, jint frame_height_px)
{
    TRACE_LOGGER();
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    video_buffer_2 = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, buffer2);
    dbg(9, "video_buffer_2=(call.a)%p buffer2=%p", video_buffer_2, buffer2);
    jlong capacity = (*jnienv2)->GetDirectBufferCapacity(jnienv2, buffer2);
    dbg(9, "video_buffer_2=(call.b)capacity");
    video_buffer_2_size = (long)capacity;
    dbg(9, "video_buffer_2=(call.b)capacity=%d", (int)video_buffer_2_size);
}
// ----- get video buffer 2 from Java -----
// ----- get video buffer 2 from Java -----
// ----- get video buffer 2 from Java -----



// ----- get audio buffer from Java -----
// ----- get audio buffer from Java -----
// ----- get audio buffer from Java -----
JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1JNI_1audio_1buffer(JNIEnv *env, jobject thiz, jobject audio_buffer)
{
    TRACE_LOGGER();
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    audio_buffer_pcm_1 = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, audio_buffer);
    dbg(9, "audio_buffer_1=(call)%p audio_buffer=%p", audio_buffer_pcm_1, audio_buffer);
    jlong capacity = (*jnienv2)->GetDirectBufferCapacity(jnienv2, audio_buffer);
    audio_buffer_pcm_1_size = (long)capacity;
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_set_1JNI_1audio_1buffer2(JNIEnv *env, jobject thiz,
        jobject audio_buffer2)
{
    TRACE_LOGGER();
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    audio_buffer_pcm_2 = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, audio_buffer2);
    jlong capacity = (*jnienv2)->GetDirectBufferCapacity(jnienv2, audio_buffer2);
    audio_buffer_pcm_2_size = (long)capacity;
    dbg(9, "audio_buffer_2_=================================");
    dbg(9, "audio_buffer_2_=================================");
    dbg(9, "audio_buffer_2_=(call)%p audio_buffer2=%p size in bytes=%d", audio_buffer_pcm_2, audio_buffer2,
        (int)audio_buffer_pcm_2_size);
    dbg(9, "audio_buffer_2_=================================");
    dbg(9, "audio_buffer_2_=================================");
}

// ----- get audio buffer from Java -----
// ----- get audio buffer from Java -----
// ----- get audio buffer from Java -----

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_crgb2yuv(JNIEnv *env, jobject thiz, jobject rgba_buf,
        jobject yuv_buf, jint w_yuv, jint h_yuv, jint w_rgba, jint h_rgba)
{
    TRACE_LOGGER();
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    uint8_t *video_buffer_rgba = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, rgba_buf);
    // jlong capacity_rgba = (*jnienv2)->GetDirectBufferCapacity(jnienv2, rgba_buf);
    // long video_buffer_rgba_size = (long)capacity_rgba;

    uint8_t *video_buffer_yuv = (uint8_t *)(*jnienv2)->GetDirectBufferAddress(jnienv2, yuv_buf);
    // jlong capacity_yuv = (*jnienv2)->GetDirectBufferCapacity(jnienv2, yuv_buf);
    // long video_buffer_yuv_size = (long)capacity_yuv;

    int rgba_pos = 0;

    for (int j = 0; j < h_rgba; j++)
    {
        for (int i = 0; i < w_rgba; i++)
        {
            int color = (uint32_t)(video_buffer_rgba[rgba_pos]);

            // int alpha = color >> 24 & 0xff;
            int R = color >> 16 & 0xff;
            int G = color >> 8 & 0xff;
            int B = color & 0xff;

            //~ int y = (int) ((0.257 * red) + (0.504 * green) + (0.098 * blue) + 16);
            //~ int v = (int) ((0.439 * red) - (0.368 * green) - (0.071 * blue) + 128);
            //~ int u = (int) (-(0.148 * red) - (0.291 * green) + (0.439 * blue) + 128);

            int Y = (int) (R * .299000 + G * .587000 + B * 0.114000);
            int U = (int) (R * -.168736 + G * -.331264 + B * 0.500000 + 128);
            int V = (int) (R * .500000 + G * -.418688 + B * -0.081312 + 128);

            int arraySize = h_yuv * w_yuv;
            int yLoc = j * w_yuv + i;
            int uLoc = (j / 2) * (w_yuv / 2) + i / 2 + arraySize;
            int vLoc = (j / 2) * (w_yuv / 2) + i / 2 + arraySize + arraySize / 4;

            video_buffer_yuv[yLoc] = (uint8_t) Y;
            video_buffer_yuv[uLoc] = (uint8_t) U;
            video_buffer_yuv[vLoc] = (uint8_t) V;

            rgba_pos++;
        }
    }
}


/*
 * @param y Luminosity plane. Size = MAX(width, abs(ystride)) * height.
 * @param u U chroma plane. Size = MAX(width/2, abs(ustride)) * (height/2).
 * @param v V chroma plane. Size = MAX(width/2, abs(vstride)) * (height/2).
 */
void toxav_video_receive_frame_cb_(ToxAV *av, uint32_t friend_number, uint16_t width, uint16_t height,
                                   const uint8_t *y, const uint8_t *u, const uint8_t *v, int32_t ystride, int32_t ustride, int32_t vstride,
                                   void *user_data)
{
    if(video_buffer_1 != NULL)
    {
        if((y) && (u) && (v))
        {
            // dbg(9, "[V0]ys=%d us=%d vs=%d",
            //    (int)video_buffer_1_y_size,
            //    (int)video_buffer_1_u_size,
            //    (int)video_buffer_1_v_size);
            // KHANDAQ (audit A28): compute plane sizes in 64-bit and reject negative/oversized frames.
            // A peer-crafted frame (VP8 allows up to 16383x16383) can overflow 32-bit `int` here to a
            // negative size that passes the "> buffer" check, then memcpy copies a huge size -> heap
            // overflow. int64 arithmetic + the <0 guard make the bounds check trustworthy.
            int64_t actual_y_size = (int64_t)max((int)width, abs(ystride)) * (int64_t)height;
            int64_t actual_u_size = (int64_t)max((int)width/2, abs(ustride)) * (int64_t)(height/2);
            int64_t actual_v_size = (int64_t)max((int)width/2, abs(vstride)) * (int64_t)(height/2);
            video_buffer_1_u = (uint8_t *)(video_buffer_1 + actual_y_size);
            video_buffer_1_v = (uint8_t *)(video_buffer_1 + actual_y_size + actual_u_size);

            if(actual_y_size < 0 || actual_u_size < 0 || actual_v_size < 0 ||
               (actual_y_size + actual_u_size + actual_v_size) > (int64_t)video_buffer_1_size)
            {
                dbg(9, "Video buffer too small for incoming frame frame=%d buffer=%d",
                    (int)(actual_y_size + actual_u_size + actual_v_size),
                    (int)video_buffer_1_size);
                // clear out any data in the video buffer
                // TODO: with all "0" the video frame is all green!
                memset(video_buffer_1, 0, video_buffer_1_size);
            }
            else
            {
                // copy the Y layer into the buffer
                //dbg(9, "[V1]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1, y, (size_t)(actual_y_size));
                // copy the U layer into the buffer
                //dbg(9, "[V2]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1_u, u, (size_t)(actual_u_size));
                // copy the V layer into the buffer
                //dbg(9, "[V3]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1_v, v, (size_t)(actual_v_size));
                //dbg(9, "[V4]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
            }
        }
    }

    android_toxav_callback_video_receive_frame_cb(friend_number, width, height, ystride, ustride, vstride);
}

void toxav_video_receive_frame_pts_cb_(ToxAV *av, uint32_t friend_number, uint16_t width, uint16_t height,
                                   const uint8_t *y, const uint8_t *u, const uint8_t *v, int32_t ystride, int32_t ustride, int32_t vstride,
                                   void *user_data, uint64_t pts)
{
    if(video_buffer_1 != NULL)
    {
        if((y) && (u) && (v))
        {
            // dbg(9, "[V0]ys=%d us=%d vs=%d",
            //    (int)video_buffer_1_y_size,
            //    (int)video_buffer_1_u_size,
            //    (int)video_buffer_1_v_size);
            // KHANDAQ (audit A28): compute plane sizes in 64-bit and reject negative/oversized frames.
            // A peer-crafted frame (VP8 allows up to 16383x16383) can overflow 32-bit `int` here to a
            // negative size that passes the "> buffer" check, then memcpy copies a huge size -> heap
            // overflow. int64 arithmetic + the <0 guard make the bounds check trustworthy.
            int64_t actual_y_size = (int64_t)max((int)width, abs(ystride)) * (int64_t)height;
            int64_t actual_u_size = (int64_t)max((int)width/2, abs(ustride)) * (int64_t)(height/2);
            int64_t actual_v_size = (int64_t)max((int)width/2, abs(vstride)) * (int64_t)(height/2);
            video_buffer_1_u = (uint8_t *)(video_buffer_1 + actual_y_size);
            video_buffer_1_v = (uint8_t *)(video_buffer_1 + actual_y_size + actual_u_size);

            if(actual_y_size < 0 || actual_u_size < 0 || actual_v_size < 0 ||
               (actual_y_size + actual_u_size + actual_v_size) > (int64_t)video_buffer_1_size)
            {
                dbg(9, "Video buffer too small for incoming frame frame=%d buffer=%d",
                    (int)(actual_y_size + actual_u_size + actual_v_size),
                    (int)video_buffer_1_size);
                // clear out any data in the video buffer
                // TODO: with all "0" the video frame is all green!
                memset(video_buffer_1, 0, video_buffer_1_size);
            }
            else
            {
                // copy the Y layer into the buffer
                //dbg(9, "[V1]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1, y, (size_t)(actual_y_size));
                // copy the U layer into the buffer
                //dbg(9, "[V2]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1_u, u, (size_t)(actual_u_size));
                // copy the V layer into the buffer
                //dbg(9, "[V3]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
                memcpy(video_buffer_1_v, v, (size_t)(actual_v_size));
                //dbg(9, "[V4]video_buffer_1=%p,y=%p,u=%p,v=%p", video_buffer_1, y, u, v);
            }
        }
    }

    android_toxav_callback_video_receive_frame_pts_cb(friend_number, width, height, ystride, ustride, vstride, pts);
}

void toxav_video_receive_frame_h264_cb_(ToxAV *av, uint32_t friend_number, const uint8_t *buf,
                                        const uint32_t buf_size, void *user_data)
{
    if(video_buffer_1 != NULL)
    {
        if((buf) && (buf_size > 0))
        {
            // memset(video_buffer_1, 0, video_buffer_1_size);
            memcpy(video_buffer_1, buf, (size_t)(buf_size));

            if(buf_size > 8)
            {
#if 0
                dbg(9, "v_receive_frame_h264_cb:size=%d", buf_size);
                dbg(9, "v_receive_frame_h264_cb:%d %d %d %d %d %d h %d %d",
                    video_buffer_1[0],
                    video_buffer_1[1],
                    video_buffer_1[2],
                    video_buffer_1[3],
                    video_buffer_1[4],
                    video_buffer_1[5],
                    video_buffer_1[buf_size-2],
                    video_buffer_1[buf_size-1]);
#endif
            }
        }
    }

    android_toxav_callback_video_receive_frame_h264_cb(friend_number, buf_size);
}


void android_toxav_callback_call_cb(uint32_t friend_number, bool audio_enabled, bool video_enabled)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_toxav_callback_call_cb_method, (jlong)(unsigned long long)friend_number, (jint)audio_enabled,
                                     (jint)video_enabled);
}

void toxav_call_cb_(ToxAV *av, uint32_t friend_number, bool audio_enabled, bool video_enabled, void *user_data)
{
    // clear jni incoming audio buffer
    if (audio_buffer_pcm_2 != NULL)
    {
        memset((void *)audio_buffer_pcm_2, 0,(size_t)audio_buffer_pcm_2_size);
    }
    pthread_mutex_lock(&group_audio___mutex);
    videocall_audio_clear_peer_buffer();
    pthread_mutex_unlock(&group_audio___mutex);

    android_toxav_callback_call_cb(friend_number, audio_enabled, video_enabled);
}
// ------------- AV ------------
// ------------- AV ------------

// -------- _callbacks_ --------






void android_logger(int level, const char *logtext)
{
    if((TrifaToxService_class) && (logger_method) && (logtext))
    {
        if(strlen(logtext) > 0)
        {
            JNIEnv *jnienv2;
            jnienv2 = jni_getenv();
            // jstring js2 = (*jnienv2)->NewStringUTF(jnienv2, logtext);
            jstring js2 = c_safe_string_from_java((const char *)logtext, strlen(logtext));
            (*jnienv2)->CallStaticVoidMethod(jnienv2, TrifaToxService_class, logger_method, level, js2);
            (*jnienv2)->DeleteLocalRef(jnienv2, js2);
        }
    }
}

void yieldcpu(uint32_t ms)
{
    usleep(1000 * ms);
}

/* KHANDAQ (power, task 10, P5): wakes the toxav threads to look at the call state and their stop flags again. */
static void av_threads_signal(void)
{
    pthread_mutex_lock(&av_threads_lock);
    pthread_cond_broadcast(&av_threads_cond);
    pthread_mutex_unlock(&av_threads_lock);
}

/* KHANDAQ (power, task 10, P5): returns once *stop is 1, or, when for_call, once a call is on. */
static void av_threads_wait(const int *stop, bool for_call)
{
    pthread_mutex_lock(&av_threads_lock);
    while ((*stop != 1) && ((!for_call) || (global_av_call_active != 1)))
    {
        pthread_cond_wait(&av_threads_cond, &av_threads_lock);
    }
    pthread_mutex_unlock(&av_threads_lock);
}

void *thread_av(void *data)
{
    JavaVMAttachArgs args = {JNI_VERSION_1_6, 0, 0};
    JNIEnv *env;
#ifdef JAVA_LINUX
    (*cachedJVM)->AttachCurrentThread(cachedJVM, (void **)&env, &args);
#else
    (*cachedJVM)->AttachCurrentThread(cachedJVM, &env, &args);
#endif
    dbg(9, "2001");
    // ToxAV *av = (ToxAV *) data;
    dbg(9, "2002");
    pthread_t id = pthread_self();
    dbg(9, "2003");
    dbg(2, "AV Thread #%d: starting", (int) id);

#ifndef __APPLE__
    pthread_setname_np(pthread_self(), "t_av()");
#endif

    // KHANDAQ (power, task 10, P5): this thread has nothing to do; it waited in 200 ms steps for its stop.
    av_threads_wait(&toxav_iterate_thread_stop, false);

    dbg(2, "ToxVideo:Clean thread exit!\n");
    (*cachedJVM)->DetachCurrentThread(cachedJVM);
    env = NULL;
    return (void *)NULL;
}


void *thread_video_av(void *data)
{
    JavaVMAttachArgs args = {JNI_VERSION_1_6, 0, 0};
    JNIEnv *env;
#ifdef JAVA_LINUX
    (*cachedJVM)->AttachCurrentThread(cachedJVM, (void **)&env, &args);
#else
    (*cachedJVM)->AttachCurrentThread(cachedJVM, &env, &args);
#endif
    dbg(9, "2001");
    ToxAV *av = (ToxAV *) data;
    dbg(9, "2002");
    pthread_t id = pthread_self();
    dbg(9, "2003");
    dbg(2, "AV video Thread #%d: starting", (int) id);
    // long av_iterate_interval = 1;

#ifndef __APPLE__
    pthread_setname_np(pthread_self(), "t_v_iter()");
#endif

    while(toxav_video_thread_stop != 1)
    {
        toxav_iterate(av);
        // dbg(9, "AV video Thread #%d running ...", (int) id);
        // av_iterate_interval = toxav_iteration_interval(av);

        //usleep((av_iterate_interval / 2) * 1000);
        if(global_av_call_active == 1)
        {
            usleep(10 * 1000);
        }
        else
        {
            av_threads_wait(&toxav_video_thread_stop, true); // KHANDAQ (power, task 10, P5): was 300 ms polls
        }
    }

    dbg(2, "ToxVideo:Clean video thread exit!\n");
    (*cachedJVM)->DetachCurrentThread(cachedJVM);
    env = NULL;
    return (void *)NULL;
}

void *thread_audio_av(void *data)
{
    JavaVMAttachArgs args = {JNI_VERSION_1_6, 0, 0};
    JNIEnv *env;

#ifdef JAVA_LINUX
    (*cachedJVM)->AttachCurrentThread(cachedJVM, (void **)&env, &args);
#else
    (*cachedJVM)->AttachCurrentThread(cachedJVM, &env, &args);
#endif
    ToxAV *av = (ToxAV *) data;
    pthread_t id = pthread_self();
    dbg(2, "AV audio Thread #%d: starting", (int) id);
    // long av_iterate_interval = 1;

#ifndef __APPLE__
    pthread_setname_np(pthread_self(), "t_a_iter()");
#endif

    int delta = 0;
    int want_iterate_ms = 5;
    int will_sleep_ms = want_iterate_ms;
    int64_t start_time = current_time_monotonic_default();
    while(toxav_audio_thread_stop != 1)
    {
        start_time = current_time_monotonic_default();
        toxav_audio_iterate(av);
        delta = (int)(current_time_monotonic_default() - start_time);
        // dbg(9, "AV audio Thread #%d running ...", (int) id);
        // av_iterate_interval = toxav_iteration_interval(av);

        //usleep((av_iterate_interval / 2) * 1000);
        if(global_av_call_active == 1)
        {
            will_sleep_ms = want_iterate_ms - delta;
            if (will_sleep_ms < 1)
            {
                will_sleep_ms = 1;
            }
            else if (will_sleep_ms > (want_iterate_ms + 5))
            {
                will_sleep_ms = want_iterate_ms + 5;
            }
            // dbg(9, "aiterate_sleep:delta=%d will_sleep_ms=%d", delta, will_sleep_ms);
            usleep(will_sleep_ms * 1000);
        }
        else
        {
            av_threads_wait(&toxav_audio_thread_stop, true); // KHANDAQ (power, task 10, P5): was 300 ms polls
        }
    }

    dbg(2, "ToxVideo:Clean audio thread exit!\n");
    (*cachedJVM)->DetachCurrentThread(cachedJVM);
    env = NULL;
    return (void *)NULL;
}


/*
 * KHANDAQ (task 48): a copy of a string from Java, or NULL when Java cannot give it (no memory) or there is no memory
 * for the copy. The wrappers of the save end then with a log of their own, which says nothing of the string, in place
 * of a crash in strlen or snprintf further on. Java's OutOfMemoryError is cleared first, as the copy of a byte array
 * above clears its exception: dbg logs through Java, and a JNI call with an exception pending is an error CheckJNI
 * aborts on.
 */
static char *khandaq_copy_java_string(JNIEnv *env, jstring string_j)
{
    const char *s = (*env)->GetStringUTFChars(env, string_j, NULL);
    if (s == NULL)
    {
        (*env)->ExceptionClear(env);
        return NULL;
    }
    char *copy = strdup(s);
    (*env)->ReleaseStringUTFChars(env, string_j, s);
    return copy;
}

void Java_com_zoffcc_applications_trifa_MainActivity_init__real(JNIEnv *env, jobject thiz, jobject datadir,
        jint udp_enabled, jint local_discovery_enabled, jint orbot_enabled, jstring proxy_host, jlong proxy_port,
        jstring passphrase_j, jint enable_ipv6, jint force_udp_mode, jint ngc_video_bitrate, jint max_quantizer,
        jint ngc_audio_bitrate, jint ngc_audio_sampling_rate, jint ngc_audio_channel_count)
{
    // SET GLOBAL JNIENV here, this is bad!!
    // SET GLOBAL JNIENV here, this is bad!!
    // SET GLOBAL JNIENV here, this is bad!!
    // jnienv = env;
    // dbg(0,"jnienv=%p", env);
    // SET GLOBAL JNIENV here, this is bad!!
    // SET GLOBAL JNIENV here, this is bad!!
    // SET GLOBAL JNIENV here, this is bad!!
    // ------------------- *********** -------------------
    // ------------------- *********** -------------------
    // ------------------- *********** -------------------
    TrifaToxService_class = NULL;
    android_find_class_global("com/zoffcc/applications/trifa/TrifaToxService", &TrifaToxService_class);
    logger_method = (*env)->GetStaticMethodID(env, TrifaToxService_class, "logger", "(ILjava/lang/String;)V");
    safe_string_method = (*env)->GetStaticMethodID(env, TrifaToxService_class, "safe_string", "([B)Ljava/lang/String;");
    dbg(9, "TrifaToxService=%p", TrifaToxService_class);
    dbg(9, "safe_string_method=%p", safe_string_method);
    dbg(9, "logger_method=%p", logger_method);
    // ------------------- *********** -------------------
    // ------------------- *********** -------------------
    // ------------------- *********** -------------------

    jclass cls_local = (*env)->GetObjectClass(env, thiz);
#ifndef JAVA_LINUX
    MainActivity = (*env)->NewGlobalRef(env, cls_local);
#else
    android_find_class_global("com/zoffcc/applications/trifa/MainActivity", &MainActivity);
#endif

    dbg(9, "cls_local=%p", cls_local);
    dbg(9, "MainActivity=%p", MainActivity);
    dbg(9, "Logging test ---***---");

#ifndef SYS_gettid
    // no gettid() available
    int thread_id = 0;
#else
    int thread_id = gettid();
#endif
    dbg(9, "THREAD ID=%d", thread_id);
    // KHANDAQ (task 48): a string Java cannot give, or a copy with no memory for it, ends init here as a tox that does
    // not start (MainActivity.init_tox_with_heal reads no Tox ID), in place of a crash in strlen or snprintf.
    app_data_dir = khandaq_copy_java_string(env, datadir);
    char *passphrase = (app_data_dir != NULL) ? khandaq_copy_java_string(env, passphrase_j) : NULL;
    // WARNING // dbg(9, "passphrase=%s", passphraseXX);
    if (passphrase == NULL)
    {
        dbg(0, "init:ERROR:no memory for a string from Java, tox does not start");
        return;
    }
    dbg(9, "app_data_dir=%s", app_data_dir);
    size_t passphrase_len = (size_t)strlen(passphrase);
    // jclass class2 = NULL;
    // android_find_class_global("com/zoffcc/applications/trifa/MainActivity", &class2);
    // dbg(9, "class2=%p", class2);
    // safe_string_method = (*env)->GetStaticMethodID(env, MainActivity, "safe_string", "([B)Ljava/lang/String;");
    // jmethodID test_method = NULL;
    // android_find_method(class2, "test", "(I)V", &test_method);
    // dbg(9, "test_method=%p", test_method);
    // (*env)->CallVoidMethod(env, thiz, test_method, 79);
    // -------- _callbacks_ --------
    dbg(9, "linking callbacks ... START");
    android_tox_callback_self_connection_status_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_self_connection_status_cb_method", "(I)V");
    android_tox_callback_friend_name_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_name_cb_method", "(JLjava/lang/String;J)V");
    android_tox_callback_friend_status_message_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_status_message_cb_method", "(JLjava/lang/String;J)V");
    android_tox_callback_friend_lossless_packet_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_lossless_packet_cb_method", "(J[BJ)V");
    android_tox_callback_friend_status_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_status_cb_method", "(JI)V");
    android_tox_callback_friend_connection_status_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_connection_status_cb_method", "(JI)V");
    android_tox_callback_friend_typing_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_typing_cb_method", "(JI)V");
    android_tox_callback_friend_read_receipt_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_read_receipt_cb_method", "(JJ)V");
    android_tox_callback_friend_request_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_request_cb_method", "(Ljava/lang/String;Ljava/lang/String;J)V");
    android_tox_callback_friend_message_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_message_cb_method", "(JILjava/lang/String;J[BJ)V");
    android_tox_callback_friend_message_v2_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_message_v2_cb_method", "(JLjava/lang/String;JJJ[BJ)V");
    android_tox_callback_friend_sync_message_v2_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_sync_message_v2_cb_method", "(JJJ[BJ[BJ)V");
    android_tox_callback_friend_read_receipt_message_v2_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_friend_read_receipt_message_v2_cb_method", "(JJ[B)V");
    android_tox_callback_file_recv_control_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_file_recv_control_cb_method", "(JJI)V");
    android_tox_callback_file_chunk_request_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_file_chunk_request_cb_method", "(JJJJ)V");
    android_tox_callback_file_recv_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_file_recv_cb_method", "(JJIJLjava/lang/String;J)V");
    android_tox_callback_file_recv_chunk_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_file_recv_chunk_cb_method", "(JJJ[BJ)V");
    android_tox_callback_conference_invite_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_invite_cb_method", "(JI[BJ)V");
    android_tox_callback_conference_connected_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_connected_cb_method", "(J)V");
    android_tox_callback_conference_message_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_message_cb_method", "(JJILjava/lang/String;J)V");
    android_tox_callback_conference_title_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_title_cb_method", "(JJLjava/lang/String;J)V");
    android_tox_callback_conference_peer_name_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_peer_name_cb_method", "(JJLjava/lang/String;J)V");
    android_tox_callback_conference_peer_list_changed_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_peer_list_changed_cb_method", "(J)V");
    android_tox_callback_conference_namelist_change_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_conference_namelist_change_cb_method", "(JJI)V");
    android_tox_log_cb_method = (*env)->GetStaticMethodID(env, MainActivity, "android_tox_log_cb_method",
                                "(ILjava/lang/String;JLjava/lang/String;Ljava/lang/String;)V");

    // -------- _newGroup callbacks_ --------
    android_tox_callback_group_message_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_message_cb_method", "(JJILjava/lang/String;JJ)V");
    android_tox_callback_group_private_message_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_private_message_cb_method", "(JJILjava/lang/String;J)V");
    android_tox_callback_group_invite_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_invite_cb_method", "(J[BJLjava/lang/String;)V");
    android_tox_callback_group_peer_join_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_peer_join_cb_method", "(JJ)V");
    android_tox_callback_group_peer_exit_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_peer_exit_cb_method", "(JJI)V");
    android_tox_callback_group_peer_name_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_peer_name_cb_method", "(JJ)V");
    android_tox_callback_group_moderation_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_moderation_cb_method", "(JJJI)V");
    android_tox_callback_group_connection_status_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_connection_status_cb_method", "(JI)V");
    android_tox_callback_group_join_fail_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_join_fail_cb_method", "(JI)V");
    android_tox_callback_group_self_join_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_self_join_cb_method", "(J)V");
    android_tox_callback_group_topic_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_topic_cb_method", "(JJLjava/lang/String;J)V");
    android_tox_callback_group_privacy_state_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_privacy_state_cb_method", "(JI)V");
    android_tox_callback_group_password_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_password_cb_method", "(JJ)V");
    android_tox_callback_group_custom_packet_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_custom_packet_cb_method", "(JJ[BJ)V");
    android_tox_callback_group_custom_private_packet_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_tox_callback_group_custom_private_packet_cb_method", "(JJ[BJ)V");
    // -------- _newGroup _callbacks_ --------

    dbg(9, "linking callbacks ... READY");
    // -------- _callbacks_ --------

    android_tox_log_cb(1, "xxx.c", 1234, "function_name", "logging test");

    // -------- resumable FTs: not working fully yet, so turn it off --------
    //**NEW**// tox_set_filetransfer_resumable(true);
    // tox_set_filetransfer_resumable(false);
    // -------- resumable FTs: not working fully yet, so turn it off --------

    // KHANDAQ (NET-03, batch 0.2.112): Direct connections only needs UDP, which a proxy or Use UDP off leaves out
    // (create_tox): with neither UDP nor relays Tox would reach nothing. Set either way, so a start after it was
    // turned off in the same process does not keep it.
    tox_set_force_udp_only_mode((force_udp_mode == 1) && (udp_enabled == 1) && (orbot_enabled != 1));

    // ----------- create Tox instance -----------
    const char *proxy_host_str = (*env)->GetStringUTFChars(env, proxy_host, NULL);
    Tox *const tox = create_tox((int)udp_enabled, (int)orbot_enabled, (const char *)proxy_host_str, (uint16_t)proxy_port,
                                (int)local_discovery_enabled, (const uint8_t *)passphrase, (size_t)passphrase_len,
                                (int)enable_ipv6, (int)force_udp_mode);
    (*env)->ReleaseStringUTFChars(env, proxy_host, proxy_host_str);
    dbg(9, "tox=%p", (void *)tox);
    // ----------- create Tox instance -----------
    if(tox == NULL)
    {
        dbg(0, "create_tox failed: refusing to start with a new Tox profile");
        // KHANDAQ (task 48, PWR-03): no tox, so no key of its save either, should the save have opened before
        // tox_new failed; and the copy of the passphrase wiped on this way out too.
        savedata_key_forget();
        if(passphrase)
        {
            sodium_memzero(passphrase, passphrase_len);
            free(passphrase);
        }
        return;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 64): the calls take it from here on, and its ToxAV and the coders each
    // once it is made, as they took the globals.
    tox_use_publish_tox(tox);
    dbg(9, "MainActivity=%p", MainActivity);
    // ----------- create Tox AV instance --------
    TOXAV_ERR_NEW rc;
    dbg(2, "new Tox AV");
    ToxAV *const av = toxav_new(tox, &rc);
    tox_use_publish_av(av);

    if(rc != TOXAV_ERR_NEW_OK)
    {
        dbg(0, "Error at toxav_new: %d", rc);
        __atomic_store_n(&global_toxav_valid, false, __ATOMIC_SEQ_CST);
    }
    else
    {
        __atomic_store_n(&global_toxav_valid, true, __ATOMIC_SEQ_CST);
    }
    memset(&mytox_CC, 0, sizeof(CallControl));
    // ----------- create Tox AV instance --------
    toxav_audio_iterate_seperation(av, true);
    // init AV callbacks -------------------------------
    dbg(9, "linking AV callbacks ... START");
    android_toxav_callback_call_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
                                            "android_toxav_callback_call_cb_method", "(JII)V");
    toxav_callback_call(av, toxav_call_cb_, &mytox_CC);
    android_toxav_callback_video_receive_frame_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_video_receive_frame_cb_method", "(JJJJJJ)V");
    toxav_callback_video_receive_frame(av, toxav_video_receive_frame_cb_, &mytox_CC);
    android_toxav_callback_video_receive_frame_pts_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_video_receive_frame_pts_cb_method", "(JJJJJJJ)V");
    toxav_callback_video_receive_frame_pts(av, toxav_video_receive_frame_pts_cb_, &mytox_CC);

    // --------------------
    // --------------------
    android_toxav_callback_video_receive_frame_h264_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_video_receive_frame_h264_cb_method", "(JJ)V");
    // toxav_callback_video_receive_frame_h264(tox_av_global, toxav_video_receive_frame_h264_cb_, &mytox_CC);
    // --------------------
    // --------------------
    android_toxav_callback_call_state_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_call_state_cb_method", "(JI)V");
    toxav_callback_call_state(av, toxav_call_state_cb_, &mytox_CC);
    android_toxav_callback_bit_rate_status_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_bit_rate_status_cb_method", "(JJJ)V");
    toxav_callback_bit_rate_status(av, toxav_bit_rate_status_cb_, &mytox_CC);

    android_toxav_callback_audio_receive_frame_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_audio_receive_frame_cb_method", "(JJIJ)V");
    android_toxav_callback_audio_receive_frame_pts_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_audio_receive_frame_pts_cb_method", "(JJIJJ)V");
    android_toxav_callback_group_audio_receive_frame_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_group_audio_receive_frame_cb_method", "(JJJIJ)V");
    toxav_callback_audio_receive_frame(av, toxav_audio_receive_frame_cb_, &mytox_CC);
    toxav_callback_audio_receive_frame_pts(av, toxav_audio_receive_frame_pts_cb_, &mytox_CC);
#ifdef TOX_HAVE_TOXAV_CALLBACKS_002
    android_toxav_callback_call_comm_cb_method = (*env)->GetStaticMethodID(env, MainActivity,
            "android_toxav_callback_call_comm_cb_method", "(JJJ)V");
    dbg(9, "android_toxav_callback_call_comm_cb_method:%p", (void *)android_toxav_callback_call_comm_cb_method);
    toxav_callback_call_comm(av, toxav_call_comm_cb_, &mytox_CC);
#endif
    dbg(9, "linking AV callbacks ... READY");
    // init AV callbacks -------------------------------

    tox_use_publish_coders(toxav_ngc_video_init(ngc_video_bitrate, max_quantizer),
                           toxav_ngc_audio_init(ngc_audio_bitrate, ngc_audio_sampling_rate, ngc_audio_channel_count));

    // start toxav thread ------------------------------
    toxav_iterate_thread_stop = 0;

    if(pthread_create(&(tid[0]), NULL, thread_av, (void *)av) != 0)
    {
        dbg(0, "AV iterate Thread create failed");
    }
    else
    {
        dbg(2, "AV iterate Thread successfully created");
    }

    toxav_video_thread_stop = 0;

    if(pthread_create(&(tid[1]), NULL, thread_video_av, (void *)av) != 0)
    {
        dbg(0, "AV video Thread create failed");
    }
    else
    {
        dbg(2, "AV video Thread successfully created");
    }

    toxav_audio_thread_stop = 0;

    if(pthread_create(&(tid[2]), NULL, thread_audio_av, (void *)av) != 0)
    {
        dbg(0, "AV audio Thread create failed");
    }
    else
    {
        dbg(2, "AV audio Thread successfully created");
    }

    // start toxav thread ------------------------------

    if(passphrase)
    {
        sodium_memzero(passphrase, passphrase_len);
        free(passphrase);
    }
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_init(JNIEnv *env, jobject thiz, jobject datadir, jint udp_enabled,
        jint local_discovery_enabled, jint orbot_enabled, jstring proxy_host, jlong proxy_port, jstring passphrase_j,
        jint enable_ipv6, jint force_udp_mode, jint ngc_video_bitrate, jint max_quantizer,
        jint ngc_audio_bitrate, jint ngc_audio_sampling_rate, jint ngc_audio_channel_count)
{
    TRACE_LOGGER();
    Java_com_zoffcc_applications_trifa_MainActivity_init__real(env, thiz, datadir, udp_enabled,
                   local_discovery_enabled, orbot_enabled, proxy_host, proxy_port, passphrase_j,
                   enable_ipv6, force_udp_mode,
                   ngc_video_bitrate, max_quantizer,
                   ngc_audio_bitrate, ngc_audio_sampling_rate, ngc_audio_channel_count);
}


// --------------- _toxfuncs_ ---------------
// --------------- _toxfuncs_ ---------------
// --------------- _toxfuncs_ ---------------
void Java_com_zoffcc_applications_trifa_MainActivity_update_1savedata_1file__real(JNIEnv *env, jobject thiz,
        jstring passphrase_j)
{
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return;
    }

    char *passphrase = khandaq_copy_java_string(env, passphrase_j);
    if (passphrase == NULL)
    {
        // KHANDAQ (task 48): no copy, no memory: this save waits for the next, in place of a crash in strlen.
        dbg(0, "update_savedata_file:ERROR:no memory for a string from Java, not saved");
        return;
    }
    size_t passphrase_len = (size_t)strlen(passphrase);
    // dbg(9, "update_savedata_file");
    update_savedata_file(tox, (const uint8_t *)passphrase, (size_t)passphrase_len);

    if(passphrase)
    {
        sodium_memzero(passphrase, passphrase_len);
        free(passphrase);
    }
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_update_1savedata_1file(JNIEnv *env, jobject thiz, jstring passphrase_j)
{
    TRACE_LOGGER();
    Java_com_zoffcc_applications_trifa_MainActivity_update_1savedata_1file__real(env, thiz,
                   passphrase_j);
    TRACE_LOGGER();
}

void Java_com_zoffcc_applications_trifa_MainActivity_export_1savedata_1file_1unsecure(JNIEnv *env, jobject thiz,
        jstring passphrase_j, jstring export_full_path_of_file_j)
{
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return;
    }

    char *filename_with_path = khandaq_copy_java_string(env, export_full_path_of_file_j);
    char *passphrase = (filename_with_path != NULL) ? khandaq_copy_java_string(env, passphrase_j) : NULL;
    if (passphrase == NULL)
    {
        // KHANDAQ (task 48): no copy, no memory: nothing is exported, which each caller sees in the file, in place of a
        // crash in strlen.
        dbg(0, "export_savedata_file_unsecure:ERROR:no memory for a string from Java, nothing exported");
        free(filename_with_path);
        return;
    }
    size_t passphrase_len = (size_t)strlen(passphrase);
    dbg(9, "export_savedata_file_unsecure");
    export_savedata_file_unsecure(tox, (const uint8_t *)passphrase, (size_t)passphrase_len, filename_with_path);

    if(passphrase)
    {
        sodium_memzero(passphrase, passphrase_len);
        free(passphrase);
    }

    if(filename_with_path)
    {
        free(filename_with_path);
    }
}

// -----------------
// -----------------
// -----------------
int add_tcp_relay_single(Tox *tox, const char *ip, uint16_t port, const char *key_hex)
{
    unsigned char key_bin[TOX_PUBLIC_KEY_SIZE];
    toxpk_hex_to_bin(key_bin, key_hex);
    TOX_ERR_BOOTSTRAP error;
    bool res = tox_add_tcp_relay(tox, ip, port, key_bin, &error); // also try as TCP relay

    if(res != true)
    {
        if(error == TOX_ERR_BOOTSTRAP_OK)
        {
            return 0;
        }
        else if(error == TOX_ERR_BOOTSTRAP_NULL)
        {
            return 1;
        }
        else if(error == TOX_ERR_BOOTSTRAP_BAD_HOST)
        {
            return 2;
        }
        else if(error == TOX_ERR_BOOTSTRAP_BAD_PORT)
        {
            return 3;
        }
        else
        {
            return 99;
        }
    }
    else
    {
        return 0;
    }
}

int Java_com_zoffcc_applications_trifa_MainActivity_add_1tcp_1relay_1single__real(JNIEnv *env, jobject thiz, jstring ip,
        jstring key_hex, long port)
{
    if (ip == NULL)
    {
        return 1;
    }

    if (key_hex == NULL)
    {
        return 1;
    }

    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return 1;
    }

    // dbg(9, "add_tcp_relay_single1");
    const char *key_hex_str = NULL;
    const char *ip_str = NULL;
    key_hex_str = (*env)->GetStringUTFChars(env, key_hex, NULL);
    char *key_hex_str2 = strdup(key_hex_str);
    ip_str = (*env)->GetStringUTFChars(env, ip, NULL);
    char *ip_str2 = strdup(ip_str);
    int res = add_tcp_relay_single(tox, ip_str2, (uint16_t)port, key_hex_str2);
    (*env)->ReleaseStringUTFChars(env, ip, ip_str);
    (*env)->ReleaseStringUTFChars(env, key_hex, key_hex_str);

    if(ip_str2)
    {
        free(ip_str2);
    }

    if(key_hex_str2)
    {
        free(key_hex_str2);
    }

    return res;
}

JNIEXPORT int JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_add_1tcp_1relay_1single(JNIEnv *env, jobject thiz, jstring ip,
        jstring key_hex, long port)
{
    TRACE_LOGGER();
    jint retcode = 0;
    retcode = Java_com_zoffcc_applications_trifa_MainActivity_add_1tcp_1relay_1single__real(env, thiz,
                                  ip, key_hex, port);
    return retcode;
}

int bootstrap_single(Tox *tox, const char *ip, uint16_t port, const char *key_hex)
{
    if (ip == NULL)
    {
        return 1;
    }

    if (key_hex == NULL)
    {
        return 1;
    }

    if (tox == NULL)
    {
        return 1;
    }

    unsigned char key_bin[TOX_PUBLIC_KEY_SIZE];
    toxpk_hex_to_bin(key_bin, key_hex);
    TOX_ERR_BOOTSTRAP error;
    bool res = tox_bootstrap(tox, ip, port, key_bin, &error);

    if(res != true)
    {
        if(error == TOX_ERR_BOOTSTRAP_OK)
        {
            return 0;
        }
        else if(error == TOX_ERR_BOOTSTRAP_NULL)
        {
            return 1;
        }
        else if(error == TOX_ERR_BOOTSTRAP_BAD_HOST)
        {
            return 2;
        }
        else if(error == TOX_ERR_BOOTSTRAP_BAD_PORT)
        {
            return 3;
        }
        else
        {
            return 99;
        }
    }
    else
    {
        return 0;
    }
}

int Java_com_zoffcc_applications_trifa_MainActivity_bootstrap_1single__real(JNIEnv *env, jobject thiz, jobject ip,
        jobject key_hex, long port)
{
    // dbg(9, "bootstrap_single");
    if (ip == NULL)
    {
        return 1;
    }

    if (key_hex == NULL)
    {
        return 1;
    }

    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return 1;
    }

    const char *ip_str = (*env)->GetStringUTFChars(env, ip, NULL);
    const char *key_hex_str = (*env)->GetStringUTFChars(env, key_hex, NULL);
    int res = bootstrap_single(tox, ip_str, (uint16_t)port, key_hex_str);
    (*env)->ReleaseStringUTFChars(env, key_hex, key_hex_str);
    (*env)->ReleaseStringUTFChars(env, ip, ip_str);
    return res;
}

JNIEXPORT int JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_bootstrap_1single(JNIEnv *env, jobject thiz, jobject ip,
        jobject key_hex, long port)
{
    TRACE_LOGGER();
    jint retcode = 0;
    retcode = Java_com_zoffcc_applications_trifa_MainActivity_bootstrap_1single__real(env, thiz, ip,
                                  key_hex, port);
    return retcode;
}
// -----------------
// -----------------
// -----------------

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1get_1all_1tcp_1relays(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    size_t length = 60301; // minimum according to tox.h
    char result_c[length];
    CLEAR(result_c);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    tox_get_all_tcp_relays(tox, (char *)result_c);
    jstring result = c_safe_string_from_java((char *)result_c, length);
    return result;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1get_1all_1udp_1connections(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    size_t length = 60301; // minimum according to tox.h
    char result_c[length];
    CLEAR(result_c);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    tox_get_all_udp_connections(tox, (char *)result_c);
    jstring result = c_safe_string_from_java((char *)result_c, length);
    return result;
}

/*
 * KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20): the two calls of the TCP relay stall count that
 * patches/apply_khandaq_tcp_stalls.py adds to toxcore, for the passes of the tox thread (rules 16 and 19).
 * Exported before any Java calls them, on purpose: the native library is rebuilt by a heavy 4-ABI job,
 * so a missing symbol would cost a whole build cycle.
 *
 * tox_khandaq_drop_stalled_tcp_relays (rule 16): dropped_keys is a direct ByteBuffer with room for whole
 * TOX_PUBLIC_KEY_SIZE (32) byte keys; the keys of the first capacity / 32 dropped relays are written from
 * its start. With null, a buffer that is not direct or one with room for no key, nothing is written and
 * the relays are dropped all the same.
 *
 * @return how many relays were dropped, also when that is more than the buffer holds; -1 without a Tox.
 *         Call it only on the thread that calls tox_iterate (rule 20).
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1drop_1stalled_1tcp_1relays(JNIEnv *env, jobject thiz,
        jobject dropped_keys)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong) - 1;
    }

    uint8_t *keys_c = NULL;
    uint32_t max_keys = 0;

    if(dropped_keys != NULL)
    {
        uint8_t *address = (uint8_t *)(*env)->GetDirectBufferAddress(env, dropped_keys);
        const jlong capacity = (*env)->GetDirectBufferCapacity(env, dropped_keys);

        if((address != NULL) && (capacity >= TOX_PUBLIC_KEY_SIZE))
        {
            const jlong room = capacity / TOX_PUBLIC_KEY_SIZE;
            keys_c = address;
            max_keys = (room > (jlong)UINT32_MAX) ? UINT32_MAX : (uint32_t)room;
        }
    }

    return (jlong)tox_khandaq_drop_stalled_tcp_relays(tox, keys_c, max_keys);
}

/*
 * KHANDAQ (wave 2, C2; docs/NETWORK.md rule 19): whenever the passes start over, every stall count of the
 * messenger's relays goes to 0, no stall counts for the next 60 s, and every connected relay is pinged at
 * the next tox_iterate. Without a Tox it does nothing. Call it only on the thread that calls tox_iterate.
 */
JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1forget_1tcp_1relay_1stalls(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return;
    }

    tox_khandaq_forget_tcp_relay_stalls(tox);
}

/*
 * KHANDAQ (NET-09, docs/NETWORK.md rule 70): toxcore drops each friend's link that is up and that no alive packet
 * of ours went to for FRIEND_CONNECTION_TIMEOUT, as the friend has dropped it by then, with the packet that ends
 * it and the friend offline through the callbacks, called with no user data, as tox_iterate is. Call it only on
 * the thread that calls tox_iterate, right before the first tox_iterate after a pause of the loop.
 *
 * @return how many links were dropped; -1 without a Tox.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1drop_1quiet_1friend_1links(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong) - 1;
    }

    return (jlong)tox_khandaq_drop_quiet_friend_links(tox, NULL);
}

/*
 * KHANDAQ (NET-09, docs/NETWORK.md rule 69): how many alive packets of the friend toxcore counted, the
 * PACKET_ID_ALIVE that the toxcore of every client sends each friend it is linked with every 8 s, whatever
 * else it sends, over all of the friend's links since the friend was added; it wraps around at 2^32.
 *
 * @return the count, 0 to 4294967295; -1 without a Tox, or for a friend number that is no friend.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1khandaq_1friend_1get_1alive_1received(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong) - 1;
    }

    TOX_ERR_FRIEND_QUERY error;
    const uint32_t received = tox_khandaq_friend_get_alive_received(tox, (uint32_t)friend_number, &error);
    if(error != TOX_ERR_FRIEND_QUERY_OK)
    {
        return (jlong) - 1;
    }

    return (jlong)received;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1callback_1friend_1lossless_1packet_1per_1pktid(JNIEnv *env, jobject thiz, int pktid)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return -1;
    }
    tox_callback_friend_lossless_packet_per_pktid(tox, friend_lossless_packet_cb, pktid);

    // HINT: since we have no return value from c-toxcore, we just return "1" (== true)
    return 1;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_get_1my_1toxid(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    jstring result;
    // dbg(9, "get_my_toxid");
    char tox_id_hex[TOX_ADDRESS_SIZE*2 + 1];
    CLEAR(tox_id_hex);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        // dbg(9, "get_my_toxid:NULL:1");
        return (jstring)NULL;
    }

    get_my_toxid(tox, tox_id_hex);
    // dbg(2, "MyToxID:%s", tox_id_hex);
    result = (*env)->NewStringUTF(env, tox_id_hex); // C style string to Java String
    return result;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1connection_1status(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        dbg(9, "tox_self_get_connection_status:NULL:1");
        return (jint)TOX_CONNECTION_NONE;
    }

    return (jint)(tox_self_get_connection_status(tox));
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1capabilities(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    return (jlong)(tox_self_get_capabilities());
}


void Java_com_zoffcc_applications_trifa_MainActivity_init_1tox_1callbacks__real(JNIEnv *env, jobject thiz)
{
    dbg(9, "init_tox_callbacks");
    init_tox_callbacks();
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_init_1tox_1callbacks(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    Java_com_zoffcc_applications_trifa_MainActivity_init_1tox_1callbacks__real(env, thiz);
}


void Java_com_zoffcc_applications_trifa_MainActivity_tox_1iterate__real(JNIEnv *env, jobject thiz)
{
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return;
    }
    tox_iterate(tox, NULL);
}

jint Java_com_zoffcc_applications_trifa_MainActivity_jni_1iterate_1group_1audio(JNIEnv *env, jobject thiz, jint delta_new, jint want_ms_output)
{
    return (jint)process_incoming_group_audio_on_iterate(delta_new, want_ms_output);
}

jint Java_com_zoffcc_applications_trifa_MainActivity_jni_1iterate_1videocall_1audio(JNIEnv *env, jobject thiz, jint delta_new, jint want_ms_output, jint channels, jint sample_rate, jint send_empty_buffer)
{
    return (jint)process_incoming_videocall_audio_on_iterate(delta_new, want_ms_output, channels, sample_rate, send_empty_buffer);
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1iterate(JNIEnv *env, jobject thiz)
{
    //***// HINT: thats just too much output // TRACE_LOGGER();
    Java_com_zoffcc_applications_trifa_MainActivity_tox_1iterate__real(env, thiz);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1friend_1list_1size(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return -1;
    }

    size_t numfriends = tox_self_get_friend_list_size(tox);
    return (jlong)(unsigned long long)numfriends;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1capabilities(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return 0; // 0 --> TOX_CAPABILITY_BASIC
    }

    return (jlong)(tox_friend_get_capabilities(tox, (uint32_t)friend_number));
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1name(JNIEnv *env, jobject thiz, jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): in room for the most toxcore keeps, taken when its size held
    // through the copy (tox_reads.h).
    uint8_t name[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_FRIEND_NAME, tox, (uint32_t)friend_number, 0, name,
                                      sizeof(name));
    if (length < 0)
    {
        return NULL;
    }

    jstring js1 = c_safe_string_from_java((char *)name, (size_t)length);
    return js1;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1status_1message(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_friend_get_name.
    uint8_t message[TOX_MAX_STATUS_MESSAGE_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_FRIEND_STATUS, tox, (uint32_t)friend_number, 0, message,
                                      sizeof(message));
    if (length < 0)
    {
        return NULL;
    }

    jstring js1 = c_safe_string_from_java((char *)message, (size_t)length);
    return js1;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();
    jstring result;

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    uint8_t public_key[TOX_PUBLIC_KEY_SIZE];
    TOX_ERR_FRIEND_GET_PUBLIC_KEY error;
    bool res = tox_friend_get_public_key(tox, (uint32_t)friend_number, public_key, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char tox_pk_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(tox_pk_hex);
        toxpk_bin_to_hex(public_key, tox_pk_hex);
        tox_pk_hex[TOX_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, tox_pk_hex); // C style string to Java String
    }

    return result;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1by_1public_1key(JNIEnv *env, jobject thiz,
        jobject public_key_str)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-1;
    }

    unsigned char public_key_bin[TOX_PUBLIC_KEY_SIZE];
    char *public_key_str2 = NULL;
    const char *s = NULL;

    if(public_key_str == NULL)
    {
        return (jlong)-1;
    }

    s = (*env)->GetStringUTFChars(env, public_key_str, NULL);

    if(s == NULL)
    {
        (*env)->ReleaseStringUTFChars(env, public_key_str, s);
        return (jlong)-1;
    }

    public_key_str2 = strdup(s);
    (*env)->ReleaseStringUTFChars(env, public_key_str, s);
    toxpk_hex_to_bin(public_key_bin, public_key_str2);
    TOX_ERR_FRIEND_BY_PUBLIC_KEY error;
    uint32_t friendnum = tox_friend_by_public_key(tox, (uint8_t *)public_key_bin, &error);

    if(public_key_str2)
    {
        free(public_key_str2);
    }

    if(error != TOX_ERR_FRIEND_BY_PUBLIC_KEY_OK)
    {
        return (jlong)-1;
    }
    else
    {
        return (jlong)friendnum;
    }
}

JNIEXPORT jlongArray JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1friend_1list(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 63): counted and written by one call of toxcore's (tox_reads.h).
    uint32_t numfriends = 0;
    uint32_t *friend_list = tox_list_read(&TOX_LIST_FRIENDS, tox, 0, &numfriends);
    if (friend_list == NULL)
    {
        return NULL;
    }
    jlongArray result = tox_list_to_java(env, friend_list, numfriends);
    free(friend_list);
    return result;
}


void Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(JNIEnv *env, jobject thiz)
{
    __atomic_store_n(&global_toxav_valid, false, __ATOMIC_SEQ_CST);
    dbg(9, "tox_kill ... START");
    toxav_iterate_thread_stop = 1;
    av_threads_signal(); // KHANDAQ (power, task 10, P5): they may wait for a call
    pthread_join(tid[0], NULL); // wait for toxav iterate thread to end
    toxav_video_thread_stop = 1;
    av_threads_signal();
    pthread_join(tid[1], NULL); // wait for toxav video thread to end
    toxav_audio_thread_stop = 1;
    av_threads_signal();
    pthread_join(tid[2], NULL); // wait for toxav audio thread to end

    // KHANDAQ (task 48, docs/NETWORK.md rule 64): no call takes the instance, its ToxAV or the coders from here on, and
    // they are freed once the calls that took them have ended. A call still under way after TOX_USE_WAIT_MS keeps
    // them, never freed, and the lock of the group audio too, which it may hold (tox_use.h).
    Tox *tox = NULL;
    ToxAV *av = NULL;
    void *vcoders = NULL;
    void *acoders = NULL;
    int under_way = 0;
    long waited_ms = 0;
    if (tox_use_retire(&tox, &av, &vcoders, &acoders, &under_way, &waited_ms))
    {
        dbg(2, "tox_kill:no call under way after %ld ms", waited_ms);
        toxav_ngc_video_kill(vcoders);
        toxav_ngc_audio_kill(acoders);
        toxav_kill(av);
#ifdef TOX_HAVE_TOXUTIL
        tox_utils_kill(tox);
#else
        tox_kill(tox);
#endif
        pthread_mutex_destroy(&group_audio___mutex);
    }
    else
    {
        dbg(0, "tox_kill:ERROR:%d calls still under way after %ld ms, toxcore not freed", under_way, waited_ms);
    }
    // KHANDAQ (task 48, PWR-03): the key of the save and the copy of its passphrase wiped, after a save under way.
    savedata_key_forget();

    dbg(9, "tox_kill ... READY");
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    Java_com_zoffcc_applications_trifa_MainActivity_tox_1kill__real(env, thiz);
}

JNIEXPORT void JNICALL Java_com_zoffcc_applications_trifa_MainActivity_exit(JNIEnv *env, jobject thiz) __attribute__((noreturn));
JNIEXPORT void JNICALL Java_com_zoffcc_applications_trifa_MainActivity_exit(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    dbg(9, "Exit Program");
    exit(0);
}



JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1iteration_1interval(JNIEnv *env, jobject thiz)
{
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    //***// HINT: thats just too much output // TRACE_LOGGER();
    long long l = (long long)tox_iteration_interval(tox);
    // dbg(9, "tox_iteration_interval=%lld", (long long)l);
    return (jlong)(unsigned long long)l;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1max_1message_1length(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_max_message_length();
    return (jlong)(unsigned long long)l;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1id_1length(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_file_id_length();
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1max_1filename_1length(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_max_filename_length();
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1version_1major(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_version_major();
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1version_1minor(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_version_minor();
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1version_1patch(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    long long l = (long long)tox_version_patch();
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_jnictoxcore_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
#if defined(__SANITIZE_ADDRESS__)
    return (*env)->NewStringUTF(env, global_version_asan_string);
#else
    return (*env)->NewStringUTF(env, global_version_string);
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_libavutil_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    char libavutil_version_str[2000];
    CLEAR(libavutil_version_str);
    snprintf(libavutil_version_str, 1999, "%d.%d.%d", (int)LIBAVUTIL_VERSION_MAJOR, (int)LIBAVUTIL_VERSION_MINOR, (int)LIBAVUTIL_VERSION_MICRO);
    return (*env)->NewStringUTF(env, libavutil_version_str);
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_x264_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    return (*env)->NewStringUTF(env, X264_VERSION);
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_libopus_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    return (*env)->NewStringUTF(env, opus_get_version_string());
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_libsodium_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    return (*env)->NewStringUTF(env, sodium_version_string());
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_libvpx_1version(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    return (*env)->NewStringUTF(env, vpx_codec_version_str());
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1util_1friend_1send_1msg_1receipt_1v2(JNIEnv *env,
        jobject thiz, jlong friend_number, jlong ts_sec,
        jobject msgid_buffer)
{
    TRACE_LOGGER();
#ifdef TOX_HAVE_TOXUTIL
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }

    if(msgid_buffer == NULL)
    {
        return (jint)-3;
    }

    uint8_t *msgid_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, msgid_buffer);
    // long msgid_buffer_capacity = (*env)->GetDirectBufferCapacity(env, msgid_buffer);
    bool res = tox_util_friend_send_msg_receipt_v2(tox,
               (uint32_t)friend_number, msgid_buffer_c, (uint32_t)ts_sec);

    if(res == true)
    {
        return (jint)0;
    }
    else
    {
        return (jint)1;
    }

#else
    return (jint)-99;
#endif
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1util_1friend_1resend_1message_1v2(JNIEnv *env,
        jobject thiz, jlong friend_number,
        jobject raw_message_buffer,
        jlong raw_msg_len)
{
    TRACE_LOGGER();
#ifdef TOX_HAVE_TOXUTIL
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }

    if(raw_message_buffer == NULL)
    {
        return (jint)-2;
    }

    if(raw_msg_len < 1)
    {
        return (jint)-3;
    }

    long capacity = 0;
    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);

    if(capacity < raw_msg_len)
    {
        return (jint)-4;
    }

    TOX_ERR_FRIEND_SEND_MESSAGE error;
    bool res = tox_util_friend_resend_message_v2(tox, (uint32_t) friend_number,
               (const uint8_t *)raw_message_buffer_c,
               (const uint32_t)raw_msg_len,
               &error);

    if(res == false)
    {
        return (jint)-1;
    }
    else
    {
        return (jint)0;
    }

#else
    return (jint)-99;
#endif
}


/** -----XX-----SPLIT-02-----XX----- */

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1util_1friend_1send_1message_1v2(JNIEnv *env,
        jobject thiz, jlong friend_number, jint type, jlong ts_sec,
        jobject message, jlong length,
        jobject raw_message_back_buffer,
        jobject raw_msg_len_back,
        jobject msgid_back_buffer)
{
    TRACE_LOGGER();
#ifdef TOX_HAVE_TOXUTIL
    long capacity = 0;

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-9991;
    }

    if(raw_message_back_buffer == NULL)
    {
        return (jlong)-9991;
    }

    if(msgid_back_buffer == NULL)
    {
        return (jlong)-9991;
    }

    if(raw_msg_len_back == NULL)
    {
        return (jlong)-9991;
    }

    uint8_t *raw_message_back_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_back_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, raw_message_back_buffer);
    uint8_t *msgid_back_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, msgid_back_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, msgid_back_buffer);
    uint8_t *raw_msg_len_back_c_2 = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_msg_len_back);
    capacity = (*env)->GetDirectBufferCapacity(env, raw_msg_len_back);
    uint32_t raw_msg_len_back_c;
    const char *message_str = NULL;
    // TODO: UTF-8
    message_str = (*env)->GetStringUTFChars(env, message, NULL);


#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)message);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)message, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_FRIEND_SEND_MESSAGE error;
    int64_t res = tox_util_friend_send_message_v2(tox, (uint32_t) friend_number,
                  (int)type, (uint32_t) ts_sec,
                  (const uint8_t *)pBytes, (size_t)plength,
                  (uint8_t *)raw_message_back_buffer_c, &raw_msg_len_back_c, (uint8_t *)msgid_back_buffer_c,
                  &error);
    (*env)->ReleaseStringUTFChars(env, message, message_str);
    // HINT: give number back as 2 bytes in ByteBuffer
    //       a bit hacky, but it works
    raw_msg_len_back_c_2[0] = (uint8_t)(raw_msg_len_back_c % 256); // low byte
    raw_msg_len_back_c_2[1] = (uint8_t)(raw_msg_len_back_c / 256); // high byte

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

#else

    TOX_ERR_FRIEND_SEND_MESSAGE error;
    int64_t res = tox_util_friend_send_message_v2(tox, (uint32_t) friend_number,
                  (int)type, (uint32_t) ts_sec,
                  (const uint8_t *)message_str, (size_t)strlen(message_str),
                  (uint8_t *)raw_message_back_buffer_c, &raw_msg_len_back_c, (uint8_t *)msgid_back_buffer_c,
                  &error);
    (*env)->ReleaseStringUTFChars(env, message, message_str);
    // HINT: give number back as 2 bytes in ByteBuffer
    //       a bit hacky, but it works
    raw_msg_len_back_c_2[0] = (uint8_t)(raw_msg_len_back_c % 256); // low byte
    raw_msg_len_back_c_2[1] = (uint8_t)(raw_msg_len_back_c / 256); // high byte

#endif

    if(res == -1)
    {
        // MSG V2 was used to send message
        if(error == 0)
        {
            // return OK
            return (jlong)-9999;
        }

        // otherwise give some error
        return (jlong)-9991;
    }

    if(error != 0)
    {
        if(error == TOX_ERR_FRIEND_SEND_MESSAGE_NULL)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_NULL");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY)
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY");
            return (jlong)-6;
        }
        else
        {
            dbg(9, "tox_util_friend_send_message_v2:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        // dbg(9, "tox_util_friend_send_message_v2");
        return (jlong)res;
    }

#else
    return (jlong)-99;
#endif
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev3_1get_1new_1message_1id(JNIEnv *env, jobject thiz, jobject hash_buffer)
{
    TRACE_LOGGER();

    uint8_t *hash_buffer_c = NULL;
    long capacity_hash = 0;
    hash_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, hash_buffer);
    capacity_hash = (*env)->GetDirectBufferCapacity(env, hash_buffer);

    if(capacity_hash < TOX_MSGV3_MSGID_LENGTH)
    {
        return -2;
    }

    bool res = tox_messagev3_get_new_message_id(hash_buffer_c);

    if(res != true)
    {
        return -1;
    }
    else
    {
        return 0;
    }
}



JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev3_1friend_1send_1message(JNIEnv *env, jobject thiz,
        jlong friend_number, jint type, jobject message, jobject hash_buffer, jlong timestamp)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    uint8_t *hash_buffer_c = NULL;
    long capacity_hash = 0;
    hash_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, hash_buffer);
    capacity_hash = (*env)->GetDirectBufferCapacity(env, hash_buffer);

    if(capacity_hash < TOX_MSGV3_MSGID_LENGTH)
    {
        return -98;
    }

    uint32_t timestamp_unix = (uint32_t)timestamp;
    uint32_t timestamp_unix_buf = 0;
    xnet_pack_u32((uint8_t *)&timestamp_unix_buf, timestamp_unix);

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)message);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)message, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    if (plength > TOX_MSGV3_MAX_MESSAGE_LENGTH)
    {
        (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
        (*env)->DeleteLocalRef(env, stringJbytes);
        dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG:TOX_MSGV3_MAX_MESSAGE_LENGTH");
        return (jlong)-5;
    }

    uint8_t *message_str_v3 = (uint8_t *)calloc(1, (size_t)(plength + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH));
    if (!message_str_v3)
    {
        (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
        (*env)->DeleteLocalRef(env, stringJbytes);
        dbg(9, "tox_friend_send_message:ERROR:TOX_MSGV3:can not allocate buffer");
        return (jlong)-5;
    }

    uint8_t* position = message_str_v3;
    memcpy(position, pBytes, (size_t)(plength));
    position = position + plength;
    position = position + TOX_MSGV3_GUARD;
    memcpy(position, hash_buffer_c, (size_t)(TOX_MSGV3_MSGID_LENGTH));
    position = position + TOX_MSGV3_MSGID_LENGTH;
    memcpy(position, &timestamp_unix_buf, (size_t)(TOX_MSGV3_TIMESTAMP_LENGTH));

    size_t new_len = plength + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH;

    TOX_ERR_FRIEND_SEND_MESSAGE error;
    uint32_t res = tox_friend_send_message(tox, (uint32_t)friend_number, (int)type, (uint8_t *)message_str_v3,
                                           (size_t)new_len, &error);

    free(message_str_v3);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

#else

    JavaUtf8Bytes utf8 = {0};
    TOX_ERR_FRIEND_SEND_MESSAGE error;
    uint32_t res = 0;

    if (jni_get_java_utf8_bytes(env, (jstring)message, &utf8) != 0)
    {
        dbg(9, "tox_messagev3_friend_send_message:ERROR:UTF-8");
        return (jlong)-5;
    }

    if ((size_t)utf8.length > TOX_MSGV3_MAX_MESSAGE_LENGTH)
    {
        jni_release_java_utf8_bytes(env, &utf8);
        dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG:TOX_MSGV3_MAX_MESSAGE_LENGTH");
        return (jlong)-5;
    }

    uint8_t *message_str_v3 = (uint8_t *)calloc(1, (size_t)(utf8.length + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH));
    if (!message_str_v3)
    {
        jni_release_java_utf8_bytes(env, &utf8);
        dbg(9, "tox_friend_send_message:ERROR:TOX_MSGV3:can not allocate buffer");
        return (jlong)-5;
    }

    uint8_t* position = message_str_v3;
    memcpy(position, utf8.bytes, (size_t)(utf8.length));
    position = position + utf8.length;
    position = position + TOX_MSGV3_GUARD;
    memcpy(position, hash_buffer_c, (size_t)(TOX_MSGV3_MSGID_LENGTH));
    position = position + TOX_MSGV3_MSGID_LENGTH;
    memcpy(position, &timestamp_unix_buf, (size_t)(TOX_MSGV3_TIMESTAMP_LENGTH));

    size_t new_len = (size_t)utf8.length + TOX_MSGV3_GUARD + TOX_MSGV3_MSGID_LENGTH + TOX_MSGV3_TIMESTAMP_LENGTH;

    res = tox_friend_send_message(tox, (uint32_t)friend_number, (int)type, (uint8_t *)message_str_v3,
                                  new_len, &error);

    free(message_str_v3);
    jni_release_java_utf8_bytes(env, &utf8);

#endif

    if(error != 0)
    {
        if(error == TOX_ERR_FRIEND_SEND_MESSAGE_NULL)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_NULL");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY");
            return (jlong)-6;
        }
        else
        {
            dbg(9, "tox_friend_send_message:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        // dbg(9, "tox_friend_send_message");
        return (jlong)(unsigned long long)res;
    }
}



JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1send_1message(JNIEnv *env, jobject thiz,
        jlong friend_number, jint type, jobject message)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }


#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)message);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)message, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_FRIEND_SEND_MESSAGE error;
    uint32_t res = tox_friend_send_message(tox, (uint32_t)friend_number, (int)type, (uint8_t *)pBytes,
                                           (size_t)plength, &error);
    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

#else

    JavaUtf8Bytes utf8 = {0};
    TOX_ERR_FRIEND_SEND_MESSAGE error;
    uint32_t res = 0;

    if (jni_get_java_utf8_bytes(env, (jstring)message, &utf8) != 0)
    {
        dbg(9, "tox_friend_send_message:ERROR:UTF-8");
        return (jlong)-5;
    }

    res = tox_friend_send_message(tox, (uint32_t)friend_number, (int)type, (uint8_t *)utf8.bytes,
                                  (size_t)utf8.length, &error);
    jni_release_java_utf8_bytes(env, &utf8);

#endif

    if(error != 0)
    {
        if(error == TOX_ERR_FRIEND_SEND_MESSAGE_NULL)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_NULL");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_FRIEND_NOT_CONNECTED");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_SENDQ");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_TOO_LONG");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY)
        {
            dbg(9, "tox_friend_send_message:ERROR:TOX_ERR_FRIEND_SEND_MESSAGE_EMPTY");
            return (jlong)-6;
        }
        else
        {
            dbg(9, "tox_friend_send_message:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        // dbg(9, "tox_friend_send_message");
        return (jlong)(unsigned long long)res;
    }
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1send_1lossless_1packet(JNIEnv *env, jobject thiz,
        jlong friend_number, jbyteArray data, jint data_length)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-9991;
    }

    jbyte *data2 = (*env)->GetByteArrayElements(env, data, 0);
    TOX_ERR_FRIEND_CUSTOM_PACKET error;
    uint32_t res = tox_friend_send_lossless_packet(tox, (uint32_t)friend_number, (const uint8_t *)data2,
                   (size_t)data_length, &error);
    (*env)->ReleaseByteArrayElements(env, data, data2, JNI_ABORT); /* abort to not copy back contents */

    if(error != 0)
    {
        // dbg(9, "tox_friend_send_lossless_packet:ERROR:%d", (int)error);
        return (jlong)-99;
    }
    else
    {
        // dbg(9, "tox_friend_send_lossless_packet");
        return (jlong)(unsigned long long)res;
    }
}

/*
 * KHANDAQ (external audit #2, finding 1): Ed25519 verification for NGC history-sync authorship.
 *
 * A history-sync packet names its original author in bytes nobody signed - the transport
 * authenticates only the RELAYING peer - so any group member can forge attribution. The fix needs a
 * signature check on the client, and Android had no way to do one: java.security.Signature exposes
 * Ed25519 only from API 33 while this app ships minSdk 21, and there is no crypto dependency in the
 * Java tree.
 *
 * libsodium is already linked into this library (see the sodium.h include above), so the primitive
 * is here already - it just was not reachable from Java. This is that bridge and nothing more: no
 * key handling, no packet parsing, no signing. The pre-image is built in Java (NgcHistSig.java) and
 * is checked byte-for-byte against the frozen cross-platform vectors, so this function only has to
 * answer one question about bytes it is handed.
 *
 * Fails CLOSED on every malformed input. A packet whose signature we cannot even parse is an attack
 * or a bug, never an old client: old clients send protocol version 0x01, which is dropped long
 * before this point.
 *
 * @return 0 when the signature verifies, -1 when it does not or an argument is malformed.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1ed25519_1verify(JNIEnv *env, jobject thiz,
        jbyteArray message, jint message_length, jbyteArray signature, jbyteArray public_key)
{
    TRACE_LOGGER();

    if((message == NULL) || (signature == NULL) || (public_key == NULL) || (message_length < 1))
    {
        return (jint) - 1;
    }

    // Reject on declared-vs-actual length mismatch before touching the buffers: message_length
    // arrives from Java and must never be trusted to describe the array we were given.
    const jsize message_capacity = (*env)->GetArrayLength(env, message);
    const jsize signature_length = (*env)->GetArrayLength(env, signature);
    const jsize public_key_length = (*env)->GetArrayLength(env, public_key);

    if((message_capacity < message_length) || (signature_length != crypto_sign_BYTES)
            || (public_key_length != crypto_sign_PUBLICKEYBYTES))
    {
        return (jint) - 1;
    }

    jbyte *message2 = (*env)->GetByteArrayElements(env, message, 0);
    jbyte *signature2 = (*env)->GetByteArrayElements(env, signature, 0);
    jbyte *public_key2 = (*env)->GetByteArrayElements(env, public_key, 0);

    int res = -1;

    if((message2 != NULL) && (signature2 != NULL) && (public_key2 != NULL))
    {
        res = crypto_sign_verify_detached((const unsigned char *)signature2,
                                          (const unsigned char *)message2,
                                          (unsigned long long)message_length,
                                          (const unsigned char *)public_key2);
    }

    /* JNI_ABORT: nothing was modified, so do not copy anything back */
    if(public_key2 != NULL) { (*env)->ReleaseByteArrayElements(env, public_key, public_key2, JNI_ABORT); }
    if(signature2 != NULL) { (*env)->ReleaseByteArrayElements(env, signature, signature2, JNI_ABORT); }
    if(message2 != NULL) { (*env)->ReleaseByteArrayElements(env, message, message2, JNI_ABORT); }

    return (jint)((res == 0) ? 0 : -1);
}

/*
 * KHANDAQ (external audit #2, finding 1, step 2): Ed25519 keypair generation for the history-sync
 * key (HSK).
 *
 * Same reason as the verify bridge above: java.security exposes Ed25519 only from API 33 and this
 * app ships minSdk 21, so the primitive has to come from the libsodium already linked here. Exported
 * alongside verify and sign deliberately - the native library is rebuilt by a heavy 4-ABI CI job, so
 * a missing symbol costs a whole build cycle, not a recompile.
 *
 * @return 0 on success, -1 on any malformed argument. On failure BOTH output arrays are zeroed, so a
 *         caller that ignores the return value cannot end up storing half a key and treating it as
 *         an identity.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1ed25519_1keypair(JNIEnv *env, jobject thiz,
        jbyteArray public_key_out, jbyteArray secret_key_out)
{
    TRACE_LOGGER();

    if((public_key_out == NULL) || (secret_key_out == NULL))
    {
        return (jint) - 1;
    }

    const jsize public_key_length = (*env)->GetArrayLength(env, public_key_out);
    const jsize secret_key_length = (*env)->GetArrayLength(env, secret_key_out);

    if((public_key_length != crypto_sign_PUBLICKEYBYTES)
            || (secret_key_length != crypto_sign_SECRETKEYBYTES))
    {
        return (jint) - 1;
    }

    jbyte *public_key2 = (*env)->GetByteArrayElements(env, public_key_out, 0);
    jbyte *secret_key2 = (*env)->GetByteArrayElements(env, secret_key_out, 0);

    int res = -1;

    if((public_key2 != NULL) && (secret_key2 != NULL))
    {
        res = crypto_sign_keypair((unsigned char *)public_key2, (unsigned char *)secret_key2);
    }

    if(res != 0)
    {
        if(public_key2 != NULL) { sodium_memzero(public_key2, (size_t)public_key_length); }

        if(secret_key2 != NULL) { sodium_memzero(secret_key2, (size_t)secret_key_length); }
    }

    /* 0, not JNI_ABORT: the generated key has to be copied back into the Java arrays */
    if(secret_key2 != NULL) { (*env)->ReleaseByteArrayElements(env, secret_key_out, secret_key2, 0); }

    if(public_key2 != NULL) { (*env)->ReleaseByteArrayElements(env, public_key_out, public_key2, 0); }

    return (jint)((res == 0) ? 0 : -1);
}

/*
 * KHANDAQ (external audit #2, finding 1, step 3): Ed25519 detached signing over a pre-image.
 *
 * The pre-image is built in Java (NgcHistSig.java) and checked byte-for-byte against the frozen
 * cross-platform vectors, so this function only signs bytes it is handed - it knows nothing about
 * packets or key storage.
 *
 * The secret key is released with JNI_ABORT: it is input only, and nothing should ever write key
 * material back into the caller's array. The signature buffer is the only thing copied back, and it
 * is zeroed unless a full-length signature was produced, so a partial write cannot be mistaken for
 * a valid one.
 *
 * @return 0 on success, -1 on any malformed argument or failure.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1ed25519_1sign(JNIEnv *env, jobject thiz,
        jbyteArray message, jint message_length, jbyteArray secret_key, jbyteArray signature_out)
{
    TRACE_LOGGER();

    if((message == NULL) || (secret_key == NULL) || (signature_out == NULL) || (message_length < 1))
    {
        return (jint) - 1;
    }

    // Same rule as verify: message_length comes from Java and must never be trusted to describe the
    // array we were actually given.
    const jsize message_capacity = (*env)->GetArrayLength(env, message);
    const jsize secret_key_length = (*env)->GetArrayLength(env, secret_key);
    const jsize signature_length = (*env)->GetArrayLength(env, signature_out);

    if((message_capacity < message_length) || (secret_key_length != crypto_sign_SECRETKEYBYTES)
            || (signature_length != crypto_sign_BYTES))
    {
        return (jint) - 1;
    }

    jbyte *message2 = (*env)->GetByteArrayElements(env, message, 0);
    jbyte *secret_key2 = (*env)->GetByteArrayElements(env, secret_key, 0);
    jbyte *signature2 = (*env)->GetByteArrayElements(env, signature_out, 0);

    int res = -1;
    unsigned long long produced_length = 0;

    if((message2 != NULL) && (secret_key2 != NULL) && (signature2 != NULL))
    {
        res = crypto_sign_detached((unsigned char *)signature2, &produced_length,
                                   (const unsigned char *)message2,
                                   (unsigned long long)message_length,
                                   (const unsigned char *)secret_key2);
    }

    if((res != 0) || (produced_length != (unsigned long long)crypto_sign_BYTES))
    {
        res = -1;

        if(signature2 != NULL) { sodium_memzero(signature2, (size_t)signature_length); }
    }

    /* signature: copy back. message + secret key: inputs, nothing to write back. */
    if(signature2 != NULL) { (*env)->ReleaseByteArrayElements(env, signature_out, signature2, 0); }

    if(secret_key2 != NULL) { (*env)->ReleaseByteArrayElements(env, secret_key, secret_key2, JNI_ABORT); }

    if(message2 != NULL) { (*env)->ReleaseByteArrayElements(env, message, message2, JNI_ABORT); }

    return (jint)((res == 0) ? 0 : -1);
}

/*
 * KHANDAQ (task 18, A1; docs/DESIGN-spaces.md 5.2, 5.4, F4): the two primitives of the lock vault, from the
 * libsodium 1.0.18 already linked into this library (deps.sh pins it), reachable from Java and nothing more: no
 * vault, no key handling, no storage. The vault is built in Java and checked against the shared vectors
 * (tools/spaces/spaces_vectors.json), as the desktop's is.
 *
 * Every bridge fails CLOSED: a malformed argument gives -1 and an output buffer of zeros, never part of a result.
 */

/** The largest Argon2id memory a caller may ask for, in KiB: 1 GiB, so that KiB * 1024 fits a 32-bit size_t. */
#define KHANDAQ_ARGON2ID_MAX_KIB (1024 * 1024)

/*
 * libsodium is usable only after sodium_init: sodium_malloc aborts the process without it (its page size is not
 * known yet). toxcore calls it only once a Tox starts, and the lock comes before that, so each bridge calls it first.
 * It is safe to call again, and from any thread; it fails only when the system gives no randomness.
 */
static int khandaq_sodium_ready(void)
{
    return sodium_init() >= 0;
}

/*
 * X = Argon2id v1.3 (password, salt, t passes, m KiB, p = 1), out.length bytes. The password is copied into memory
 * of libsodium's own, wiped and freed once used, so no copy of it outlives the call here; the caller wipes its array.
 * It takes as long as the parameters say (about half a second at 64 MiB and 3 passes): never on the main thread.
 *
 * @return 0 on success; -1 on a malformed argument, a salt that is not 16 bytes, out of 16 to 64 bytes, passes
 *         below 1, memory below 8 KiB or above KHANDAQ_ARGON2ID_MAX_KIB, or when libsodium cannot allocate it.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1argon2id(JNIEnv *env, jobject thiz,
        jbyteArray password, jint password_length, jbyteArray salt, jint passes, jint memory_kib, jbyteArray out)
{
    TRACE_LOGGER();

    if(!khandaq_sodium_ready())
    {
        return (jint) - 1;
    }

    if((password == NULL) || (salt == NULL) || (out == NULL) || (password_length < 0) || (passes < 1)
            || (memory_kib < 8) || (memory_kib > KHANDAQ_ARGON2ID_MAX_KIB))
    {
        return (jint) - 1;
    }

    const jsize password_capacity = (*env)->GetArrayLength(env, password);
    const jsize salt_length = (*env)->GetArrayLength(env, salt);
    const jsize out_length = (*env)->GetArrayLength(env, out);

    if((password_capacity < password_length) || (salt_length != (jsize)crypto_pwhash_argon2id_SALTBYTES)
            || (out_length < 16) || (out_length > 64))
    {
        return (jint) - 1;
    }

    /* One byte more than the password, so that an empty password still gets a buffer of its own. */
    unsigned char *typed = (unsigned char *)sodium_malloc((size_t)password_length + 1);
    jbyte *salt2 = (*env)->GetByteArrayElements(env, salt, 0);
    jbyte *out2 = (*env)->GetByteArrayElements(env, out, 0);
    int res = -1;

    if((typed != NULL) && (salt2 != NULL) && (out2 != NULL))
    {
        (*env)->GetByteArrayRegion(env, password, 0, password_length, (jbyte *)typed);
        res = crypto_pwhash((unsigned char *)out2, (unsigned long long)out_length, (const char *)typed,
                            (unsigned long long)password_length, (const unsigned char *)salt2,
                            (unsigned long long)passes, (size_t)memory_kib * 1024u, crypto_pwhash_ALG_ARGON2ID13);
    }

    if((res != 0) && (out2 != NULL))
    {
        sodium_memzero(out2, (size_t)out_length);
    }

    /* sodium_free wipes the copy of the password before it gives the memory back. */
    if(typed != NULL) { sodium_free(typed); }

    if(out2 != NULL) { (*env)->ReleaseByteArrayElements(env, out, out2, 0); }

    if(salt2 != NULL) { (*env)->ReleaseByteArrayElements(env, salt, salt2, JNI_ABORT); }

    return (jint)((res == 0) ? 0 : -1);
}

/*
 * XChaCha20-Poly1305 (IETF): plain, with associated data bound to it, sealed under a 32-byte key and a 24-byte nonce;
 * sealed_out takes the ciphertext and its 16-byte tag, plain_length + 16 bytes.
 *
 * @return 0 on success, -1 on any malformed argument.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1xchacha_1seal(JNIEnv *env, jobject thiz,
        jbyteArray key, jbyteArray nonce, jbyteArray plain, jint plain_length, jbyteArray associated,
        jint associated_length, jbyteArray sealed_out)
{
    TRACE_LOGGER();

    if(!khandaq_sodium_ready())
    {
        return (jint) - 1;
    }

    if((key == NULL) || (nonce == NULL) || (plain == NULL) || (associated == NULL) || (sealed_out == NULL)
            || (plain_length < 0) || (associated_length < 0))
    {
        return (jint) - 1;
    }

    const jsize key_length = (*env)->GetArrayLength(env, key);
    const jsize nonce_length = (*env)->GetArrayLength(env, nonce);
    const jsize plain_capacity = (*env)->GetArrayLength(env, plain);
    const jsize associated_capacity = (*env)->GetArrayLength(env, associated);
    const jsize sealed_length = (*env)->GetArrayLength(env, sealed_out);

    if((key_length != (jsize)crypto_aead_xchacha20poly1305_ietf_KEYBYTES)
            || (nonce_length != (jsize)crypto_aead_xchacha20poly1305_ietf_NPUBBYTES) || (plain_capacity < plain_length)
            || (associated_capacity < associated_length)
            || ((long long)sealed_length != (long long)plain_length + crypto_aead_xchacha20poly1305_ietf_ABYTES))
    {
        return (jint) - 1;
    }

    jbyte *key2 = (*env)->GetByteArrayElements(env, key, 0);
    jbyte *nonce2 = (*env)->GetByteArrayElements(env, nonce, 0);
    jbyte *plain2 = (*env)->GetByteArrayElements(env, plain, 0);
    jbyte *associated2 = (*env)->GetByteArrayElements(env, associated, 0);
    jbyte *sealed2 = (*env)->GetByteArrayElements(env, sealed_out, 0);
    int res = -1;
    unsigned long long produced_length = 0;

    if((key2 != NULL) && (nonce2 != NULL) && (plain2 != NULL) && (associated2 != NULL) && (sealed2 != NULL))
    {
        res = crypto_aead_xchacha20poly1305_ietf_encrypt((unsigned char *)sealed2, &produced_length,
                (const unsigned char *)plain2, (unsigned long long)plain_length,
                (const unsigned char *)associated2, (unsigned long long)associated_length, NULL,
                (const unsigned char *)nonce2, (const unsigned char *)key2);
    }

    if(((res != 0) || (produced_length != (unsigned long long)sealed_length)) && (sealed2 != NULL))
    {
        res = -1;
        sodium_memzero(sealed2, (size_t)sealed_length);
    }

    /* sealed: copy back. key, nonce, plain, associated: inputs, nothing to write back. */
    if(sealed2 != NULL) { (*env)->ReleaseByteArrayElements(env, sealed_out, sealed2, 0); }

    if(associated2 != NULL) { (*env)->ReleaseByteArrayElements(env, associated, associated2, JNI_ABORT); }

    if(plain2 != NULL) { (*env)->ReleaseByteArrayElements(env, plain, plain2, JNI_ABORT); }

    if(nonce2 != NULL) { (*env)->ReleaseByteArrayElements(env, nonce, nonce2, JNI_ABORT); }

    if(key2 != NULL) { (*env)->ReleaseByteArrayElements(env, key, key2, JNI_ABORT); }

    return (jint)((res == 0) ? 0 : -1);
}

/*
 * The reverse: sealed (ciphertext and tag) opened under the key, the nonce and the associated data; plain_out takes
 * sealed_length - 16 bytes. A tag that does not hold leaves plain_out zero.
 *
 * @return 0 when the tag holds, -1 when it does not or an argument is malformed.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_khandaq_1xchacha_1open(JNIEnv *env, jobject thiz,
        jbyteArray key, jbyteArray nonce, jbyteArray sealed, jint sealed_length, jbyteArray associated,
        jint associated_length, jbyteArray plain_out)
{
    TRACE_LOGGER();

    if(!khandaq_sodium_ready())
    {
        return (jint) - 1;
    }

    if((key == NULL) || (nonce == NULL) || (sealed == NULL) || (associated == NULL) || (plain_out == NULL)
            || (sealed_length < (jint)crypto_aead_xchacha20poly1305_ietf_ABYTES) || (associated_length < 0))
    {
        return (jint) - 1;
    }

    const jsize key_length = (*env)->GetArrayLength(env, key);
    const jsize nonce_length = (*env)->GetArrayLength(env, nonce);
    const jsize sealed_capacity = (*env)->GetArrayLength(env, sealed);
    const jsize associated_capacity = (*env)->GetArrayLength(env, associated);
    const jsize plain_length = (*env)->GetArrayLength(env, plain_out);

    if((key_length != (jsize)crypto_aead_xchacha20poly1305_ietf_KEYBYTES)
            || (nonce_length != (jsize)crypto_aead_xchacha20poly1305_ietf_NPUBBYTES) || (sealed_capacity < sealed_length)
            || (associated_capacity < associated_length)
            || ((long long)plain_length != (long long)sealed_length - crypto_aead_xchacha20poly1305_ietf_ABYTES))
    {
        return (jint) - 1;
    }

    jbyte *key2 = (*env)->GetByteArrayElements(env, key, 0);
    jbyte *nonce2 = (*env)->GetByteArrayElements(env, nonce, 0);
    jbyte *sealed2 = (*env)->GetByteArrayElements(env, sealed, 0);
    jbyte *associated2 = (*env)->GetByteArrayElements(env, associated, 0);
    jbyte *plain2 = (*env)->GetByteArrayElements(env, plain_out, 0);
    int res = -1;
    unsigned long long opened_length = 0;

    if((key2 != NULL) && (nonce2 != NULL) && (sealed2 != NULL) && (associated2 != NULL) && (plain2 != NULL))
    {
        res = crypto_aead_xchacha20poly1305_ietf_decrypt((unsigned char *)plain2, &opened_length, NULL,
                (const unsigned char *)sealed2, (unsigned long long)sealed_length,
                (const unsigned char *)associated2, (unsigned long long)associated_length,
                (const unsigned char *)nonce2, (const unsigned char *)key2);
    }

    if(((res != 0) || (opened_length != (unsigned long long)plain_length)) && (plain2 != NULL))
    {
        res = -1;
        sodium_memzero(plain2, (size_t)plain_length);
    }

    /* plain: copy back (zeros when the tag did not hold). The rest: inputs. */
    if(plain2 != NULL) { (*env)->ReleaseByteArrayElements(env, plain_out, plain2, 0); }

    if(associated2 != NULL) { (*env)->ReleaseByteArrayElements(env, associated, associated2, JNI_ABORT); }

    if(sealed2 != NULL) { (*env)->ReleaseByteArrayElements(env, sealed, sealed2, JNI_ABORT); }

    if(nonce2 != NULL) { (*env)->ReleaseByteArrayElements(env, nonce, nonce2, JNI_ABORT); }

    if(key2 != NULL) { (*env)->ReleaseByteArrayElements(env, key, key2, JNI_ABORT); }

    return (jint)((res == 0) ? 0 : -1);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1add(JNIEnv *env, jobject thiz, jobject toxid_str,
        jobject message)
{
    TRACE_LOGGER();

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-((jlong)TOX_ERR_FRIEND_ADD_NULL);
    }

    unsigned char public_key_bin[TOX_ADDRESS_SIZE];
    char *public_key_str2 = NULL;
    const char *s = NULL;
    const char *message_str = NULL;
    s = (*env)->GetStringUTFChars(env, toxid_str, NULL);
    // dbg(9, "add friend:s=%p", s);
    public_key_str2 = strdup(s);
    // dbg(9, "add friend:public_key_str2=%p", public_key_str2);
    // dbg(9, "add friend:TOX_PUBLIC_KEY_SIZE len=%d", (int)TOX_ADDRESS_SIZE);
    // dbg(9, "add friend:public_key_str2 len=%d", strlen(public_key_str2));
    message_str = (*env)->GetStringUTFChars(env, message, NULL);
    TOX_ERR_FRIEND_ADD error;
    toxid_hex_to_bin(public_key_bin, public_key_str2);
    // dbg(9, "add friend:public_key_bin=%p", public_key_bin);
    // dbg(9, "add friend:public_key_bin len=%d", strlen(public_key_bin));
    // dbg(9, "add friend:message_str=%p", message_str);
    uint32_t friendnum = tox_friend_add(tox, (uint8_t *)public_key_bin, (uint8_t *)message_str,
                                        (size_t)strlen(message_str), &error);

    if(public_key_str2)
    {
        free(public_key_str2);
    }

    (*env)->ReleaseStringUTFChars(env, message, message_str);
    (*env)->ReleaseStringUTFChars(env, toxid_str, s);

    if(error != 0)
    {
        dbg(9, "add friend:ERROR:%d", (int)error);
        return (jlong)(-((jlong)error));
    }
    else
    {
        dbg(9, "add friend");
        return (jlong)(unsigned long long)friendnum;
    }
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1add_1norequest(JNIEnv *env, jobject thiz,
        jobject public_key_str)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)(unsigned long long)UINT32_MAX;
    }
    unsigned char public_key_bin[TOX_PUBLIC_KEY_SIZE];
    char *public_key_str2 = NULL;
    const char *s = NULL;
    s = (*env)->GetStringUTFChars(env, public_key_str, NULL);
    public_key_str2 = strdup(s);
    (*env)->ReleaseStringUTFChars(env, public_key_str, s);
    toxpk_hex_to_bin(public_key_bin, public_key_str2);
    uint32_t friendnum = tox_friend_add_norequest(tox, (uint8_t *)public_key_bin, NULL);

    if(public_key_str2)
    {
        free(public_key_str2);
    }

    dbg(9, "add friend norequest");
    return (jlong)(unsigned long long)friendnum;
}



JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1set_1name(JNIEnv *env, jobject thiz, jobject name)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-1;
    }

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)name);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)name, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_SET_INFO error;
    bool res = tox_self_set_name(tox, (uint8_t *)pBytes, (size_t)plength, &error);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

    return (jint)res;

#else

    JavaUtf8Bytes utf8 = {0};
    TOX_ERR_SET_INFO error;
    bool res = false;

    if (jni_get_java_utf8_bytes(env, (jstring)name, &utf8) != 0)
    {
        return (jint)-1;
    }

    res = tox_self_set_name(tox, (uint8_t *)utf8.bytes, (size_t)utf8.length, &error);
    jni_release_java_utf8_bytes(env, &utf8);
    return (jint)res;

#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1set_1status_1message(JNIEnv *env, jobject thiz,
        jobject status_message)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-1;
    }

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)status_message);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)status_message, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_SET_INFO error;
    bool res = tox_self_set_status_message(tox, (uint8_t *)pBytes, (size_t)plength, &error);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

    return (jint)res;

#else

    const char *s = NULL;
    // TODO: UTF-8
    s = (*env)->GetStringUTFChars(env, status_message, NULL);
    TOX_ERR_SET_INFO error;
    bool res = tox_self_set_status_message(tox, (uint8_t *)s, (size_t)strlen(s), &error);
    (*env)->ReleaseStringUTFChars(env, status_message, s);
    return (jint)res;

#endif

}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1set_1status(JNIEnv *env, jobject thiz, jint status)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return;
    }

    tox_self_set_status(tox, (TOX_USER_STATUS)status);
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1set_1typing(JNIEnv *env, jobject thiz, jlong friend_number,
        jint typing)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-1;
    }

    TOX_ERR_SET_TYPING error;
    bool res = tox_self_set_typing(tox, (uint32_t)friend_number, (bool)typing, &error);
    return (jint)res;
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1connection_1status(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)TOX_CONNECTION_NONE;
    }

    TOX_ERR_FRIEND_QUERY error;
    TOX_CONNECTION res = tox_friend_get_connection_status(tox, (uint32_t)friend_number, &error);
    return (jint)res;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1get_1connection_1ip(JNIEnv *env, jobject thiz,
        jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

/*
    const int ipv6_strlen_max = 39;
    const int port_strlen_max = 5;
    const int space_char_strlen_max = 1;
    const int max_tcp_relays_per_friend = 6;
    const int max_length = ((ipv6_strlen_max + space_char_strlen_max + port_strlen_max + 2) * max_tcp_relays_per_friend) + 10;
*/
// compiler hates humanity, so its a define now. silly.
#define IP_STR_MAX_STR_LEN (((39 + 1 + 5 + 2) * 6) + 10)
    char ip_str[IP_STR_MAX_STR_LEN + 1];
    CLEAR(ip_str);
    tox_friend_get_connection_ip(tox, (uint32_t)friend_number, (uint8_t *)ip_str);
    jstring js1 = c_safe_string_from_java((char *)ip_str, IP_STR_MAX_STR_LEN);
    return js1;
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1friend_1delete(JNIEnv *env, jobject thiz, jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)false;
    }

    TOX_ERR_FRIEND_DELETE error;
#ifdef TOX_HAVE_TOXUTIL
    bool res = tox_utils_friend_delete(tox, (uint32_t)friend_number, &error);
    return (jint)res;
#else
    bool res = tox_friend_delete(tox, (uint32_t)friend_number, &error);
    return (jint)res;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1name(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_friend_get_name.
    uint8_t name[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_SELF_NAME, tox, 0, 0, name, sizeof(name));
    if (length < 0)
    {
        return NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)name, (size_t)length);
    return js1;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1name_1size(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)0;
    }

    long long l = (long long)tox_self_get_name_size(tox);
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1status_1message_1size(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    long long l = (long long)tox_self_get_status_message_size(tox);
    return (jlong)(unsigned long long)l;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1status_1message(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_friend_get_name.
    uint8_t message[TOX_MAX_STATUS_MESSAGE_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_SELF_STATUS, tox, 0, 0, message, sizeof(message));
    if (length < 0)
    {
        return NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)message, (size_t)length);
    return js1;
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1control(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong file_number, jint control)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }
    TOX_ERR_FILE_CONTROL error;
    bool res = tox_file_control(tox, (uint32_t)friend_number, (uint32_t)file_number, (TOX_FILE_CONTROL)control,
                                &error);

    if(res == true)
    {
        return (jint)0;
    }
    else
    {
        return (jint)-1;
    }
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1hash(JNIEnv *env, jobject thiz, jobject hash_buffer,
        jobject data_buffer, jlong data_length)
{
    TRACE_LOGGER();
    uint8_t *hash_buffer_c = NULL;
    long capacity_hash = 0;
    uint8_t *data_buffer_c = NULL;
    long capacity_data = 0;
    hash_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, hash_buffer);
    capacity_hash = (*env)->GetDirectBufferCapacity(env, hash_buffer);

    if(capacity_hash < TOX_HASH_LENGTH)
    {
        return -2;
    }

    if(data_buffer != NULL)
    {
        data_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, data_buffer);
        capacity_data = (*env)->GetDirectBufferCapacity(env, data_buffer);
    }

    if(capacity_data < data_length)
    {
        return -3;
    }

    bool res = tox_hash(hash_buffer_c, data_buffer_c, (size_t)data_length);

    if(res != true)
    {
        return -1;
    }
    else
    {
        return 0;
    }
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1seek(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong file_number, jlong position)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }
    TOX_ERR_FILE_SEEK error;
    bool res = tox_file_seek(tox, (uint32_t)friend_number, (uint32_t)file_number, (uint64_t)position, &error);

    if(res != true)
    {
        if(error == TOX_ERR_FILE_SEEK_FRIEND_NOT_FOUND)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_FRIEND_NOT_FOUND");
            return (jint)-1;
        }
        else if(error == TOX_ERR_FILE_SEEK_FRIEND_NOT_CONNECTED)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_FRIEND_NOT_CONNECTED");
            return (jint)-2;
        }
        else if(error == TOX_ERR_FILE_SEEK_NOT_FOUND)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_NOT_FOUND");
            return (jint)-3;
        }
        else if(error == TOX_ERR_FILE_SEEK_DENIED)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_DENIED");
            return (jint)-4;
        }
        else if(error == TOX_ERR_FILE_SEEK_INVALID_POSITION)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_INVALID_POSITION");
            return (jint)-5;
        }
        else if(error == TOX_ERR_FILE_SEEK_SENDQ)
        {
            dbg(9, "tox_file_seek:ERROR:TOX_ERR_FILE_SEEK_SENDQ");
            return (jint)-6;
        }
        else
        {
            dbg(9, "tox_file_seek:ERROR:%d", (int)error);
            return (jint)-99;
        }
    }
    else
    {
        // dbg(9, "tox_file_seek");
        return (jint)res;
    }
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1get_1file_1id(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong file_number, jobject file_id_buffer)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }
    uint8_t *file_id_buffer_c = NULL;
    long capacity = 0;

    if(file_id_buffer == NULL)
    {
        return -3;
    }

    file_id_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, file_id_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, file_id_buffer);

    if(capacity < TOX_FILE_ID_LENGTH)
    {
        return -2;
    }

    TOX_ERR_FILE_GET error;
    bool res = tox_file_get_file_id(tox, (uint32_t)friend_number, (uint32_t)file_number, file_id_buffer_c, &error);

    if(res != true)
    {
        return -1;
    }
    else
    {
        return 0;
    }
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1sending_1active(JNIEnv *env, jobject thiz, jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return -1;
    }

    return (jlong)0; //**NEW**// tox_file_sending_active(tox_global, (uint32_t)friend_number);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1receiving_1active(JNIEnv *env, jobject thiz, jlong friend_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return -1;
    }

    return (jlong)0; //**NEW**// tox_file_receiving_active(tox_global, (uint32_t)friend_number);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1send(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong kind, jlong file_size, jobject file_id_buffer, jstring file_name, jlong filename_length)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    uint8_t *file_id_buffer_c = NULL;
    long capacity = 0;

    // TODO: this can be NULL !! -- fix me --
    if(file_id_buffer == NULL)
    {
        return -21;
    }

    // TODO: this can be NULL !! -- fix me --
    file_id_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, file_id_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, file_id_buffer);

    if(capacity < TOX_FILE_ID_LENGTH)
    {
        return -22;
    }

    const char *filename_str = NULL;
    filename_str = (*env)->GetStringUTFChars(env, file_name, NULL);
    TOX_ERR_FILE_SEND error;
    uint32_t res = tox_file_send(tox, (uint32_t)friend_number, (uint32_t)kind, (uint64_t)file_size, file_id_buffer_c,
                                 (uint8_t *)filename_str, (size_t)filename_length, &error);
    (*env)->ReleaseStringUTFChars(env, file_name, filename_str);

    if(error == TOX_ERR_FILE_SEND_NULL)
    {
        dbg(0, "tox_file_send:TOX_ERR_FILE_SEND_NULL");
        return (jlong)-1;
    }
    else if(error == TOX_ERR_FILE_SEND_FRIEND_NOT_FOUND)
    {
        dbg(0, "tox_file_send:TOX_ERR_FILE_SEND_FRIEND_NOT_FOUND");
        return (jlong)-2;
    }
    else if(error == TOX_ERR_FILE_SEND_FRIEND_NOT_CONNECTED)
    {
        dbg(0, "tox_file_send:TOX_ERR_FILE_SEND_FRIEND_NOT_CONNECTED");
        return (jlong)-3;
    }
    else if(error == TOX_ERR_FILE_SEND_NAME_TOO_LONG)
    {
        dbg(0, "tox_file_send:TOX_ERR_FILE_SEND_NAME_TOO_LONG");
        return (jlong)-4;
    }
    else if(error == TOX_ERR_FILE_SEND_TOO_MANY)
    {
        dbg(0, "tox_file_send:TOX_ERR_FILE_SEND_TOO_MANY");
        return (jlong)-5;
    }
    else
    {
        return (jlong)res;
    }
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1file_1send_1chunk(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong file_number, jlong position, jobject data_buffer, jlong data_length)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }
    uint8_t *data_buffer_c = NULL;
    long capacity = 0;

    if(data_buffer == NULL)
    {
        return -21;
    }

    data_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, data_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, data_buffer);
    TOX_ERR_FILE_SEND_CHUNK error;
    bool res = tox_file_send_chunk(tox, (uint32_t)friend_number, (uint32_t)file_number, (uint64_t)position,
                                   data_buffer_c,
                                   (size_t)data_length, &error);

    if(res != true)
    {
        if(error == TOX_ERR_FILE_SEND_CHUNK_NULL)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_NULL");
            return (jint)-1;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_FOUND)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_FOUND");
            return (jint)-2;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_CONNECTED)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_FRIEND_NOT_CONNECTED");
            return (jint)-3;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_NOT_FOUND)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_NOT_FOUND");
            return (jint)-4;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_NOT_TRANSFERRING)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_NOT_TRANSFERRING");
            return (jint)-5;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_INVALID_LENGTH)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_INVALID_LENGTH");
            return (jint)-6;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_SENDQ)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_SENDQ");
            return (jint)-7;
        }
        else if(error == TOX_ERR_FILE_SEND_CHUNK_WRONG_POSITION)
        {
            dbg(0, "tox_file_send_chunk:TOX_ERR_FILE_SEND_CHUNK_WRONG_POSITION");
            return (jint)-8;
        }
        else
        {
            return (jint)-99;
        }
    }

    return (jint)0;
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1set_1nospam(JNIEnv *env, jobject thiz, jlong nospam)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return;
    }

    tox_self_set_nospam(tox, (uint32_t)nospam);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1self_1get_1nospam(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return -1;
    }

    uint32_t nospam = tox_self_get_nospam(tox);
    return (jlong)nospam;
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1set_1do_1not_1sync_1av(JNIEnv *env, jobject thiz, jint do_not_sync_av)
{
    TRACE_LOGGER();
    if (do_not_sync_av == 1)
    {
        tox_set_do_not_sync_av(true);
    }
    else
    {
        tox_set_do_not_sync_av(false);
    }
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1set_1onion_1active(JNIEnv *env, jobject thiz, jint active)
{
    TRACE_LOGGER();
    if (active == 1)
    {
        tox_set_onion_active(true);
    }
    else
    {
        tox_set_onion_active(false);
    }
}

// -----------------------
// TODO
// -----------------------
/*
void tox_self_get_public_key(const Tox *tox, uint8_t *public_key);
void tox_self_get_secret_key(const Tox *tox, uint8_t *secret_key);
bool tox_friend_exists(const Tox *tox, uint32_t friend_number);
uint64_t tox_friend_get_last_online(const Tox *tox, uint32_t friend_number, TOX_ERR_FRIEND_GET_LAST_ONLINE *error);
TOX_USER_STATUS tox_friend_get_status(const Tox *tox, uint32_t friend_number, TOX_ERR_FRIEND_QUERY *error);
*/
// -----------------------
// TODO
// -----------------------








/*
 * ------------------------------------------------------------
 * ----------------- MessageV2 --------------------------------
 * ------------------------------------------------------------
 */
#ifdef TOX_MESSAGE_V2_ACTIVE

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1size(JNIEnv *env, jobject thiz, jlong text_length,
        jlong type, jlong alter_type)
{
    TRACE_LOGGER();
    uint32_t tox_msg_size = tox_messagev2_size((uint32_t)text_length, (uint32_t)type, (uint32_t)alter_type);
    return (jlong)tox_msg_size;
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1wrap(JNIEnv *env, jobject thiz,
        jlong text_length, jlong type,
        jlong alter_type,
        jobject message_text_buffer, jlong ts_sec,
        jlong ts_ms, jobject raw_message_buffer,
        jobject msgid_buffer)
{
    TRACE_LOGGER();
    if(message_text_buffer == NULL)
    {
        return -1;
    }

    if(raw_message_buffer == NULL)
    {
        return -2;
    }

    if(msgid_buffer == NULL)
    {
        return -3;
    }

    // dbg(0, "tox_messagev2_wrap:001");
    uint8_t *message_text_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, message_text_buffer);
    // dbg(0, "tox_messagev2_wrap:002");
    // long message_text_buffer_capacity = (*env)->GetDirectBufferCapacity(env, message_text_buffer);
    // dbg(0, "tox_messagev2_wrap:00");
    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // dbg(0, "tox_messagev2_wrap:003");
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);
    // dbg(0, "tox_messagev2_wrap:004");
    uint8_t *msgid_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, msgid_buffer);
    // dbg(0, "tox_messagev2_wrap:005");
    // long msgid_buffer_capacity = (*env)->GetDirectBufferCapacity(env, msgid_buffer);
    // dbg(0, "tox_messagev2_wrap:006");
    // dbg(0, "tox_messagev2_wrap:007");
    bool res = tox_messagev2_wrap((uint32_t)text_length, (uint32_t)type,
                                  (uint32_t)alter_type, message_text_buffer_c, (uint32_t)ts_sec,
                                  (uint16_t)ts_ms, raw_message_buffer_c, msgid_buffer_c);
    // dbg(0, "tox_messagev2_wrap:008");

    if(res == true)
    {
        return 0;
    }
    else
    {
        return 1;
    }
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1sync_1message_1pubkey(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer)
{
    TRACE_LOGGER();
    if(raw_message_buffer == NULL)
    {
        return (jstring)NULL;
    }

    jstring result = NULL;
    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    uint8_t public_key[TOX_PUBLIC_KEY_SIZE];
    bool res = tox_messagev2_get_sync_message_pubkey(raw_message_buffer_c, public_key);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char tox_pk_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(tox_pk_hex);
        toxpk_bin_to_hex(public_key, tox_pk_hex);
        tox_pk_hex[TOX_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, tox_pk_hex); // C style string to Java String
    }

    return result;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1sync_1message_1type(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer)
{
    TRACE_LOGGER();
    if(raw_message_buffer == NULL)
    {
        return (jlong)-1;
    }

    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    uint32_t result = tox_messagev2_get_sync_message_type(raw_message_buffer_c);

    if(result == UINT32_MAX)
    {
        return (jlong)-3;
    }
    else
    {
        return (jlong)result;
    }
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1message_1id(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer, jobject msgid_buffer)
{
    TRACE_LOGGER();
    if(raw_message_buffer == NULL)
    {
        return -1;
    }

    if(msgid_buffer == NULL)
    {
        return -2;
    }

    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);
    uint8_t *msgid_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, msgid_buffer);
    // long msgid_buffer_capacity = (*env)->GetDirectBufferCapacity(env, msgid_buffer);
    bool res = tox_messagev2_get_message_id(raw_message_buffer_c, msgid_buffer_c);

    if(res == true)
    {
        return 0;
    }
    else
    {
        return 1;
    }
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1ts_1sec(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer)
{
    TRACE_LOGGER();
    if(raw_message_buffer == NULL)
    {
        return -1;
    }

    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);
    uint32_t res = tox_messagev2_get_ts_sec(raw_message_buffer_c);
    return (jlong)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1ts_1ms(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer)
{
    TRACE_LOGGER();
    if(raw_message_buffer == NULL)
    {
        return -1;
    }

    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);
    uint16_t res = tox_messagev2_get_ts_ms(raw_message_buffer_c);
    return (jlong)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1messagev2_1get_1message_1text(JNIEnv *env, jobject thiz,
        jobject raw_message_buffer, jlong raw_message_len,
        jint is_alter_msg,
        jlong alter_type,
        jobject message_text_buffer)
{
    TRACE_LOGGER();
    if(message_text_buffer == NULL)
    {
        return -1;
    }

    if(raw_message_buffer == NULL)
    {
        return -2;
    }

    uint32_t text_length = 0;
    uint8_t *message_text_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, message_text_buffer);
    // long message_text_buffer_capacity = (*env)->GetDirectBufferCapacity(env, message_text_buffer);
    uint8_t *raw_message_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, raw_message_buffer);
    // long raw_message_buffer_capacity = (*env)->GetDirectBufferCapacity(env, raw_message_buffer);
    bool res = tox_messagev2_get_message_text(raw_message_buffer_c, (uint32_t)raw_message_len,
               (bool)is_alter_msg,
               (uint32_t)alter_type, message_text_buffer_c,
               &text_length);

    if(res == true)
    {
        return (long)text_length;
    }
    else
    {
        return -3;
    }
}


// bool tox_messagev2_get_message_alter_id(uint8_t *raw_message, uint8_t *alter_id);
// uint8_t tox_messagev2_get_alter_type(uint8_t *raw_message);


#endif
/*
 * ------------------------------------------------------------
 * ----------------- MessageV2 --------------------------------
 * ------------------------------------------------------------
 */




// ------------------- AV - Conference -------------------
// ------------------- AV - Conference -------------------
// ------------------- AV - Conference -------------------


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1join_1av_1groupchat(JNIEnv *env, jobject thiz, jlong friend_number,
        jobject cookie_buffer, jlong cookie_length)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    uint8_t *cookie_buffer_c = NULL;
    long capacity = 0;

    if(cookie_buffer == NULL)
    {
        return (jlong)-21;
    }

    cookie_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, cookie_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, cookie_buffer);

    int32_t res = toxav_join_av_groupchat(tox, (uint32_t)friend_number, cookie_buffer_c, (size_t)cookie_length,
                                        group_audio_callback_func, (void *)NULL);

    if (res != -1)
    {
        toxav_groupchat_disable_av(tox, (uint32_t)res);
    }

    return (jlong)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1add_1av_1groupchat(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    int32_t res = toxav_add_av_groupchat(tox, group_audio_callback_func, (void *)NULL);
    
    if (res != -1)
    {
        toxav_groupchat_disable_av(tox, (uint32_t)res);
    }
    
    return (jlong)res;
}


static void group_audio_callback_func(void *tox, uint32_t groupnumber, uint32_t peernumber,
                                      const int16_t *pcm, unsigned int samples, uint8_t channels, uint32_t
                                      sample_rate, void *userdata)
{
    // check first without locking
    if (global_group_audio_acitve_num == -1)
    {
        return;
    }

    if (!pcm)
    {
        return;
    }

    pthread_mutex_lock(&group_audio___mutex);
    // dbg(9, "group_audio_callback_func:START");

    if (global_group_audio_acitve_num != (long)groupnumber)
    {
        // dbg(9, "group_audio_callback_func:RET:01");
        pthread_mutex_unlock(&group_audio___mutex);
        return;
    }    
    // *** // dbg(9, "group_audio_callback_func:rate=%d samples=%d channels=%d peernumber=%d", (int)sample_rate, (int)samples, (int)channels, (int)peernumber);

    if ((channels == 1) && (sample_rate == 48000))
    {
        group_audio_add_buffer(peernumber, (int16_t *)pcm, samples);
        // dbg(9, "group_audio_callback_func:RET:02");
        pthread_mutex_unlock(&group_audio___mutex);
        return;
    }

    uint32_t sample_count_new = 0;

    // allowed input sample rates: 8000, 12000, 16000, 24000, 48000
    int16_t *new_pcm_buffer = upsample_to_48khz((int16_t *)pcm, (size_t)samples, (uint8_t)channels, (uint32_t)sample_rate, &sample_count_new);

    if (!new_pcm_buffer)
    {
        if ((channels == 1) && (sample_rate == 48000))
        {
            group_audio_add_buffer(peernumber, (int16_t *)pcm, samples);
            // dbg(9, "group_audio_callback_func:ADD:03");
        }
        else
        {
            // some error on upsampling, we skip this audio frame
        }
    }
    else
    {
        // use new_pcm_buffer with upsampled data
        group_audio_add_buffer(peernumber, new_pcm_buffer, sample_count_new);
        // dbg(9, "group_audio_callback_func:ADD:04");
        free(new_pcm_buffer);
    }

    // dbg(9, "group_audio_callback_func:END");
    pthread_mutex_unlock(&group_audio___mutex);
}

int process_incoming_videocall_audio_on_iterate(int delta_new, int want_ms_output, int channles, int sample_rate,
                                                int send_empty_buffer)
{
    pthread_mutex_lock(&group_audio___mutex);

    if (audio_buffer_pcm_2 == NULL)
    {
        // callback with sample_count == 0
        android_toxav_callback_audio_receive_frame_pts_cb(
            global_videocall_audio_acitve_num,
            0,
            global_videocall_audio_channels,
            global_videocall_audio_sample_rate,
            global_call_audio_last_pts);
    }

    if (audio_buffer_pcm_2 != NULL)
    {
        if (global_group_audio_peerbuffers_buffer)
        {
            const int want_sample_count = (int)(sample_rate * want_ms_output / 1000) * channles;

            uint32_t num_bufs_ready = videocall_audio_any_have_sample_count_in_buffer_count(want_sample_count);

            if (num_bufs_ready < 1)
            {
                if (send_empty_buffer == 1)
                {
                    // send empty buffer
                    memset((void *)audio_buffer_pcm_2, 0, (size_t)(want_sample_count * 2));

                    // dbg(9, "process_incoming_videocall_audio_on_iterate:send:empty:want_sample_count=%d sample_rate=%d want_ms_output=%d channles=%d",
                    //        want_sample_count,
                    //        sample_rate,
                    //        want_ms_output,
                    //        channles);

                    android_toxav_callback_audio_receive_frame_pts_cb(
                        global_videocall_audio_acitve_num,
                        (size_t)(want_sample_count / global_videocall_audio_channels),
                        global_videocall_audio_channels,
                        global_videocall_audio_sample_rate,
                        global_call_audio_last_pts);
                }
                pthread_mutex_unlock(&group_audio___mutex);
                return -1;
            }


            int16_t *temp_buf = global___audio_group_temp_buf; // (int16_t *)calloc(1, buf_size * 2);
            // int16_t *temp_buf = (int16_t *)calloc(1, want_sample_count * 2);

            //dbg(9, "process_incoming_videocall_audio_on_iterate:want_sample_count=%d sample_rate=%d want_ms_output=%d channles=%d",
            //        want_sample_count,
            //        sample_rate,
            //        want_ms_output,
            //        channles);

            if (temp_buf)
            {
                videocall_audio_read_buffer(want_sample_count, temp_buf);
                memcpy((void *)audio_buffer_pcm_2, (void *)temp_buf, (size_t)(want_sample_count * 2));

                // ------------ change PCM volume here ------------
                if (want_sample_count > 0)
                {
                    if(audio_play_volume_percent_c < 100)
                    {
                        if(audio_play_volume_percent_c == 0)
                        {
                            change_audio_volume_pcm_null((int16_t *)audio_buffer_pcm_2, (size_t)(want_sample_count * 2));
                        }
                        else
                        {
                            change_audio_volume_pcm((int16_t *)audio_buffer_pcm_2, (size_t)(want_sample_count));
                        }
                    }
                }

                // ------------ change PCM volume here ------------

                android_toxav_callback_audio_receive_frame_pts_cb(
                    global_videocall_audio_acitve_num,
                    (size_t)(want_sample_count / global_videocall_audio_channels),
                    global_videocall_audio_channels,
                    global_videocall_audio_sample_rate,
                    global_call_audio_last_pts);

                // free(temp_buf);
            }
        }
    }

    pthread_mutex_unlock(&group_audio___mutex);

    return 0;
}

int process_incoming_group_audio_on_iterate(int delta_new, int want_ms_output)
{
    int64_t start_time = current_time_monotonic_default();

    pthread_mutex_lock(&group_audio___mutex);

    if (global_group_audio_acitve_num == -1)
    {
        pthread_mutex_unlock(&group_audio___mutex);
        return (int32_t)(current_time_monotonic_default() - start_time);
    }

    int16_t *pcm_mixed = NULL;

    const int want_sample_count_40ms = (int)(48000*want_ms_output/1000);
    int j = 1;
    int loops = 1;

    if (audio_buffer_pcm_2 == NULL)
    {
        pthread_mutex_unlock(&group_audio___mutex);

        JNIEnv *jnienv2;
        jnienv2 = jni_getenv();
        (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                 android_toxav_callback_group_audio_receive_frame_cb_method,
                                 (jlong)(unsigned long long)global_group_audio_acitve_num,
                                 (jlong)(unsigned long long)0,
                                 (jlong)0, (jint)1,
                                 (jlong)48000
                                );

        pthread_mutex_lock(&group_audio___mutex);

    }

    for(j=0;j < loops;j++)
    {
        if (audio_buffer_pcm_2 != NULL)
        {
            pcm_mixed = group_audio_get_mixed_output_buffer(want_sample_count_40ms);

            if (pcm_mixed)
            {
                // memset((void *)audio_buffer_pcm_2, 0,(size_t)audio_buffer_pcm_2_size);
                memcpy((void *)audio_buffer_pcm_2, (void *)pcm_mixed, (size_t)(want_sample_count_40ms * 2));

                pthread_mutex_unlock(&group_audio___mutex);

                JNIEnv *jnienv2;
                jnienv2 = jni_getenv();
                (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                         android_toxav_callback_group_audio_receive_frame_cb_method,
                                         (jlong)(unsigned long long)global_group_audio_acitve_num,
                                         (jlong)(unsigned long long)0,
                                         (jlong)want_sample_count_40ms, (jint)1,
                                         (jlong)48000
                                        );
                pthread_mutex_lock(&group_audio___mutex);
            }
            else
            {
                // send empty buffer
                memset((void *)audio_buffer_pcm_2, 0,(size_t)audio_buffer_pcm_2_size);

                pthread_mutex_unlock(&group_audio___mutex);

                // dbg(9, "process_incoming_group_audio_on_iterate:send_empty_buffer");


                JNIEnv *jnienv2;
                jnienv2 = jni_getenv();
                (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                         android_toxav_callback_group_audio_receive_frame_cb_method,
                                         (jlong)(unsigned long long)global_group_audio_acitve_num,
                                         (jlong)(unsigned long long)0,
                                         (jlong)want_sample_count_40ms, (jint)1,
                                         (jlong)48000
                                        );
                pthread_mutex_lock(&group_audio___mutex);
            }
        }
        else
        {
            // audio_buffer_pcm_2 still NULL, there must be some problem
        }
    }

    pthread_mutex_unlock(&group_audio___mutex);

    return (int32_t)(current_time_monotonic_default() - start_time);
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1groupchat_1enable_1av(JNIEnv *env, jobject thiz, jlong conference_number)
{
    TRACE_LOGGER();
    pthread_mutex_lock(&group_audio___mutex);
    // dbg(9, "toxav_1groupchat_1enable_1av:START");

    global_group_audio_acitve_num = -1;
    global_group_audio_peerbuffers = 0;
    group_audio_free_peer_buffer();
    // -------------------
    global_group_audio_last_process_incoming = 0;
    group_audio_alloc_peer_buffer(conference_number);
    global_group_audio_acitve_num = conference_number;

    // dbg(9, "toxav_1groupchat_1enable_1av:END");
    pthread_mutex_unlock(&group_audio___mutex);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    int32_t res = toxav_groupchat_enable_av(tox, (uint32_t)conference_number, group_audio_callback_func, (void *)NULL);
    return (jlong)res;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1groupchat_1disable_1av(JNIEnv *env, jobject thiz, jlong conference_number)
{
    TRACE_LOGGER();
    pthread_mutex_lock(&group_audio___mutex);
    dbg(9, "toxav_1groupchat_1disable_1av:START");

    global_group_audio_acitve_num = -1;
    global_group_audio_last_process_incoming = 0;
    global_group_audio_peerbuffers = 0;
    group_audio_free_peer_buffer();

    dbg(9, "toxav_1groupchat_1disable_1av:END");
    pthread_mutex_unlock(&group_audio___mutex);

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        dbg(9, "toxav_1groupchat_1disable_1av:RET:01");
        return (jlong)-2;
    }

    int32_t res = toxav_groupchat_disable_av(tox, (uint32_t)conference_number);
    dbg(9, "toxav_1groupchat_1disable_1av:099:res=%d gnum=%d", res, conference_number);
    return (jlong)res;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1groupchat_1av_1enabled(JNIEnv *env, jobject thiz, jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    bool res = toxav_groupchat_av_enabled(tox, (uint32_t)conference_number);

    if (res == false)
    {
        return (jint)-1;
    }
    else
    {
        return (jint)0;
    }
}


/* Send audio to the group chat.
 *
 * return 0 on success.
 * return -1 on failure.
 *
 * Note that total size of pcm in bytes is equal to `(samples * channels * sizeof(int16_t))`.
 *
 * Valid number of samples are `((sample rate) * (audio length) / 1000)` (Valid values for audio length: 2.5, 5, 10, 20, 40 or 60 ms)
 * Valid number of channels are 1 or 2.
 * Valid sample rates are 8000, 12000, 16000, 24000, or 48000.
 *
 * Recommended values are: samples = 960, channels = 1, sample_rate = 48000
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1group_1send_1audio(JNIEnv *env, jobject thiz,
        jlong groupnumber, jlong sample_count, jint channels, jlong sampling_rate)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-2;
    }

    if(audio_buffer_pcm_1)
    {
        int16_t *pcm = (int16_t *)audio_buffer_pcm_1;
        int res = toxav_group_send_audio(tox, (uint32_t)groupnumber, pcm, (size_t)sample_count,
                                          (uint8_t)channels, (uint32_t)sampling_rate);

        if (res == 0)
        {
            return (jint)0;
        }
        else
        {
            return (jint)-1;
        }

    }

    return (jint)-4;
}


// ------------------- AV - Conference -------------------
// ------------------- AV - Conference -------------------
// ------------------- AV - Conference -------------------








// ------------------- Conference -------------------
// ------------------- Conference -------------------
// ------------------- Conference -------------------


/**
 * This function deletes a conference.
 *
 * @param conference_number The conference number of the conference to be deleted.
 *
 * @return true on success.
 */
// !! this actually means -> leave conference !!
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1delete(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-1;
    }
    TOX_ERR_CONFERENCE_DELETE error;
    bool res = tox_conference_delete(tox, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_DELETE_OK)
    {
        dbg(0, "tox_conference_delete:ERROR=%d", (int)error);
        return (jint)-1;
    }

    return (jint)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1join(JNIEnv *env, jobject thiz, jlong friend_number,
        jobject cookie_buffer, jlong cookie_length)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    uint8_t *cookie_buffer_c = NULL;
    long capacity = 0;

    if(cookie_buffer == NULL)
    {
        return -21;
    }

    cookie_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, cookie_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, cookie_buffer);
    // dbg(0, "tox_conference_join:cookie length=%d", (int)capacity);
    // dbg(0, "tox_conference_join:cookie start byte=%d", (int)cookie_buffer_c[0]);
    // dbg(0, "tox_conference_join:cookie end byte=%d", (int)cookie_buffer_c[cookie_length - 1]);
    TOX_ERR_CONFERENCE_JOIN error;
    uint32_t res = tox_conference_join(tox, (uint32_t)friend_number, cookie_buffer_c, (size_t)cookie_length, &error);

    if(error != TOX_ERR_CONFERENCE_JOIN_OK)
    {
        if(error == TOX_ERR_CONFERENCE_JOIN_INVALID_LENGTH)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_INVALID_LENGTH");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_JOIN_WRONG_TYPE)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_WRONG_TYPE");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_JOIN_FRIEND_NOT_FOUND)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_FRIEND_NOT_FOUND");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_CONFERENCE_JOIN_DUPLICATE)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_DUPLICATE");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_CONFERENCE_JOIN_INIT_FAIL)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_INIT_FAIL");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_CONFERENCE_JOIN_FAIL_SEND)
        {
            dbg(0, "tox_conference_join:TOX_ERR_CONFERENCE_JOIN_FAIL_SEND");
            return (jlong)-6;
        }
        else
        {
            dbg(0, "tox_conference_join:*OTHER ERROR*");
            return (jlong)-99;
        }
    }

    return (jlong)res;
}





/**
 * Send a text chat message to the conference.
 *
 * This function creates a conference message packet and pushes it into the send
 * queue.
 *
 * The message length may not exceed TOX_MAX_MESSAGE_LENGTH. Larger messages
 * must be split by the client and sent as separate messages. Other clients can
 * then reassemble the fragments.
 *
 * @param conference_number The conference number of the conference the message is intended for.
 * @param type Message type (normal, action, ...).
 * @param message A non-NULL pointer to the first element of a byte array
 *   containing the message text.
 * @param length Length of the message to be sent.
 *
 * @return true on success.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1send_1message(JNIEnv *env, jobject thiz,
        jlong conference_number, jint type, jobject message)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)message);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)message, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_CONFERENCE_SEND_MESSAGE error;
    bool res = tox_conference_send_message(tox, (uint32_t)conference_number, (int)type, (uint8_t *)pBytes,
                                           (size_t)plength, &error);
    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

#else

    const char *message_str = NULL;
    // TODO: UTF-8
    message_str = (*env)->GetStringUTFChars(env, message, NULL);
    TOX_ERR_CONFERENCE_SEND_MESSAGE error;
    bool res = tox_conference_send_message(tox, (uint32_t)conference_number, (int)type, (uint8_t *)message_str,
                                           (size_t)strlen(message_str), &error);
    (*env)->ReleaseStringUTFChars(env, message, message_str);

#endif

    if(res == false)
    {
        if(error == TOX_ERR_CONFERENCE_SEND_MESSAGE_CONFERENCE_NOT_FOUND)
        {
            dbg(9, "tox_conference_send_message:ERROR:TOX_ERR_CONFERENCE_SEND_MESSAGE_CONFERENCE_NOT_FOUND");
            return (jint)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_SEND_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_conference_send_message:ERROR:TOX_ERR_CONFERENCE_SEND_MESSAGE_TOO_LONG");
            return (jint)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_SEND_MESSAGE_NO_CONNECTION)
        {
            dbg(9, "tox_conference_send_message:ERROR:TOX_ERR_CONFERENCE_SEND_MESSAGE_NO_CONNECTION");
            return (jint)-3;
        }
        else if(error == TOX_ERR_CONFERENCE_SEND_MESSAGE_FAIL_SEND)
        {
            dbg(9, "tox_conference_send_message:ERROR:TOX_ERR_CONFERENCE_SEND_MESSAGE_FAIL_SEND");
            return (jint)-4;
        }
        else
        {
            dbg(9, "tox_conference_send_message:ERROR:%d", (int)error);
            return (jint)-99;
        }
    }
    else
    {
        return (jint)res;
    }
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1set_1title(JNIEnv *env, jobject thiz,
        jlong conference_number, jobject title)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)title);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)title, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    TOX_ERR_CONFERENCE_TITLE error;
    bool res = tox_conference_set_title(tox, (uint32_t)conference_number, (uint8_t *)pBytes,
                                           (size_t)plength, &error);
    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

#else

    const char *title_str = NULL;
    // TODO: UTF-8
    title_str = (*env)->GetStringUTFChars(env, title, NULL);
    TOX_ERR_CONFERENCE_TITLE error;
    bool res = tox_conference_set_title(tox, (uint32_t)conference_number, (uint8_t *)title_str,
                                           (size_t)strlen(title_str), &error);
    (*env)->ReleaseStringUTFChars(env, title, title_str);

#endif

    if(res == false)
    {
        if(error == TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND)
        {
            dbg(9, "tox_conference_set_title:ERROR:TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND");
            return (jint)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_TITLE_INVALID_LENGTH)
        {
            dbg(9, "tox_conference_set_title:ERROR:TOX_ERR_CONFERENCE_TITLE_INVALID_LENGTH");
            return (jint)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_TITLE_FAIL_SEND)
        {
            dbg(9, "tox_conference_set_title:ERROR:TOX_ERR_CONFERENCE_TITLE_FAIL_SEND");
            return (jint)-3;
        }
        else
        {
            dbg(9, "tox_conference_set_title:ERROR:%d", (int)error);
            return (jint)-99;
        }
    }
    else
    {
        return (jint)res;
    }
}

/**
 * Returns the type of conference (TOX_CONFERENCE_TYPE) that conference_number is. Return value is
 * unspecified on failure.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1type(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-2;
    }

    TOX_ERR_CONFERENCE_GET_TYPE error;
    TOX_CONFERENCE_TYPE type = tox_conference_get_type(tox, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_GET_TYPE_OK)
    {
        dbg(0, "tox_conference_get_type:ERROR=%d", (int)error);
        return (jint)-1;
    }

    return (jint)type;
}



JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    jstring result;
    uint8_t public_key[TOX_PUBLIC_KEY_SIZE];
    TOX_ERR_CONFERENCE_PEER_QUERY error;
    bool res = tox_conference_peer_get_public_key(tox, (uint32_t)conference_number, (uint32_t)peer_number,
               public_key, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char tox_pk_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(tox_pk_hex);
        toxpk_bin_to_hex(public_key, tox_pk_hex);
        tox_pk_hex[TOX_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, tox_pk_hex); // C style string to Java String
    }

    return result;
}

/**
 * Return the number of peers in the conference. Return value is unspecified on failure.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1count(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_PEER_QUERY error;
    uint32_t res = tox_conference_peer_count(tox, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        if(error == TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND)
        {
            dbg(0, "tox_conference_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION)
        {
            dbg(0, "tox_conference_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    return (jlong)res;
}

/**
 * Return the number of offline peers in the conference. Return value is unspecified on failure.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1count(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_PEER_QUERY error;
    uint32_t res = tox_conference_offline_peer_count(tox, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        if(error == TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION)
        {
            dbg(0, "tox_conference_offline_peer_count:TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    return (jlong)res;
}


/**
 * Return the length of the peer's name. Return value is unspecified on failure.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1get_1name_1size(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_PEER_QUERY error;
    size_t res = tox_conference_peer_get_name_size(tox, (uint32_t)conference_number, (uint32_t)peer_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        if(error == TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND)
        {
            dbg(0, "tox_conference_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION)
        {
            dbg(0, "tox_conference_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    return (jlong)(unsigned long long)res;
}


/**
 * Copy the name of peer_number who is in conference_number to name.
 * name must be at least TOX_MAX_NAME_LENGTH long.
 *
 * @return true on success.
 */
JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1get_1name(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_friend_get_name; a copy toxcore fails is "-1", as
    // before.
    uint8_t name[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_CONFERENCE_PEER_NAME, tox, (uint32_t)conference_number,
                                      (uint32_t)peer_number, name, sizeof(name));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)name, (size_t)length);
    return js1;
}

/**
 * Return true if passed peer_number corresponds to our own.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1peer_1number_1is_1ours(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-1;
    }
    TOX_ERR_CONFERENCE_PEER_QUERY error;
    bool res = tox_conference_peer_number_is_ours(tox, (uint32_t)conference_number, (uint32_t)peer_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        // dbg(0, "tox_conference_peer_number_is_ours:ERROR=%d", (int)error);
        return (jint)-1;
    }

    return (jint)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1name_1size(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong offline_peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_PEER_QUERY error;
    size_t res = tox_conference_offline_peer_get_name_size(tox, (uint32_t)conference_number, (uint32_t)offline_peer_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        if(error == TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION)
        {
            dbg(0, "tox_conference_offline_peer_get_name_size:TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    return (jlong)(unsigned long long)res;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1name(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong offline_peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_conference_peer_get_name.
    uint8_t name[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_CONFERENCE_OFFLINE_PEER_NAME, tox, (uint32_t)conference_number,
                                      (uint32_t)offline_peer_number, name, sizeof(name));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)name, (size_t)length);
    return js1;
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong offline_peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    jstring result;
    uint8_t public_key[TOX_PUBLIC_KEY_SIZE];
    TOX_ERR_CONFERENCE_PEER_QUERY error;
    bool res = tox_conference_offline_peer_get_public_key(tox, (uint32_t)conference_number, (uint32_t)offline_peer_number,
               public_key, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char tox_pk_hex[TOX_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(tox_pk_hex);
        toxpk_bin_to_hex(public_key, tox_pk_hex);
        tox_pk_hex[TOX_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, tox_pk_hex); // C style string to Java String
    }

    return result;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1offline_1peer_1get_1last_1active(JNIEnv *env, jobject thiz,
        jlong conference_number, jlong offline_peer_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_PEER_QUERY error;
    uint64_t res = tox_conference_offline_peer_get_last_active(tox, (uint32_t)conference_number, (uint32_t)offline_peer_number, &error);

    if(error != TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        if(error == TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_get_last_active:TOX_ERR_CONFERENCE_PEER_QUERY_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND)
        {
            dbg(0, "tox_conference_offline_peer_get_last_active:TOX_ERR_CONFERENCE_PEER_QUERY_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION)
        {
            dbg(0, "tox_conference_offline_peer_get_last_active:TOX_ERR_CONFERENCE_PEER_QUERY_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    if (res == UINT64_MAX)
    {
        return (jlong)-98;
    }

    return (jlong)(unsigned long long)res;
}

/**
 * Return the length of the conference title. Return value is unspecified on failure.
 *
 * The return value is equal to the `length` argument received by the last
 * `conference_title` callback.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1title_1size(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    TOX_ERR_CONFERENCE_TITLE error;
    size_t res = tox_conference_get_title_size(tox, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_TITLE_OK)
    {
        if(error == TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_get_title_size:TOX_ERR_CONFERENCE_TITLE_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_TITLE_INVALID_LENGTH)
        {
            dbg(0, "tox_conference_get_title_size:TOX_ERR_CONFERENCE_TITLE_INVALID_LENGTH");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_TITLE_FAIL_SEND)
        {
            dbg(0, "tox_conference_get_title_size:TOX_ERR_CONFERENCE_TITLE_FAIL_SEND");
            return (jlong)-3;
        }
        else
        {
            return (jlong)-99;
        }
    }

    return (jlong)(unsigned long long)res;
}


/**
 * Write the title designated by the given conference number to a byte array.
 *
 * Call tox_conference_get_title_size to determine the allocation size for the `title` parameter.
 *
 * The data written to `title` is equal to the data received by the last
 * `conference_title` callback.
 *
 * @param title A valid memory region large enough to store the title.
 *   If this parameter is NULL, this function has no effect.
 *
 * @return true on success.
 */
JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1title(JNIEnv *env, jobject thiz,
        jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_conference_peer_get_name; toxcore keeps a title
    // as long as a name.
    uint8_t title[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_CONFERENCE_TITLE, tox, (uint32_t)conference_number, 0, title,
                                      sizeof(title));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)title, (size_t)length);
    return js1;
}

/**
 * Return the number of conferences in the Tox instance.
 * This should be used to determine how much memory to allocate for `tox_conference_get_chatlist`.
 */

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1chatlist_1size(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    size_t res = tox_conference_get_chatlist_size(tox);
    // dbg(9, "tox_conference_get_chatlist_size=%d", (int)res);
    return (jlong)(unsigned long long)res;
}

/**
 * Copy a list of valid conference numbers into the array chatlist. Determine how much space
 * to allocate for the array with the `tox_conference_get_chatlist_size` function.
 */

JNIEXPORT jlongArray JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1chatlist(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 63): counted and written by one call of toxcore's (tox_reads.h).
    uint32_t numconferences = 0;
    uint32_t *conferences_list = tox_list_read(&TOX_LIST_CONFERENCES, tox, 0, &numconferences);
    if (conferences_list == NULL)
    {
        return NULL;
    }
    jlongArray result = tox_list_to_java(env, conferences_list, numconferences);
    free(conferences_list);
    return result;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1get_1id(JNIEnv *env, jobject thiz,
        jlong conference_number, jobject cookie_buffer)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    uint8_t *cookie_buffer_c = NULL;
    long capacity = 0;

    if(cookie_buffer == NULL)
    {
        return -21;
    }

    cookie_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, cookie_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, cookie_buffer);
    bool res = tox_conference_get_id(tox, (uint32_t)conference_number, (uint8_t *)cookie_buffer_c);

    if(res == true)
    {
        return (jint)0;
    }
    else
    {
        return (jint)-1;
    }
}



/**
 * Creates a new conference.
 *
 * This function creates a new text conference.
 *
 * @return conference number on success, or an unspecified value on failure.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1new(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    TOX_ERR_CONFERENCE_NEW error;
    uint32_t res = tox_conference_new(tox, &error);

    if(error != TOX_ERR_CONFERENCE_NEW_OK)
    {
        if(error == TOX_ERR_CONFERENCE_NEW_INIT)
        {
            dbg(0, "tox_conference_new:TOX_ERR_CONFERENCE_NEW_INIT");
            return (jint)-1;
        }
        else
        {
            return (jint)-99;
        }
    }

    return (jint)res;
}


/**
 * Invites a friend to a conference.
 *
 * We must be connected to the conference, meaning that the conference has not
 * been deleted, and either we created the conference with the tox_conference_new function,
 * or a `conference_connected` event has occurred for the conference.
 *
 * @param friend_number The friend number of the friend we want to invite.
 * @param conference_number The conference number of the conference we want to invite the friend to.
 *
 * @return true on success.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1conference_1invite(JNIEnv *env, jobject thiz,
        jlong friend_number, jlong conference_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jint)-99;
    }
    TOX_ERR_CONFERENCE_INVITE error;
    bool res = tox_conference_invite(tox, (uint32_t)friend_number, (uint32_t)conference_number, &error);

    if(error != TOX_ERR_CONFERENCE_INVITE_OK)
    {
        if(error == TOX_ERR_CONFERENCE_INVITE_CONFERENCE_NOT_FOUND)
        {
            dbg(0, "tox_conference_invite:TOX_ERR_CONFERENCE_INVITE_CONFERENCE_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_CONFERENCE_INVITE_FAIL_SEND)
        {
            dbg(0, "tox_conference_invite:TOX_ERR_CONFERENCE_INVITE_FAIL_SEND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_CONFERENCE_INVITE_NO_CONNECTION)
        {
            dbg(0, "tox_conference_invite:TOX_ERR_CONFERENCE_INVITE_NO_CONNECTION");
            return (jlong)-3;
        }
        else
        {
            return (jint)-99;
        }
    }

    return (jint)res;
}

// ------------------- Conference -------------------
// ------------------- Conference -------------------
// ------------------- Conference -------------------


// ------------------- new Groups -------------------
// ------------------- new Groups -------------------
// ------------------- new Groups -------------------


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1peer_1id(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    Tox_Err_Group_Self_Query error;
    uint32_t own_peer_id = tox_group_self_get_peer_id(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_SELF_QUERY_OK)
    {
        return (jlong)(-(error));
    }
    else
    {
        return (jlong)own_peer_id;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1leave(JNIEnv *env, jobject thiz,
        jlong group_number, jstring part_message)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    // TODO: acutally use 'part_message'
    Tox_Err_Group_Leave error;
    bool res = tox_group_leave(tox, (uint32_t)group_number, NULL, 0, &error);

    if(res == false)
    {
        return (jint)-1;
    }
    else
    {
        return (jint)0;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1disconnect(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Disconnect error;
    bool res = tox_group_disconnect(tox, (uint32_t)group_number, &error);

    if(res == false)
    {
        return (jint)-1;
    }
    else
    {
        return (jint)0;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1set_1name(JNIEnv *env, jobject thiz,
        jlong group_number, jstring name)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Self_Name_Set error;
    bool res = false;

    const jclass stringClass = (*env)->GetObjectClass(env, name);
    if (stringClass == NULL)
    {
        return (jint)-21;
    }

    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");
    if (getBytes == NULL)
    {
        return (jint)-21;
    }

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    if (charsetName == NULL)
    {
        return (jint)-21;
    }

    const jbyteArray stringJbytes = (jbyteArray)(*env)->CallObjectMethod(env, name, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    if (stringJbytes == NULL)
    {
        return (jint)-21;
    }

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte *pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);
    if (pBytes == NULL)
    {
        (*env)->DeleteLocalRef(env, stringJbytes);
        return (jint)-21;
    }

    res = tox_group_self_set_name(tox,
            (uint32_t)group_number,
            (uint8_t *)pBytes, (size_t)plength,
            &error);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

    if(error != TOX_ERR_GROUP_SELF_NAME_SET_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1name(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_conference_peer_get_name; toxcore keeps a
    // nick as long as a name (MAX_GC_NICK_SIZE).
    uint8_t name[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_GROUP_SELF_NAME, tox, (uint32_t)group_number, 0, name,
                                      sizeof(name));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return (jstring)NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)name, (size_t)length);
    return js1;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else
    jstring result;

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    uint8_t key_bin[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    CLEAR(key_bin);
    Tox_Err_Group_Self_Query error;
    bool res = tox_group_self_get_public_key(tox, (uint32_t)group_number, key_bin, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(key_hex);
        toxgppk_bin_to_hex(key_bin, key_hex);
        key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, key_hex); // C style string to Java String
    }

    return result;
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1join(JNIEnv *env, jobject thiz,
        jobject chat_id_buffer, jlong chat_id_length, jobject my_peer_name, jobject password)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }
    uint8_t *chat_id_buffer_c = NULL;
    long capacity = 0;

    if(chat_id_buffer == NULL)
    {
        return (jlong)-21;
    }

    if(my_peer_name == NULL)
    {
        return (jlong)-22;
    }

    chat_id_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, chat_id_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, chat_id_buffer);

    if (capacity != TOX_GROUP_CHAT_ID_SIZE)
    {
        return (jlong)-23;
    }

    Tox_Err_Group_Join error;
    uint32_t res = 0;

    // KHANDAQ (docs/NAMES.md §3.4): the name goes out as standard UTF-8, as tox_self_set_name sends it, and the
    // 128-byte limit is checked on those bytes. GetStringUTFChars promises only modified UTF-8 (a character outside
    // the BMP as 6 bytes of CESU-8, two U+FFFD to every peer); Android 13's runtime gave the standard bytes.
    JavaUtf8Bytes my_peer_name_utf8 = {0};
    if (jni_get_java_utf8_bytes(env, (jstring)my_peer_name, &my_peer_name_utf8) != 0)
    {
        return (jlong)-22;
    }

    // KHANDAQ (batch 0.2.111): the password as the UTF-8 bytes Java made (jni_get_java_bytes), null for none.
    JavaBytes password_bytes;
    if (jni_get_java_bytes(env, (jbyteArray)password, &password_bytes) != 0)
    {
        jni_release_java_utf8_bytes(env, &my_peer_name_utf8);
        return (jlong)-99;
    }

    res = tox_group_join(tox,
                         chat_id_buffer_c,
                         (uint8_t *)my_peer_name_utf8.bytes, (size_t)my_peer_name_utf8.length,
                         password_bytes.bytes, password_bytes.length,
                         &error);

    jni_release_java_utf8_bytes(env, &my_peer_name_utf8);
    jni_release_java_bytes(&password_bytes);


    if(error != TOX_ERR_GROUP_JOIN_OK)
    {
        if(error == TOX_ERR_GROUP_JOIN_INIT)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_INIT");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_GROUP_JOIN_BAD_CHAT_ID)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_BAD_CHAT_ID");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_GROUP_JOIN_EMPTY)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_EMPTY");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_GROUP_JOIN_TOO_LONG)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_TOO_LONG");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_GROUP_JOIN_PASSWORD)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_PASSWORD");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_GROUP_JOIN_CORE)
        {
            dbg(0, "tox_group_join:TOX_ERR_GROUP_JOIN_CORE");
            return (jlong)-6;
        }
        else
        {
            dbg(0, "tox_group_join:*OTHER ERROR*");
            return (jlong)-99;
        }
    }

    return (jlong)res;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1savedpeer_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong group_number, jlong slot_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else
    jstring result;

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    uint8_t key_bin[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    CLEAR(key_bin);
    Tox_Err_Group_Peer_Query error;
    bool res = tox_group_savedpeer_get_public_key(tox, (uint32_t)group_number, (uint32_t)slot_number, key_bin, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(key_hex);
        toxgppk_bin_to_hex(key_bin, key_hex);
        key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, key_hex); // C style string to Java String
    }

    return result;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1public_1key(JNIEnv *env, jobject thiz,
        jlong group_number, jlong peer_id)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else
    jstring result;

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    uint8_t key_bin[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    CLEAR(key_bin);
    Tox_Err_Group_Peer_Query error;
    bool res = tox_group_peer_get_public_key(tox, (uint32_t)group_number, (uint32_t)peer_id, key_bin, &error);

    if(res == false)
    {
        result = (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    else
    {
        char key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE*2 + 1];
        CLEAR(key_hex);
        toxgppk_bin_to_hex(key_bin, key_hex);
        key_hex[TOX_GROUP_PEER_PUBLIC_KEY_SIZE * 2] = '\0'; // fix to correct size of public key
        result = (*env)->NewStringUTF(env, key_hex); // C style string to Java String
    }

    return result;
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1by_1public_1key(JNIEnv *env, jobject thiz,
        jlong group_number, jobject public_key_str)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-1;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-1;
    }

    unsigned char public_key_bin[TOX_PUBLIC_KEY_SIZE];
    char *public_key_str2 = NULL;
    const char *s = NULL;

    if(public_key_str == NULL)
    {
        return (jlong)-1;
    }

    s = (*env)->GetStringUTFChars(env, public_key_str, NULL);

    if(s == NULL)
    {
        (*env)->ReleaseStringUTFChars(env, public_key_str, s);
        return (jlong)-1;
    }

    public_key_str2 = strdup(s);
    (*env)->ReleaseStringUTFChars(env, public_key_str, s);
    toxpk_hex_to_bin(public_key_bin, public_key_str2);
    Tox_Err_Group_Peer_Query error;
    uint32_t peernum = tox_group_peer_by_public_key(tox, (uint32_t)group_number, (uint8_t *)public_key_bin, &error);

    if(public_key_str2)
    {
        free(public_key_str2);
    }

    if(error != TOX_ERR_GROUP_PEER_QUERY_OK)
    {
        return (jlong)-1;
    }
    else
    {
        return (jlong)peernum;
    }
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1name(JNIEnv *env, jobject thiz,
        jlong group_number, jlong peer_id)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_group_self_get_name.
    uint8_t title[TOX_MAX_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_GROUP_PEER_NAME, tox, (uint32_t)group_number, (uint32_t)peer_id,
                                      title, sizeof(title));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return (jstring)NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)title, (size_t)length);
    return js1;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1name(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_conference_peer_get_name.
    uint8_t title[TOX_GROUP_MAX_GROUP_NAME_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_GROUP_NAME, tox, (uint32_t)group_number, 0, title,
                                      sizeof(title));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return (jstring)NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)title, (size_t)length);
    return js1;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1topic(JNIEnv *env, jobject thiz,
        jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jstring)NULL;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jstring)NULL;
    }

    // KHANDAQ (task 48, docs/NETWORK.md rule 62): as tox_conference_peer_get_name.
    uint8_t title[TOX_GROUP_MAX_TOPIC_LENGTH];
    const long length = tox_text_read(&TOX_TEXT_GROUP_TOPIC, tox, (uint32_t)group_number, 0, title,
                                      sizeof(title));

    if (length == TOX_TEXT_NO_COPY)
    {
        return (*env)->NewStringUTF(env, "-1"); // C style string to Java String
    }
    if (length < 0)
    {
        return (jstring)NULL;
    }
    jstring js1 = c_safe_string_from_java((char *)title, (size_t)length);
    return js1;
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1set_1topic(JNIEnv *env, jobject thiz,
        jlong group_number, jstring topic)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if(topic == NULL)
    {
        return (jint)-21;
    }

    Tox_Err_Group_Topic_Set error;
    bool res = false;

    // Always standard UTF-8 bytes, from String.getBytes: GetStringUTFChars promises only modified UTF-8
    // (a character outside the BMP as 6 bytes of CESU-8).
    const jclass stringClass = (*env)->GetObjectClass(env, topic);
    if (stringClass == NULL)
    {
        return (jint)-21;
    }

    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");
    if (getBytes == NULL)
    {
        return (jint)-21;
    }

    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");
    if (charsetName == NULL)
    {
        return (jint)-21;
    }

    const jbyteArray stringJbytes = (jbyteArray)(*env)->CallObjectMethod(env, topic, getBytes, charsetName);
    (*env)->DeleteLocalRef(env, charsetName);

    if (stringJbytes == NULL)
    {
        return (jint)-21;
    }

    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    if (plength > 512)
    {
        (*env)->DeleteLocalRef(env, stringJbytes);
        return (jint)-2;
    }

    jbyte *pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);
    if (pBytes == NULL)
    {
        (*env)->DeleteLocalRef(env, stringJbytes);
        return (jint)-21;
    }

    res = tox_group_set_topic(tox,
            (uint32_t)group_number,
            (uint8_t *)pBytes, (size_t)plength,
            &error);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);

    if(error != TOX_ERR_GROUP_TOPIC_SET_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)(res ? 1 : 0);
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1mod_1kick_1peer(JNIEnv *env, jobject thiz, jlong group_number,
            jlong peer_id)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Mod_Kick_Peer error;
    uint32_t res = tox_group_mod_kick_peer(tox, (uint32_t)group_number, (uint32_t)peer_id, &error);

    if (error != TOX_ERR_GROUP_MOD_KICK_PEER_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1mod_1set_1role(JNIEnv *env, jobject thiz, jlong group_number,
            jlong peer_id, jint role)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Mod_Set_Role error;
    uint32_t res = tox_group_mod_set_role(tox, (uint32_t)group_number, (uint32_t)peer_id, (Tox_Group_Role)role, &error);

    if (error != TOX_ERR_GROUP_MOD_SET_ROLE_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peer_1limit(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_State_Queries error;
    uint16_t res = tox_group_get_peer_limit(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1voice_1state(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_State_Queries error;
    uint16_t res = tox_group_get_voice_state(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1founder_1set_1voice_1state(JNIEnv *env, jobject thiz, jlong group_number, jint voice_state)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Founder_Set_Voice_State error;
    bool res = tox_group_founder_set_voice_state(tox, (uint32_t)group_number, (Tox_Group_Voice_State)voice_state, &error);

    if (error != TOX_ERR_GROUP_FOUNDER_SET_VOICE_STATE_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1founder_1set_1peer_1limit(JNIEnv *env, jobject thiz, jlong group_number,
            jint max_peers)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if ((max_peers > UINT16_MAX) || (max_peers < 1))
    {
        return (jint)-98;
    }

    Tox_Err_Group_Founder_Set_Peer_Limit error;
    bool res = tox_group_founder_set_peer_limit(tox, (uint32_t)group_number, (uint16_t)max_peers, &error);

    if (error != TOX_ERR_GROUP_FOUNDER_SET_PEER_LIMIT_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1founder_1set_1password(JNIEnv *env, jobject thiz, jlong group_number,
        jbyteArray password)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Founder_Set_Password error;
    bool res = false;

    // KHANDAQ (batch 0.2.111): the password as the UTF-8 bytes Java made (jni_get_java_bytes); null removes it.
    JavaBytes password_bytes;
    if (jni_get_java_bytes(env, password, &password_bytes) != 0)
    {
        return (jint)-99;
    }

    res = tox_group_founder_set_password(tox, (uint32_t)group_number,
                                         (password == NULL) ? NULL : password_bytes.bytes,
                                         (password == NULL) ? 0 : password_bytes.length, &error);
    jni_release_java_bytes(&password_bytes);

    if (error != TOX_ERR_GROUP_FOUNDER_SET_PASSWORD_OK)
    {
        return (jint)(-(error));
    }
    return (jint)res;
#endif
}

/*
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6): Set or None, to everyone, as toxcore holds the group's password:
 * its length in bytes (0: none); minus the Tox_Err_Group_State_Queries code when toxcore cannot say, -99 without a Tox.
 */
JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1password_1size(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    Tox_Err_Group_State_Queries error;
    const size_t res = tox_group_get_password_size(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK)
    {
        return (jlong)(-(error));
    }
    return (jlong)res;
#endif
}

/*
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rules 1 and 5): the group's password, for the founder who opened
 * its place: the bytes toxcore keeps (UTF-8), an empty array for none, null when toxcore cannot say. The copy here is
 * wiped before the function returns; nothing keeps it.
 */
JNIEXPORT jbyteArray JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1password(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return NULL;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

    Tox_Err_Group_State_Queries error;
    const size_t size = tox_group_get_password_size(tox, (uint32_t)group_number, &error);

    if ((error != TOX_ERR_GROUP_STATE_QUERIES_OK) || (size > TOX_GROUP_MAX_PASSWORD_SIZE))
    {
        return NULL;
    }

    uint8_t password[TOX_GROUP_MAX_PASSWORD_SIZE];
    jbyteArray out = NULL;

    if ((size == 0) || tox_group_get_password(tox, (uint32_t)group_number, password, &error))
    {
        if (error == TOX_ERR_GROUP_STATE_QUERIES_OK)
        {
            out = (*env)->NewByteArray(env, (jsize)size);
            if ((out != NULL) && (size > 0))
            {
                (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, (const jbyte *)password);
            }
        }
    }

    sodium_memzero(password, sizeof(password));
    return out;
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1founder_1set_1topic_1lock(JNIEnv *env, jobject thiz, jlong group_number,
        jint topic_lock)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Founder_Set_Topic_Lock error;
    bool res = tox_group_founder_set_topic_lock(tox, (uint32_t)group_number, (Tox_Group_Topic_Lock)topic_lock, &error);

    if (error != TOX_ERR_GROUP_FOUNDER_SET_TOPIC_LOCK_OK)
    {
        return (jint)(-(error));
    }
    return (jint)res;
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1founder_1set_1privacy_1state(JNIEnv *env, jobject thiz, jlong group_number,
        jint privacy_state)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Founder_Set_Privacy_State error;
    bool res = tox_group_founder_set_privacy_state(tox, (uint32_t)group_number,
            (Tox_Group_Privacy_State)privacy_state, &error);

    if (error != TOX_ERR_GROUP_FOUNDER_SET_PRIVACY_STATE_OK)
    {
        return (jint)(-(error));
    }
    return (jint)res;
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1topic_1lock(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_State_Queries error;
    Tox_Group_Topic_Lock res = tox_group_get_topic_lock(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK)
    {
        return (jint)(-(error));
    }
    return (jint)res;
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1connection_1status(JNIEnv *env, jobject thiz, jlong group_number,
            jlong peer_id)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Peer_Query error;
    uint32_t res = tox_group_peer_get_connection_status(tox, (uint32_t)group_number, (uint32_t)peer_id, &error);

    if (error != TOX_ERR_GROUP_PEER_QUERY_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1self_1get_1role(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Self_Query error;
    uint32_t res = tox_group_self_get_role(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_SELF_QUERY_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1get_1role(JNIEnv *env, jobject thiz, jlong group_number, jlong peer_id)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Peer_Query error;
    Tox_Group_Role peer_role = tox_group_peer_get_role(tox, (uint32_t)group_number, (uint32_t)peer_id, &error);

    if (error != TOX_ERR_GROUP_PEER_QUERY_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)peer_role;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1chat_1id(JNIEnv *env, jobject thiz,
        jlong group_number, jobject chat_id_buffer)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    uint8_t *chat_id_buffer_c = NULL;
    long capacity = 0;

    if(chat_id_buffer == NULL)
    {
        return (jint)-21;
    }

    chat_id_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, chat_id_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, chat_id_buffer);
    bool res = tox_group_get_chat_id(tox, (uint32_t)group_number, (uint8_t *)chat_id_buffer_c, NULL);

    if(res == true)
    {
        return (jint)0;
    }
    else
    {
        return (jint)-1;
    }
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1by_1chat_1id(JNIEnv *env, jobject thiz,
        jobject chat_id_buffer)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    uint8_t *chat_id_buffer_c = NULL;
    long capacity = 0;

    if(chat_id_buffer == NULL)
    {
        return (jlong)-21;
    }

    chat_id_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, chat_id_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, chat_id_buffer);
    long res = tox_group_by_chat_id(tox, (uint8_t *)chat_id_buffer_c, NULL);

    if(res == (long)(UINT32_MAX))
    {
        return (jlong)-1;
    }
    else
    {
        return (jlong)res;
    }
#endif
}

JNIEXPORT jlongArray JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1grouplist(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 63): counted and written by one call of toxcore's (tox_reads.h).
    uint32_t numgroups = 0;
    uint32_t *groups_list = tox_list_read(&TOX_LIST_GROUPS, tox, 0, &numgroups);
    if (groups_list == NULL)
    {
        return NULL;
    }
    jlongArray result = tox_list_to_java(env, groups_list, numgroups);
    free(groups_list);
    return result;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1number_1groups(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    uint32_t res = tox_group_get_number_groups(tox);
    return (jlong)res;
#endif
}

JNIEXPORT jlongArray JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peerlist(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return NULL;
    }
    // KHANDAQ (task 48, docs/NETWORK.md rule 63): the members the group confirmed, counted and written by one call
    // of toxcore's (tox_reads.h).
    uint32_t numpeers = 0;
    uint32_t *peer_list = tox_list_read(&TOX_LIST_GROUP_PEERS, tox, (uint32_t)group_number, &numpeers);
    if (peer_list == NULL)
    {
        return NULL;
    }
    jlongArray result = tox_list_to_java(env, peer_list, numpeers);
    free(peer_list);
    return result;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1peer_1count(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    Tox_Err_Group_Peer_Query error;
    size_t res = tox_group_peer_count(tox, (uint32_t)group_number, &error);
    if (error != TOX_ERR_GROUP_PEER_QUERY_OK)
    {
        return (jlong)-98;
    }
    else
    {
        return (jlong)res;
    }
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1offline_1peer_1count(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    Tox_Err_Group_Peer_Query error;
    size_t res = tox_group_offline_peer_count(tox, (uint32_t)group_number, &error);
    if (error != TOX_ERR_GROUP_PEER_QUERY_OK)
    {
        return (jlong)-98;
    }
    else
    {
        return (jlong)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1privacy_1state(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_State_Queries error;
    uint32_t res = tox_group_get_privacy_state(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_STATE_QUERIES_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1is_1connected(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Is_Connected error;
    int32_t res = tox_group_is_connected(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_IS_CONNECTED_OK)
    {
        return (jint)(-99);
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1video_1decode(JNIEnv *env, jobject thiz,
        jbyteArray encoded_frame_bytes,
        jint encoded_frame_size_bytes,
        jint width, jint height,
        jbyteArray y,
        jbyteArray u,
        jbyteArray v,
        jint flush_decoder
        )
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if(__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST) != true)
    {
        return (jint)-99;
    }

    TOX_TAKE_VCODERS(vcoders);
    if (vcoders == NULL)
    {
        return (jint)-99;
    }

    if ((y == NULL) || (u == NULL) || (v == NULL) || (encoded_frame_bytes == NULL))
    {
        return (jint)-21;
    }

    // KHANDAQ (audit F2): toxav_ngc_video_decode() gets raw pinned pointers with no capacity and fills
    // them using the decoder's own strides. Make sure the java arrays really are y=width*height and
    // u/v=(width/2)*(height/2) before handing them over, so a caller that allocates differently can not
    // turn a peer video frame into a heap overflow.
    if ((width < 2) || (height < 2) || (width > 8192) || (height > 8192))
    {
        return (jint)-21;
    }

    const jlong y_bytes_needed = (jlong)width * (jlong)height;
    const jlong uv_bytes_needed = (jlong)(width / 2) * (jlong)(height / 2);

    if (((jlong)(*env)->GetArrayLength(env, y) < y_bytes_needed)
            || ((jlong)(*env)->GetArrayLength(env, u) < uv_bytes_needed)
            || ((jlong)(*env)->GetArrayLength(env, v) < uv_bytes_needed))
    {
        return (jint)-21;
    }

    jbyte *y_c = (*env)->GetByteArrayElements(env, y, 0);
    jbyte *u_c = (*env)->GetByteArrayElements(env, u, 0);
    jbyte *v_c = (*env)->GetByteArrayElements(env, v, 0);
    jbyte *enc_c = (*env)->GetByteArrayElements(env, encoded_frame_bytes, 0);

    int32_t y_stride;
    int32_t u_stride;
    int32_t v_stride;
    bool res = toxav_ngc_video_decode(vcoders,
                                      (uint8_t *)enc_c, encoded_frame_size_bytes,
                                      width, height,
                                      (uint8_t *)y_c, (uint8_t *)u_c, (uint8_t *)v_c,
                                      &y_stride, &u_stride, &v_stride,
                                      flush_decoder);

    /* KHANDAQ (deep review 2026-08-23, RR3-04): mode 0, not JNI_COMMIT.
     *
     * JNI_COMMIT copies the buffer back and DOES NOT release it — it exists for the case where you
     * intend to keep using the pointer. Every one of these six calls was the last use, so each
     * decoded audio or video frame leaked its native copy: on a group audio call that is a steady
     * few kilobytes per frame with nothing ever reclaiming it. Mode 0 copies back AND frees, which
     * is what the surrounding comments always said was intended. */
    (*env)->ReleaseByteArrayElements(env, y, y_c, 0); /* DO copy back contents AND free the copy */
    (*env)->ReleaseByteArrayElements(env, u, u_c, 0); /* DO copy back contents AND free the copy */
    (*env)->ReleaseByteArrayElements(env, v, v_c, 0); /* DO copy back contents AND free the copy */
    (*env)->ReleaseByteArrayElements(env, encoded_frame_bytes, enc_c, JNI_ABORT); /* abort to not copy back contents */

    if(res == true)
    {
        return (jint)y_stride;
    }
    else
    {
        return (jint)-1;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1video_1encode(JNIEnv *env, jobject thiz,
        jint vbitrate, jint max_quantizer,
        jint width, jint height,
        jbyteArray y, jint y_bytes,
        jbyteArray u, jint u_bytes,
        jbyteArray v, jint v_bytes,
        jbyteArray encoded_frame_bytes)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if(__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST) != true)
    {
        return (jint)-99;
    }

    TOX_TAKE_VCODERS(vcoders);
    if (vcoders == NULL)
    {
        return (jint)-99;
    }

    if ((y == NULL) || (u == NULL) || (v == NULL) || (encoded_frame_bytes == NULL))
    {
        return (jint)-21;
    }

    jbyte *y_c = (*env)->GetByteArrayElements(env, y, 0);
    jbyte *u_c = (*env)->GetByteArrayElements(env, u, 0);
    jbyte *v_c = (*env)->GetByteArrayElements(env, v, 0);
    jbyte *enc_c = (*env)->GetByteArrayElements(env, encoded_frame_bytes, 0);

    uint32_t encoded_frame_size_bytes = 0;
    bool res = toxav_ngc_video_encode(vcoders,
                                      vbitrate,
                                      max_quantizer,
                                      width, height,
                                      (const uint8_t *)y_c, (const uint8_t *)u_c, (const uint8_t *)v_c,
                                      (uint8_t *)enc_c, &encoded_frame_size_bytes);
    (*env)->ReleaseByteArrayElements(env, y, y_c, JNI_ABORT); /* abort to not copy back contents */
    (*env)->ReleaseByteArrayElements(env, u, u_c, JNI_ABORT); /* abort to not copy back contents */
    (*env)->ReleaseByteArrayElements(env, v, v_c, JNI_ABORT); /* abort to not copy back contents */
    (*env)->ReleaseByteArrayElements(env, encoded_frame_bytes, enc_c, 0); /* DO copy back contents AND free the copy */

    if(res == true)
    {
        return (jint)encoded_frame_size_bytes;
    }
    else
    {
        return (jint)-1;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1audio_1encode(JNIEnv *env, jobject thiz,
        jbyteArray pcm,
        jint sample_count_per_frame,
        jbyteArray encoded_frame_bytes)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if(__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST) != true)
    {
        return (jint)-99;
    }

    TOX_TAKE_ACODERS(acoders);
    if (acoders == NULL)
    {
        return (jint)-99;
    }

    if ((pcm == NULL) || (encoded_frame_bytes == NULL))
    {
        return (jint)-21;
    }

    jbyte *pcm_c = (*env)->GetByteArrayElements(env, pcm, 0);
    jbyte *enc_c = (*env)->GetByteArrayElements(env, encoded_frame_bytes, 0);

    uint32_t encoded_frame_size_bytes = 0;
    bool res = toxav_ngc_audio_encode(acoders,
                                      (const int16_t *)pcm_c,
                                      (const int32_t)sample_count_per_frame,
                                      (uint8_t *)enc_c, &encoded_frame_size_bytes);
    (*env)->ReleaseByteArrayElements(env, pcm, pcm_c, JNI_ABORT); /* abort to not copy back contents */
    (*env)->ReleaseByteArrayElements(env, encoded_frame_bytes, enc_c, 0); /* DO copy back contents AND free the copy */

    if(res == true)
    {
        return (jint)encoded_frame_size_bytes;
    }
    else
    {
        return (jint)-1;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1ngc_1audio_1decode(JNIEnv *env, jobject thiz,
        jbyteArray encoded_frame_bytes,
        jint encoded_frame_size_bytes,
        jbyteArray pcm_decoded
        )
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    if(__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST) != true)
    {
        return (jint)-99;
    }

    TOX_TAKE_ACODERS(acoders);
    if (acoders == NULL)
    {
        return (jint)-99;
    }

    if ((pcm_decoded == NULL) || (encoded_frame_bytes == NULL))
    {
        return (jint)-21;
    }

    /* KHANDAQ (2026-08-23): check both arrays against what the decoder will do with them, the way
     * the video bridge above already does. This one trusted encoded_frame_size_bytes without
     * comparing it to the array it indexes, and did not look at the output capacity at all.
     *
     * Today the caller passes byte[20000] and the decoder writes at most 5760 samples * 1 channel *
     * 2 bytes = 11520, so there is room — but the margin is a property of the CALLER, checked
     * nowhere, and it disappears the moment channels becomes 2 (23040 > 20000). An asymmetry with
     * the video bridge is exactly the shape a later change walks into. */
    if (encoded_frame_size_bytes < 0
            || (jlong)(*env)->GetArrayLength(env, encoded_frame_bytes) < (jlong)encoded_frame_size_bytes)
    {
        return (jint)-21;
    }

    {
        const jlong pcm_capacity_bytes = (jlong)(*env)->GetArrayLength(env, pcm_decoded);
        /* 5760 samples per channel is what toxav_ngc_audio_decode passes to opus_decode. */
        const jlong pcm_needed_bytes = (jlong)5760 * 2 /* int16 */ * 1 /* channel, see above */;

        if (pcm_capacity_bytes < pcm_needed_bytes)
        {
            return (jint)-21;
        }
    }

    jbyte *pcm_decoded_c = (*env)->GetByteArrayElements(env, pcm_decoded, 0);
    jbyte *enc_c = (*env)->GetByteArrayElements(env, encoded_frame_bytes, 0);

    int samples_decoded = toxav_ngc_audio_decode(acoders,
                                                (const uint8_t *)enc_c, encoded_frame_size_bytes,
                                                (int16_t *)pcm_decoded_c);

    (*env)->ReleaseByteArrayElements(env, pcm_decoded, pcm_decoded_c, 0); /* DO copy back contents AND free the copy */
    (*env)->ReleaseByteArrayElements(env, encoded_frame_bytes, enc_c, JNI_ABORT); /* abort to not copy back contents */

    if(samples_decoded > 0)
    {
        return (jint)samples_decoded;
    }
    else
    {
        return (jint)-1;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1send_1custom_1packet(JNIEnv *env, jobject thiz, jlong group_number,
        jint lossless, jbyteArray data, jint data_length)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-100;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-101;
    }

    bool lossless_b = false;
    if (lossless == 1)
    {
        lossless_b = true;
    }

    jbyte *data2 = (*env)->GetByteArrayElements(env, data, 0);
    Tox_Err_Group_Send_Custom_Packet error;
    bool res = tox_group_send_custom_packet(tox,
                                            (uint32_t)group_number,
                                            lossless_b,
                                            (const uint8_t *)data2,
                                            (size_t)data_length,
                                            &error);
    (*env)->ReleaseByteArrayElements(env, data, data2, JNI_ABORT); /* abort to not copy back contents */

    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PACKET_OK)
    {
        return (jint)(-100 - (jint)error);
    }
    else
    {
        return (jint)res;
    }
#endif
}

bool tox_group_send_custom_private_packet(const Tox *tox, uint32_t group_number, uint32_t peer_id, bool lossless,
        const uint8_t *data, size_t length,
        Tox_Err_Group_Send_Custom_Private_Packet *error);

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1send_1custom_1private_1packet(JNIEnv *env, jobject thiz, jlong group_number,
        jlong peer_id, jint lossless, jbyteArray data, jint data_length)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    bool lossless_b = false;
    if (lossless == 1)
    {
        lossless_b = true;
    }

    jbyte *data2 = (*env)->GetByteArrayElements(env, data, 0);
    Tox_Err_Group_Send_Custom_Private_Packet error;
    bool res = tox_group_send_custom_private_packet(tox,
                                            (uint32_t)group_number,
                                            (uint32_t)peer_id,
                                            lossless_b,
                                            (const uint8_t *)data2,
                                            (size_t)data_length,
                                            &error);
    (*env)->ReleaseByteArrayElements(env, data, data2, JNI_ABORT); /* abort to not copy back contents */

    if (error != TOX_ERR_GROUP_SEND_CUSTOM_PRIVATE_PACKET_OK)
    {
        return (jint)(-99);
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1reconnect(JNIEnv *env, jobject thiz, jlong group_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Reconnect error;
    bool res = tox_group_reconnect(tox, (uint32_t)group_number, &error);

    if (error != TOX_ERR_GROUP_RECONNECT_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1invite_1friend(JNIEnv *env, jobject thiz, jlong group_number, jlong friend_number)
{
    TRACE_LOGGER();
#ifndef HAVE_TOX_NGC
    return (jint)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jint)-99;
    }

    Tox_Err_Group_Invite_Friend error;
    bool res = tox_group_invite_friend(tox, (uint32_t)group_number, (uint32_t)friend_number, &error);

    if (error != TOX_ERR_GROUP_INVITE_FRIEND_OK)
    {
        return (jint)(-(error));
    }
    else
    {
        return (jint)res;
    }
#endif
}

JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1get_1peer_1connection_1ip(JNIEnv *env, jobject thiz,
        jlong group_number, jlong peer_id)
{
    TRACE_LOGGER();
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return NULL;
    }

/*
    const int ipv6_strlen_max = 39;
    const int port_strlen_max = 5;
    const int space_char_strlen_max = 1;
    const int max_tcp_relays_per_friend = 6;
    const int max_length = ((ipv6_strlen_max + space_char_strlen_max + port_strlen_max + 2) * max_tcp_relays_per_friend) + 10;
*/
// compiler hates humanity, so its a define now. silly.
#define IP_STR_MAX_STR_LEN (((39 + 1 + 5 + 2) * 6) + 10)
    char ip_str[IP_STR_MAX_STR_LEN + 1];
    CLEAR(ip_str);
    tox_group_get_peer_connection_ip(tox, (uint32_t)group_number, (uint32_t)peer_id, (uint8_t *)ip_str);
    jstring js1 = c_safe_string_from_java((char *)ip_str, IP_STR_MAX_STR_LEN);
    return js1;
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1new(JNIEnv *env, jobject thiz,
        jint privacy_state, jobject group_name, jobject my_peer_name)
{
    TRACE_LOGGER();

#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else

    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-99;
    }

    if(group_name == NULL)
    {
        return (jlong)-21;
    }

    if(my_peer_name == NULL)
    {
        return (jlong)-22;
    }

#ifdef JAVA_LINUX

    const jclass stringClass = (*env)->GetObjectClass(env, (jstring)group_name);
    const jmethodID getBytes = (*env)->GetMethodID(env, stringClass, "getBytes", "(Ljava/lang/String;)[B");
    const jstring charsetName = (*env)->NewStringUTF(env, "UTF-8");

    const jbyteArray stringJbytes = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)group_name, getBytes, charsetName);
    const jsize plength = (*env)->GetArrayLength(env, stringJbytes);
    jbyte* pBytes = (*env)->GetByteArrayElements(env, stringJbytes, NULL);

    const jbyteArray stringJbytes2 = (jbyteArray) (*env)->CallObjectMethod(env, (jstring)my_peer_name, getBytes, charsetName);
    const jsize plength2 = (*env)->GetArrayLength(env, stringJbytes2);
    jbyte* pBytes2 = (*env)->GetByteArrayElements(env, stringJbytes2, NULL);

    Tox_Err_Group_New error;
    uint32_t res = tox_group_new(tox, privacy_state,
                    (uint8_t *)pBytes, (size_t)plength,
                    (uint8_t *)pBytes2, (size_t)plength2,
                    &error);

    (*env)->DeleteLocalRef(env, charsetName);

    (*env)->ReleaseByteArrayElements(env, stringJbytes, pBytes, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes);
    (*env)->ReleaseByteArrayElements(env, stringJbytes2, pBytes2, JNI_ABORT);
    (*env)->DeleteLocalRef(env, stringJbytes2);

#else

    Tox_Err_Group_New error;

    // KHANDAQ (docs/NAMES.md §3.4): the group name and the own name go out as standard UTF-8, as
    // tox_self_set_name sends a name; GetStringUTFChars promises only modified UTF-8 (a character outside the BMP as
    // 6 bytes of CESU-8).
    JavaUtf8Bytes group_name_utf8 = {0};
    if (jni_get_java_utf8_bytes(env, (jstring)group_name, &group_name_utf8) != 0)
    {
        return (jlong)-21;
    }

    JavaUtf8Bytes my_peer_name_utf8 = {0};
    if (jni_get_java_utf8_bytes(env, (jstring)my_peer_name, &my_peer_name_utf8) != 0)
    {
        jni_release_java_utf8_bytes(env, &group_name_utf8);
        return (jlong)-22;
    }

    uint32_t res = tox_group_new(tox, privacy_state,
                    (uint8_t *)group_name_utf8.bytes, (size_t)group_name_utf8.length,
                    (uint8_t *)my_peer_name_utf8.bytes, (size_t)my_peer_name_utf8.length,
                    &error);

    jni_release_java_utf8_bytes(env, &group_name_utf8);
    jni_release_java_utf8_bytes(env, &my_peer_name_utf8);

#endif

    if(error != TOX_ERR_GROUP_NEW_OK)
    {
        dbg(0, "tox_group_new:Tox_Err_Group_New errnum=%d", (-(error)));
        return (jlong)(-(error));
    }

    return (jlong)res;
#endif
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1invite_1accept(JNIEnv *env, jobject thiz,
        jlong friend_number, jobject invite_data_buffer, jlong invite_data_length, jobject my_peer_name, jobject password)
{
    TRACE_LOGGER();

#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if(tox == NULL)
    {
        return (jlong)-2;
    }

    if(my_peer_name == NULL)
    {
        return (jlong)-22;
    }

    uint8_t *invite_data_buffer_c = NULL;
    long capacity = 0;

    if(invite_data_buffer == NULL)
    {
        return (jlong)-21;
    }

    invite_data_buffer_c = (uint8_t *)(*env)->GetDirectBufferAddress(env, invite_data_buffer);
    capacity = (*env)->GetDirectBufferCapacity(env, invite_data_buffer);

    Tox_Err_Group_Invite_Accept error;
    uint32_t res = 0;

    // KHANDAQ (docs/NAMES.md §3.4): the name goes out as standard UTF-8, as tox_self_set_name sends it,
    // not as the modified UTF-8 of GetStringUTFChars.
    JavaUtf8Bytes my_peer_name_utf8 = {0};
    if (jni_get_java_utf8_bytes(env, (jstring)my_peer_name, &my_peer_name_utf8) != 0)
    {
        return (jlong)-22;
    }

    // KHANDAQ (batch 0.2.111): the password as the UTF-8 bytes Java made (jni_get_java_bytes), null for none.
    JavaBytes password_bytes;
    if (jni_get_java_bytes(env, (jbyteArray)password, &password_bytes) != 0)
    {
        jni_release_java_utf8_bytes(env, &my_peer_name_utf8);
        return (jlong)-99;
    }

    res = tox_group_invite_accept(tox, (uint32_t)friend_number,
                                 invite_data_buffer_c, (size_t)invite_data_length,
                                 (uint8_t *)my_peer_name_utf8.bytes, (size_t)my_peer_name_utf8.length,
                                 password_bytes.bytes, password_bytes.length,
                                 &error);

    jni_release_java_utf8_bytes(env, &my_peer_name_utf8);
    jni_release_java_bytes(&password_bytes);

    if (error != TOX_ERR_GROUP_INVITE_ACCEPT_OK)
    {
        return (jlong)(-(error));
    }
    else
    {
        if (res == UINT32_MAX)
        {
            return (jlong)-98;
        }
        else
        {
            return (jlong)res;
        }
    }
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1send_1message(JNIEnv *env, jobject thiz,
        jlong group_number, jint type, jobject message)
{
    TRACE_LOGGER();

#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }

    if(message == NULL)
    {
        return (jlong)-22;
    }

    uint32_t message_id = -1;
    bool res;
    Tox_Err_Group_Send_Message error;

    // KHANDAQ (batch 0.2.111): the message as the UTF-8 bytes Java made (jni_get_java_bytes), not a String read by
    // GetStringUTFChars, which promises only modified UTF-8.
    JavaBytes message_bytes;
    if (jni_get_java_bytes(env, (jbyteArray)message, &message_bytes) != 0)
    {
        return (jlong)-99;
    }
    res = tox_group_send_message(tox, (uint32_t)group_number, (int)type, message_bytes.bytes,
                                 message_bytes.length, &message_id, &error);
    jni_release_java_bytes(&message_bytes);

    if(res == false)
    {
        if(error == TOX_ERR_GROUP_SEND_MESSAGE_GROUP_NOT_FOUND)
        {
            dbg(9, "tox_group_send_message:ERROR:TOX_ERR_GROUP_SEND_MESSAGE_GROUP_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_GROUP_SEND_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_group_send_message:ERROR:TOX_ERR_GROUP_SEND_MESSAGE_TOO_LONG");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_GROUP_SEND_MESSAGE_EMPTY)
        {
            dbg(9, "tox_group_send_message:ERROR:TOX_ERR_GROUP_SEND_MESSAGE_EMPTY");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_GROUP_SEND_MESSAGE_BAD_TYPE)
        {
            dbg(9, "tox_group_send_message:ERROR:TOX_ERR_GROUP_SEND_MESSAGE_BAD_TYPE");
            return (jlong)-4;
        }
        else
        {
            dbg(9, "tox_group_send_message:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        return (jlong)message_id;
    }
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1send_1private_1message(JNIEnv *env, jobject thiz,
        jlong group_number, jlong peer_id, jint type, jobject message)
{
    TRACE_LOGGER();

#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }

    if(message == NULL)
    {
        return (jlong)-22;
    }

    bool res;
    Tox_Err_Group_Send_Private_Message error;

    // KHANDAQ (batch 0.2.111): the message as the UTF-8 bytes Java made (jni_get_java_bytes), not a String read by
    // GetStringUTFChars, which promises only modified UTF-8.
    JavaBytes message_bytes;
    if (jni_get_java_bytes(env, (jbyteArray)message, &message_bytes) != 0)
    {
        return (jlong)-99;
    }
    res = tox_group_send_private_message(tox, (uint32_t)group_number, (uint32_t)peer_id, (int)type,
                                         message_bytes.bytes, message_bytes.length, &error);
    jni_release_java_bytes(&message_bytes);

    if(res == false)
    {
        if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_GROUP_NOT_FOUND)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_GROUP_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_TOO_LONG");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_EMPTY)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_EMPTY");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PERMISSIONS)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PERMISSIONS");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_FAIL_SEND)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_FAIL_SEND");
            return (jlong)-6;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_DISCONNECTED)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_DISCONNECTED");
            return (jlong)-7;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_BAD_TYPE)
        {
            dbg(9, "tox_group_send_private_message:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_BAD_TYPE");
            return (jlong)-8;
        }
        else
        {
            dbg(9, "tox_group_send_private_message:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        return (jlong)0;
    }
#endif
}

JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_tox_1group_1send_1private_1message_1by_1peerpubkey(JNIEnv *env, jobject thiz,
        jlong group_number, jobject peer_public_key_string, jint type, jobject message)
{
    TRACE_LOGGER();

#ifndef HAVE_TOX_NGC
    return (jlong)-99;
#else
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return (jlong)-99;
    }

    if(message == NULL)
    {
        return (jlong)-22;
    }

    bool res;
    Tox_Err_Group_Send_Private_Message error;


    unsigned char peer_public_key_bin[TOX_PUBLIC_KEY_SIZE];
    char *peer_public_key_string2 = NULL;
    const char *s = NULL;

    if(peer_public_key_string == NULL)
    {
        return (jlong)-1;
    }

    // The key is hex digits, ASCII, the same in modified UTF-8.
    s = (*env)->GetStringUTFChars(env, peer_public_key_string, NULL);

    if(s == NULL)
    {
        return (jlong)-1;
    }

    peer_public_key_string2 = strdup(s);
    (*env)->ReleaseStringUTFChars(env, peer_public_key_string, s);
    toxpk_hex_to_bin(peer_public_key_bin, peer_public_key_string2);

    if(peer_public_key_string2)
    {
        free(peer_public_key_string2);
    }

    // KHANDAQ (batch 0.2.111): the message as the UTF-8 bytes Java made (jni_get_java_bytes), not a String read by
    // GetStringUTFChars, which promises only modified UTF-8.
    JavaBytes message_bytes;
    if (jni_get_java_bytes(env, (jbyteArray)message, &message_bytes) != 0)
    {
        return (jlong)-99;
    }
    res = tox_group_send_private_message_by_peerpubkey(tox, (uint32_t)group_number,
                                                       (const uint8_t *)peer_public_key_bin, (int)type,
                                                       message_bytes.bytes, message_bytes.length, &error);
    jni_release_java_bytes(&message_bytes);

    if(res == false)
    {
        if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_GROUP_NOT_FOUND)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_GROUP_NOT_FOUND");
            return (jlong)-1;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND");
            return (jlong)-2;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_TOO_LONG)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_TOO_LONG");
            return (jlong)-3;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_EMPTY)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_EMPTY");
            return (jlong)-4;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PERMISSIONS)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PERMISSIONS");
            return (jlong)-5;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_FAIL_SEND)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_FAIL_SEND");
            return (jlong)-6;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_DISCONNECTED)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_DISCONNECTED");
            return (jlong)-7;
        }
        else if(error == TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_BAD_TYPE)
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_BAD_TYPE");
            return (jlong)-8;
        }
        else
        {
            dbg(9, "tox_group_send_private_message_by_peerpubkey:ERROR:%d", (int)error);
            return (jlong)-99;
        }
    }
    else
    {
        return (jlong)0;
    }
#endif
}

void android_tox_callback_group_message_cb(uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
        const uint8_t *message, size_t length, uint32_t message_id)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)message, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_message_cb_method, (jlong)(unsigned long long)group_number,
                                     (jlong)(unsigned long long)peer_id,
                                     (jint) type, js1, (jlong)(unsigned long long)length, (jlong)(int64_t)message_id);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void group_message_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                      const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    android_tox_callback_group_message_cb(group_number, peer_id, type, message, length, message_id);
}

void android_tox_callback_group_private_message_cb(uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
        const uint8_t *message, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)message, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_private_message_cb_method, (jlong)(unsigned long long)group_number,
                                     (jlong)(unsigned long long)peer_id,
                                     (jint) type, js1, (jlong)(unsigned long long)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void group_private_message_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                      const uint8_t *message, size_t length, void *user_data)
{
    android_tox_callback_group_private_message_cb(group_number, peer_id, type, message, length);
}


void android_tox_callback_group_invite_cb(uint32_t friend_number, const uint8_t *invite_data,
        size_t length, const uint8_t *group_name, size_t group_name_length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);

    if(data2 == NULL)
    {
        // return NULL; // out of memory error thrown
    }

    jstring js1 = c_safe_string_from_java((char *)group_name, group_name_length);

    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)invite_data);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_invite_cb_method, (jlong)(unsigned long long)friend_number,
                                     data2, (jlong)(unsigned long long)length, js1);

    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void group_invite_cb(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                                 const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    android_tox_callback_group_invite_cb(friend_number, invite_data, length, group_name, group_name_length);
}

void android_tox_callback_group_peer_join_cb(uint32_t group_number, uint32_t peer_id)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_peer_join_cb_method,
                                     (jlong)group_number,
                                     (jlong)peer_id);
}

void group_peer_join_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    android_tox_callback_group_peer_join_cb(group_number, peer_id);
}

void android_tox_callback_group_peer_exit_cb(uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_peer_exit_cb_method,
                                     (jlong)group_number,
                                     (jlong)peer_id,
                                     (jint)exit_type);
}

void group_peer_exit_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type,
                        const uint8_t *name, size_t name_length, const uint8_t *part_message, size_t length, void *user_data)

{
    android_tox_callback_group_peer_exit_cb(group_number, peer_id, exit_type);
}

void android_tox_callback_group_custom_packet_cb(uint32_t group_number, uint32_t peer_id, const uint8_t *data, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);

    if(data2 == NULL)
    {
    }

    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)data);
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_custom_packet_cb_method, (jlong)(unsigned long long)group_number,
                                     (jlong)(unsigned long long)peer_id,
                                     data2, (jlong)(unsigned long long)length);
    // delete jobject --------
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void group_custom_packet_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data,
                        size_t length, void *user_data)
{
    android_tox_callback_group_custom_packet_cb(group_number, peer_id, data, length);
}

void android_tox_callback_group_custom_private_packet_cb(uint32_t group_number, uint32_t peer_id, const uint8_t *data, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jbyteArray data2 = (*jnienv2)->NewByteArray(jnienv2, (int)length);

    if(data2 == NULL)
    {
    }

    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->SetByteArrayRegion(jnienv2, data2, 0, (int)length, (const jbyte *)data);
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    // TODO: !! assuming sizeof(jbyte) == sizeof(uint8_t) !!
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_custom_private_packet_cb_method, (jlong)(unsigned long long)group_number,
                                     (jlong)(unsigned long long)peer_id,
                                     data2, (jlong)(unsigned long long)length);
    // delete jobject --------
    (*jnienv2)->DeleteLocalRef(jnienv2, data2);
}

void group_custom_private_packet_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data,
                        size_t length, void *user_data)
{
    android_tox_callback_group_custom_private_packet_cb(group_number, peer_id, data, length);
}

void android_tox_callback_group_peer_name_cb(uint32_t group_number, uint32_t peer_id, const uint8_t *name, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    // TODO: give back acutal name aswell
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_peer_name_cb_method,
                                     (jlong)group_number,
                                     (jlong)peer_id);
}

void group_peer_name_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *name,
                                    size_t length, void *user_data)

{
    android_tox_callback_group_peer_name_cb(group_number, peer_id, name, length);
}



void android_tox_callback_group_moderation_cb(uint32_t group_number, uint32_t source_peer_id, uint32_t target_peer_id, int mod_type)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_moderation_cb_method,
                                     (jlong)group_number,
                                     (jlong)source_peer_id,
                                     (jlong)target_peer_id,
                                     (jint)mod_type);
}

void group_moderation_cb(Tox *tox, uint32_t group_number, uint32_t source_peer_id, uint32_t target_peer_id,
                                     Tox_Group_Mod_Event mod_type, void *user_data)

{
    android_tox_callback_group_moderation_cb(group_number, source_peer_id, target_peer_id, mod_type);
}




void android_tox_callback_group_connection_status_cb(uint32_t group_number, int32_t status)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_connection_status_cb_method,
                                     (jlong)group_number,
                                     (jint)status);
}

void group_connection_status_cb(Tox *tox, uint32_t group_number, int32_t status, void *user_data)

{
    android_tox_callback_group_connection_status_cb(group_number, status);
}

void android_tox_callback_group_join_fail_cb(uint32_t group_number, Tox_Group_Join_Fail fail_type)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_join_fail_cb_method,
                                     (jlong)group_number,
                                     (jint)fail_type);
}

void group_join_fail_cb(Tox *tox, uint32_t group_number, Tox_Group_Join_Fail fail_type, void *user_data)
{
    android_tox_callback_group_join_fail_cb(group_number, fail_type);
}

void android_tox_callback_group_self_join_cb(uint32_t group_number)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();

    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_self_join_cb_method,
                                     (jlong)group_number);
}

void group_self_join_cb(Tox *tox, uint32_t group_number, void *user_data)
{
    android_tox_callback_group_self_join_cb(group_number);
}

void android_tox_callback_group_topic_cb(uint32_t group_number, uint32_t peer_id, const uint8_t *topic, size_t length)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    jstring js1 = c_safe_string_from_java((char *)topic, length);
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_topic_cb_method,
                                     (jlong)group_number,
                                     (jlong)peer_id,
                                     js1,
                                     (jlong)length);
    (*jnienv2)->DeleteLocalRef(jnienv2, js1);
}

void group_topic_cb(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *topic, size_t length,
                        void *user_data)
{
    android_tox_callback_group_topic_cb(group_number, peer_id, topic, length);
}

void android_tox_callback_group_privacy_state_cb(uint32_t group_number, uint32_t privacy_state)
{
    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity,
                                     android_tox_callback_group_privacy_state_cb_method,
                                     (jlong)group_number,
                                     (jint)privacy_state);
}

void group_privacy_state_cb(Tox *tox, uint32_t group_number, Tox_Group_Privacy_State privacy_state,
                            void *user_data)
{
    android_tox_callback_group_privacy_state_cb(group_number, privacy_state);
}

/*
 * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 5): the group's password changed. Java is told its length
 * alone, enough for Set or None; the password itself stays here and is read only for the founder who asks
 * (tox_group_get_password).
 */
void group_password_cb(Tox *tox, uint32_t group_number, const uint8_t *password, size_t length, void *user_data)
{
    if (android_tox_callback_group_password_cb_method == NULL)
    {
        return;
    }

    JNIEnv *jnienv2;
    jnienv2 = jni_getenv();
    (*jnienv2)->CallStaticVoidMethod(jnienv2, MainActivity, android_tox_callback_group_password_cb_method,
                                     (jlong)group_number, (jlong)length);
}



// ------------------- new Groups -------------------
// ------------------- new Groups -------------------
// ------------------- new Groups -------------------


// ------------------- AV -------------------
// ------------------- AV -------------------
// ------------------- AV -------------------
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1answer(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong audio_bit_rate, jlong video_bit_rate)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    TOXAV_ERR_ANSWER error;
    bool res = toxav_answer(av, (uint32_t)friend_number, (uint32_t)audio_bit_rate, (uint32_t)video_bit_rate,
                            &error);
    return (jint)res;
}


JNIEXPORT jlong JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1iteration_1interval(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jlong)-99;
    }
    long long l = (long long)toxav_iteration_interval(av);
    // dbg(9, "toxav_iteration_interval=%lld", (long long)l);
    return (jlong)(unsigned long long)l;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1call(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong audio_bit_rate, jlong video_bit_rate)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    // clear jni incoming audio buffer
    if (audio_buffer_pcm_2 != NULL)
    {
        memset((void *)audio_buffer_pcm_2, 0,(size_t)audio_buffer_pcm_2_size);
    }
    pthread_mutex_lock(&group_audio___mutex);
    videocall_audio_clear_peer_buffer();
    pthread_mutex_unlock(&group_audio___mutex);

    TOXAV_ERR_CALL error;
    bool res = toxav_call(av, (uint32_t)friend_number, (uint32_t)audio_bit_rate, (uint32_t)video_bit_rate,
                          &error);
    return (jint)res;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1bit_1rate_1set(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong audio_bit_rate, jlong video_bit_rate)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    TOXAV_ERR_BIT_RATE_SET error;
    bool res = toxav_bit_rate_set(av, (uint32_t)friend_number, (uint32_t)audio_bit_rate,
                                  (uint32_t)video_bit_rate, &error);
    return (jint)res;
}


#ifdef HAVE_TOXAV_OPTION_SET
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1option_1set(JNIEnv *env, jobject thiz, jlong friend_number,
        jlong option, jlong value)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    TOXAV_ERR_OPTION_SET error;
    int res = toxav_option_set(av, (uint32_t)friend_number, (TOXAV_OPTIONS_OPTION)option, (int32_t)value,
                               &error);
    return (jint)res;
}
#endif

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1call_1control(JNIEnv *env, jobject thiz, jlong friend_number,
        jint control)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    // dbg(9, "JNI:toxav_call_control:ENTER");
    TOXAV_ERR_CALL_CONTROL error;
    bool res = toxav_call_control(av, (uint32_t)friend_number, (TOXAV_CALL_CONTROL)control, &error);
    // dbg(9, "JNI:toxav_call_control:FINISHED");
    return (jint)res;
}



// reverse the order of the U and V planes ---------------
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1video_1send_1frame_1uv_1reversed(JNIEnv *env, jobject thiz,
        jlong friend_number, jint frame_width_px, jint frame_height_px)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if(av == NULL)
    {
        return (jint)-99;
    }

    TOXAV_ERR_SEND_FRAME error;
    video_buffer_2_y_size = (int)(frame_width_px * frame_height_px);
    video_buffer_2_u_size = (int)(video_buffer_2_y_size / 4);
    video_buffer_2_v_size = (int)(video_buffer_2_y_size / 4);
    // reversed -----------
    // reversed -----------
    video_buffer_2_v = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size);
    video_buffer_2_u = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size + video_buffer_2_u_size);
    // reversed -----------
    // reversed -----------
    bool res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                      (uint16_t)frame_height_px,
                                      (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

    if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
    {
        // yieldcpu(1); // sleep 1 ms

        res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                     (uint16_t)frame_height_px,
                                     (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            yieldcpu(1); // sleep 1 ms

            res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                         (uint16_t)frame_height_px,
                                         (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

        }
    }

    return (jint)error;
}
// reverse the order of the U and V planes ---------------


/**
 * Send a video frame to a friend.
 *
 * Y - plane should be of size: height * width
 * U - plane should be of size: (height/2) * (width/2)
 * V - plane should be of size: (height/2) * (width/2)
 *
 * @param friend_number The friend number of the friend to which to send a video
 * frame.
 * @param width Width of the frame in pixels.
 * @param height Height of the frame in pixels.
 * @param y Y (Luminance) plane data.
 * @param u U (Chroma) plane data.
 * @param v V (Chroma) plane data.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1video_1send_1frame(JNIEnv *env, jobject thiz,
        jlong friend_number, jint frame_width_px, jint frame_height_px)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if(av == NULL)
    {
        return (jint)-99;
    }

    TOXAV_ERR_SEND_FRAME error;
    video_buffer_2_y_size = (int)(frame_width_px * frame_height_px);
    video_buffer_2_u_size = (int)(video_buffer_2_y_size / 4);
    video_buffer_2_v_size = (int)(video_buffer_2_y_size / 4);
    video_buffer_2_u = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size);
    video_buffer_2_v = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size + video_buffer_2_u_size);
    // dbg(9, "toxav_video_send_frame:fn=%d,video_buffer_2=%p,w=%d,h=%d", (int)friend_number, video_buffer_2, (int)frame_width_px, (int)frame_height_px);
    bool res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                      (uint16_t)frame_height_px,
                                      (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

    if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
    {
        // yieldcpu(1); // sleep 1 ms

        res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                     (uint16_t)frame_height_px,
                                     (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            yieldcpu(1); // sleep 1 ms

            res = toxav_video_send_frame(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                         (uint16_t)frame_height_px,
                                         (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error);

        }
    }

    // dbg(9, "toxav_video_send_frame:res=%d,error=%d", (int)res, (int)error);
    return (jint)error;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1video_1send_1frame_1age(JNIEnv *env, jobject thiz,
        jlong friend_number, jint frame_width_px, jint frame_height_px, jint age_ms)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if(av == NULL)
    {
        return (jint)-99;
    }

    TOXAV_ERR_SEND_FRAME error;
    video_buffer_2_y_size = (int)(frame_width_px * frame_height_px);
    video_buffer_2_u_size = (int)(video_buffer_2_y_size / 4);
    video_buffer_2_v_size = (int)(video_buffer_2_y_size / 4);
    video_buffer_2_u = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size);
    video_buffer_2_v = (uint8_t *)(video_buffer_2 + video_buffer_2_y_size + video_buffer_2_u_size);
    // dbg(9, "toxav_video_send_frame_age:fn=%d,video_buffer_2=%p,w=%d,h=%d", (int)friend_number, video_buffer_2, (int)frame_width_px, (int)frame_height_px);
    bool res = toxav_video_send_frame_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                      (uint16_t)frame_height_px,
                                      (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error, (uint32_t)age_ms);

    if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
    {
        // yieldcpu(1); // sleep 1 ms

        res = toxav_video_send_frame_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                     (uint16_t)frame_height_px,
                                     (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error, (uint32_t)age_ms);

        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            yieldcpu(1); // sleep 1 ms

            res = toxav_video_send_frame_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                         (uint16_t)frame_height_px,
                                         (uint8_t *)video_buffer_2, video_buffer_2_u, video_buffer_2_v, &error, (uint32_t)age_ms + 1);

        }
    }

    // dbg(9, "toxav_video_send_frame_age:res=%d,error=%d", (int)res, (int)error);
    return (jint)error;
}

JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1video_1send_1frame_1h264_1age(JNIEnv *env, jobject thiz,
        jlong friend_number, jint frame_width_px, jint frame_height_px, jlong data_len, jint age_ms)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if(av == NULL)
    {
        return (jint)-99;
    }

    TOXAV_ERR_SEND_FRAME error;
    bool res = toxav_video_send_frame_h264_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                           (uint16_t)frame_height_px,
                                           (uint8_t *)video_buffer_2,
                                           (uint32_t)data_len, &error, (uint32_t)age_ms);

    if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
    {
        // yieldcpu(1); // sleep 1 ms
        res = toxav_video_send_frame_h264_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                          (uint16_t)frame_height_px,
                                          (uint8_t *)video_buffer_2,
                                          (uint32_t)data_len, &error, (uint32_t)(age_ms));

        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            yieldcpu(1); // sleep 1 ms
            res = toxav_video_send_frame_h264_age(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                              (uint16_t)frame_height_px,
                                              (uint8_t *)video_buffer_2,
                                              (uint32_t)data_len, &error, (uint32_t)(age_ms + 1));
        }
    }

    // dbg(9, "toxav_video_send_frame_h264:res=%d,error=%d", (int)res, (int)error);
    return (jint)error;
}


JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1video_1send_1frame_1h264(JNIEnv *env, jobject thiz,
        jlong friend_number, jint frame_width_px, jint frame_height_px, jlong data_len)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if(av == NULL)
    {
        return (jint)-99;
    }

    TOXAV_ERR_SEND_FRAME error;
    bool res = toxav_video_send_frame_h264(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                           (uint16_t)frame_height_px,
                                           (uint8_t *)video_buffer_2,
                                           (uint32_t)data_len, &error);

    if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
    {
        // yieldcpu(1); // sleep 1 ms
        res = toxav_video_send_frame_h264(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                          (uint16_t)frame_height_px,
                                          (uint8_t *)video_buffer_2,
                                          (uint32_t)data_len, &error);

        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            yieldcpu(1); // sleep 1 ms
            res = toxav_video_send_frame_h264(av, (uint32_t)friend_number, (uint16_t)frame_width_px,
                                              (uint16_t)frame_height_px,
                                              (uint8_t *)video_buffer_2,
                                              (uint32_t)data_len, &error);
        }
    }

    // dbg(9, "toxav_video_send_frame_h264:res=%d,error=%d", (int)res, (int)error);
    return (jint)error;
}



/**
 * Send an audio frame to a friend.
 *
 * The expected format of the PCM data is: [s1c1][s1c2][...][s2c1][s2c2][...]...
 * Meaning: sample 1 for channel 1, sample 1 for channel 2, ...
 * For mono audio, this has no meaning, every sample is subsequent. For stereo,
 * this means the expected format is LRLRLR... with samples for left and right
 * alternating.
 *
 * @param friend_number The friend number of the friend to which to send an
 * audio frame.
 * @param pcm An array of audio samples. The size of this array must be
 * sample_count * channels.
 * @param sample_count Number of samples in this frame. Valid numbers here are
 * ((sample rate) * (audio length) / 1000), where audio length can be
 * 2.5, 5, 10, 20, 40 or 60 millseconds.
 * @param channels Number of audio channels. Supported values are 1 and 2.
 * @param sampling_rate Audio sampling rate used in this frame. Valid sampling
 * rates are 8000, 12000, 16000, 24000, or 48000.
 */
JNIEXPORT jint JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_toxav_1audio_1send_1frame(JNIEnv *env, jobject thiz,
        jlong friend_number, jlong sample_count, jint channels, jlong sampling_rate)
{
    TRACE_LOGGER();
    TOX_TAKE_AV(av);
    if (av == NULL)
    {
        return (jint)-99;
    }
    TOXAV_ERR_SEND_FRAME error = 0;

    if(__atomic_load_n(&global_toxav_valid, __ATOMIC_SEQ_CST) != true)
    {
        return (jint)TOXAV_ERR_SEND_FRAME_FRIEND_NOT_IN_CALL;
    }

    if(audio_buffer_pcm_1)
    {
        int16_t *pcm = (int16_t *)audio_buffer_pcm_1;
#if 0
        const int8_t *pcm2 = (int8_t *)pcm;
        dbg(9, "toxav_audio_send_frame: ch:%d r:%d c:%d - %d %d %d %d %d %d %d",
            (int)channels,
            (int)sampling_rate,
            (int)sample_count,
            (int8_t)pcm[0], (int8_t)pcm[1], (int8_t)pcm[2],
            (int8_t)pcm[3], (int8_t)pcm[4], (int8_t)pcm[5],
            (int8_t)pcm[6]);
#endif
        bool res = toxav_audio_send_frame(av, (uint32_t)friend_number, pcm, (size_t)sample_count,
                                          (uint8_t)channels, (uint32_t)sampling_rate, &error);


        if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
        {
            res = toxav_audio_send_frame(av, (uint32_t)friend_number, pcm, (size_t)sample_count,
                                              (uint8_t)channels, (uint32_t)sampling_rate, &error);

            if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
            {
                // yieldcpu(1); // sleep 1 ms
                res = toxav_audio_send_frame(av, (uint32_t)friend_number, pcm, (size_t)sample_count,
                                                  (uint8_t)channels, (uint32_t)sampling_rate, &error);

                if ((res == false) && (error == TOXAV_ERR_SEND_FRAME_SYNC))
                {
                    yieldcpu(1); // sleep 1 ms
                    res = toxav_audio_send_frame(av, (uint32_t)friend_number, pcm, (size_t)sample_count,
                                                      (uint8_t)channels, (uint32_t)sampling_rate, &error);
                }

            }
        }
    }

    return (jint)error;
}
// ------------------- AV -------------------
// ------------------- AV -------------------
// ------------------- AV -------------------



// ------------------- audio util function -------------------
// ------------------- audio util function -------------------
// ------------------- audio util function -------------------


void videocall_audio_alloc_peer_buffer()
{
    uint32_t num_peers = 1;
    global___audio_group_ret_buf = (int16_t *)calloc(1, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
    global___audio_group_temp_buf = (int16_t *)calloc(1, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);

    global_group_audio_peerbuffers_buffer =
                (int16_t *)calloc(1, (size_t)(num_peers * GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2));

    global_group_audio_peerbuffers_buffer_start_pos = (size_t *)calloc(1, (size_t)(num_peers * sizeof(size_t)));
    global_group_audio_peerbuffers_buffer_end_pos = (size_t *)calloc(1, (size_t)(num_peers * sizeof(size_t)));
    global_group_audio_peerbuffers = num_peers;
}

void videocall_audio_clear_peer_buffer()
{
    if (global___audio_group_ret_buf)
    {
        memset(global___audio_group_ret_buf, 0, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
    }
    if (global___audio_group_temp_buf)
    {
        memset(global___audio_group_temp_buf, 0, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
    }
    if (global_group_audio_peerbuffers_buffer)
    {
        memset(global_group_audio_peerbuffers_buffer, 0, 1 * GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
    }
}


void videocall_audio_free_peer_buffer()
{
    free(global_group_audio_peerbuffers_buffer);
    global_group_audio_peerbuffers_buffer = NULL;

    free(global___audio_group_ret_buf);
    global___audio_group_ret_buf = NULL;

    free(global___audio_group_temp_buf);
    global___audio_group_temp_buf = NULL;

    free(global_group_audio_peerbuffers_buffer_start_pos);
    global_group_audio_peerbuffers_buffer_start_pos = NULL;

    free(global_group_audio_peerbuffers_buffer_end_pos);
    global_group_audio_peerbuffers_buffer_end_pos = NULL;
}

// KHANDAQ (calls, 30.11): Pipe_getUsed() counts BYTES, two to a sample. Multiplied by two instead of
// divided, a request counted as ready with a quarter of it buffered, and the read that followed handed on
// the rest of a reused buffer: the end of an earlier frame, played again.
uint32_t videocall_audio_get_samples_in_buffer()
{
    uint32_t peernumber = 0;
    return (uint32_t)(Pipe_getUsed(
                &global_group_audio_peerbuffers_buffer_start_pos[peernumber],
                &global_group_audio_peerbuffers_buffer_end_pos[peernumber]) / 2);
}

uint32_t videocall_audio_any_have_sample_count_in_buffer_count(uint32_t sample_count)
{
    uint32_t ret = 0;

    uint32_t has_samples;
    has_samples = videocall_audio_get_samples_in_buffer();
    if (has_samples >= sample_count)
    {
        ret++;
    }

    return ret;
}

void videocall_audio_add_buffer(const int16_t *pcm, uint32_t num_samples)
{
    uint32_t peernumber = 0;

    size_t bytes_free = Pipe_getFree(global_group_audio_peerbuffers_buffer_start_pos + peernumber,
                                     global_group_audio_peerbuffers_buffer_end_pos + peernumber);

    if ((size_t)(num_samples * 2) > bytes_free)
    {
        // KHANDAQ (calls, 30.11): not enough space in the ringbuffer: the oldest audio goes, as much as the
        // new frame needs (whole stereo frames), not everything that was buffered.
        size_t drop = (size_t)(num_samples * 2) - bytes_free;
        drop = (drop + 3) & ~(size_t)3;
        const size_t used = Pipe_getUsed(global_group_audio_peerbuffers_buffer_start_pos + peernumber,
                                         global_group_audio_peerbuffers_buffer_end_pos + peernumber);
        if (drop >= used)
        {
            Pipe_reset(global_group_audio_peerbuffers_buffer_start_pos + peernumber,
                       global_group_audio_peerbuffers_buffer_end_pos + peernumber);
        }
        else
        {
            Pipe_updateIndex(global_group_audio_peerbuffers_buffer_start_pos + peernumber, drop);
        }
    }

    Pipe_write((const char*)pcm, (size_t)(num_samples * 2),
            global_group_audio_peerbuffers_buffer + (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * peernumber),
            global_group_audio_peerbuffers_buffer_start_pos + peernumber,
            global_group_audio_peerbuffers_buffer_end_pos + peernumber);
}

void videocall_audio_read_buffer(uint32_t num_samples, int16_t *ret_buffer)
{
    uint32_t peernumber = 0;

    if (!ret_buffer)
    {
        return;
    }

    const size_t got = Pipe_read((char *)ret_buffer, (size_t)(num_samples * 2),
            global_group_audio_peerbuffers_buffer,
            global_group_audio_peerbuffers_buffer + (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * peernumber),
            global_group_audio_peerbuffers_buffer_start_pos + peernumber,
            global_group_audio_peerbuffers_buffer_end_pos + peernumber);
    // KHANDAQ (calls, 30.11): what the ring did not have is silence, never what the buffer held before.
    if (got < (size_t)(num_samples * 2))
    {
        memset((char *)ret_buffer + got, 0, (size_t)(num_samples * 2) - got);
    }
}







void group_audio_alloc_peer_buffer(uint32_t global_group_audio_acitve_number)
{    
    TOX_TAKE(tox);
    if (tox == NULL)
    {
        return;
    }
    TOX_ERR_CONFERENCE_PEER_QUERY error;
    // dbg(9, "tox_conference_peer_count:START");
    uint32_t num_peers = tox_conference_peer_count(tox,
                                        global_group_audio_acitve_number,
                                        &error);
    // dbg(9, "tox_conference_peer_count:END");

    if (error == TOX_ERR_CONFERENCE_PEER_QUERY_OK)
    {
        // dbg(9, "AAA1");
        global___audio_group_ret_buf = (int16_t *)calloc(1, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
        global___audio_group_temp_buf = (int16_t *)calloc(1, GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);

        global_group_audio_peerbuffers_buffer =
                    (int16_t *)calloc(1, (size_t)(num_peers * GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2));
        // dbg(9, "bbb:001:global_group_audio_peerbuffers_buffer=%p", global_group_audio_peerbuffers_buffer);

        global_group_audio_peerbuffers_buffer_start_pos = (size_t *)calloc(1, (size_t)(num_peers * sizeof(size_t)));
        global_group_audio_peerbuffers_buffer_end_pos = (size_t *)calloc(1, (size_t)(num_peers * sizeof(size_t)));
        global_group_audio_peerbuffers = num_peers;
    }
}

void group_audio_free_peer_buffer()
{
    // FFF2
    // dbg(9, "FFF2");
    free(global_group_audio_peerbuffers_buffer);
    global_group_audio_peerbuffers_buffer = NULL;

    free(global___audio_group_ret_buf);
    global___audio_group_ret_buf = NULL;

    free(global___audio_group_temp_buf);
    global___audio_group_temp_buf = NULL;

    free(global_group_audio_peerbuffers_buffer_start_pos);
    global_group_audio_peerbuffers_buffer_start_pos = NULL;

    free(global_group_audio_peerbuffers_buffer_end_pos);
    global_group_audio_peerbuffers_buffer_end_pos = NULL;
}

uint32_t group_audio_get_samples_in_buffer(uint32_t peernumber)
{
    if (global_group_audio_acitve_num == -1)
    {
        return 0;
    }

    return (uint32_t)(Pipe_getUsed(
                &global_group_audio_peerbuffers_buffer_start_pos[peernumber],
                &global_group_audio_peerbuffers_buffer_end_pos[peernumber]) * 2);
}

// return how many buffers have more or equal to `sample_count` samples available to read
uint32_t group_audio_any_have_sample_count_in_buffer_count(uint32_t sample_count)
{
    uint32_t ret = 0;

    long i;
    uint32_t has_samples;
    for(i=0;i<global_group_audio_peerbuffers;i++)
    {
        has_samples = group_audio_get_samples_in_buffer(i);
        if (has_samples >= sample_count)
        {
            ret++;
        }
    }

    return ret;
}

// return: allocated new pcm16 buffer, caller needs to free it after use (buffer contains exactly `num_samples` mixed samples)
//         NULL -> some error
int16_t *group_audio_get_mixed_output_buffer(uint32_t num_samples)
{
    if (global_group_audio_acitve_num == -1)
    {
        return NULL;
    }

    // dbg(9, "group_audio_get_mixed_output_buffer:001");
    uint32_t num_bufs_ready = group_audio_any_have_sample_count_in_buffer_count(num_samples);
    // dbg(9, "group_audio_get_mixed_output_buffer:002");
    // dbg(9, "group_audio_get_mixed_output_buffer:num_bufs_ready=%d", num_bufs_ready);

    if (num_bufs_ready < 1)
    {
        return NULL;
    }

    const size_t buf_size = (size_t)(num_samples * 2);

    float damping_factor = 1; // (float)num_bufs_ready * 1.5f;
    if (damping_factor < 1)
    {
        damping_factor = 1;
    }
    // dbg(9, "damping_factor:1=%f", damping_factor);

    // ------------ change PCM volume here ------------
    if(audio_play_volume_percent_c < 100)
    {
        if(audio_play_volume_percent_c == 0)
        {
            return NULL;
        }
        else
        {
            damping_factor = damping_factor / volumeMultiplier;
            
            if(audio_play_volume_percent_c < 30)
            {
                damping_factor = damping_factor * 4;
            }
            else if(audio_play_volume_percent_c < 20)
            {
                damping_factor = damping_factor * 7;
            }

            // dbg(9, "damping_factor:2=%f mult=%f vol=%d", damping_factor, volumeMultiplier, audio_play_volume_percent_c);
        }
    }
    // ------------ change PCM volume here ------------



    int16_t *ret_buf = global___audio_group_ret_buf; // (int16_t *)calloc(1, buf_size * 2);
    memset((void *)ret_buf, 0, buf_size);
    //if (!ret_buf)
    //{
    //    return NULL;
    //}

    int16_t *temp_buf = global___audio_group_temp_buf; // (int16_t *)calloc(1, buf_size * 2);

    //if (!temp_buf)
    //{
    //    // FFF3
    //    // dbg(9, "FFF3");
    //    // free(ret_buf);
    //    return NULL;
    //}

    long i;
    uint32_t has_samples;
    for(i=0;i<global_group_audio_peerbuffers;i++)
    {
        has_samples = group_audio_get_samples_in_buffer(i);
        if (has_samples >= num_samples)
        {
            // read and mix from this buffer
            memset((void *)temp_buf, 0, buf_size);
            group_audio_read_buffer((uint32_t)(i), num_samples, temp_buf);

            // ------ now mix it ---------------------------------
            uint32_t j;
            for(j=0;j<num_samples;j++)
            {
                int32_t mixed_sample = (int32_t)ret_buf[j] + (int32_t)( (int32_t)temp_buf[j] / (int32_t)damping_factor );

                if (mixed_sample > INT16_MAX)
                {
                    ret_buf[j] = INT16_MAX;
                }
                else if (mixed_sample < INT16_MIN)
                {
                    ret_buf[j] = INT16_MIN;
                }
                else
                {
                    ret_buf[j] = (int16_t)mixed_sample;
                }
            }
            // ------ now mix it ---------------------------------
        }
    }

    // dbg(9, "group_audio_get_mixed_output_buffer:088");
    // FFF4
    // dbg(9, "FFF4");
    // free(temp_buf);
    // dbg(9, "group_audio_get_mixed_output_buffer:099");

    return ret_buf;
}

void group_audio_add_buffer(uint32_t peernumber, int16_t *pcm, uint32_t num_samples)
{
    if (global_group_audio_acitve_num == -1)
    {
        return;
    }
    
    if ((long)peernumber >= global_group_audio_peerbuffers)
    {
        return;
    }

    size_t bytes_free = Pipe_getFree(global_group_audio_peerbuffers_buffer_start_pos + peernumber,
                                     global_group_audio_peerbuffers_buffer_end_pos + peernumber);

    if ((size_t)(num_samples * 2) > bytes_free)
    {
        // not enough space in the ringbuffer
        // dbg(9, "group_audio_add_buffer:not enough space in the ringbuffer");
        Pipe_reset(global_group_audio_peerbuffers_buffer_start_pos + peernumber,
                   global_group_audio_peerbuffers_buffer_end_pos + peernumber);
    }

    // dbg(9, "bbb:002:global_group_audio_peerbuffers_buffer=%p", global_group_audio_peerbuffers_buffer);

    Pipe_write((const char*)pcm, (size_t)(num_samples * 2),
            global_group_audio_peerbuffers_buffer + (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * peernumber),
            global_group_audio_peerbuffers_buffer_start_pos + peernumber,
            global_group_audio_peerbuffers_buffer_end_pos + peernumber);
}

void group_audio_read_buffer(uint32_t peernumber, uint32_t num_samples, int16_t *ret_buffer)
{
    // dbg(9, "group_audio_read_buffer:001");

    if ((long)peernumber >= global_group_audio_peerbuffers)
    {
        return;
    }

    if (!ret_buffer)
    {
        // dbg(9, "group_audio_read_buffer:002");
        return;
    }

    if (global_group_audio_acitve_num == -1)
    {
        // dbg(9, "group_audio_read_buffer:003");
        return;
    }

    // dbg(9, "group_audio_read_buffer:004");
    // dbg(9, "bbb:003:global_group_audio_peerbuffers_buffer=%p", global_group_audio_peerbuffers_buffer);

    Pipe_read((char *)ret_buffer, (size_t)(num_samples * 2),
            global_group_audio_peerbuffers_buffer,
            global_group_audio_peerbuffers_buffer + (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * peernumber),
            global_group_audio_peerbuffers_buffer_start_pos + peernumber,
            global_group_audio_peerbuffers_buffer_end_pos + peernumber);

    // dbg(9, "group_audio_read_buffer:005");
}

float interpolate_linear(int16_t start, int16_t end, float interpolation_position)
{
    if (interpolation_position <= 0.0)
    {
        return (float)start;
    }
    else if (interpolation_position >= 1.0)
    {
        return (float)end;
    }
    else
    {
        return (
                ((1.0f - interpolation_position) * (float)start)
                +
                (interpolation_position * (float)end)
               );
    }
}


// allowed input sample rates: 8000, 12000, 16000, 24000, 48000
//
// return: allocated new pcm16 buffer, caller needs to free it after use
//         NULL -> some error
int16_t *upsample_to_48khz(int16_t *pcm, size_t sample_count, uint8_t channels, uint32_t sampling_rate, uint32_t *sample_count_new)
{    
    if (sample_count < 2)
    {
        return NULL;
    }

    int upsample_factor = 1;

    if (sampling_rate == 8000)
    {
        upsample_factor = 6;
    }
    else if (sampling_rate == 12000)
    {
        upsample_factor = 4;
    }
    else if (sampling_rate == 16000)
    {
        upsample_factor = 3;
    }
    else if (sampling_rate == 24000)
    {
        upsample_factor = 2;
    }
    else if (sampling_rate == 48000)
    {
        upsample_factor = 1;
    }
    else
    {
        return NULL;
    }
    
    if (!sample_count_new)
    {
        return NULL;
    }
    
    *sample_count_new = sample_count * upsample_factor;

    int32_t new_buffer_byte_size = (*sample_count_new) * 2;
    int16_t *new_pcm_buffer = calloc(1, (size_t)new_buffer_byte_size); // 48kHz , mono, PCM Int16 signed
    memset(new_pcm_buffer, 0, new_buffer_byte_size);
    int16_t *new_pcm_buffer_pos = new_pcm_buffer;

    int32_t i;
    int32_t j;
    int16_t *pcm_next;

    if ((sampling_rate == 48000) && (channels == 2))
    {
        pcm_next = pcm;
        for (i = 0; i < (int32_t)sample_count; i++)
        {
            // copy each int16 sample from the LEFT channel to the result buffer
            memcpy(new_pcm_buffer_pos, pcm_next, 2);
            pcm_next++; // current sample for RIGHT channel
            pcm_next++; // next sample for LEFT channel
            new_pcm_buffer_pos++; // advance result buffer
        }

        return new_pcm_buffer;
    }


    for (i = 0; i < ((int32_t)sample_count - 1); i++)
    {
        pcm_next = pcm + 1;
        if (channels == 2)
        {
            pcm_next++;
        }

        for (j = 0; j < upsample_factor; j++)
        {

#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wbad-function-cast"
            // we are converting the returned "float" to "int16_t"
            *new_pcm_buffer_pos = (int16_t)interpolate_linear(*pcm, *pcm_next, j/upsample_factor);
#pragma GCC diagnostic pop

            new_pcm_buffer_pos++;
        }

        pcm++;
        if (channels == 2)
        {
            pcm++;
        }
    }

    *new_pcm_buffer_pos = *pcm;
    return new_pcm_buffer;
}


void Pipe_reset(size_t *_rptr, size_t *_wptr)
{
    *_wptr = 0;
    *_rptr = 0;
}

size_t Pipe_read(char* data, size_t bytes, void * check_buf, void *_buf, size_t *_rptr, size_t *_wptr)
{
    if (!data)
    {
        return 0;
    }

    if (!check_buf)
    {
        return 0;
    }

    bytes = min(bytes, Pipe_getUsed(_rptr, _wptr));
    const size_t bytes_read1 = min(bytes, (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2) - (*_rptr));
    // dbg(9, "Pipe_read:006:data=%p check_buf=%p _buf=%p _rptr=%p, _rptr=%d bytes_read1=%d bytes=%d", data, check_buf, _buf, _rptr, (int)(*_rptr), bytes_read1, bytes);
    memcpy(data, (char *)_buf + (*_rptr), bytes_read1);
    memcpy(data + bytes_read1, _buf, bytes - bytes_read1);
    Pipe_updateIndex(_rptr, bytes);

    return bytes;
}

size_t Pipe_write(const char* data, size_t bytes, void *_buf, size_t *_rptr, size_t *_wptr)
{

    if (!data)
    {
        return 0;
    }

    if (!_buf)
    {
        return 0;
    }

    bytes = min(bytes, Pipe_getFree(_rptr, _wptr));
    const size_t bytes_write1 = min(bytes, (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2) - *_wptr); 
    memcpy((char *)_buf + *_wptr, data, bytes_write1);
    memcpy(_buf, data + bytes_write1, bytes - bytes_write1);
    Pipe_updateIndex(_wptr, bytes);


    return bytes;
}

void Pipe_dump(void *_buf)
{
    printf("buf=");
    int i;
    for (i=0;i<(GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);i++)
    {
        printf("%d;", ((uint8_t *)_buf)[i]);
    }
    printf("\n");
}

size_t Pipe_getUsed(size_t *_rptr, size_t *_wptr)
{
    if (*_wptr >= *_rptr)
    {
        return *_wptr - *_rptr;
    }
    else
    {
        return (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2) - *_rptr + *_wptr;
    }
}

void Pipe_updateIndex(size_t *index, size_t bytes)
{
    if (bytes >= (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2) - *index)
    {
        *index = *index + bytes - (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
    }
    else
    {
        *index = *index + bytes;
    }
}

size_t Pipe_getFree(size_t *_rptr, size_t *_wptr)
{
    return ((GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2) - 1 - *_wptr + *_rptr) % (GROUPAUDIO_PCM_BUFFER_SIZE_SAMPLES * 2);
}



// ------------------- audio util function -------------------
// ------------------- audio util function -------------------
// ------------------- audio util function -------------------



// --------------- _toxfuncs_ ---------------
// --------------- _toxfuncs_ ---------------
// --------------- _toxfuncs_ ---------------


JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_getNativeLibTOXGITHASH(JNIEnv *env, jobject thiz)
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunreachable-code-return"

    TRACE_LOGGER();

#if defined(TOX_GIT_COMMIT_HASH)
    if (strlen(TOX_GIT_COMMIT_HASH) < 2)
    {
        return (*env)->NewStringUTF(env, "00000002");
    }
    else
    {
        return (*env)->NewStringUTF(env, TOX_GIT_COMMIT_HASH);
    }
#else
    return (*env)->NewStringUTF(env, "00000001");
#endif

#pragma GCC diagnostic pop
}


JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_getNativeLibGITHASH(JNIEnv *env, jobject thiz)
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunreachable-code-return"

    TRACE_LOGGER();

#if defined(GIT_HASH)
    if (strlen(GIT_HASH) < 2)
    {
        return (*env)->NewStringUTF(env, "00000002");
    }
    else
    {
        return (*env)->NewStringUTF(env, GIT_HASH);
    }
#else
    return (*env)->NewStringUTF(env, "00000001");
#endif

#pragma GCC diagnostic pop
}

// JNIEXPORT void JNICALL
// Java_com_zoffcc_applications_trifa_MainActivity_toxloop(JNIEnv* env, jobject thiz)
// {
//  _main_();
// }

// ------------------------------------------------------------------------------------------------
// taken from:
// https://github.com/googlesamples/android-ndk/blob/master/hello-jni/app/src/main/cpp/hello-jni.c
// ------------------------------------------------------------------------------------------------


JNIEXPORT jstring JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_getNativeLibAPI(JNIEnv *env, jobject thiz)
{
    TRACE_LOGGER();

#if defined(__arm__)
#if defined(__ARM_ARCH_7A__)
#if defined(__ARM_NEON__)
#if defined(__ARM_PCS_VFP)
#define ABI "armeabi-v7a/NEON (hard-float)"
#else
#define ABI "armeabi-v7a/NEON"
#endif
#else
#if defined(__ARM_PCS_VFP)
#define ABI "armeabi-v7a (hard-float)"
#else
#define ABI "armeabi-v7a"
#endif
#endif
#else
#define ABI "armeabi"
#endif
#elif defined(__i386__)
#define ABI "x86"
#elif defined(__x86_64__)
#define ABI "x86_64"
#elif defined(__mips64)  /* mips64el-* toolchain defines __mips__ too */
#define ABI "mips64"
#elif defined(__mips__)
#define ABI "mips"
#elif defined(__aarch64__)
#define ABI "arm64-v8a"
#else
#define ABI "unknown"
#endif
    return (*env)->NewStringUTF(env, "Native Code Compiled with ABI:" ABI "");
}


// ------------- JNI -------------
// ------------- JNI -------------
// ------------- JNI -------------


// ----------- produce a Crash to test Crash Detector -----------
// ----------- produce a Crash to test Crash Detector -----------
// ----------- produce a Crash to test Crash Detector -----------
// void Java_com_zoffcc_applications_trifa_MainActivity_AppCrashC__XX_real(JNIEnv* env, jobject thiz) __attribute__((optimize("-O0")));
// void Java_com_zoffcc_applications_trifa_MainActivity_AppCrashC__XX_real(JNIEnv* env, jobject thiz) __attribute__((optimize("O0")));
void Java_com_zoffcc_applications_trifa_MainActivity_AppCrashC__XX_real(JNIEnv *env, jobject thiz)
{
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wnull-dereference"

    // int i = 3;
    // i = (1 / 0);
    char *name = NULL;
    name = (char *)0;
    name = "ekrpowekrp";
    int *pi;
    int c;
    pi = NULL;
    c = *pi;
    int *x = NULL;
    int y = *x;
    y = y + 1;
    *(long *)0 = 0xDEADBEEF;

#pragma GCC diagnostic pop
}

JNIEXPORT void JNICALL
Java_com_zoffcc_applications_trifa_MainActivity_AppCrashC(JNIEnv *env, jobject thiz)
{
    Java_com_zoffcc_applications_trifa_MainActivity_AppCrashC__XX_real(env, thiz);
}
// ----------- produce a Crash to test Crash Detector -----------
// ----------- produce a Crash to test Crash Detector -----------
// ----------- produce a Crash to test Crash Detector -----------






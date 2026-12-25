/*
 * KHANDAQ (task 48, docs/NETWORK.md rule 64): the tox instance, its ToxAV and the coders of a group's video and audio,
 * as the calls of jni-c-toxcore.c take them, and their end. tox_kill freed them while a call of another thread was
 * still in toxcore with them, as the screen of a group member, the send thread of a group file or a check does: it
 * read memory freed under it, or a NULL that toxcore never checks.
 *
 * A call takes each it needs once, at its start (TOX_TAKE and the others): it reads the pointer, and with nothing there
 * it returns its error value at once, counting nothing, and calls toxcore with nothing. Else it counts itself among
 * the calls under way and reads the pointer again: it uses it only when it is still the one it read first, and keeps
 * it to its end, when it counts itself out (the cleanup of the counted variable runs at every return); when it is gone
 * it returns its error value at once, which counts it out. tox_use_retire takes all four away first, so that no call
 * that begins later gets them, and then waits for the calls under way to end, TOX_USE_WAIT_MS at most: only then may
 * they be freed. When a call has not ended by then they are never freed, and the log says so: a leak of one instance
 * on a call that hangs, rather than a use after free.
 *
 * The count comes between the two reads, and the exchange before the wait, all sequentially consistent: a call that
 * uses a pointer read it the second time after its count and before the exchange, so the wait sees it counted. A call
 * that begins once they are taken away counts nothing, so calls that keep coming do not hold the wait up; one that
 * read a pointer before the exchange and counts itself after it holds it up only until it returns, at once, as its
 * second read finds nothing. When that read finds the same address made again by a later session, the call keeps that
 * instance, counted before the next exchange, which waits for it. The tox thread itself calls tox_kill after its loop,
 * with no call of its own under way.
 *
 * Only jni-c-toxcore.c includes it, after <tox/tox.h> and <tox/toxav.h>, and the tests of its functions
 * (test/tox_use_test.c, and test/tox_reads_test.c, which builds without toxav.h).
 */
#ifndef KHANDAQ_TOX_USE_H
#define KHANDAQ_TOX_USE_H

#include <stdbool.h>
#include <stddef.h>
#include <time.h>
#include <unistd.h>

/* ToxAV, as toxav.h names it. */
#ifndef TOXAV_DEFINED
#define TOXAV_DEFINED
typedef struct ToxAV ToxAV;
#endif

/* How long tox_use_retire waits for the calls under way to end. */
#define TOX_USE_WAIT_MS 2000

/* What the calls take: only through the functions of this file. */
static Tox *tox_global = NULL;
static ToxAV *tox_av_global = NULL;
static void *tox_av_ngc_vcoders_global = NULL;
static void *tox_av_ngc_acoders_global = NULL;
/* The calls under way that hold one of them, each take that holds one counted once. */
static int tox_use_calls = 0;

/* A take that found one: counted among the calls under way, *counted says so. */
static inline void tox_use_count(int *counted)
{
    (void)__atomic_add_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST);
    *counted = 1;
}

/* A take counted out at the end of its block, the cleanup of its counted variable, when it was counted. */
static inline void tox_use_end(int *counted)
{
    if (*counted)
    {
        (void)__atomic_sub_fetch(&tox_use_calls, 1, __ATOMIC_SEQ_CST);
    }
}

/*
 * The reads of a take, with its count between them. Two holds, which only a test defines, stop a take there:
 * TOX_USE_TEST_PAUSE_UNCOUNTED between its first read and its count, where tox_use_retire must not wait for it and the
 * take must not give what it read; TOX_USE_TEST_PAUSE between its second read and its use, where tox_use_retire must
 * find it counted.
 */
static inline Tox *tox_use_tox(int *counted)
{
    Tox *const tox = __atomic_load_n(&tox_global, __ATOMIC_SEQ_CST);
    if (tox == NULL)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE_UNCOUNTED
    TOX_USE_TEST_PAUSE_UNCOUNTED();
#endif
    tox_use_count(counted);
    if (__atomic_load_n(&tox_global, __ATOMIC_SEQ_CST) != tox)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE
    TOX_USE_TEST_PAUSE();
#endif
    return tox;
}

static inline ToxAV *tox_use_av(int *counted)
{
    ToxAV *const av = __atomic_load_n(&tox_av_global, __ATOMIC_SEQ_CST);
    if (av == NULL)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE_UNCOUNTED
    TOX_USE_TEST_PAUSE_UNCOUNTED();
#endif
    tox_use_count(counted);
    if (__atomic_load_n(&tox_av_global, __ATOMIC_SEQ_CST) != av)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE
    TOX_USE_TEST_PAUSE();
#endif
    return av;
}

static inline void *tox_use_vcoders(int *counted)
{
    void *const vcoders = __atomic_load_n(&tox_av_ngc_vcoders_global, __ATOMIC_SEQ_CST);
    if (vcoders == NULL)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE_UNCOUNTED
    TOX_USE_TEST_PAUSE_UNCOUNTED();
#endif
    tox_use_count(counted);
    if (__atomic_load_n(&tox_av_ngc_vcoders_global, __ATOMIC_SEQ_CST) != vcoders)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE
    TOX_USE_TEST_PAUSE();
#endif
    return vcoders;
}

static inline void *tox_use_acoders(int *counted)
{
    void *const acoders = __atomic_load_n(&tox_av_ngc_acoders_global, __ATOMIC_SEQ_CST);
    if (acoders == NULL)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE_UNCOUNTED
    TOX_USE_TEST_PAUSE_UNCOUNTED();
#endif
    tox_use_count(counted);
    if (__atomic_load_n(&tox_av_ngc_acoders_global, __ATOMIC_SEQ_CST) != acoders)
    {
        return NULL;
    }
#ifdef TOX_USE_TEST_PAUSE
    TOX_USE_TEST_PAUSE();
#endif
    return acoders;
}

#define TOX_USE_JOIN2(a, b) a##b
#define TOX_USE_JOIN(a, b) TOX_USE_JOIN2(a, b)
/* The count of a take: set by its take when it holds one, out at the end of the block. One take on a line. */
#define TOX_USE_CALL TOX_USE_JOIN(tox_use_call_, __LINE__)
#define TOX_USE_COUNTED int TOX_USE_CALL __attribute__((cleanup(tox_use_end))) = 0

/* A call's take, at its start, followed by its check for NULL. */
#define TOX_TAKE(tox) TOX_USE_COUNTED; Tox *const tox = tox_use_tox(&TOX_USE_CALL)
#define TOX_TAKE_AV(av) TOX_USE_COUNTED; ToxAV *const av = tox_use_av(&TOX_USE_CALL)
#define TOX_TAKE_VCODERS(vcoders) TOX_USE_COUNTED; void *const vcoders = tox_use_vcoders(&TOX_USE_CALL)
#define TOX_TAKE_ACODERS(acoders) TOX_USE_COUNTED; void *const acoders = tox_use_acoders(&TOX_USE_CALL)

/* What init gives the calls, each when it is made, as init set the globals. */
static inline void tox_use_publish_tox(Tox *tox)
{
    __atomic_store_n(&tox_global, tox, __ATOMIC_SEQ_CST);
}

static inline void tox_use_publish_av(ToxAV *av)
{
    __atomic_store_n(&tox_av_global, av, __ATOMIC_SEQ_CST);
}

static inline void tox_use_publish_coders(void *vcoders, void *acoders)
{
    __atomic_store_n(&tox_av_ngc_vcoders_global, vcoders, __ATOMIC_SEQ_CST);
    __atomic_store_n(&tox_av_ngc_acoders_global, acoders, __ATOMIC_SEQ_CST);
}

/* The whole milliseconds since *start, never more than have passed: counted in nanoseconds, then divided. */
static inline long tox_use_ms_since(const struct timespec *start)
{
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    const long long ns = (long long)(now.tv_sec - start->tv_sec) * 1000000000LL +
                         (long long)(now.tv_nsec - start->tv_nsec);
    return (long)(ns / 1000000LL);
}

/*
 * tox_kill's end of the four: takes them away, into the arguments, and waits for the calls under way to end. True when
 * they did: then the four are the caller's to free. False when *under_way calls had not ended after TOX_USE_WAIT_MS:
 * then none of them may be freed, ever. *waited_ms is how long it waited.
 */
static inline bool tox_use_retire(Tox **tox, ToxAV **av, void **vcoders, void **acoders, int *under_way,
                                   long *waited_ms)
{
    *tox = __atomic_exchange_n(&tox_global, NULL, __ATOMIC_SEQ_CST);
    *av = __atomic_exchange_n(&tox_av_global, NULL, __ATOMIC_SEQ_CST);
    *vcoders = __atomic_exchange_n(&tox_av_ngc_vcoders_global, NULL, __ATOMIC_SEQ_CST);
    *acoders = __atomic_exchange_n(&tox_av_ngc_acoders_global, NULL, __ATOMIC_SEQ_CST);
    struct timespec start;
    clock_gettime(CLOCK_MONOTONIC, &start);
    for (;;)
    {
        const int calls = __atomic_load_n(&tox_use_calls, __ATOMIC_SEQ_CST);
        const long waited = tox_use_ms_since(&start);
        if (calls == 0)
        {
            *under_way = 0;
            *waited_ms = waited;
            return true;
        }
        if (waited >= TOX_USE_WAIT_MS)
        {
            *under_way = calls;
            *waited_ms = waited;
            return false;
        }
        usleep(1000);
    }
}

#endif

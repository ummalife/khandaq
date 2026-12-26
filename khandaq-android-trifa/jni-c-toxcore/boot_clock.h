/*
 * KHANDAQ (NET-09, docs/NETWORK.md rule 65): the clock the JNI library gives toxcore (Tox_System's
 * mono_time_callback, set by create_tox before each of its tox_new), in milliseconds: CLOCK_BOOTTIME, the clock of
 * SystemClock.elapsedRealtime, which goes on while the device sleeps. By itself toxcore reads CLOCK_MONOTONIC, which
 * stops then, so that its timeouts missed a sleep while its friends' went on. A kernel that does not read
 * CLOCK_BOOTTIME gives CLOCK_MONOTONIC, as toxcore read by itself; a kernel reads it or not for as long as it runs, so
 * a running toxcore never changes its clock.
 *
 * KHANDAQ_CLOCK_GETTIME stands for clock_gettime: test/boot_clock_test.c gives it clocks of its own.
 */
#ifndef KHANDAQ_BOOT_CLOCK_H
#define KHANDAQ_BOOT_CLOCK_H

#include <stdint.h>
#include <time.h>

#ifndef CLOCK_BOOTTIME
/* Linux's number of the clock, for a C library that does not name it. */
#define CLOCK_BOOTTIME 7
#endif

#ifndef KHANDAQ_CLOCK_GETTIME
#define KHANDAQ_CLOCK_GETTIME clock_gettime
#endif

/* toxcore's time in whole milliseconds, as toxcore counts its own; user_data is not read. */
static uint64_t khandaq_boot_clock_ms(void *user_data)
{
    struct timespec now = {0, 0};

    (void)user_data;

    if (KHANDAQ_CLOCK_GETTIME((clockid_t)CLOCK_BOOTTIME, &now) != 0)
    {
        KHANDAQ_CLOCK_GETTIME(CLOCK_MONOTONIC, &now);
    }

    return 1000ULL * (uint64_t)now.tv_sec + (uint64_t)now.tv_nsec / 1000000ULL;
}

/* For the log of create_tox: 1 when the kernel reads CLOCK_BOOTTIME, 0 when toxcore's clock is CLOCK_MONOTONIC. */
static int khandaq_boot_clock_counts_sleep(void)
{
    struct timespec now = {0, 0};

    return (KHANDAQ_CLOCK_GETTIME((clockid_t)CLOCK_BOOTTIME, &now) == 0) ? 1 : 0;
}

#endif /* KHANDAQ_BOOT_CLOCK_H */

/*
 * KHANDAQ (docs/NETWORK.md rule 65): khandaq_boot_clock_ms (boot_clock.h), the clock the JNI library gives toxcore, on
 * clocks of the test: CLOCK_BOOTTIME, which goes on while the device sleeps, as long as the kernel reads it, and
 * CLOCK_MONOTONIC, which stops then, when it does not (EINVAL). Standard C and POSIX; run_boot_clock_test.sh builds and
 * runs it.
 */
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <time.h>

#ifndef CLOCK_BOOTTIME
#define CLOCK_BOOTTIME 7
#endif

/* The clocks of the test, and whether the kernel of the test reads CLOCK_BOOTTIME. */
static struct timespec boot_now;
static struct timespec monotonic_now;
static int boot_read = 1;
static int boot_asked;

static int test_clock_gettime(clockid_t clock, struct timespec *now)
{
    if (clock == CLOCK_BOOTTIME) {
        ++boot_asked;

        if (!boot_read) {
            errno = EINVAL;
            return -1;
        }

        *now = boot_now;
        return 0;
    }

    if (clock == CLOCK_MONOTONIC) {
        *now = monotonic_now;
        return 0;
    }

    errno = EINVAL;
    return -1;
}

#define KHANDAQ_CLOCK_GETTIME test_clock_gettime
#include "../boot_clock.h"

static int failures;

static void expect(const char *what, uint64_t got, uint64_t want)
{
    if (got == want) {
        printf("ok:   %s: %llu\n", what, (unsigned long long)got);
    } else {
        printf("FAIL: %s: %llu, expected %llu\n", what, (unsigned long long)got, (unsigned long long)want);
        ++failures;
    }
}

static void set(struct timespec *clock, long long sec, long nsec)
{
    clock->tv_sec = (time_t)sec;
    clock->tv_nsec = nsec;
}

int main(void)
{
    int user_data = 7;

    /* The device has run 5000 s since it started, 1200 s of them asleep. */
    set(&boot_now, 5000, 999999999);
    set(&monotonic_now, 3800, 0);
    expect("CLOCK_BOOTTIME read, in whole milliseconds", khandaq_boot_clock_ms(NULL), 5000999ULL);
    expect("user data not read", khandaq_boot_clock_ms(&user_data), 5000999ULL);

    /* A sleep of 10 minutes: CLOCK_MONOTONIC stands, toxcore's clock goes on. */
    const uint64_t before = khandaq_boot_clock_ms(NULL);
    set(&boot_now, 5600, 999999999);
    expect("a sleep of 10 minutes counted", khandaq_boot_clock_ms(NULL) - before, 600000ULL);

    /* A clock far from its start fits: 136 years of seconds and their milliseconds, where time_t holds them. */
    if (sizeof(time_t) > 4) {
        set(&boot_now, 4294967296LL, 1000000);
        expect("no wrap past 2^32 s", khandaq_boot_clock_ms(NULL), 4294967296001ULL);
    } else {
        printf("ok:   no wrap past 2^32 s: not run, time_t has 32 bits here\n");
    }

    /* A kernel without CLOCK_BOOTTIME: CLOCK_MONOTONIC, as toxcore read by itself. */
    boot_read = 0;
    boot_asked = 0;
    set(&monotonic_now, 3800, 500000);
    expect("CLOCK_MONOTONIC without CLOCK_BOOTTIME", khandaq_boot_clock_ms(NULL), 3800000ULL);
    expect("CLOCK_BOOTTIME asked first", (uint64_t)boot_asked, 1ULL);

    /* What create_tox logs of it. */
    expect("the log: the clock does not count the sleep", (uint64_t)khandaq_boot_clock_counts_sleep(), 0ULL);
    boot_read = 1;
    expect("the log: the clock counts the sleep", (uint64_t)khandaq_boot_clock_counts_sleep(), 1ULL);

    if (failures != 0) {
        printf("boot clock: %d check(s) failed\n", failures);
        return 1;
    }

    printf("boot clock: ok\n");
    return 0;
}

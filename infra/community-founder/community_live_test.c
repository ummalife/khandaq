/*
 * The file of the members online for khandaq.org (community_live.h): its text, how it is written and when the
 * founder writes it. Every case runs in a folder of its own under /tmp, with the founder's umask (0077). No Tox
 * instance and no network.
 *
 * Prints each case that fails, with its first check that fails, then "N cases, F failed"; exits 1 when any fails.
 */

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#include "community_live.h"

/* 1 January 2026, 00:00 UTC. */
#define AT INT64_C(1767225600)

#define OLD_TEXT "{\"online\":5,\"at\":1}\n"
#define NEW_TEXT "{\"online\":98,\"at\":1767225600}\n"

/* ---------------------------------------------------------------------------------------------- */
/* the folder of a case                                                                            */
/* ---------------------------------------------------------------------------------------------- */

static char g_dir[64];
static char g_path[128];

/* A path in the folder of the case; the one buffer, so a path is used before the next is made. */
static const char *in_dir(const char *name)
{
    snprintf(g_path, sizeof g_path, "%s/%s", g_dir, name);
    return g_path;
}

/* The whole file into buf, NUL-terminated; its length, or -1. */
static long read_text(const char *path, char *buf, size_t cap)
{
    buf[0] = 0;
    FILE *f = fopen(path, "rb");
    if (!f) {
        return -1;
    }
    const size_t n = fread(buf, 1, cap - 1, f);
    fclose(f);
    buf[n] = 0;
    return (long)n;
}

static void put_text(const char *path, const char *text)
{
    FILE *f = fopen(path, "wb");
    if (f) {
        fputs(text, f);
        fclose(f);
    }
}

/* The entries of the folder of the case, "." and ".." left out. */
static int entries(void)
{
    DIR *d = opendir(g_dir);
    if (!d) {
        return -1;
    }
    int n = 0;
    const struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        if (strcmp(e->d_name, ".") != 0 && strcmp(e->d_name, "..") != 0) {
            n++;
        }
    }
    closedir(d);
    return n;
}

/* Everything in the folder of the case goes, then the folder. */
static void clear_dir(void)
{
    DIR *d = opendir(g_dir);
    if (d) {
        const struct dirent *e;
        /* The folder, a slash, and the longest name an entry can have. */
        char path[sizeof g_dir + 1 + sizeof e->d_name];
        while ((e = readdir(d)) != NULL) {
            if (strcmp(e->d_name, ".") != 0 && strcmp(e->d_name, "..") != 0) {
                snprintf(path, sizeof path, "%s/%s", g_dir, e->d_name);
                unlink(path);
            }
        }
        closedir(d);
    }
    rmdir(g_dir);
}

/* ---------------------------------------------------------------------------------------------- */
/* the cases                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

static const char *g_case;
static unsigned g_case_failures;

static void check(bool ok, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static void check(bool ok, const char *fmt, ...)
{
    if (ok) {
        return;
    }
    if (g_case_failures++ > 0) {
        return;
    }
    printf("FAIL %s: ", g_case);
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
    printf("\n");
}

static void case_the_text_is_the_count_and_the_time_alone(void)
{
    char text[LIVE_TEXT_MAX];
    size_t n = live_text(text, 98, AT);
    check(n == strlen(NEW_TEXT) && strcmp(text, NEW_TEXT) == 0, "98 at 1767225600: %s", text);
    n = live_text(text, 0, 0);
    check(n == 20 && strcmp(text, "{\"online\":0,\"at\":0}\n") == 0, "0 at 0: %s", text);
}

static void case_a_write_leaves_the_text_readable_by_all(void)
{
    const char *path = in_dir("online.json");
    check(live_write(path, 98, AT), "not written: %s", strerror(errno));
    char got[128];
    check(read_text(path, got, sizeof got) == (long)strlen(NEW_TEXT) && strcmp(got, NEW_TEXT) == 0, "the file: %s",
          got);
    struct stat st;
    check(stat(path, &st) == 0 && (st.st_mode & 07777) == 0644, "mode %o under the umask 0077, not 0644",
          (unsigned)(st.st_mode & 07777));
}

static void case_a_write_replaces_the_file_whole(void)
{
    const char *path = in_dir("online.json");
    put_text(path, OLD_TEXT);
    const int old = open(path, O_RDONLY);
    struct stat before;
    check(old >= 0 && fstat(old, &before) == 0, "the old file did not open");
    check(live_write(path, 98, AT), "not written: %s", strerror(errno));
    char got[128];
    const ssize_t n = old >= 0 ? pread(old, got, sizeof got - 1, 0) : -1;
    got[n > 0 ? n : 0] = 0;
    check(strcmp(got, OLD_TEXT) == 0, "the file open before the write reads %s", got);
    struct stat after;
    check(stat(path, &after) == 0 && after.st_ino != before.st_ino, "the file was written over, not replaced");
    check(read_text(path, got, sizeof got) > 0 && strcmp(got, NEW_TEXT) == 0, "the file: %s", got);
    if (old >= 0) {
        close(old);
    }
}

static void case_nothing_is_left_beside_the_file(void)
{
    const char *path = in_dir("online.json");
    for (unsigned i = 0; i < 3; i++) {
        check(live_write(path, i, AT + i), "write %u: %s", i, strerror(errno));
    }
    check(entries() == 1, "%d entries in the folder after three writes", entries());
}

static int g_syncs;
static bool g_sync_saw_text;
static bool g_sync_saw_old;

/* fsync, after a look at the new file and at the path. */
static int spy_sync(int fd)
{
    g_syncs++;
    char got[128];
    const ssize_t n = pread(fd, got, sizeof got - 1, 0);
    got[n > 0 ? n : 0] = 0;
    g_sync_saw_text = strcmp(got, NEW_TEXT) == 0;
    char now[128];
    g_sync_saw_old = read_text(in_dir("online.json"), now, sizeof now) > 0 && strcmp(now, OLD_TEXT) == 0;
    return fsync(fd);
}

static void case_the_text_is_on_the_device_before_it_replaces_the_file(void)
{
    const char *path = in_dir("online.json");
    put_text(path, OLD_TEXT);
    g_syncs = 0;
    g_sync_saw_text = g_sync_saw_old = false;
    check(live_write_with(path, 98, AT, spy_sync), "not written: %s", strerror(errno));
    check(g_syncs == 1, "%d syncs, not 1", g_syncs);
    check(g_sync_saw_text, "the file synced did not hold the whole text");
    check(g_sync_saw_old, "the path held something else than the old text while the new file was synced");
}

static int failing_sync(int fd)
{
    (void)fd;
    errno = EIO;
    return -1;
}

static void case_a_sync_that_fails_changes_nothing(void)
{
    const char *path = in_dir("online.json");
    put_text(path, OLD_TEXT);
    errno = 0;
    check(!live_write_with(path, 98, AT, failing_sync), "a sync that failed was taken for a write");
    check(errno == EIO, "errno %d, not EIO", errno);
    char got[128];
    check(read_text(in_dir("online.json"), got, sizeof got) > 0 && strcmp(got, OLD_TEXT) == 0, "the file: %s", got);
    check(entries() == 1, "%d entries in the folder", entries());
}

static void case_a_folder_that_is_not_there_gets_nothing(void)
{
    errno = 0;
    check(!live_write(in_dir("gone/online.json"), 98, AT), "written into a folder that is not there");
    check(errno == ENOENT, "errno %d, not ENOENT", errno);
    check(entries() == 0, "%d entries in the folder", entries());
}

static void case_written_each_minute_once_the_group_has_been_connected_five_minutes(void)
{
    const uint64_t t0 = UINT64_C(1000000);
    uint64_t next = 0;
    check(!live_due(t0 + UINT64_C(900000), 0, &next), "written while the group is not connected");
    check(!live_due(t0 + UINT64_C(299999), t0, &next), "written before five minutes of the connection");
    check(live_due(t0 + UINT64_C(300000), t0, &next), "not written after five minutes of the connection");
    check(next == t0 + UINT64_C(360000), "the next write at %" PRIu64 ", not a minute later", next - t0);
    check(!live_due(t0 + UINT64_C(300001), t0, &next), "written twice in a minute");
    check(!live_due(t0 + UINT64_C(359999), t0, &next), "written again before a minute");
    check(live_due(t0 + UINT64_C(360000), t0, &next), "not written a minute later");
    /* The group goes and comes back: five minutes of the new connection again, whenever the last write was. */
    const uint64_t t1 = t0 + UINT64_C(1000000);
    check(!live_due(t1 - 1, 0, &next), "written while the group is not connected");
    check(!live_due(t1 + UINT64_C(299999), t1, &next), "written before five minutes of the new connection");
    check(live_due(t1 + UINT64_C(300000), t1, &next), "not written five minutes after the group came back");
}

typedef struct {
    const char *name;
    void (*run)(void);
} Case;

static const Case CASES[] = {
    {"the-text-is-the-count-and-the-time-alone", case_the_text_is_the_count_and_the_time_alone},
    {"a-write-leaves-the-text-readable-by-all", case_a_write_leaves_the_text_readable_by_all},
    {"a-write-replaces-the-file-whole", case_a_write_replaces_the_file_whole},
    {"nothing-is-left-beside-the-file", case_nothing_is_left_beside_the_file},
    {"the-text-is-on-the-device-before-it-replaces-the-file",
     case_the_text_is_on_the_device_before_it_replaces_the_file},
    {"a-sync-that-fails-changes-nothing", case_a_sync_that_fails_changes_nothing},
    {"a-folder-that-is-not-there-gets-nothing", case_a_folder_that_is_not_there_gets_nothing},
    {"written-each-minute-once-the-group-has-been-connected-five-minutes",
     case_written_each_minute_once_the_group_has_been_connected_five_minutes},
};

int main(void)
{
    /* A line at a time, so that a case that stops the test leaves the lines before it. */
    setvbuf(stdout, NULL, _IOLBF, 0);
    umask(077);
    const size_t total = sizeof CASES / sizeof CASES[0];
    size_t failed = 0;
    for (size_t i = 0; i < total; i++) {
        snprintf(g_dir, sizeof g_dir, "/tmp/community-live-test.XXXXXX");
        if (!mkdtemp(g_dir)) {
            printf("no folder for %s: %s\n", CASES[i].name, strerror(errno));
            return 2;
        }
        g_case = CASES[i].name;
        g_case_failures = 0;
        CASES[i].run();
        if (g_case_failures > 0) {
            failed++;
        }
        clear_dir();
    }
    printf("community-live-test: %zu cases, %zu failed\n", total, failed);
    return failed > 0 ? 1 : 0;
}

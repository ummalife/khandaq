/*
 * The members of the group online, for khandaq.org (--online-file): the founder writes how many there are, with
 * the unix time it counted them, to a file that the site's web server gives as it is, at /live/online.json.
 * Nothing else of the group goes there: no key, no nick, no topic.
 *   - live_text makes the file's text: {"online":N,"at":T} and a newline. N is the members online as the founder
 *     counts them (toxcore's list of the group, the founder left out), T seconds since 1970.
 *   - live_write writes it whole or not at all: into a new file beside the path (mkstemp), readable by all
 *     (0644, whatever the umask: the founder runs under 0077, and the web server reads the file as another
 *     user), synced to the device, then renamed over the path, so that a reader gets the old text or the new
 *     one, never a part. On any failure the new file goes, the path keeps what it had, and errno says why.
 *   - live_due says when the founder writes: each LIVE_PERIOD_MS once its group has been connected for
 *     LIVE_SETTLE_MS. After a start, or once the group comes back, members come back to the founder over some
 *     minutes, and a count made before would show too few; while the group is not connected the file is not
 *     written and grows old, and the site hides a count older than five minutes.
 * No Tox instance: community_live_test.c runs it on folders of its own, with the sync of live_write_with playing
 * fsync.
 */

#ifndef KHANDAQ_COMMUNITY_LIVE_H
#define KHANDAQ_COMMUNITY_LIVE_H

#include <errno.h>
#include <inttypes.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <unistd.h>

#define LIVE_PERIOD_MS 60000u
#define LIVE_SETTLE_MS 300000u
#define LIVE_TEXT_MAX  64
#define LIVE_PATH_MAX  4096

/* The file's text for online members counted at the unix time at, NUL-terminated; its length, or 0 when it does
 * not fit (it always does: two numbers of 20 digits at most). */
static inline size_t live_text(char out[LIVE_TEXT_MAX], unsigned long online, int64_t at)
{
    const int n = snprintf(out, LIVE_TEXT_MAX, "{\"online\":%lu,\"at\":%" PRId64 "}\n", online, at);
    return n > 0 && n < LIVE_TEXT_MAX ? (size_t)n : 0;
}

/* Whether the founder writes the file at now_ms, its group connected since connected_since_ms (0: not connected);
 * when it does, *next_ms becomes the time of the next write. Both on the founder's monotonic clock. */
static inline bool live_due(uint64_t now_ms, uint64_t connected_since_ms, uint64_t *next_ms)
{
    if (connected_since_ms == 0 || now_ms < connected_since_ms + LIVE_SETTLE_MS || now_ms < *next_ms) {
        return false;
    }
    *next_ms = now_ms + LIVE_PERIOD_MS;
    return true;
}

/* live_write, with sync in place of fsync. */
static inline bool live_write_with(const char *path, unsigned long online, int64_t at, int (*sync)(int fd))
{
    char text[LIVE_TEXT_MAX];
    const size_t len = live_text(text, online, at);
    if (len == 0) {
        errno = EOVERFLOW;
        return false;
    }
    char tmp[LIVE_PATH_MAX];
    const int made = snprintf(tmp, sizeof tmp, "%s.XXXXXX", path);
    if (made < 0 || (size_t)made >= sizeof tmp) {
        errno = ENAMETOOLONG;
        return false;
    }
    const int fd = mkstemp(tmp);
    if (fd < 0) {
        return false;
    }
    size_t off = 0;
    bool ok = true;
    while (ok && off < len) {
        const ssize_t n = write(fd, text + off, len - off);
        if (n < 0 && errno == EINTR) {
            continue;
        }
        if (n <= 0) {
            if (n == 0) {
                errno = EIO;
            }
            ok = false;
        } else {
            off += (size_t)n;
        }
    }
    ok = ok && fchmod(fd, 0644) == 0 && sync(fd) == 0;
    if (!ok) {
        const int e = errno;
        close(fd);
        unlink(tmp);
        errno = e;
        return false;
    }
    if (close(fd) != 0 || rename(tmp, path) != 0) {
        const int e = errno;
        unlink(tmp);
        errno = e;
        return false;
    }
    return true;
}

/* The file at path: online members at the unix time at, written as the head of this file says. */
static inline bool live_write(const char *path, unsigned long online, int64_t at)
{
    return live_write_with(path, online, at, fsync);
}

#endif

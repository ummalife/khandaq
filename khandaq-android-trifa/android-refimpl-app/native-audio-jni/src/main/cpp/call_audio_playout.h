/*
 * KHANDAQ (calls, 30.11): the buffer between what arrives from the other side and what the speaker takes.
 *
 * The arriving side pushes whatever it has, whenever it has it (10 ms at a time from the call's pump, or a
 * whole player buffer from the group paths). The speaker side pulls exactly what one OpenSL buffer needs from
 * the player's own callback. In between the delay is held near a target that follows the network:
 *   - it starts by waiting for the target to fill (60 ms); after it ran dry it goes on once half the target is
 *     there again;
 *   - running dry raises the target by 10 ms (up to 200 ms); 5 s without running dry lowers it by 10 ms
 *     (down to 40 ms);
 *   - when even the lowest fill over half a second stays 20 ms above the target, the excess is cut out a
 *     little at a time, crossfaded, a whole quiet 10 ms where it can; 120 ms or more (what arrives at once
 *     after the network stalled) is skipped in one crossfaded cut rather than played late;
 *   - a push that does not fit drops the oldest audio, never the whole buffer.
 * What it hands out when it has nothing is silence, after a 2.5 ms fade of the last audio, never the audio
 * of an earlier pull. Leftovers of a stream that stopped (200 ms with nothing new, too little to play) are
 * thrown away rather than played late.
 *
 * Thread-safe: push and pull may run on different threads. No OpenSL and no JNI in here, so
 * scripts/check-android-call-audio.py builds and runs this same file.
 */
#ifndef KHANDAQ_CALL_AUDIO_PLAYOUT_H
#define KHANDAQ_CALL_AUDIO_PLAYOUT_H

#include <stddef.h>
#include <stdint.h>

typedef struct CallPlayout CallPlayout;

typedef struct CallPlayoutStats
{
    uint64_t pulled_frames;   /* frames handed to the speaker, silence included */
    uint64_t silent_frames;   /* silence handed out because there was nothing (waiting to fill, or dry) */
    uint64_t underruns;       /* times it ran dry while playing */
    uint64_t dropped_frames;  /* the oldest frames dropped because a push did not fit */
    uint64_t trimmed_frames;  /* frames cut out to bring the delay back to the target */
    uint64_t flushed_frames;  /* leftovers of a stopped stream thrown away */
    size_t fill_frames;       /* what it holds now */
    size_t target_frames;     /* the delay it aims at now */
    size_t capacity_frames;   /* the most it ever holds */
} CallPlayoutStats;

/* sample_rate in Hz (8000..96000), channels 1 or 2, interleaved 16-bit. NULL on bad arguments or no memory. */
CallPlayout *call_playout_create(unsigned sample_rate, unsigned channels);

void call_playout_destroy(CallPlayout *playout);

/* Any number of frames. */
void call_playout_push(CallPlayout *playout, const int16_t *pcm, size_t frames);

/* Always fills `frames` frames of `out`: audio, or silence when there is none. */
void call_playout_pull(CallPlayout *playout, int16_t *out, size_t frames);

/* Empties it and starts over (a new call, a stopped player). */
void call_playout_reset(CallPlayout *playout);

void call_playout_get_stats(CallPlayout *playout, CallPlayoutStats *stats);

#endif

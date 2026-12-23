package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatCaptionHelper.is_caption_pair;
import static com.zoffcc.applications.trifa.ChatCaptionHelper.is_late_caption_pair;
import static com.zoffcc.applications.trifa.ChatCaptionHelper.shows_media_inline;
import static com.zoffcc.applications.trifa.ChatCaptionHelper.within_window;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA 02.10) — which 1:1 text counts as the caption of the media right above it.
 *
 * QA: send a photo, a minute later send a text — the text appeared twice (inside the photo AND as
 * its own bubble) until the chat was reopened. An outgoing FILE row never gets a rcvd_timestamp and
 * an outgoing TEXT keeps 0 until the peer's receipt, so the receive-clock fallback saw "0 and 0, 0 s
 * apart" and merged them; the receipt then split them again with only one of the two rows redrawn.
 */
public class ChatCaptionPairTest
{
    private static final long T0 = 1_790_000_000_000L; // 2026-09-21, milliseconds

    private static Message file(final int direction, final long sent, final long rcvd)
    {
        final Message m = new Message();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.direction = direction;
        m.tox_friendpubkey = "A1B2";
        m.sent_timestamp = sent;
        m.rcvd_timestamp = rcvd;
        return m;
    }

    private static Message text(final int direction, final long sent, final long rcvd, final String body)
    {
        final Message m = new Message();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.direction = direction;
        m.tox_friendpubkey = "A1B2";
        m.sent_timestamp = sent;
        m.rcvd_timestamp = rcvd;
        m.text = body;
        return m;
    }

    @Test
    public void unset_timestamps_are_never_zero_seconds_apart()
    {
        assertFalse(within_window(0, 0));
        assertFalse(within_window(0, T0));
        assertFalse(within_window(T0, 0));
        assertTrue(within_window(T0, T0 + 5000));
        assertFalse(within_window(T0, T0 + 5001));
        assertFalse(within_window(T0 + 1, T0)); // a caption never precedes its media
    }

    @Test
    public void a_later_undelivered_text_is_not_the_caption_of_our_photo()
    {
        // The QA case, before the receipt: both receive clocks still 0.
        assertFalse(is_caption_pair(file(1, T0, 0), text(1, T0 + 60_000, 0, "У тебя Android?")));
    }

    @Test
    public void the_receipt_does_not_change_the_answer()
    {
        // ...and after it: if the pair flips on a receipt, one of the two rows is always stale.
        assertFalse(is_caption_pair(file(1, T0, 0), text(1, T0 + 60_000, T0 + 61_000, "У тебя Android?")));
    }

    @Test
    public void a_caption_we_send_with_the_photo_merges_before_and_after_delivery()
    {
        // MediaSendPreviewHelper sends the caption ~1.2 s after the file row is written.
        assertTrue(is_caption_pair(file(1, T0, 0), text(1, T0 + 1_200, 0, "caption")));
        assertTrue(is_caption_pair(file(1, T0, 0), text(1, T0 + 1_200, T0 + 9_000, "caption")));
    }

    @Test
    public void favorites_receive_clock_in_seconds_does_not_widen_the_window()
    {
        // FavoritesChatHelper stores rcvd_timestamp in SECONDS: 10 minutes is 600 "ms" apart there.
        assertFalse(is_caption_pair(file(1, T0, T0 / 1000), text(1, T0 + 600_000, (T0 + 600_000) / 1000, "later")));
    }

    @Test
    public void an_incoming_caption_may_pair_by_the_receive_clock()
    {
        // The sender's clock is off by an hour, both rows arrived 1.5 s apart.
        assertTrue(is_caption_pair(file(0, T0, T0), text(0, T0 + 3_600_000, T0 + 1_500, "caption")));
        assertFalse(is_caption_pair(file(0, T0, T0), text(0, T0 + 3_600_000, T0 + 7_000, "not a caption")));
    }

    @Test
    public void our_photo_takes_its_caption_from_the_moment_it_is_sent()
    {
        // QA live (F3): the caption stood as an entry of its own until delivery, then moved into the photo.
        assertTrue(shows_media_inline(1, TOX_FILE_CONTROL_PAUSE.value, -1, 7));   // waits for the peer
        assertTrue(shows_media_inline(1, TOX_FILE_CONTROL_RESUME.value, -1, 7));  // on its way
        assertTrue(shows_media_inline(1, TOX_FILE_CONTROL_CANCEL.value, 42, -1)); // delivered
        assertFalse(shows_media_inline(1, TOX_FILE_CONTROL_CANCEL.value, -1, 7)); // cancelled: a file row
    }

    @Test
    public void their_photo_takes_its_caption_once_it_is_here()
    {
        assertFalse(shows_media_inline(0, TOX_FILE_CONTROL_PAUSE.value, -1, 7));
        assertFalse(shows_media_inline(0, TOX_FILE_CONTROL_RESUME.value, -1, 7));
        assertFalse(shows_media_inline(0, TOX_FILE_CONTROL_CANCEL.value, -1, 7));
        assertTrue(shows_media_inline(0, TOX_FILE_CONTROL_CANCEL.value, 42, -1));
        // QA live (F3): a photo that is here, set back to RESUME by a retry that ran late.
        assertTrue(shows_media_inline(0, TOX_FILE_CONTROL_RESUME.value, 42, -1));
    }

    /**
     * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): a person's words the log stood right before their
     * photo, at the second they say, are its caption when they came 0 to 5 s after the photo came and no later than 5 s
     * after that second.
     */
    @Test
    public void words_the_log_stood_over_their_photo_are_its_caption_when_they_came_right_after_it()
    {
        // The photo came at T0 + 2.1 s; the words say the second T0 and came 0.1 s after the photo.
        final Message photo = file(0, T0 + 2_100, T0 + 2_100);
        assertTrue(is_late_caption_pair(photo, text(0, T0, T0 + 2_200, "caption")));
        // Right at the photo, and 5 s after it.
        assertTrue(is_late_caption_pair(file(0, T0 + 2_100, T0 + 2_100), text(0, T0, T0 + 2_100, "caption")));
        assertTrue(is_late_caption_pair(file(0, T0 - 100, T0 - 100), text(0, T0, T0 + 4_900, "caption")));
        // Words that came before the photo, or more than 5 s after it.
        assertFalse(is_late_caption_pair(photo, text(0, T0, T0 + 2_099, "before the photo")));
        // ...though a clock of the sender's that runs ahead says a second after the photo came.
        assertFalse(is_late_caption_pair(photo, text(0, T0 + 3_000, T0 + 1_600, "before the photo, a clock ahead")));
        assertFalse(is_late_caption_pair(file(0, T0 - 101, T0 - 101), text(0, T0, T0 + 4_900, "too late")));
        // Words that came 5 s after the second they say came right after it; a millisecond more, they waited.
        assertTrue(is_late_caption_pair(file(0, T0 + 4_900, T0 + 4_900), text(0, T0, T0 + 5_000, "caption")));
        assertFalse(is_late_caption_pair(file(0, T0 + 4_901, T0 + 4_901), text(0, T0, T0 + 5_001, "waited")));
        assertFalse(is_late_caption_pair(photo, text(0, T0 - 3_600_000, T0 + 2_200, "an hour old")));
        // No second, ours, and what is no caption by is_caption_pair.
        assertFalse(is_late_caption_pair(photo, text(0, 0, T0 + 2_200, "no second")));
        assertFalse(is_late_caption_pair(file(1, T0 + 2_100, 0), text(1, T0, T0 + 2_200, "ours")));
        assertFalse(is_late_caption_pair(photo, text(1, T0, T0 + 2_200, "ours under theirs")));
        assertFalse(is_late_caption_pair(photo, text(0, T0, T0 + 2_200, "khandaq-location:41.0,29.0")));
        assertFalse(is_late_caption_pair(photo, text(0, T0, T0 + 2_200, "  ")));
        assertFalse(is_late_caption_pair(text(0, T0 + 2_100, T0 + 2_100, "a"), text(0, T0, T0 + 2_200, "b")));
        assertFalse(is_late_caption_pair(null, text(0, T0, T0 + 2_200, "caption")));
        assertFalse(is_late_caption_pair(photo, null));
    }

    @Test
    public void the_existing_exclusions_still_hold()
    {
        assertFalse(is_caption_pair(file(1, T0, 0), text(0, T0 + 500, T0 + 500, "other direction")));
        assertFalse(is_caption_pair(file(1, T0, 0), text(1, T0 + 500, 0, "   ")));
        assertFalse(is_caption_pair(file(1, T0, 0), text(1, T0 + 500, 0, "khandaq-location:41.0,29.0")));
        assertFalse(is_caption_pair(text(1, T0, 0, "a"), text(1, T0 + 500, 0, "b")));
    }
}

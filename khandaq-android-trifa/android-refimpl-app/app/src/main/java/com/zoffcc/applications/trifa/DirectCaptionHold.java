package com.zoffcc.applications.trifa;

import android.os.Looper;
import android.util.Log;

import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a 1:1 file of ours goes right after the
 * file's offer, never before it. The caption went once the copy of its file was queued; the offer came later when
 * the file waited for another transfer to the person, for the gate of transfers, for a link toxcore counted up, or
 * for a tox_file_send that failed. The person then had the words first, and the file under them: a text of its own
 * over the picture.
 *
 * <p>The words the chat would draw as the caption of a file of ours still to be offered (ChatCaptionHelper
 * is_caption_pair: 0 to 5 s after it, a document's too) now wait as words for a person who is away wait: written,
 * not gone (message_id -1), and resend_unsent_text_messages leaves them, with the parts they go on in. Right after
 * the offer they go, in the second they go in, a second apart: each row keeps its own sent time, the one the chat
 * stands it by. Words stamped when they were written came late to a person (DirectTextPlace) and stood over the
 * file. The wait is read from the database, so a restart keeps it; a cancelled file lets its words go as a text.
 * An album's caption, which its tag pairs, and the line of a forwarded file never wait.
 */
final class DirectCaptionHold
{
    private static final String TAG = "trifa.CaptionHold";

    /** What {@link #writeIfFileWaits} returns when no file of ours waits for the words: they go now. */
    static final int GOES_NOW = -2;

    /** At most this many of our rows from a file on are read for its caption and its parts. */
    private static final int ROWS_AFTER_FILE_MAX = 512;

    private DirectCaptionHold()
    {
    }

    /** Whether {@code file}, a 1:1 file of ours, is still to be offered: not offered yet, not cancelled, not sent. */
    static boolean waitsForOffer(@Nullable final Message file)
    {
        return (file != null) && (file.direction == 1) && (file.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
               && !file.ft_outgoing_started && (file.state != TOX_FILE_CONTROL_CANCEL.value);
    }

    /**
     * Of {@code ours}, our rows to one person in the order of their sent times, the rows that go right after the offer
     * of the file at {@code at}: the words right after it the chat would draw as its caption, and the parts they go on
     * in, each a second after the one before (MessageSplitter.PART_GAP_MS), as long as none of them has gone. Empty
     * when the row at {@code at} is not a file of ours.
     */
    static List<Message> captionRowsAfter(final List<Message> ours, final int at)
    {
        final List<Message> rows = new ArrayList<>();
        final Message file = ((ours != null) && (at >= 0) && (at < ours.size())) ? ours.get(at) : null;
        if ((file == null) || (file.direction != 1) || (file.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value))
        {
            return rows;
        }
        Message before = file;
        for (int next = at + 1; next < ours.size(); next++)
        {
            final Message row = ours.get(next);
            final boolean waits = (row != null) && (row.direction == 1) && (row.TRIFA_MESSAGE_TYPE
                                                                             == TRIFA_MSG_TYPE_TEXT.value)
                                  && (row.message_id == -1) && !row.read
                                  && !ForwardLine.isChosenTextId(row.msg_idv3_hash);
            final boolean follows = waits && ((before == file) ? ChatCaptionHelper.is_caption_pair(file, row)
                                                               : (row.sent_timestamp - before.sent_timestamp
                                                                  == MessageSplitter.PART_GAP_MS));
            if (!follows)
            {
                break;
            }
            rows.add(row);
            before = row;
        }
        return rows;
    }

    // ---------------------------------- database ----------------------------------

    /**
     * For resend_unsent_text_messages: the ids of the rows of {@code unsent}, texts of ours that have not gone, that
     * wait for the offer of their file.
     */
    static Set<Long> waitingRows(final List<Message> unsent)
    {
        final Set<Long> ids = new HashSet<>();
        if ((unsent == null) || unsent.isEmpty() || (TrifaToxService.orma == null))
        {
            return ids;
        }
        // A caption is 0 to 5 s after its file, and its parts are after it: a file older than the oldest text of the
        // person that has not gone, by more than that, has none of them.
        final Map<String, Long> oldestOfPerson = new HashMap<>();
        for (final Message m : unsent)
        {
            if ((m == null) || (m.tox_friendpubkey == null))
            {
                continue;
            }
            final Long oldest = oldestOfPerson.get(m.tox_friendpubkey);
            if ((oldest == null) || (m.sent_timestamp < oldest))
            {
                oldestOfPerson.put(m.tox_friendpubkey, m.sent_timestamp);
            }
        }
        for (final Map.Entry<String, Long> person : oldestOfPerson.entrySet())
        {
            final List<Message> files = TrifaToxService.orma.selectFromMessage().
                    tox_friendpubkeyEq(person.getKey()).
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    ft_outgoing_startedEq(false).
                    stateNotEq(TOX_FILE_CONTROL_CANCEL.value).
                    sent_timestampGe(person.getValue() - ChatCaptionHelper.CAPTION_WINDOW_MS).
                    toList();
            if (files == null)
            {
                continue;
            }
            for (final Message file : files)
            {
                for (final Message row : captionRowsOf(file))
                {
                    ids.add(row.id);
                }
            }
        }
        return ids;
    }

    /**
     * On DirectTextParts.SENDER, for a text to the person with no tag of an album or a line: when its first part is
     * the caption of a file of ours still to be offered, its parts are written as waiting texts, as for a person who
     * is away, and go right after the offer ({@link #sendAfterOffer}). Returns {@link #GOES_NOW} when no file waits
     * for them, else what DirectTextParts.writeAll returns. Under the lock the offer sends them by, so that words
     * written while their file is offered are either found by it or go now.
     */
    static int writeIfFileWaits(final String friendPubkey, final String fullText, final List<int[]> parts,
                                final long firstSentTimestamp, final boolean showInList)
    {
        if ((TrifaToxService.orma == null) || (friendPubkey == null) || (fullText == null) || (parts == null)
            || parts.isEmpty())
        {
            return GOES_NOW;
        }
        synchronized (AirChatPanel.UNSENT_LOCK)
        {
            final List<Message> before = TrifaToxService.orma.selectFromMessage().
                    tox_friendpubkeyEq(friendPubkey).
                    directionEq(1).
                    sent_timestampLt(firstSentTimestamp).
                    orderBySent_timestampDesc().
                    orderByIdDesc().
                    limit(1).
                    toList();
            final Message file = ((before == null) || before.isEmpty()) ? null : before.get(0);
            if (!waitsForOffer(file))
            {
                return GOES_NOW;
            }
            final Message words = new Message();
            words.tox_friendpubkey = friendPubkey;
            words.direction = 1;
            words.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            words.text = fullText.substring(parts.get(0)[0], parts.get(0)[1]);
            words.sent_timestamp = firstSentTimestamp;
            words.message_id = -1;
            words.msg_idv3_hash = "";
            if (!ChatCaptionHelper.is_caption_pair(file, words))
            {
                return GOES_NOW;
            }
            return DirectTextParts.writeAll(fullText, parts, firstSentTimestamp,
                                            (text, sentTimestamp, wakes) ->
                                                    AirChatPanel.queueUnsentText(friendPubkey, text, sentTimestamp,
                                                                                 showInList) > 0);
        }
    }

    /**
     * Right after toxcore took the offer of {@code file} (HelperFiletransfer.start_outgoing_ft): the words that waited
     * for it as its caption, and their parts, go now, in the second they go in and a second apart
     * (DirectTextStamps.OUTGOING), each row keeping its own sent time. Never on the main thread, where the offer is
     * often made: a caption of many parts, each sent and written under the lock the texts that wait go by, would hold
     * it (a wait for the database there was the ANR of 16.12.2026). From there they go on DirectTextParts.SENDER, where
     * the words of a chat are written (writeIfFileWaits), after the words written while their file was offered. On any
     * other thread they go before this returns: when the person comes back, Tox's thread offers the file
     * (on_friend_connection_available) and then sends the texts that wait (resend_unsent_text_messages), which would
     * send them with their rows' seconds.
     */
    static void sendAfterOffer(@Nullable final Message file)
    {
        if ((file == null) || (file.tox_friendpubkey == null) || (TrifaToxService.orma == null))
        {
            return;
        }
        final Runnable send = () -> {
            try
            {
                synchronized (AirChatPanel.UNSENT_LOCK)
                {
                    final List<Message> caption = captionRowsOf(file);
                    if (caption.isEmpty())
                    {
                        return;
                    }
                    final long first = DirectTextStamps.OUTGOING.firstSentTimestamp(file.tox_friendpubkey,
                                                                                    caption.size(),
                                                                                    System.currentTimeMillis());
                    for (int i = 0; i < caption.size(); i++)
                    {
                        if (!TrifaToxService.send_waiting_row(caption.get(i),
                                                              MessageSplitter.partSentTimestamp(first, i) / 1000L))
                        {
                            break;
                        }
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "sendAfterOffer:EE:" + e.getMessage());
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            DirectTextParts.SENDER.execute(send);
        }
        else
        {
            send.run();
        }
    }

    /** The caption rows of {@code file} (captionRowsAfter) as the database holds them now. */
    private static List<Message> captionRowsOf(final Message file)
    {
        final List<Message> ours = TrifaToxService.orma.selectFromMessage().
                tox_friendpubkeyEq(file.tox_friendpubkey).
                directionEq(1).
                sent_timestampGe(file.sent_timestamp).
                orderBySent_timestampAsc().
                orderByIdAsc().
                limit(ROWS_AFTER_FILE_MAX).
                toList();
        if (ours == null)
        {
            return new ArrayList<>();
        }
        for (int at = 0; at < ours.size(); at++)
        {
            if (ours.get(at).id == file.id)
            {
                return captionRowsAfter(ours, at);
            }
        }
        return new ArrayList<>();
    }
}

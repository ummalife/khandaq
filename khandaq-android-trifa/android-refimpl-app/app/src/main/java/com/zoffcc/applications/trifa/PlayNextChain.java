package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.AbstractList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md): the next voice note or circle starts by itself, with the app's two players.
 * ChatVoicePlaybackManager says when a voice note reached the end of its file by playing (and what the last seek by
 * hand left of it), CirclePlayback when a circle played with sound to its end; here the rule (PlayNext) is asked
 * whether the chain goes on, in the conversation on the screen (Log), and what follows: the next one plays in the
 * player a tap would use (the voice notes' speed carries on, a circle with sound at 1x, grown), the log follows it
 * when the one that ended was seen, the screen reader hears it start; bytes that come by themselves are waited for.
 * A tap, a recording, leaving the conversation or a call ends a wait. Everything on the main thread.
 */
final class PlayNextChain
{
    private static final String TAG = "trifa.PlayNext";
    /** How often a wait looks at the next one's bytes. */
    private static final long WAIT_STEP_MS = 500L;
    /** How long a circle the log brings into view has to come at least half on screen. */
    static final long CIRCLE_SHOW_MS = 2_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The conversation on the screen as the chain sees it; the rows in the log's order. */
    interface Log
    {
        /** It is on the screen now (its screen is in front). */
        boolean shown();

        /** A search, the list of files or Select holds the log. */
        boolean filtered();

        boolean group();

        int count();

        long idAt(int index);

        /** The rule's view of the message at index, read now. */
        PlayNext.Row rowAt(int index);

        /** Where the file of the message at index is; null when none. */
        @Nullable
        String pathAt(int index);

        /** The list on the screen, null when none (the tests). */
        @Nullable
        RecyclerView list();
    }

    /** The log the tests give in place of the screen's. */
    @VisibleForTesting
    static Log logForTests = null;
    /** What the screen reader was told last (the tests). */
    @VisibleForTesting
    static String announcedForTests = null;
    /** The app's words in the tests, which have no resources of the app. */
    @VisibleForTesting
    static Context wordsForTests = null;

    /**
     * Bumped by everything that ends a chain (leaving the conversation, the screen going off, a recording, a tap on
     * another one, the audio focus lost); a voice note goes on into a chain only when nothing bumped it since it
     * started: the conversation stayed open all the while (a voice note plays on behind it).
     */
    private static int breaks;
    private static int voiceStartedAt = -1;
    /** The message whose bytes are waited for, or NO_MESSAGE. */
    private static long waitingFor = PlayNext.Next.NO_MESSAGE;
    /** The one that ended before it, for the log that follows once it plays. */
    private static long waitingAfter = PlayNext.Next.NO_MESSAGE;
    private static boolean waitingInGroup;
    private static long waitStartedAt;
    private static final Runnable WAIT = PlayNextChain::waitStep;

    private PlayNextChain()
    {
    }

    // ---- the ends ----

    /**
     * A voice note reached the end of its file by playing. {@code seekLeftMs}: what the last seek by hand left of it to
     * play, null for none.
     */
    static void voiceEnded(@Nullable final String path, @Nullable final Long seekLeftMs)
    {
        final Log log = log();
        if (path == null || log == null)
        {
            return;
        }
        int at = -1;
        for (int i = 0; i < log.count(); i++)
        {
            if (path.equals(log.pathAt(i)))
            {
                at = i;
                break;
            }
        }
        ended(log, at, seekLeftMs, voiceStartedAt == breaks);
    }

    /** A voice note starts or goes on after a pause, by a tap or by the chain: a chain may go on from it. */
    static void voiceStarts()
    {
        voiceStartedAt = breaks;
    }

    /** A circle played with sound to its end (a circle stops as its conversation is left: it stayed open). */
    static void circleEnded(final boolean group, final long rowId)
    {
        final Log log = log();
        if (log == null || log.group() != group)
        {
            return;
        }
        ended(log, indexOf(log, rowId), null, true);
    }

    private static int indexOf(final Log log, final long id)
    {
        for (int i = 0; i < log.count(); i++)
        {
            if (log.idAt(i) == id)
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * Something that ends the chain came (a tap on another one, a recording, leaving the conversation, a call): a wait
     * for bytes, or a circle on its way into view, ends.
     */
    static void cancel()
    {
        breaks++;
        stopWaiting();
        CirclePlayback.forgetNext();
    }

    private static void ended(final Log log, final int at, @Nullable final Long seekLeftMs, final boolean unbroken)
    {
        stopWaiting();
        // An audio file (MED-06) plays in the same player but opens no chain: only a voice note or a circle does.
        if (at >= 0 && !log.rowAt(at).kind.chained())
        {
            return;
        }
        // The message gone from the log (deleted), the conversation off the screen now or left on the way: no chain.
        final boolean stayedOpen = (at >= 0) && log.shown() && unbroken;
        PlayNext.How how = PlayNext.How.END;
        if (Callstate.state != 0)
        {
            how = PlayNext.How.CALL;
        }
        else if (log.filtered())
        {
            how = PlayNext.How.FILTERED;
        }
        if (!PlayNext.goesOn(how, seekLeftMs, stayedOpen))
        {
            return;
        }
        follow(log, at);
    }

    /** What follows the message at {@code at} of the log. */
    private static void follow(final Log log, final int at)
    {
        final PlayNext.Next next = PlayNext.nextStep(from(log, at), log.idAt(at));
        if (next.step == PlayNext.Step.PLAY)
        {
            start(log, at, at + next.index);
        }
        else if (next.step == PlayNext.Step.WAIT)
        {
            waitingFor = next.message;
            waitingAfter = log.idAt(at);
            waitingInGroup = log.group();
            waitStartedAt = android.os.SystemClock.uptimeMillis();
            MAIN.postDelayed(WAIT, WAIT_STEP_MS);
        }
    }

    // ---- the wait for bytes that come by themselves ----

    private static void waitStep()
    {
        final long id = waitingFor;
        if (id == PlayNext.Next.NO_MESSAGE)
        {
            return;
        }
        final Log log = log();
        if (log == null || !log.shown() || log.group() != waitingInGroup || log.filtered() || Callstate.state != 0)
        {
            stopWaiting();
            return;
        }
        final int at = indexOf(log, id);
        final PlayNext.Row row = (at < 0) ? null : log.rowAt(at);
        final long waited = android.os.SystemClock.uptimeMillis() - waitStartedAt;
        if (row == null || row.deleted || row.hidden || row.bytes == PlayNext.Bytes.TAP
            || row.bytes == PlayNext.Bytes.STOPPED)
        {
            stopWaiting();
            return;
        }
        if (row.bytes == PlayNext.Bytes.HERE)
        {
            final PlayNext.Waited w = PlayNext.afterWait(waited, null, null);
            final int ended = indexOf(log, waitingAfter);
            stopWaiting();
            if (w.plays)
            {
                start(log, ended, at);
            }
            return;
        }
        if (waited >= PlayNext.WAIT_MS)
        {
            stopWaiting();
            return;
        }
        MAIN.postDelayed(WAIT, Math.min(WAIT_STEP_MS, PlayNext.WAIT_MS - waited));
    }

    private static void stopWaiting()
    {
        final boolean was = waitingFor != PlayNext.Next.NO_MESSAGE;
        waitingFor = PlayNext.Next.NO_MESSAGE;
        MAIN.removeCallbacks(WAIT);
        if (was)
        {
            PlaybackFocus.settle();
        }
    }

    @VisibleForTesting
    static boolean waiting()
    {
        return waitingFor != PlayNext.Next.NO_MESSAGE;
    }

    // ---- the next one starts ----

    /** The message at {@code next} plays; {@code ended}: the row of the one that ended, -1 when it is not known. */
    private static void start(final Log log, final int ended, final int next)
    {
        final PlayNext.Row row = log.rowAt(next);
        final RecyclerView list = log.list();
        boolean plays = true;
        if (list != null)
        {
            plays = followInList(list, ended, next, row.kind);
        }
        if (!plays)
        {
            return;
        }
        final Context context = (list != null) ? list.getContext() : null;
        if (row.kind == PlayNext.Kind.VOICE)
        {
            final String path = log.pathAt(next);
            if (path == null)
            {
                return;
            }
            // In the player a tap uses, at the voice notes' speed (VoicePlaybackSpeed); theirs is in the store.
            ChatVoicePlaybackManager.play(path, !row.ours);
            announce(list, context, R.string.air_play_next_voice,
                     () -> ChatVoicePlaybackManager.isActivePath(path) && ChatVoicePlaybackManager.isPlaying());
        }
        else
        {
            final boolean group = log.group();
            final long id = row.id;
            CirclePlayback.playWhenShown(group, id, CIRCLE_SHOW_MS);
            announce(list, context, R.string.air_play_next_circle, () -> CirclePlayback.playsOrWaits(group, id));
        }
        HelperGeneric.logI(TAG, "next: " + row.kind);
    }

    /**
     * The log follows the next one when the one that ended was seen and the person is not scrolling it (PlayNext.follow
     * on the rows as they stand); whether the next one plays (a circle only once at least half of it can be on screen).
     */
    private static boolean followInList(final RecyclerView list, final int ended, final int next,
                                        final PlayNext.Kind kind)
    {
        final RecyclerView.LayoutManager lm = list.getLayoutManager();
        if (lm == null)
        {
            return kind == PlayNext.Kind.VOICE;
        }
        final int viewTop = list.getPaddingTop();
        final int viewBottom = list.getHeight() - list.getPaddingBottom();
        final View endedView = (ended >= 0) ? lm.findViewByPosition(ended) : null;
        final View nextView = lm.findViewByPosition(next);
        final boolean byHand = list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE;
        final boolean reduceMotion = CirclePlayback.reducedMotion();
        // The rows in the list's own units; one that is not laid out stands off the screen.
        final int endedTop = (endedView != null) ? endedView.getTop() : Integer.MIN_VALUE / 4;
        final int endedBottom = (endedView != null) ? endedView.getBottom() : Integer.MIN_VALUE / 4 + 1;
        if (nextView == null)
        {
            // Below what is laid out: brought into view the least way when the one that ended was seen.
            final boolean near = PlayNext.isSeen(endedTop, endedBottom, viewTop, viewBottom) && !byHand;
            if (near)
            {
                if (reduceMotion)
                {
                    list.scrollToPosition(next);
                }
                else
                {
                    list.smoothScrollToPosition(next);
                }
                return true;
            }
            return kind == PlayNext.Kind.VOICE;
        }
        // A circle at the size it plays at: it grows from 200 to 280 as it starts.
        final int grows = (kind == PlayNext.Kind.CIRCLE)
                          ? Math.round((CircleTileView.PLAYING_DP - CircleTileView.SIDE_DP)
                                       * list.getResources().getDisplayMetrics().density) : 0;
        final PlayNext.Follow f = PlayNext.follow(viewTop, viewBottom, endedTop, endedBottom, nextView.getTop(),
                                                  nextView.getBottom() + grows, kind, byHand, reduceMotion);
        if (f.move)
        {
            final int by = f.top - viewTop;
            if (f.animate)
            {
                list.smoothScrollBy(0, by);
            }
            else
            {
                list.scrollBy(0, by);
            }
        }
        return f.plays;
    }

    /**
     * The screen reader hears the next one start. KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1, docs/SPOKEN.md section
     * 6; iOS SpokenGate.later): through the lock's gate, at once while no lock holds words; else they wait for the
     * lock to go, ten minutes at most, and are said then only while the list is on the screen and {@code plays} says
     * the next one still plays.
     */
    private static void announce(@Nullable final View list, @Nullable final Context context, final int words,
                                 final BooleanSupplier plays)
    {
        final Context source = (wordsForTests != null) ? wordsForTests : context;
        if (source == null)
        {
            return;
        }
        final String text = source.getString(words);
        ToastGate.later(source, text, ToastGate.Keep.untilUnlock(ToastGate.UNTIL_UNLOCK_MS,
                () -> ((list == null) || ToastGate.onScreen(list)) && plays.getAsBoolean()), () -> {
            announcedForTests = text;
            if (list != null)
            {
                list.announceForAccessibility(text);
            }
        });
    }

    // ---- the log on the screen ----

    @Nullable
    private static Log log()
    {
        if (logForTests != null)
        {
            return logForTests;
        }
        final MessageListFragment direct = MainActivity.message_list_fragment;
        if (direct != null && direct.adapter != null)
        {
            return new DirectLog(direct);
        }
        final GroupMessageListFragment group = MainActivity.group_message_list_fragment;
        if (group != null && group.adapter != null)
        {
            return new GroupLog(group);
        }
        return null;
    }

    /** The rows of the log from {@code at} on, read one by one as the rule asks for them. */
    private static List<PlayNext.Row> from(final Log log, final int at)
    {
        return new AbstractList<PlayNext.Row>()
        {
            @Override
            public PlayNext.Row get(final int index)
            {
                if (index == 0)
                {
                    // The one that ended: only its id counts.
                    return new PlayNext.Row(log.idAt(at), PlayNext.Kind.TEXT, false, PlayNext.Bytes.HERE, false,
                                            false);
                }
                return log.rowAt(at + index);
            }

            @Override
            public int size()
            {
                return Math.max(0, log.count() - at);
            }
        };
    }

    /** The chat with a person on the screen. */
    private static final class DirectLog implements Log
    {
        private final MessageListFragment fragment;

        DirectLog(final MessageListFragment fragment)
        {
            this.fragment = fragment;
        }

        @Override
        public boolean shown()
        {
            return fragment.isResumed() && fragment.getView() != null;
        }

        @Override
        public boolean filtered()
        {
            return !MessageListFragment.shows_whole_log() || !MainActivity.selected_messages.isEmpty();
        }

        @Override
        public boolean group()
        {
            return false;
        }

        @Override
        public int count()
        {
            return fragment.adapter.getItemCount();
        }

        @Override
        public long idAt(final int index)
        {
            final Message m = fragment.adapter.getMessageAtPosition(index);
            return (m == null) ? PlayNext.Next.NO_MESSAGE : m.id;
        }

        @Override
        public PlayNext.Row rowAt(final int index)
        {
            return directRow(fragment.getContext(), fragment.adapter.getMessageAtPosition(index));
        }

        @Nullable
        @Override
        public String pathAt(final int index)
        {
            final Message m = fragment.adapter.getMessageAtPosition(index);
            return (m == null) ? null : m.filename_fullpath;
        }

        @Nullable
        @Override
        public RecyclerView list()
        {
            return fragment.listingsView;
        }
    }

    /** A group's chat on the screen. */
    private static final class GroupLog implements Log
    {
        private final GroupMessageListFragment fragment;

        GroupLog(final GroupMessageListFragment fragment)
        {
            this.fragment = fragment;
        }

        @Override
        public boolean shown()
        {
            return fragment.isResumed() && fragment.getView() != null;
        }

        @Override
        public boolean filtered()
        {
            return !GroupMessageListFragment.shows_whole_log() || !MainActivity.selected_group_messages.isEmpty();
        }

        @Override
        public boolean group()
        {
            return true;
        }

        @Override
        public int count()
        {
            return fragment.adapter.getItemCount();
        }

        @Override
        public long idAt(final int index)
        {
            final GroupMessage m = fragment.adapter.getMessageAtPosition(index);
            return (m == null) ? PlayNext.Next.NO_MESSAGE : m.id;
        }

        @Override
        public PlayNext.Row rowAt(final int index)
        {
            return groupRow(fragment.getContext(), fragment.adapter.getMessageAtPosition(index));
        }

        @Nullable
        @Override
        public String pathAt(final int index)
        {
            final GroupMessage m = fragment.adapter.getMessageAtPosition(index);
            return (m == null) ? null : m.filename_fullpath;
        }

        @Nullable
        @Override
        public RecyclerView list()
        {
            return fragment.listingsView;
        }
    }

    // ---- what a message is, for the rule ----

    private static final PlayNext.Row NOTHING = new PlayNext.Row(PlayNext.Next.NO_MESSAGE, PlayNext.Kind.SERVICE,
                                                                false, PlayNext.Bytes.HERE, false, true);

    /** A message of a chat with a person as the rule sees it. */
    static PlayNext.Row directRow(@Nullable final Context context, @Nullable final Message m)
    {
        if (m == null || context == null)
        {
            return NOTHING;
        }
        final boolean ours = m.direction == 1;
        if (m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
        {
            return new PlayNext.Row(m.id, PlayNext.Kind.TEXT, ours, PlayNext.Bytes.HERE, false, false);
        }
        final PlayNext.Kind kind;
        if (CircleRows.direct(m) != null)
        {
            kind = PlayNext.Kind.CIRCLE;
        }
        else if (voiceName(HelperFiletransfer.display_name_from_message_text(m.text)) || voiceName(baseName(
                m.filename_fullpath)))
        {
            kind = PlayNext.Kind.VOICE;
        }
        else
        {
            kind = fileKind(HelperFiletransfer.guess_message_file_mime_type(context, m));
        }
        if (!kind.chained())
        {
            return new PlayNext.Row(m.id, kind, ours, PlayNext.Bytes.HERE, false, false);
        }
        return new PlayNext.Row(m.id, kind, ours, directBytes(m, ours), false, false);
    }

    /** Where a person's file is: the states of AirFileEntry.directState in the rule's four words. */
    static PlayNext.Bytes directBytes(final Message m, final boolean ours)
    {
        final boolean here = HelperFiletransfer.isMediaFileReadyForPlayback(m.filename_fullpath);
        if (ours)
        {
            // Ours has its bytes here, a send that failed too; while its copy for sending is made it comes.
            if ((OutgoingFilePreparation.ACTIVE.get(m.id) != null) || m.ft_outgoing_preparing)
            {
                return PlayNext.Bytes.COMING;
            }
            return here ? PlayNext.Bytes.HERE : PlayNext.Bytes.STOPPED;
        }
        if (here && HelperFiletransfer.is_message_file_complete(m))
        {
            return PlayNext.Bytes.HERE;
        }
        if (m.state == TOX_FILE_CONTROL_CANCEL.value)
        {
            return PlayNext.Bytes.STOPPED;
        }
        if (m.state == TOX_FILE_CONTROL_PAUSE.value)
        {
            // Not accepted yet: it waits for a tap; accepted and paused: it does not go on by itself.
            return m.ft_accepted ? PlayNext.Bytes.STOPPED : PlayNext.Bytes.TAP;
        }
        return PlayNext.Bytes.COMING;
    }

    /** A message of a group as the rule sees it. */
    static PlayNext.Row groupRow(@Nullable final Context context, @Nullable final GroupMessage m)
    {
        if (m == null || context == null)
        {
            return NOTHING;
        }
        final boolean ours = m.direction == 1;
        if (m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
        {
            return new PlayNext.Row(m.id, PlayNext.Kind.TEXT, ours, PlayNext.Bytes.HERE, false, false);
        }
        final PlayNext.Kind kind;
        if (CircleRows.group(m) != null)
        {
            kind = PlayNext.Kind.CIRCLE;
        }
        else if (voiceName(m.file_name) || voiceName(HelperFiletransfer.display_name_from_message_text(m.text))
                 || voiceName(baseName(m.filename_fullpath)))
        {
            kind = PlayNext.Kind.VOICE;
        }
        else
        {
            kind = fileKind(HelperFiletransfer.guess_group_message_file_mime_type(context, m));
        }
        if (!kind.chained())
        {
            return new PlayNext.Row(m.id, kind, ours, PlayNext.Bytes.HERE, false, false);
        }
        return new PlayNext.Row(m.id, kind, ours, groupBytes(context, m, ours), false, false);
    }

    /** Where a group's file is: the phases of AirFileEntry.applyGroupState in the rule's four words. */
    static PlayNext.Bytes groupBytes(final Context context, final GroupMessage m, final boolean ours)
    {
        if (ours)
        {
            if (GroupOutgoingCopy.ACTIVE.isRunning(m.id))
            {
                return PlayNext.Bytes.COMING;
            }
            return HelperFiletransfer.isMediaFileReadyForPlayback(m.filename_fullpath) ? PlayNext.Bytes.HERE
                                                                                        : PlayNext.Bytes.STOPPED;
        }
        if (HelperFiletransfer.isGroupMessageMediaReady(m, null))
        {
            return PlayNext.Bytes.HERE;
        }
        final ChatTransferProgressHelper.Snapshot snap = ChatTransferProgressHelper.snapshotFromGroupMessage(context,
                                                                                                          m, false);
        switch (snap.phase)
        {
            case TRANSFERRING:
            case PENDING:
                return PlayNext.Bytes.COMING;
            case FAILED:
                // Automatic download is off for it (Khandaq Community, the mode): it waits for a tap.
                if (snap.bytesDone <= 0L && !HelperGroup.ngc_incoming_download_allowed(m)
                    && !HelperGroup.is_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash))
                {
                    return PlayNext.Bytes.TAP;
                }
                return PlayNext.Bytes.STOPPED;
            default:
                // Done by its phase but not whole here: nothing more comes by itself.
                return PlayNext.Bytes.STOPPED;
        }
    }

    /**
     * A voice note by the rule of docs/PLAY-NEXT.md section 1: a name that ends in ".file.m4a" (kind_of_name of
     * tools/video-messages, VideoMessages.kindOfName), not "what the voice player plays", which takes any audio.
     */
    static boolean voiceName(@Nullable final String name)
    {
        return name != null && VideoMessages.kindOfName(name) == VideoMessages.Kind.VOICE;
    }

    @Nullable
    private static String baseName(@Nullable final String path)
    {
        if (path == null || path.isEmpty() || path.startsWith("content://"))
        {
            return null;
        }
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static PlayNext.Kind fileKind(@Nullable final String mime)
    {
        if (mime == null)
        {
            return PlayNext.Kind.FILE;
        }
        if (mime.startsWith("audio/"))
        {
            return PlayNext.Kind.AUDIO;
        }
        if (mime.startsWith("video/"))
        {
            return PlayNext.Kind.VIDEO;
        }
        if (mime.startsWith("image/"))
        {
            return PlayNext.Kind.PHOTO;
        }
        return PlayNext.Kind.FILE;
    }
}

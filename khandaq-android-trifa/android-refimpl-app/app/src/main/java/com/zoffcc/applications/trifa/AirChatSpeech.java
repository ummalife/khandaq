package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.view.accessibility.AccessibilityManager;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (accessibility A-10 and A-06, WCAG 4.1.3, 22.12.2026): what TalkBack is told of the open chat by itself, by
 * an announcement, which takes no focus, as the unread mark and the end of a call are told (AirUnreadMark,
 * CallingActivity.show_call_ended). Before, nothing: a message that came while the chat was open, and one of ours that
 * was not sent, changed the screen in silence.
 *
 * <p>A message of theirs that comes while the chat is open is told once: who wrote it and the start of its words, or
 * what it brings, as its row in the list says them. Ours are not, nor a service line, a call, what a member kept from
 * before (history a group synced), what comes under the unread mark (the mark is told once) or what came while the chat
 * was away. Messages that come close together are told as one: each waits {@link #SETTLE_MS} for the next, which takes
 * its place, so a burst tells its newest, {@link #LONGEST_WAIT_MS} after its first at the latest.
 *
 * <p>One of ours whose mark turns Not sent is told so, once, with the start of its words; so is one that stays Not sent
 * after its Retry (AirTranscript.turnsNotSent).
 *
 * <p>Nothing is told while the chat is not in front: under the PIN or the lock of the app, under the phone's lock, in
 * the background. The main thread, but for {@link #speaks}, {@link #listening} and the words, which the chats read
 * where a message comes in, off it.
 */
final class AirChatSpeech
{
    /** How long a message waits for the next one before it is told. */
    static final long SETTLE_MS = 600L;
    /** The longest a burst keeps TalkBack waiting: its newest is told this long after its first at the latest. */
    static final long LONGEST_WAIT_MS = 2000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Nullable
    private View list;
    @Nullable
    private String words;
    /** When the first message not told yet came (uptime), for the longest wait. */
    private long waitingSince;
    private final Runnable tell = this::tellNow;

    /**
     * One of theirs came into the open chat of {@code chatList}: {@code said} is told once no other comes for
     * {@link #SETTLE_MS}, unless one comes meanwhile and takes its place. Main thread.
     */
    void came(final View chatList, @Nullable final String said)
    {
        if (chatList == null || TextUtils.isEmpty(said))
        {
            return;
        }
        final long now = SystemClock.uptimeMillis();
        if (words == null)
        {
            waitingSince = now;
        }
        list = chatList;
        words = said;
        MAIN.removeCallbacks(tell);
        MAIN.postAtTime(tell, Math.min(now + SETTLE_MS, waitingSince + LONGEST_WAIT_MS));
    }

    /** The chat went away: what waits is not told, now or once it is back. Main thread. */
    void stop()
    {
        MAIN.removeCallbacks(tell);
        list = null;
        words = null;
    }

    private void tellNow()
    {
        final View chatList = list;
        final String said = words;
        stop();
        if (chatList != null && said != null && open(chatList))
        {
            chatList.announceForAccessibility(said);
        }
    }

    /**
     * One of ours turned Not sent in the entry of {@code view}: {@code said} is told once the list has laid it out, if
     * its chat is in front then. The entry is drawn while the list lays itself out, when a row may stand outside it for
     * a moment, and a row outside the list tells nothing. Main thread.
     */
    static void notSent(final View view, final String said)
    {
        if (view == null || TextUtils.isEmpty(said) || !listening(view.getContext()))
        {
            return;
        }
        MAIN.post(() -> {
            if (open(view))
            {
                view.announceForAccessibility(said);
            }
        });
    }

    // ---- what is told ----

    /**
     * Whether a message that comes into a person's chat is told: one of theirs, from the person; not the row of a call,
     * nor a note of Saved Messages. The service lines of the auto-delete timer are rows of ours.
     */
    static boolean speaks(@Nullable final Message m)
    {
        return m != null && m.direction == 0 && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey)
               && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey) && !HelperMessageEdit.isLocalCallLogRow(m);
    }

    /** Whether a message that comes into a group is told: a member's, sent now, no service line. */
    static boolean speaks(@Nullable final GroupMessage m)
    {
        return m != null && m.direction == 0 && !m.was_synced
               && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey);
    }

    /**
     * What is told of a person's message: the person as the chat names them, and its words as the row of the chat in
     * the list says them (a photo, a voice message, a file by its name, an album). Reads the database for an album.
     */
    static String words(final Context context, final Message m)
    {
        final String album = MediaAlbumUi.listPreview(context, m);
        final String body = (album != null) ? ChatListUiHelper.air_message_body(context, album, null)
                                            : ChatListUiHelper.air_message_body(context, m.text, m.filename_fullpath);
        final String name = AirTranscript.personName;
        return TextUtils.isEmpty(name) ? body
                                       : context.getString(R.string.chat_list_preview_sender, NameRules.isolate(name),
                                                           body);
    }

    /** What is told of a member's message: who wrote it and its words, as the group's row in the list says them. */
    static String words(final Context context, final GroupMessage m)
    {
        return ChatListUiHelper.air_group_preview(context, m);
    }

    /** What is told of one of ours that was not sent: "not sent" and the start of its words. */
    static String notSentWords(final Context context, @Nullable final CharSequence text)
    {
        final String failed = context.getString(R.string.air_delivery_failed);
        final String start = (text == null) ? "" : ChatListUiHelper.clip_preview(text.toString());
        return start.isEmpty() ? failed : failed + SpokenJoin.of(context).parts + start;
    }

    // ---- when ----

    /** A screen reader, or another service that hears announcements, is on. */
    static boolean listening(@Nullable final Context context)
    {
        final AccessibilityManager accessibility = (context == null) ? null
                : (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        return accessibility != null && accessibility.isEnabled();
    }

    /**
     * The chat of {@code view} is in front: in its window, its screen resumed, under no lock of the app or phone.
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): the app's lock as a toast asks it (ToastGate.holdsWords), a page of
     * a lock started too, the password's of a lock without a PIN, which raises no gate, included.
     */
    static boolean open(@Nullable final View view)
    {
        final Activity screen = (view == null) ? null : AirSheet.activityOf(view.getContext());
        if (!(screen instanceof LifecycleOwner))
        {
            return false;
        }
        final KeyguardManager keyguard = (KeyguardManager) screen.getSystemService(Context.KEYGUARD_SERVICE);
        return mayTell(view.isAttachedToWindow(),
                       ((LifecycleOwner) screen).getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED),
                       ToastGate.holdsWords(screen), keyguard == null || keyguard.isKeyguardLocked());
    }

    /**
     * Whether the chat may tell anything: its list in its window, its screen resumed (a PIN, a lock, a screen of the
     * app's or another app over it, the background and the screen off pause it), the app's lock neither up nor owed,
     * the phone not locked: nobody may hear a sender or a text before they could see them.
     */
    static boolean mayTell(final boolean inWindow, final boolean resumed, final boolean appLockUp,
                           final boolean phoneLocked)
    {
        return inWindow && resumed && !appLockUp && !phoneLocked;
    }
}

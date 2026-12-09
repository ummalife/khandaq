package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.zoffcc.applications.sorm.FriendList;

/**
 * KHANDAQ (links, task 11): the one router of docs/LINKS.md §7 on Android. Every way in hands it the raw text: a VIEW
 * intent (LinkActivity), the Play install referrer (InstallReferrerOnce), Paste on the first-launch ID page. What it
 * does is KhandaqLink.route's decision and nothing more:
 * <ul>
 * <li>the profile is not open, or a PIN is up or about to come up: the link waits in PendingLinkStore and the app
 * starts the normal way (sign-in, PIN, first launch); the main screen delivers it once it is up and unlocked
 * ({@link #deliverPending}, from MainActivity.onCreateContinue and onResume);</li>
 * <li>ready: the card of the target (LinkCardActivity), or the screen that says why the link cannot be opened; a link
 * of kind a, the import preview of Appearance (AirAppearanceImportActivity), never applied by itself.</li>
 * </ul>
 * Nothing here sends a request, joins, accepts or unblocks: only a tap on the card does.
 */
final class LinkRouter
{
    private static final String TAG = "trifa.LinkRouter";

    /** What the router needs from the app. AppEnv in the app; the tests put in their own. */
    interface Env
    {
        /** The profile is open and nothing locks it, now or on the next screen. */
        boolean ready(Context context);

        /** A first-launch page is up or due, which a card must not cover: the link waits for it to close. */
        boolean holdsLinks(Context context);

        /** Our own 64-hex public key; null while Tox has not told it yet. */
        @Nullable
        String selfPublicKey();

        String relationOf(KhandaqLink.Result link);

        long nowSeconds();

        /** The app the way the launcher starts it: sign-in, PIN or first launch, then the main screen. */
        void startApp(Context context);

        /** The card of a link, or the screen that says why it cannot be opened. */
        void showCard(Context context, String text);

        /**
         * KHANDAQ (task 16, stage 5): a link of kind a: the import preview of Appearance when its look reads
         * ({@code refusal} null), else the error screen of docs/LINKS.md §4.1 in the words of that refusal.
         */
        void showLook(Context context, String text, @Nullable String refusal);
    }

    private static volatile Env env = new AppEnv();

    private LinkRouter()
    {
    }

    @VisibleForTesting
    static Env swapEnv(final Env next)
    {
        final Env previous = env;
        env = next;
        return previous;
    }

    /** A link from outside (a VIEW intent): a card now when the app is ready, otherwise kept until it is. */
    static void open(final Context context, @Nullable final String text)
    {
        final Env e = env;
        final boolean ready = e.ready(context);
        final KhandaqLink.Decision decision =
                KhandaqLink.route(text, ready ? KhandaqLink.AppState.READY : KhandaqLink.AppState.LOCKED,
                                  e.selfPublicKey(), e::relationOf);
        switch (decision.action)
        {
            case STORE_PENDING:
                PendingLinkStore.store(context, bounded(decision.pending), e.nowSeconds());
                e.startApp(context);
                return;
            case SHOW_CARD:
                e.showCard(context, decision.link.canonical);
                return;
            case SHOW_ERROR:
                if (KqExchange.isLookLink(text))
                {
                    showLook(e, context, KhandaqLink.trimAscii(text));
                    return;
                }
                logRefusal(decision.link);
                e.showCard(context, bounded(KhandaqLink.trimAscii(text == null ? "" : text)));
                return;
            default:
                // Not ours, or empty: nothing to keep. The person still asked for the app, so it starts.
                if (!ready)
                {
                    e.startApp(context);
                }
        }
    }

    /**
     * A link that came by itself, with no app on screen to show it in (the install referrer): kept as pending, from
     * {@code storedAtSeconds}, when it is ours. The main screen opens it as it would any waiting link.
     */
    static boolean keep(final Context context, @Nullable final String text, final long storedAtSeconds)
    {
        final KhandaqLink.Decision decision =
                KhandaqLink.route(text, KhandaqLink.AppState.LOCKED, null, link -> KhandaqLink.RELATION_NONE);
        if (decision.action != KhandaqLink.Do.STORE_PENDING)
        {
            return false;
        }
        PendingLinkStore.store(context, bounded(decision.pending), storedAtSeconds);
        return true;
    }

    /**
     * A refused text is handed on only as long as it stays refused for the same reason (one character past the
     * longest link, which still reads as damaged): a URL of a megabyte never goes into an intent or the preferences.
     * A link that parses, or one kept as pending (damaged or unsupported_*, within the length), is never cut.
     */
    @VisibleForTesting
    static String bounded(final String text)
    {
        final int max = KhandaqLink.MAX_INPUT_CHARS + 1;
        if (text.length() <= max)
        {
            return text;
        }
        // Never half a character: a pair cut in two would not survive the preferences file.
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max + 1 : max);
    }

    /**
     * The waiting link, once the main screen is up, the profile is open and nothing locks it or covers it: taken
     * (the slot is empty afterwards) and shown. True when a card or an error screen opened.
     */
    static boolean deliverPending(final Context context)
    {
        final Env e = env;
        if (context == null || !PendingLinkStore.has(context) || !e.ready(context) || e.holdsLinks(context))
        {
            return false;
        }
        final String link = PendingLinkStore.take(context, e.nowSeconds());
        if (link == null)
        {
            return false;
        }
        final KhandaqLink.Decision decision =
                KhandaqLink.route(link, KhandaqLink.AppState.READY, e.selfPublicKey(), e::relationOf);
        if (decision.action == KhandaqLink.Do.SHOW_CARD)
        {
            e.showCard(context, decision.link.canonical);
            return true;
        }
        if (decision.action == KhandaqLink.Do.SHOW_ERROR)
        {
            if (KqExchange.isLookLink(link))
            {
                showLook(e, context, KhandaqLink.trimAscii(link));
                return true;
            }
            logRefusal(decision.link);
            e.showCard(context, link);
            return true;
        }
        return false;
    }

    /**
     * KHANDAQ (task 16, stage 5, docs/LINKS.md §7 "ok, a"): a link of kind a, its envelope whole, read as a look; the
     * preview when it reads, never applied by itself, else the error screen with the words of its refusal. The log
     * names the refusal's code only, never the link.
     */
    private static void showLook(final Env e, final Context context, final String text)
    {
        final KqExchange.Read read = KqExchange.readLink(text);
        if (!read.ok)
        {
            Log.i(TAG, "refused look:" + read.code);
        }
        e.showLook(context, text, read.ok ? null : read.code);
    }

    /** The code and the detail of a refused link go to the log, never the link (docs/LINKS.md §4.1). */
    private static void logRefusal(@Nullable final KhandaqLink.Result result)
    {
        if (result != null)
        {
            Log.i(TAG, "refused:" + result.code + (result.detail == null ? "" : "/" + result.detail));
        }
    }

    // ---- the app ----

    /** Our own public key from the ID Tox gave us; null until Tox is up. */
    @Nullable
    static String ownPublicKey()
    {
        final String id = TRIFAGlobals.global_my_toxid;
        return id != null && id.length() >= KhandaqLink.KEY_HEX ? id.substring(0, KhandaqLink.KEY_HEX) : null;
    }

    /**
     * What the app knows about a target, the first that holds: blocked, a contact (a request of ours that was never
     * answered reads as request_sent), a request from them waiting, none. A group: member or none.
     */
    static String relationOf(final KhandaqLink.Result link)
    {
        try
        {
            if (link.isPerson())
            {
                final String key = link.publicKey;
                if (AirBlockList.isBlocked(key))
                {
                    return KhandaqLink.RELATION_BLOCKED;
                }
                final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(key);
                if (friend != null)
                {
                    return AirRepository.friendReachNow(friend).kind == AirModel.Reach.Kind.PENDING
                           ? KhandaqLink.RELATION_REQUEST_SENT : KhandaqLink.RELATION_FRIEND;
                }
                return AirRequestStore.find(key) != null ? KhandaqLink.RELATION_REQUEST_RECEIVED
                                                         : KhandaqLink.RELATION_NONE;
            }
            return HelperGroup.is_member(link.groupKey) ? KhandaqLink.RELATION_MEMBER : KhandaqLink.RELATION_NONE;
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "relation:EE:" + e.getMessage());
            return KhandaqLink.RELATION_NONE;
        }
    }

    private static final class AppEnv implements Env
    {
        @Override
        public boolean ready(final Context context)
        {
            return TrifaToxService.orma != null && !TrifaToxService.manually_logged_out
                   && !AppLockHelper.isLockDue(context);
        }

        @Override
        public boolean holdsLinks(final Context context)
        {
            return AirIdReadyActivity.holdsLinks(context);
        }

        @Nullable
        @Override
        public String selfPublicKey()
        {
            return ownPublicKey();
        }

        @Override
        public String relationOf(final KhandaqLink.Result link)
        {
            return LinkRouter.relationOf(link);
        }

        @Override
        public long nowSeconds()
        {
            return System.currentTimeMillis() / 1000L;
        }

        @Override
        public void startApp(final Context context)
        {
            final Intent start = new Intent(context, StartMainActivityWrapper.class);
            start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(start);
        }

        @Override
        public void showCard(final Context context, final String text)
        {
            LinkCardActivity.open(context, text);
        }

        @Override
        public void showLook(final Context context, final String text, @Nullable final String refusal)
        {
            if (refusal != null)
            {
                LinkCardActivity.openError(context, text, KqExchange.linkMessage(refusal));
                return;
            }
            final Intent preview = AirAppearanceImportActivity.forLink(context, text);
            preview.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(preview);
        }
    }
}

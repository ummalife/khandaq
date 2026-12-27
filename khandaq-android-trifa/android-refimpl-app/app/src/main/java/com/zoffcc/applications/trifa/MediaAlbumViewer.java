package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.github.chrisbanes.photoview.PhotoView;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (owner task 4): the viewer of a photo or a video of an album pages through the album (DESIGN-media-albums.md,
 * section 4.3): a throw sideways, of a photo not zoomed in, opens the item next to it (to the left in a language read
 * right to left), "2 of 5" stands under the sender in the top bar and the album's caption at the bottom. Each item
 * opens as it always does (ChatMediaHelper), so a drag up or down still closes the viewer (MediaSwipeDismissLayout,
 * untouched); the page that was shown goes once the next one is up. Only the items that are here are paged through;
 * a video plays in its own viewer, as any video does. Previous and Next beside "2 of 5" turn the page too, at a tap,
 * a double tap of a screen reader, a switch or a keyboard's Enter (accessibility A-12, WCAG 2.5.1, 2.1.1). Main thread.
 */
final class MediaAlbumViewer
{
    private static final String TAG = "trifa.MediaAlbumViewer";

    /**
     * How long an album tapped waits for its viewer to open (a photo kept encrypted is decrypted first), and the page
     * of a viewer made again for the viewer made then (detach).
     */
    static final long PENDING_MS = 30_000L;

    /** KHANDAQ (accessibility A-12): the keys of Previous and Next, by which a page turned gives their focus back. */
    static final String PREVIOUS_KEY = "media_viewer_previous";
    static final String NEXT_KEY = "media_viewer_next";

    /**
     * The items a viewer pages through, and which one it shows: an album's items that are here, or (KHANDAQ, 19.12.2026,
     * docs/CHAT-GALLERY.md section 6 item 1) the photos and videos of a chat's gallery that are here. Each row has its
     * place among its album's items, "2 of 5" ({place, count}, null for an item alone), and its album's caption.
     */
    private static final class Pages
    {
        final List<Object> rows;
        final List<int[]> places;
        final List<String> captions;
        final int at;
        final long openedAtMs;
        WeakReference<Activity> previous;
        GestureDetector gestures;
        /** KHANDAQ (accessibility A-12): whether a turn brought the page, and not a tap in the chat or the gallery. */
        boolean turned;
        /** The key of Previous or Next where TalkBack's or a keyboard's focus stood as the page turned, or null. */
        @Nullable
        String focus;

        Pages(final List<Object> rows, final List<int[]> places, final List<String> captions, final int at,
              final long openedAtMs)
        {
            this.rows = Collections.unmodifiableList(rows);
            this.places = Collections.unmodifiableList(places);
            this.captions = Collections.unmodifiableList(captions);
            this.at = at;
            this.openedAtMs = openedAtMs;
        }
    }

    /** The page asked for and not yet shown. */
    private static Pages pending = null;
    /**
     * KHANDAQ (26.12.2026, APP-13 level 3): the page of a viewer made again in its place, for the viewer made then
     * (detach, attach). Apart from pending: a page turned to just before waits there for a viewer of its own.
     */
    private static Pages remade = null;
    /** The page each open viewer shows, till it closes (detach). */
    private static final Map<Activity, Pages> SHOWN = new WeakHashMap<>();

    private MediaAlbumViewer()
    {
    }

    /** Opens the item {@code id} of {@code album} in its viewer, which then pages through the items that are here. */
    static void open(final Context context, final MediaAlbumUi.Album album, final long id)
    {
        final List<Object> here = new ArrayList<>();
        int at = -1;
        for (final Object row : album.present())
        {
            final MediaAlbumUi.Cell cell = album.group ? MediaAlbumUi.Cell.ofGroup(context, (GroupMessage) row)
                                                       : MediaAlbumUi.Cell.ofDirect(context, (Message) row);
            if (cell.here)
            {
                if (cell.id == id)
                {
                    at = here.size();
                }
                here.add(row);
            }
        }
        final List<int[]> places = new ArrayList<>(here.size());
        final List<String> captions = new ArrayList<>(here.size());
        final String caption = album.captionText(context);
        for (int i = 0; i < here.size(); i++)
        {
            places.add(new int[]{i + 1, here.size()});
            captions.add(caption);
        }
        pages(context, here, places, captions, at);
    }

    /**
     * KHANDAQ (19.12.2026, docs/CHAT-GALLERY.md section 6 item 1): opens {@code rows[at]} (a Message or a GroupMessage
     * that is here) in its viewer, which then pages through {@code rows}; {@code places} says each one's place among its
     * album's items ({place, count}, or null for an item alone) and {@code captions} its album's caption (or null).
     */
    static void pages(final Context context, final List<Object> rows, final List<int[]> places,
                      final List<String> captions, final int at)
    {
        if ((at < 0) || (at >= rows.size()) || (places.size() != rows.size()) || (captions.size() != rows.size()))
        {
            pending = null;
            return;
        }
        pending = new Pages(rows, places, captions, at, System.currentTimeMillis());
        openOne(context, rows.get(at));
    }

    private static void openOne(final Context context, final Object row)
    {
        if (row instanceof Message)
        {
            final Message m = (Message) row;
            ChatMediaHelper.openMessageMedia(context, m, (m.direction == 1)
                                                         ? null
                                                         : HelperFiletransfer.check_if_incoming_file_was_exported(m));
        }
        else if (row instanceof GroupMessage)
        {
            ChatMediaHelper.openGroupMessageMedia(context, (GroupMessage) row, null);
        }
    }

    /**
     * KHANDAQ (task 14, 03.12.2026): what saves the item {@code activity} shows into the gallery, as Save all does
     * (MediaAlbumActions.saveOne): the item of an album it pages through, else the one photo or video it was opened on
     * (rowOf), ours or theirs; null when it knows neither.
     */
    @Nullable
    static Runnable saveOf(final Activity activity)
    {
        final Pages page = SHOWN.get(activity);
        final Object row = (page != null) ? page.rows.get(page.at) : rowOf(activity.getIntent());
        return savable(row) ? () -> MediaAlbumActions.saveOne(activity, row) : null;
    }

    /**
     * KHANDAQ (redesign v2, C05 viewer): whether saveOf may give what saves, told without reading the database: the
     * viewer pages through an album, or its opener put in the id and the chat of its message (ChatMediaHelper.putMessage).
     */
    static boolean maySave(final Activity activity)
    {
        if (SHOWN.get(activity) != null)
        {
            return true;
        }
        final Intent intent = activity.getIntent();
        return (intent != null) && (intent.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L) >= 0)
               && (intent.getStringExtra(ChatMediaHelper.EXTRA_MESSAGE_CHAT) != null);
    }

    /**
     * KHANDAQ (task 14, 03.12.2026): the row of the message a viewer was opened on, by the id and the chat its opener
     * put in {@code intent} (ChatMediaHelper.putMessage): a Message of a person's chat or a GroupMessage of a group's;
     * null when either is missing or the row is gone. The chat is never guessed from the path or the id.
     */
    @Nullable
    static Object rowOf(@Nullable final Intent intent)
    {
        if ((intent == null) || (orma == null))
        {
            return null;
        }
        final long id = intent.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L);
        final String chat = intent.getStringExtra(ChatMediaHelper.EXTRA_MESSAGE_CHAT);
        if ((id < 0) || (chat == null))
        {
            return null;
        }
        try
        {
            if (ChatMediaHelper.CHAT_PERSON.equals(chat))
            {
                final List<Message> rows = orma.selectFromMessage().idEq(id).toList();
                return rows.isEmpty() ? null : rows.get(0);
            }
            if (ChatMediaHelper.CHAT_GROUP.equals(chat))
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(id).toList();
                return rows.isEmpty() ? null : rows.get(0);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "rowOf:EE:" + e.getClass().getSimpleName());
        }
        return null;
    }

    /**
     * Whether Save puts {@code row} into the gallery: a message of a chat, ours or theirs (KHANDAQ, task 14,
     * 03.12.2026: ours too, as on iOS and the desktop); the viewer pages only what is here.
     */
    static boolean savable(@Nullable final Object row)
    {
        return (row instanceof Message) || (row instanceof GroupMessage);
    }

    /** The id of the message an image viewer shows, from its cache key ("path#id"); -1 when it has none. */
    static long idOfCacheKey(final String cacheKey)
    {
        if (cacheKey == null)
        {
            return -1L;
        }
        final int hash = cacheKey.lastIndexOf('#');
        if ((hash < 0) || (hash == cacheKey.length() - 1))
        {
            return -1L;
        }
        try
        {
            return Long.parseLong(cacheKey.substring(hash + 1));
        }
        catch (NumberFormatException e)
        {
            return -1L;
        }
    }

    /**
     * A viewer that opened, showing the message {@code messageId}: when it is the page of an album asked for, it shows
     * where it stands and the caption, pages on a throw sideways, and the page shown before goes.
     */
    static void attach(final Activity activity, final long messageId, final PhotoView photo)
    {
        final Pages page;
        if (fits(pending, messageId))
        {
            page = pending;
            pending = null;
        }
        else if (fits(remade, messageId))
        {
            // KHANDAQ (APP-13 level 3): made again in place of the viewer that showed this page (detach).
            page = remade;
            remade = null;
        }
        else
        {
            return;
        }
        SHOWN.put(activity, page);
        final Activity previous = (page.previous == null) ? null : page.previous.get();
        if ((previous != null) && !previous.isFinishing())
        {
            previous.finish();
            previous.overridePendingTransition(0, 0);
        }
        page.previous = null;
        showWhere(activity, page);
        showCaption(activity, page.captions.get(page.at));
        showTurns(activity, page);
        if (page.turned)
        {
            cameByTurn(activity, page);
        }

        final int minDistance = Math.round(48 * activity.getResources().getDisplayMetrics().density);
        final int minVelocity = ViewConfiguration.get(activity).getScaledMinimumFlingVelocity() * 4;
        final boolean rtl = activity.getWindow().getDecorView().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        page.gestures = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener()
        {
            @Override
            public boolean onFling(final MotionEvent down, final MotionEvent up, final float vx, final float vy)
            {
                if ((down == null) || (up == null) || activity.isFinishing())
                {
                    return false;
                }
                final boolean zoomed = (photo != null) && photo.isShown()
                                       && MediaSwipeDismissLayout.isZoomedIn(photo.getScale(), photo.getMinimumScale());
                final int step = step(up.getX() - down.getX(), up.getY() - down.getY(), vx, minDistance, minVelocity,
                                      rtl, zoomed);
                if (step == 0)
                {
                    return false;
                }
                final View progress = activity.findViewById(R.id.exo_progress);
                final View root = activity.findViewById(R.id.media_swipe_dismiss);
                if ((root instanceof ViewGroup)
                    && MediaSwipeDismissLayout.isOver((ViewGroup) root, progress, down.getX(), down.getY(), minDistance))
                {
                    // The seek bar of a video takes a finger moved sideways.
                    return false;
                }
                return turn(activity, page, step);
            }
        });
    }

    /**
     * KHANDAQ (26.12.2026, APP-13 level 2): a viewer closes (its onDestroy), and its page goes. SHOWN holds a viewer
     * weakly, but the page's gesture detector holds it strongly (its listener turns that viewer's page): a page left
     * there kept its viewer, and the whole screen with it, till the app's process ended.
     * <p>
     * KHANDAQ (26.12.2026, APP-13 level 3): a viewer made again in its place (isChangingConfigurations) leaves its page
     * to the viewer made then, for PENDING_MS at most: by the system for a change the viewers do not take themselves
     * (dark or light, the size of the text or of the display, Bold text, a split screen) or by KqActivity.recreate for
     * a new look. Made again, a viewer showed no "2 of 5", no caption, no Previous and Next, and a throw turned
     * nothing. A copy of the page waits there: with no gesture detector, it holds nothing of this viewer; not turned,
     * it lets the viewer made again say nothing and move no focus, as its page is the same.
     */
    static void detach(final Activity activity)
    {
        final Pages page = SHOWN.remove(activity);
        if ((page != null) && activity.isChangingConfigurations())
        {
            remade = new Pages(new ArrayList<>(page.rows), new ArrayList<>(page.places),
                               new ArrayList<>(page.captions), page.at, System.currentTimeMillis());
        }
    }

    /** Whether {@code page} waits for a viewer of the message {@code messageId}: its item, PENDING_MS at most. */
    private static boolean fits(@Nullable final Pages page, final long messageId)
    {
        return (page != null) && (messageId >= 0) && (System.currentTimeMillis() - page.openedAtMs <= PENDING_MS)
               && (MediaAlbumUi.idOf(page.rows.get(page.at)) == messageId);
    }

    /** A viewer's touch, before its views have it: a throw sideways may turn the page. It takes nothing away. */
    static void onTouch(final Activity activity, final MotionEvent event)
    {
        final Pages page = SHOWN.get(activity);
        if ((page != null) && (page.gestures != null))
        {
            page.gestures.onTouchEvent(event);
        }
    }

    /**
     * Which way a throw turns the page: +1 to the next item, -1 to the one before, 0 for none. A throw is clearly more
     * across than down, at least minDistance px long and minVelocity px a second fast; a zoomed-in photo pans instead.
     * Read right to left, the next item is to the left.
     */
    static int step(final float dx, final float dy, final float vx, final float minDistance, final float minVelocity,
                    final boolean rtl, final boolean zoomed)
    {
        if (zoomed || (Math.abs(dx) < minDistance) || (Math.abs(vx) < minVelocity)
            || (Math.abs(dx) <= Math.abs(dy) * 1.5f) || (Math.signum(dx) != Math.signum(vx)))
        {
            return 0;
        }
        final int towardsNext = (dx < 0) ? 1 : -1;
        return rtl ? -towardsNext : towardsNext;
    }

    /** KHANDAQ (accessibility A-12): whether {@code step} from the item {@code at} stays among {@code count}. */
    static boolean turns(final int at, final int step, final int count)
    {
        return (at >= 0) && (at < count) && (at + step >= 0) && (at + step < count);
    }

    /**
     * Opens the item {@code step} away from the one {@code activity} shows, by a throw or by Previous and Next: the
     * focus that stood on one of them, TalkBack's or a keyboard's, goes with the page (cameByTurn). A second tap before
     * that page is up opens it no second time: the first viewer to come would take the page, and the second stand over
     * it with none.
     */
    private static boolean turn(final Activity activity, final Pages page, final int step)
    {
        final int to = page.at + step;
        if (!turns(page.at, step, page.rows.size()) || waitsFor(activity, to))
        {
            return false;
        }
        final Pages next = new Pages(new ArrayList<>(page.rows), new ArrayList<>(page.places),
                                     new ArrayList<>(page.captions), to, System.currentTimeMillis());
        next.previous = new WeakReference<>(activity);
        next.turned = true;
        final View bar = activity.findViewById(R.id.media_viewer_bottom_bar);
        next.focus = (bar == null) ? null : AirFocusKeep.keyNow(bar);
        pending = next;
        openOne(activity, page.rows.get(to));
        return true;
    }

    /** Whether the page {@code to}, which {@code activity} turned to, waits to come. */
    private static boolean waitsFor(final Activity activity, final int to)
    {
        final Pages waiting = pending;
        return (waiting != null) && (waiting.at == to) && (waiting.previous != null)
               && (waiting.previous.get() == activity)
               && (System.currentTimeMillis() - waiting.openedAtMs <= PENDING_MS);
    }

    /**
     * KHANDAQ (accessibility A-12, WCAG 2.5.1, 2.1.1): Previous and Next beside the page, on a viewer that pages
     * through two items or more, each turning the page by the code of a throw (turn). Each is off at its end and stays
     * in its place, dimmed as the system draws a disabled button: a screen reader then says it is off, which tells the
     * end. Their chevrons mirror in a language read right to left, as the page's order does (step).
     */
    private static void showTurns(final Activity activity, final Pages page)
    {
        if (page.rows.size() < 2)
        {
            return;
        }
        showTurn(activity, page, R.id.media_viewer_previous, PREVIOUS_KEY, -1);
        showTurn(activity, page, R.id.media_viewer_next, NEXT_KEY, 1);
    }

    private static void showTurn(final Activity activity, final Pages page, final int id, final String key,
                                 final int step)
    {
        final View button = activity.findViewById(id);
        if (button == null)
        {
            return;
        }
        final boolean on = turns(page.at, step, page.rows.size());
        AirFocusKeep.mark(button, key);
        button.setVisibility(View.VISIBLE);
        button.setEnabled(on);
        button.setAlpha(on ? 1f : AirChatPanel.DISABLED_ALPHA);
        button.setOnClickListener(v -> turn(activity, page, step));
    }

    /**
     * KHANDAQ (accessibility A-12): a page a turn brought. The focus that stood on Previous or Next, TalkBack's or a
     * keyboard's, stands on it here too, given before the page's first frame (AirFocusKeep.restore): the person turns
     * on with the same double tap or key. At an end TalkBack's stays on the button, now off; a keyboard's goes to the
     * other one. With TalkBack on, the line of the page says the new place once, "3 of 5" (docs/SPOKEN.md section 5).
     * For a finger's tap nothing moves and nothing is said: the page shows its place.
     */
    private static void cameByTurn(final Activity activity, final Pages page)
    {
        final View bar = activity.findViewById(R.id.media_viewer_bottom_bar);
        if ((bar != null) && (page.focus != null))
        {
            AirFocusKeep.restore(bar, page.focus, NEXT_KEY.equals(page.focus) ? PREVIOUS_KEY : NEXT_KEY);
        }
        final TextView where = activity.findViewById(R.id.media_viewer_where);
        if ((where != null) && (page.places.get(page.at) != null) && AirStepKit.exploringByTouch(activity))
        {
            sayOnceShown(where);
        }
    }

    /**
     * The words {@code line} shows, said once by it (SpokenOnce) as its window has the focus: a page that comes is in
     * sight then, and a page of a lock over it holds the focus, and the words with it.
     */
    private static void sayOnceShown(final TextView line)
    {
        final SpokenOnce spoken = new SpokenOnce(line);
        line.post(() -> {
            if (!line.isAttachedToWindow())
            {
                return;
            }
            if (line.hasWindowFocus())
            {
                spoken.say(line.getText());
                return;
            }
            line.getViewTreeObserver().addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener()
            {
                @Override
                public void onWindowFocusChanged(final boolean hasFocus)
                {
                    if (!hasFocus)
                    {
                        return;
                    }
                    line.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
                    spoken.say(line.getText());
                }
            });
        });
    }

    /**
     * "2 of 5" in the middle of the bottom bar (redesign v2, C05 viewer; it followed the date before): the item's place
     * among its album's items that are here; nothing for an item alone.
     */
    private static void showWhere(final Activity activity, final Pages page)
    {
        final TextView where = activity.findViewById(R.id.media_viewer_where);
        final int[] place = page.places.get(page.at);
        if ((where != null) && (place != null))
        {
            where.setText(activity.getString(R.string.album_viewer_count, place[0], place[1]));
        }
    }

    /**
     * KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31; accessibility A-39): {@code words} over the
     * album's caption, on its plate, as iOS shows a preview's words over its caption; on a plate of their own where the
     * page has no caption. The caption is up first (attach).
     */
    static void showOverCaption(final Activity activity, final String words)
    {
        if ((activity == null) || (words == null) || words.trim().isEmpty())
        {
            return;
        }
        final TextView caption = activity.findViewById(R.id.media_album_caption);
        if (caption != null)
        {
            caption.setText(overCaption(words, caption.getText()));
            return;
        }
        showCaption(activity, words);
    }

    /** The text of the caption's plate: {@code words}, then the caption on a line of its own when there is one. */
    static String overCaption(final String words, @Nullable final CharSequence caption)
    {
        return ((caption == null) || (caption.length() == 0)) ? words : words + "\n" + caption;
    }

    /** The album's caption at the bottom, over the photo, on the plate of the media. */
    private static void showCaption(final Activity activity, final String caption)
    {
        if ((caption == null) || caption.trim().isEmpty())
        {
            return;
        }
        final View swipe = activity.findViewById(R.id.media_swipe_dismiss);
        final ViewGroup root = (swipe == null) ? null : (ViewGroup) swipe.getParent();
        if (root == null)
        {
            return;
        }
        final TextView text = new TextView(activity);
        text.setId(R.id.media_album_caption);
        text.setText(caption);
        // KHANDAQ (redesign v2, C05 viewer): the caption in the body size on the plate of the media, as the top bar.
        text.setTextAppearance(R.style.TextAppearance_KQ_Body);
        text.setTextColor(AirUi.color(activity, R.color.kq_fixed_white));
        text.setMaxLines(6);
        text.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        text.setBackgroundColor(AirUi.color(activity, R.color.kq_media_shade));
        final Resources res = activity.getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        text.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                                res.getDimensionPixelSize(R.dimen.kq_space_8));
        final ViewGroup.LayoutParams lp;
        if (root instanceof RelativeLayout)
        {
            final RelativeLayout.LayoutParams rl = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            lp = rl;
        }
        else
        {
            lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                              ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        }
        root.addView(text, lp);

        // QA 01.12: over a video it stands above the player's bar (its time, "0:00 / 0:04"), not on it; and above
        // the viewer's bottom bar (redesign v2, C05 viewer).
        final View bar = activity.findViewById(R.id.exo_bottom_bar);
        final View bottom = activity.findViewById(R.id.media_viewer_bottom_bar);
        for (final View each : new View[]{bar, bottom})
        {
            if (each != null)
            {
                each.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> liftAbove(root, text, bar, bottom));
            }
        }
        text.post(() -> liftAbove(root, text, bar, bottom));
    }

    /**
     * Puts the caption just above the highest of {@code bars} that is laid out (the player's, the viewer's bottom
     * one); at the bottom where there is none.
     */
    static void liftAbove(final ViewGroup root, final View caption, final View... bars)
    {
        int lift = 0;
        final int[] base = new int[2];
        root.getLocationInWindow(base);
        for (final View bar : bars)
        {
            if ((bar != null) && (bar.getHeight() > 0))
            {
                final int[] at = new int[2];
                bar.getLocationInWindow(at);
                // The root's own padding (the system bars') is under the caption already.
                lift = Math.max(lift, root.getHeight() - root.getPaddingBottom() - (at[1] - base[1]));
            }
        }
        final ViewGroup.LayoutParams params = caption.getLayoutParams();
        if ((params instanceof ViewGroup.MarginLayoutParams)
            && (((ViewGroup.MarginLayoutParams) params).bottomMargin != lift))
        {
            ((ViewGroup.MarginLayoutParams) params).bottomMargin = lift;
            caption.setLayoutParams(params);
        }
    }
}

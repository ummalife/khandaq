package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #135): a tap anywhere outside the menu of a message closes it, on a phone and on a tablet; a tap on
 * the menu does not. The column that stacks the reactions over the card is as wide as the reactions (344dp), the card
 * narrower (220dp): the room beside the card, under the reactions, is outside the menu and must close it.
 * <p>
 * The screen of the menu is built by {@link AirMessagePopup#layers} as the menu builds it, with framework views of the
 * sizes the menu gives its reactions and its card (no app resources in unit tests).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMessagePopupLayersTest
{
    /** The reactions: seven faces of 48dp in a pill padded by 4dp (AirReactionBar, kq_size_target_android). */
    private static final int FACES = 7;
    private static final int FACE_DP = 48;
    private static final int PILL_PADDING_DP = 4;
    /** The card of the items: air_message_menu_width, rows of 44dp, padded by kq_space_4 at the top and bottom. */
    private static final int CARD_DP = 220;
    private static final int ROW_DP = 44;
    private static final int ROWS = 8;
    private static final int CARD_PADDING_DP = 4;
    /** kq_space_16 in from the edges. */
    private static final int SIDE_DP = 16;

    @Test
    @Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
    public void on_a_phone_a_tap_beside_the_card_under_the_reactions_closes_the_menu()
    {
        assertOutsideCloses(false);
        assertOutsideCloses(true);
    }

    @Test
    @Config(qualifiers = "sw600dp-w600dp-h960dp-port-hdpi")
    public void on_a_tablet_sw600dp_a_tap_beside_the_card_under_the_reactions_closes_the_menu()
    {
        assertOutsideCloses(false);
        assertOutsideCloses(true);
    }

    @Test
    @Config(qualifiers = "sw720dp-w1280dp-h720dp-land-mdpi")
    public void on_a_tablet_sw720dp_a_tap_beside_the_card_under_the_reactions_closes_the_menu()
    {
        assertOutsideCloses(false);
        assertOutsideCloses(true);
    }

    @Test
    @Config(qualifiers = "sw720dp-w1280dp-h720dp-land-mdpi")
    public void a_message_with_no_reactions_closes_its_menu_beside_the_card_and_keeps_it_on_the_card()
    {
        final Menu menu = menu(false, false);
        final int[] card = boundsIn(menu.root, menu.card);
        tap(menu.root, card[2] + dp(menu, 40), (card[1] + card[3]) / 2f);
        assertEquals(1, menu.closes.get());
        tap(menu.root, card[0] + dp(menu, 20), card[1] + dp(menu, CARD_PADDING_DP) / 2f);
        assertEquals(1, menu.closes.get());
    }

    /** One message's menu, at the start or at the end edge: what closes it and what keeps it. */
    private static void assertOutsideCloses(final boolean atEnd)
    {
        final Menu menu = menu(true, atEnd);
        final int[] pill = boundsIn(menu.root, menu.pill);
        final int[] card = boundsIn(menu.root, menu.card);
        assertTrue("the reactions are wider than the card", pill[2] - pill[0] > card[2] - card[0]);
        final String side = atEnd ? "end" : "start";

        // The room beside the card, under the reactions: outside the menu (the bug: it kept the menu up).
        final float besideX = atEnd ? (pill[0] + card[0]) / 2f : (card[2] + pill[2]) / 2f;
        tap(menu.root, besideX, card[1] + dp(menu, ROW_DP) / 2f);
        assertEquals(side + ": beside the card, level with its first row", 1, menu.closes.get());
        tap(menu.root, besideX, card[3] - dp(menu, 2));
        assertEquals(side + ": beside the card, at its foot", 2, menu.closes.get());

        // Far from the menu, as before.
        tap(menu.root, (pill[0] + pill[2]) / 2f, menu.root.getHeight() - dp(menu, 8));
        assertEquals(side + ": under the menu", 3, menu.closes.get());

        // On the menu: an item, the card's padding, the pill's padding.
        tap(menu.root, (card[0] + card[2]) / 2f, card[1] + dp(menu, CARD_PADDING_DP) + dp(menu, ROW_DP) / 2f);
        assertEquals(side + ": the first item was picked", 1, menu.picked.get());
        tap(menu.root, (card[0] + card[2]) / 2f, card[1] + dp(menu, CARD_PADDING_DP) / 2f);
        tap(menu.root, pill[0] + dp(menu, PILL_PADDING_DP) / 2f, (pill[1] + pill[3]) / 2f);
        assertEquals(side + ": the menu stays up on its card and its reactions", 3, menu.closes.get());
        assertEquals(side + ": no item but the one tapped", 1, menu.picked.get());
    }

    // ---- the menu ----

    private static final class Menu
    {
        FrameLayout root;
        View pill;
        View card;
        final AtomicInteger closes = new AtomicInteger();
        final AtomicInteger picked = new AtomicInteger();
        float density;
    }

    private static Menu menu(final boolean reacts, final boolean atEnd)
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        final Menu menu = new Menu();
        menu.density = metrics.density;
        final int side = px(metrics, SIDE_DP);

        LinearLayout pill = null;
        LinearLayout.LayoutParams pillParams = null;
        if (reacts)
        {
            pill = new LinearLayout(activity);
            final int padding = px(metrics, PILL_PADDING_DP);
            pill.setPadding(padding, padding, padding, padding);
            for (int i = 0; i < FACES; i++)
            {
                final View face = new View(activity);
                face.setClickable(true);
                pill.addView(face, new LinearLayout.LayoutParams(px(metrics, FACE_DP), px(metrics, FACE_DP)));
            }
            final int target = px(metrics, FACE_DP);
            pillParams = new LinearLayout.LayoutParams(
                    AirReactionBar.width(FACES, target, padding, metrics.widthPixels - 2 * side), target + 2 * padding);
            pillParams.bottomMargin = px(metrics, 8);
        }

        final LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setMinimumWidth(px(metrics, CARD_DP));
        final int cardPadding = px(metrics, CARD_PADDING_DP);
        card.setPadding(0, cardPadding, 0, cardPadding);
        for (int i = 0; i < ROWS; i++)
        {
            // As wide as the card's own rows are at their words: a bare view would take all the room it is given.
            final View row = new View(activity);
            row.setOnClickListener(v -> menu.picked.incrementAndGet());
            card.addView(row, new LinearLayout.LayoutParams(px(metrics, CARD_DP), px(metrics, ROW_DP)));
        }

        menu.root = AirMessagePopup.layers(activity, new ColorDrawable(0x66000000), pill, pillParams, card, atEnd, side,
                                           "Message menu", menu.closes::incrementAndGet);
        menu.pill = pill;
        menu.card = card;
        activity.setContentView(menu.root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                      ViewGroup.LayoutParams.MATCH_PARENT));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the screen of the menu is laid out", menu.root.getWidth() > 0 && menu.root.getHeight() > 0);
        return menu;
    }

    /** left, top, right, bottom of {@code view} in the coordinates of {@code root}. */
    private static int[] boundsIn(final View root, final View view)
    {
        int left = 0;
        int top = 0;
        View at = view;
        while (at != root)
        {
            left += at.getLeft();
            top += at.getTop();
            at = (View) at.getParent();
        }
        return new int[]{left, top, left + view.getWidth(), top + view.getHeight()};
    }

    /** A tap at ({@code x}, {@code y}) of {@code root}, and whatever it posts run. */
    private static void tap(final View root, final float x, final float y)
    {
        for (final int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP})
        {
            final long now = SystemClock.uptimeMillis();
            final MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
            root.dispatchTouchEvent(event);
            event.recycle();
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static float dp(final Menu menu, final int dp)
    {
        return dp * menu.density;
    }

    private static int px(final DisplayMetrics metrics, final int dp)
    {
        return Math.round(dp * metrics.density);
    }
}

package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.EmojiPopup;
import com.vanniktech.emoji.EmojiView;
import com.vanniktech.emoji.RecentEmojiManager;
import com.vanniktech.emoji.emoji.Emoji;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (MSG-07, 12.12.2026): the full list of reactions, as iOS has it since B2 (#1265): the button at the end of
 * the seven quick reactions over the menu of a message (AirReactionBar.pill) opens every emoji the rules offer
 * (docs/DESIGN-emoji.md section 5), in the place of the seven and the card of the menu, under the message, over the
 * same dim (AirMessagePopup.openFullList): one surface at a time. A pick is the reaction and closes it all; a tap on the
 * dim beside it closes it. The list is the app's emoji panel (vanniktech's EmojiView, its categories filtered by the
 * rules in KhandaqGoogleEmojiProvider, its recents only what the set offers), without the backspace a keyboard has. It
 * stands as the card does, as wide as the room allows up to 400dp and five and a half rows of emoji high, so a half row
 * says that it scrolls. KHANDAQ (21.12.2026): lower in a room too short for that (a small phone on its side): the row
 * of its categories stood under the edge of the screen there.
 */
final class AirReactionList
{
    private static final String TAG = "trifa.AirReactionList";
    /** The widest the list grows, as on iOS (400 points there). */
    static final int MAX_WIDTH_DP = 400;
    /** Five and a half rows of emoji, in halves. */
    static final int HALF_ROWS = 11;

    /** A tap on an emoji of the list. */
    interface Pick
    {
        void picked(String emoji);
    }

    private AirReactionList()
    {
    }

    /** How wide the list is: all the room there is, up to {@code max}. */
    static int width(final int room, final int max)
    {
        return room > 0 ? Math.min(room, max) : max;
    }

    /**
     * KHANDAQ (21.12.2026): the width, as a measure of its own, that the list and the card of the menu it takes the
     * place of (AirMessagePopup.card) both have in the room {@code widthSpec} leaves them: all of it up to
     * {@link #MAX_WIDTH_DP}, past that at the side of the message. Taken as they are measured, so a phone turned with
     * the menu open has them by the room there is now.
     */
    static int measureWidth(final int widthSpec, final Resources res)
    {
        final int max = Math.round(MAX_WIDTH_DP * res.getDisplayMetrics().density);
        return View.MeasureSpec.makeMeasureSpec(width(View.MeasureSpec.getSize(widthSpec), max),
                                                View.MeasureSpec.EXACTLY);
    }

    /**
     * How high the list is: the row of the categories and its line, the grid's padding over the first row, and
     * {@code halfRows} halves of a row of emoji (a cell and the spacing under it).
     */
    static int height(final int tabs, final int line, final int cell, final int spacing, final int halfRows)
    {
        return tabs + line + spacing + (halfRows * (cell + spacing)) / 2;
    }

    /**
     * The list on its plate, or null when the emoji set is not installed (the panel cannot be drawn then; the seven
     * stay).
     */
    @Nullable
    static View make(final Activity activity, final Pick pick)
    {
        try
        {
            final Resources res = activity.getResources();
            // As EmojiPopup.Builder.build does for the picker: the set is there, and the recents are the picker's (the
            // builder leaves them null until build, and the panel reads them at once).
            EmojiManager.getInstance().verifyInstalled();
            final EmojiPopup.Builder colours = AirUi.emojiPanelColors(
                    activity, EmojiPopup.Builder.fromRootView(activity.getWindow().getDecorView()))
                    .setRecentEmoji(new RecentEmojiManager(activity));
            final EmojiView panel = new EmojiView(activity, (view, emoji) -> picked(emoji, pick),
                                                  (view, emoji) -> picked(emoji, pick), colours);
            // A keyboard's backspace, the last button of the row of categories: nothing to delete here.
            final ViewGroup tabs = panel.findViewById(R.id.emojiViewTab);
            if (tabs != null && tabs.getChildCount() > 0)
            {
                tabs.getChildAt(tabs.getChildCount() - 1).setVisibility(View.GONE);
            }

            final float density = res.getDisplayMetrics().density;
            final FrameLayout plate = plate(activity, height(
                    Math.round(36 * density), Math.max(1, Math.round(density)),
                    res.getDimensionPixelSize(R.dimen.emoji_grid_view_column_width),
                    res.getDimensionPixelSize(R.dimen.emoji_grid_view_spacing), HALF_ROWS));
            final GradientDrawable ground = new GradientDrawable();
            ground.setColor(AirUi.color(activity, R.color.kq_surface));
            ground.setCornerRadius(res.getDimension(R.dimen.kq_radius_sheet));
            plate.setBackground(ground);
            plate.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            plate.setClipToOutline(true);
            // As the card it takes the place of: the elevation token "lift", the shadow of the design.
            plate.setElevation(res.getDimension(R.dimen.air_message_menu_elevation));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                plate.setOutlineSpotShadowColor(AirUi.color(activity, R.color.kq_shadow));
                plate.setOutlineAmbientShadowColor(AirUi.color(activity, R.color.kq_shadow));
            }
            ViewCompat.setAccessibilityPaneTitle(plate, activity.getString(R.string.chat_react_action));
            plate.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.MATCH_PARENT));
            return plate;
        }
        catch (Exception e)
        {
            // The set is not installed (EmojiManager.verifyInstalled), or the panel could not be made.
            Log.i(TAG, "make:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * The plate of the list, as wide as {@link #measureWidth}, {@code high} high, or as high as it may be where that is
     * less: the emoji scroll in it.
     */
    static FrameLayout plate(final Context context, final int high)
    {
        return new FrameLayout(context)
        {
            @Override
            protected void onMeasure(final int widthSpec, final int heightSpec)
            {
                super.onMeasure(measureWidth(widthSpec, getResources()),
                                MeasureSpec.makeMeasureSpec(resolveSize(high, heightSpec), MeasureSpec.EXACTLY));
            }
        };
    }

    private static void picked(@Nullable final Emoji emoji, final Pick pick)
    {
        final String unicode = (emoji == null) ? null : emoji.getUnicode();
        if (unicode != null && !unicode.isEmpty())
        {
            pick.picked(unicode);
        }
    }
}

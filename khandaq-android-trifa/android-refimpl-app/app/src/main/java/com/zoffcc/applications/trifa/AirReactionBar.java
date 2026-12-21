package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (testers' ideas, 0.2.67; wave 1, 30.11.2026): the pill of the seven quick reactions over the menu of a
 * message held down (AirMessagePopup). A tap puts that reaction on the message, or takes it off when it is already
 * ours, as a pick in the React dialog does.
 * <p>
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): until 20.12.2026 the pill stood over the message picked
 * in Select too, where it covered the message above and took the tap that would pick it; Select has none now.
 */
final class AirReactionBar
{
    /** A tap on one of the emoji of the pill. */
    interface Pick
    {
        void picked(String emoji);
    }

    /**
     * The pill of the seven quick reactions, {@code own} (ours on the message, or null) marked; a tap is
     * {@code pick}'s. {@code expand} is the button at the end of the seven, which opens the full list of reactions
     * (KHANDAQ MSG-07, 12.12.2026: as iOS's, AirReactionList); none without it.
     */
    @SuppressLint("ClickableViewAccessibility")
    static LinearLayout pill(final Context context, final String own, final Pick pick, @Nullable final Runnable expand)
    {
        final Resources res = context.getResources();
        final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
        final int padding = res.getDimensionPixelSize(R.dimen.kq_space_4);
        final LinearLayout plate = new LinearLayout(context)
        {
            // KHANDAQ (21.12.2026): by the room there is now, which a phone turned with the menu open changes.
            @Override
            protected void onMeasure(final int widthSpec, final int heightSpec)
            {
                final int wide = AirReactionBar.width(getChildCount(), target, padding, MeasureSpec.getSize(widthSpec));
                super.onMeasure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), heightSpec);
            }
        };
        plate.setOrientation(LinearLayout.HORIZONTAL);
        plate.setGravity(Gravity.CENTER_VERTICAL);
        plate.setBackgroundResource(R.drawable.air_bg_reaction_bar);
        plate.setPadding(padding, padding, padding, padding);
        // A tap on the pill around the emoji is the bar's, not the message's under it.
        plate.setOnTouchListener((v, event) -> true);
        // Above the jump button of the log, which has a little elevation, yet without a shadow: in the design only
        // a toast, a dialog and a sheet cast one.
        plate.setOutlineProvider(null);
        plate.setElevation(res.getDimension(R.dimen.kq_space_4));
        ViewCompat.setAccessibilityPaneTitle(plate, context.getString(R.string.chat_react_action));
        for (final String emoji : HelperMessageReaction.quickReactions())
        {
            final TextView cell = new TextView(plate.getContext());
            cell.setText(emoji);
            // A glyph: it keeps its size while the text grows, as the icons do.
            cell.setTextSize(TypedValue.COMPLEX_UNIT_PX, res.getDimension(R.dimen.air_reaction_bar_emoji));
            cell.setTextColor(AirUi.color(context, R.color.kq_ink));
            cell.setGravity(Gravity.CENTER);
            cell.setMaxLines(1);
            cell.setIncludeFontPadding(false);
            final boolean ours = emoji.equals(own);
            cell.setSelected(ours);
            cell.setBackgroundResource(ours ? R.drawable.air_bg_reaction_bar_own : R.drawable.air_bg_icon_button);
            cell.setClickable(true);
            cell.setFocusable(true);
            AirUi.markAsToggle(cell);
            cell.setOnClickListener(v -> pick.picked(emoji));
            plate.addView(cell, new LinearLayout.LayoutParams(0, target, 1f));
        }
        if (expand != null)
        {
            final ImageView more = new ImageView(plate.getContext());
            more.setImageResource(R.drawable.kq_ic_chevron_down);
            ImageViewCompat.setImageTintList(more, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink_2)));
            more.setScaleType(ImageView.ScaleType.CENTER);
            more.setBackgroundResource(R.drawable.air_bg_icon_button);
            more.setContentDescription(context.getString(R.string.emoji));
            more.setClickable(true);
            more.setFocusable(true);
            AirUi.markAsButton(more);
            more.setOnClickListener(v -> expand.run());
            plate.addView(more, new LinearLayout.LayoutParams(0, target, 1f));
        }
        return plate;
    }

    /**
     * How wide the bar is: a touch target for each emoji and the padding on both sides, or all the room there is
     * when that is less (a narrow phone), the emoji then sharing it evenly.
     */
    static int width(final int count, final int target, final int padding, final int room)
    {
        final int natural = count * target + 2 * padding;
        return room > 0 ? Math.min(natural, room) : natural;
    }
}

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 26): a circle as an entry of the conversation (docs/VIDEO-MESSAGES.md sections 5 and 6), drawn by
 * AirFileEntry after the row holder: no bubble around it (the bubble's look of a large emoji, which draws no fill), its
 * tile on the start side for theirs and the end side for ours (AirBubbleRow), its meta, the time and our marks, on a
 * {@code service-plate} at its lower end corner (AirEntryMetaLayout, over the picture), and what its file waits for in
 * words under it while it says anything. To the screen reader it is one element, "Video message, 0:12, from Amina" and
 * "not played yet" while it is not, with the actions Play and Pause; its autoplay says nothing.
 */
final class CircleEntry
{
    private CircleEntry()
    {
    }

    static void draw(final Context context, final View root, @Nullable final View previewContainer,
                     @Nullable final ViewGroup bubble, @Nullable final AirEntryMetaLayout frame,
                     @Nullable final View row, @Nullable final TextView length, @Nullable final TextView time,
                     @Nullable final TextView edited, @Nullable final ImageView mark, @Nullable final View container,
                     final VideoMessages.Shown circle, final CircleTileView.Binding binding, final AirBubbleFill fill,
                     final AirConversationModel.EntryStatus status, @Nullable final CharSequence note,
                     final boolean outgoing)
    {
        if (!(previewContainer instanceof ViewGroup))
        {
            return;
        }
        if (bubble instanceof AirBubbleLayout)
        {
            ((AirBubbleLayout) bubble).setLook(AirBubbleLayout.Kind.EMOJI, fill);
        }
        final ViewGroup box = (ViewGroup) previewContainer;
        box.setVisibility(View.VISIBLE);
        CircleTileView tile = box.findViewById(R.id.circle_tile);
        if (tile == null)
        {
            tile = new CircleTileView(context);
            box.addView(tile, 0, new LinearLayout.LayoutParams(tile.sidePx(), tile.sidePx()));
        }
        tile.setVisibility(View.VISIBLE);
        tile.restyle();
        tile.bind(binding);
        // KHANDAQ (MSG-45): a circle plays on a tap, which waits for a double tap where the line takes one.
        AirQuickReaction.mark(tile, QuickReaction.Part.CIRCLE);
        final CircleTileView shown = tile;
        // A long press is the message's, as on any entry: its menu (reply, forward, delete).
        tile.setOnLongClickListener(v -> (container != null) && container.performLongClick());
        if (frame != null)
        {
            tile.setSideListener(px -> frame.setPicture(shown, px, px));
        }
        if (length != null)
        {
            length.setText(null);
            length.setVisibility(View.GONE);
        }
        final boolean says = row != null && row.getVisibility() == View.VISIBLE;
        final boolean over = !says;
        if (frame != null)
        {
            frame.setRow(row);
            frame.setElastic(false);
            frame.setPicture(tile, tile.sidePx(), tile.sidePx());
            frame.setPlace(over ? AirEntryMetaLayout.Place.OVER : AirEntryMetaLayout.Place.BY_BODY, false);
            // Redesign v2, C03: a circle has no caption: its reactions stay under the bubble.
            frame.setReactionsUnder(true);
            frame.setPlateColor(over ? AirUi.color(context, AirBubbleFill.SERVICE.fill) : Color.TRANSPARENT);
        }
        final int metaInk = AirUi.color(context, over ? AirBubbleFill.SERVICE.meta : fill.meta);
        if (time != null)
        {
            time.setTextColor(metaInk);
        }
        if (edited != null)
        {
            edited.setTextColor(metaInk);
        }
        if (mark != null)
        {
            mark.setTag(R.id.air_entry_status, status);
            if (status == AirConversationModel.EntryStatus.NONE)
            {
                mark.setVisibility(View.GONE);
            }
            else
            {
                mark.animate().cancel();
                AirTranscript.setMarkIcon(mark, status, over ? AirBubbleFill.SERVICE : fill);
                mark.setAlpha(AirTranscript.markAlpha(status));
                mark.setVisibility(View.VISIBLE);
            }
        }
        describe(context, root, container, tile, circle, binding, status, note, outgoing, time);
    }

    /**
     * One element for the screen reader, with Play and Pause; said anew when its played mark changes (heard to its end
     * while on screen, it is no longer "not played yet"). Package-private for CirclePlaybackTest.
     */
    static void describe(final Context context, final View root, @Nullable final View container,
                         final CircleTileView tile, final VideoMessages.Shown circle,
                         final CircleTileView.Binding binding, final AirConversationModel.EntryStatus status,
                         @Nullable final CharSequence note, final boolean outgoing,
                         @Nullable final TextView time)
    {
        if (container == null)
        {
            return;
        }
        final Object author = root.getTag(R.id.air_file_spoken_author);
        final String from = (!outgoing && author instanceof String) ? AirTranscript.spokenName((String) author) : null;
        final StringBuilder sentence = new StringBuilder(CircleRows.spoken(context, circle, from, binding.unread));
        final SpokenJoin join = SpokenJoin.of(context);
        append(sentence, time == null ? null : time.getText(), join);
        final Object quote = root.getTag(R.id.air_file_spoken_quote);
        append(sentence, quote instanceof String ? (String) quote : null, join);
        // KHANDAQ (15.12.2026, inbox #171): whom a forwarded circle came from (ForwardLineUi).
        final Object forward = root.getTag(R.id.air_file_spoken_forward);
        append(sentence, forward instanceof String ? (String) forward : null, join);
        append(sentence, note, join);
        // KHANDAQ (accessibility, 22.12.2026): ours not sent says it once (AirFileEntry.spokenState).
        append(sentence, AirFileEntry.spokenState(context, status, note), join);
        container.setContentDescription(sentence.toString());
        offer(container, R.id.circle_action_play, binding.here ? context.getString(R.string.circle_play) : null,
              () -> CirclePlayback.play(tile));
        offer(container, R.id.circle_action_pause, binding.here ? context.getString(R.string.air_voice_pause) : null,
              () -> CirclePlayback.pause(tile));
        // KHANDAQ (task 26, 08.12.2026, the hand pass across the clients): its dot went at once, but TalkBack kept
        // "not played yet" until the conversation was opened again.
        tile.spokenChanged = () -> describe(context, root, container, tile, circle, binding, status, note, outgoing, time);
    }

    /** One action of the screen reader on {@code view}, kept by its tag; null words take it away. */
    private static void offer(final View view, final int key, @Nullable final String words, final Runnable work)
    {
        final Object before = view.getTag(key);
        if (before instanceof Integer)
        {
            ViewCompat.removeAccessibilityAction(view, (Integer) before);
            view.setTag(key, null);
        }
        if (words == null)
        {
            return;
        }
        final int id = ViewCompat.addAccessibilityAction(
                view, words, (v, arguments) -> {
                    work.run();
                    return true;
                });
        view.setTag(key, id);
    }

    /** The actions of a circle come off a holder that shows another entry now. */
    static void forget(@Nullable final View container)
    {
        if (container == null)
        {
            return;
        }
        for (final int key : new int[]{R.id.circle_action_play, R.id.circle_action_pause})
        {
            final Object before = container.getTag(key);
            if (before instanceof Integer)
            {
                ViewCompat.removeAccessibilityAction(container, (Integer) before);
                container.setTag(key, null);
            }
        }
    }

    private static void append(final StringBuilder sentence, @Nullable final CharSequence part, final SpokenJoin join)
    {
        if (part == null || part.toString().trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            sentence.append(join.parts);
        }
        sentence.append(part);
    }
}

package com.zoffcc.applications.trifa;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;
import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (#192): renders the reaction chips row (R.id.reactions_row, included in the bubble
 * layouts) from the message row's reactions JSON. A chip shows "<emoji> <count>" (count hidden
 * when 1), the chip carrying the user's own reaction gets the highlighted background, tapping a
 * chip toggles the own reaction via the supplied callback. Since the bubbles (01.12.2026, #102) the chips stand under
 * the bubble (AirReactionsLayout) in the look of AirTranscript.styleReactionChip, whatever the message is.
 *
 * <p>KHANDAQ (inbox #172, 21.12.2026): in a group a chip given by three members at most shows their faces after the
 * emoji in place of the count (AirReactionFaces), and a long press on any chip lists who reacted with what
 * (AirReactionWho). A person's chat keeps the emoji and the count, and a long press on a chip there opens the menu of
 * its message (holdOpensMenu).
 *
 * <p>KHANDAQ (accessibility A-30): to TalkBack a chip with a tap is a button, selected when it holds our reaction.
 */
public class ChatReactionsUiHelper
{
    interface OnChipTap
    {
        void onTap(String emoji);
    }

    /**
     * The chips of a message from its reactions; {@code groupId}, the group's id for a group's message, null for a
     * person's chat, which shows no faces and has no list of who reacted: a long press on a chip there opens the menu
     * of the message.
     */
    static void bind_reactions_row(final View itemView, final String reactionsJson, @Nullable final String groupId,
                                   final OnChipTap cb)
    {
        try
        {
            final ViewGroup row = itemView.findViewById(R.id.reactions_row);
            if (row == null)
            {
                return;
            }
            row.removeAllViews();
            JSONArray arr = null;
            try
            {
                if (reactionsJson != null && !reactionsJson.isEmpty())
                {
                    arr = new JSONArray(reactionsJson);
                }
            }
            catch (Exception ignored)
            {
            }
            if (arr == null || arr.length() == 0)
            {
                row.setVisibility(View.GONE);
                return;
            }

            for (int i = 0; i < arr.length(); i++)
            {
                final JSONObject entry = arr.getJSONObject(i);
                final String emoji = entry.getString("e");
                final JSONArray actors = entry.getJSONArray("p");
                final int count = actors.length();
                // KHANDAQ (task 27, docs/DESIGN-emoji.md): a reaction the rules hide is not drawn, nor counted.
                if (count < 1 || !KhandaqEmojiShown.offered(emoji))
                {
                    continue;
                }
                boolean own = false;
                for (int j = 0; j < count; j++)
                {
                    if (HelperMessageReaction.OWN_MARKER.equals(actors.getString(j)))
                    {
                        own = true;
                        break;
                    }
                }

                // KHANDAQ (inbox #172): a group's chip given by three members at most shows their faces, no count.
                final boolean faces = AirReactionFaces.shows(groupId, count);
                final TextView chip = new TextView(row.getContext());
                chip.setText((count > 1 && !faces) ? (emoji + " " + count) : emoji);
                AirTranscript.styleReactionChip(chip, own);
                final View shown = faces ? AirReactionFaces.chip(chip, groupId, emoji,
                                                                 AirReactionFaces.facesOf(actorsOf(actors)))
                                         : chip;
                // KHANDAQ (accessibility A-30): a chip with a tap is a button to TalkBack, and the chip that holds
                // our reaction is selected, as the bar over a message says ours (AirReactionBar): its ground alone
                // showed it, and a double tap put the reaction or took it away unheard. A chip with no tap is no
                // button, yet says ours. Both grounds are plain shapes: the state changes nothing on the screen.
                if (cb != null)
                {
                    shown.setOnClickListener(v -> cb.onTap(emoji));
                    AirUi.markAsToggle(shown);
                }
                shown.setSelected(own);
                // KHANDAQ (MSG-45): the chip says its emoji, for the motion of a double tap (AirQuickReaction.chipOf).
                shown.setTag(R.id.kq_reaction_chip_emoji, emoji);
                if (groupId != null && !groupId.isEmpty())
                {
                    AirReactionWho.holdToShow(shown, groupId, reactionsJson);
                }
                else
                {
                    holdOpensMenu(shown, itemView);
                }
                row.addView(shown);
            }
            row.setVisibility(row.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * The chips of a message of a person's chat: the emoji and the count, no faces, no list of who reacted; a long
     * press on a chip opens the menu of the message.
     */
    static void bind_reactions_row(final View itemView, final String reactionsJson, final OnChipTap cb)
    {
        bind_reactions_row(itemView, reactionsJson, null, cb);
    }

    /**
     * KHANDAQ (21.12.2026; design/DESIGN.md, "Who reacted"): in a person's chat a long press on a chip opens the menu of
     * its message, as a long press anywhere on the bubble does (R.id.layout_message_container, whose long press the
     * holders and MediaAlbumUi give the menu of the message or of the album) and as iOS's log does. The chip always
     * takes its long press, so the lift after it never counts as a tap: only a tap toggles the reaction. Before, a
     * chip with no long press of its own took one as a tap, and a long press took our reaction away.
     */
    static void holdOpensMenu(final View chip, final View itemView)
    {
        chip.setOnLongClickListener(v -> {
            final View bubble = itemView.findViewById(R.id.layout_message_container);
            if (bubble != null)
            {
                bubble.performLongClick();
            }
            return true;
        });
    }

    /** The keys of who gave a reaction, in the order they reacted. */
    static List<String> actorsOf(final JSONArray actors)
    {
        final List<String> keys = new ArrayList<>();
        for (int i = 0; i < actors.length(); i++)
        {
            final String key = actors.optString(i, "");
            if (!key.isEmpty())
            {
                keys.add(key);
            }
        }
        return keys;
    }
}

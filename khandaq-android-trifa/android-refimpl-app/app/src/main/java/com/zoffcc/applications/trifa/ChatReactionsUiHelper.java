package com.zoffcc.applications.trifa;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.khandaq.messenger.R;

/**
 * KHANDAQ (#192): renders the reaction chips row (R.id.reactions_row, included in the bubble
 * layouts) from the message row's reactions JSON. A chip shows "<emoji> <count>" (count hidden
 * when 1), the chip carrying the user's own reaction gets the highlighted background, tapping a
 * chip toggles the own reaction via the supplied callback. Since the bubbles (01.12.2026, #102) the chips stand under
 * the bubble (AirReactionsLayout) in the look of AirTranscript.styleReactionChip, whatever the message is.
 */
public class ChatReactionsUiHelper
{
    interface OnChipTap
    {
        void onTap(String emoji);
    }

    static void bind_reactions_row(final View itemView, final String reactionsJson, final OnChipTap cb)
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

                final TextView chip = new TextView(row.getContext());
                chip.setText(count > 1 ? (emoji + " " + count) : emoji);
                AirTranscript.styleReactionChip(chip, own);
                if (cb != null)
                {
                    chip.setOnClickListener(v -> cb.onTap(emoji));
                }
                row.addView(chip);
            }
            row.setVisibility(row.getChildCount() > 0 ? View.VISIBLE : View.GONE);
        }
        catch (Exception ignored)
        {
        }
    }
}

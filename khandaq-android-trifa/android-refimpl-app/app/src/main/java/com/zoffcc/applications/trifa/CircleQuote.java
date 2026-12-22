package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.List;

/**
 * KHANDAQ (task 26): a reply quotes a circle as a small circle, its first picture round, 32 across, and "Video message"
 * (docs/VIDEO-MESSAGES.md section 5): in the bar over the field, where the row is at hand, and over a reply in the
 * conversation, where the quoted row is the one the header names (ReplyHeads) among the rows on screen. A circle whose
 * file is not here shows the sunken disc alone.
 */
final class CircleQuote
{
    private CircleQuote()
    {
    }

    /** Shows the picture of {@code row} in the quote {@code block} when it is a circle; hides it otherwise. */
    static void bind(@Nullable final View block, @Nullable final Object row)
    {
        final ImageView picture = (block == null) ? null : block.findViewById(R.id.circle_quote_picture);
        if (picture == null)
        {
            return;
        }
        final VideoMessages.Shown circle = CircleRows.of(row);
        if (circle == null)
        {
            picture.setVisibility(View.GONE);
            picture.setImageDrawable(null);
            return;
        }
        final Context context = picture.getContext();
        picture.setOutlineProvider(CircleRingView.ROUND);
        picture.setClipToOutline(true);
        picture.setBackgroundColor(AirUi.color(context, R.color.kq_sunken));
        picture.setVisibility(View.VISIBLE);
        final String path = (row instanceof Message) ? ((Message) row).filename_fullpath
                                                     : ((GroupMessage) row).filename_fullpath;
        final long id = (row instanceof Message) ? ((Message) row).id : ((GroupMessage) row).id;
        if (here(context, row) && path != null)
        {
            // KHANDAQ (task 47): the circle's cover, as the conversation shows it.
            ChatMediaHelper.bindCirclePreview(context, path, id, null, picture, durationMs -> {
            }, false);
        }
        else
        {
            picture.setImageDrawable(null);
        }
    }

    /**
     * Whether the file of a circle row is here, whole: ours always, theirs once complete. KHANDAQ (ANR, 17.12.2026): by
     * its facts on the main thread (FileRowFacts.complete), as its own row draws it: every bind of a quote of a circle
     * asked FileDB and the store there.
     */
    private static boolean here(final Context context, final Object row)
    {
        if (row instanceof Message)
        {
            final Message m = (Message) row;
            return (m.direction == 1) || FileRowFacts.complete(m);
        }
        final GroupMessage g = (GroupMessage) row;
        return (g.direction == 1) || (ChatTransferProgressHelper.snapshotFromGroupMessage(context, g, false).phase
                                      == ChatTransferProgressHelper.Phase.COMPLETE);
    }

    /**
     * The row a reply in the conversation on screen quotes, when its words are a circle's ("Video message" in any of
     * the languages); null for any other quote, and when the row is not on screen.
     */
    @Nullable
    static Object target(final Context context, final MessageReplyHelper.ReplyMeta meta)
    {
        if (meta == null || !ReplyHeads.isCircleLabel(meta.previewText) || TrifaToxService.orma == null)
        {
            return null;
        }
        try
        {
            if (context instanceof GroupMessageListActivity)
            {
                final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
                if (log == null || log.adapter == null)
                {
                    return null;
                }
                final List<ReplyHeads.Near> near = log.adapter.near(meta.sortTimestampMs, -1L);
                final long id = ReplyHeads.targetRowId(near, meta);
                return (id < 0) ? null : TrifaToxService.orma.selectFromGroupMessage().idEq(id).get(0);
            }
            final MessageListFragment log = MainActivity.message_list_fragment;
            if (log == null || log.adapter == null)
            {
                return null;
            }
            final List<ReplyHeads.Near> near = log.adapter.near(meta.sortTimestampMs, -1L);
            final long id = ReplyHeads.targetRowId(near, meta);
            return (id < 0) ? null : TrifaToxService.orma.selectFromMessage().idEq(id).get(0);
        }
        catch (Exception e)
        {
            return null;
        }
    }
}

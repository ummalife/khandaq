package com.zoffcc.applications.trifa;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card at the top of the chat of Khandaq Community
 * (layout/air_community_card.xml, under the pinned message in group_message_list_layout.xml): what the group is, why
 * the person is in it and what they can do, and Got it, which takes it away for good in the profile. It stands while
 * the profile is a member of the group (not left) and never pressed Got it (KhandaqCommunity.showsCard); the chat's
 * header binds it at each refresh (AirGroupPanel.show). At most {@link #HEIGHT_SHARE} of the chat's height: past that
 * its words scroll inside it, Got it in sight.
 */
final class AirCommunityCard
{
    static final float HEIGHT_SHARE = 0.4f;

    private AirCommunityCard()
    {
    }

    /** Shows or hides the card of the chat of {@code groupId} under {@code root}; {@code member}: not left. */
    static void bind(@Nullable final View root, final String groupId, final boolean member)
    {
        final View card = (root == null) ? null : root.findViewById(R.id.air_community_card);
        if (card == null)
        {
            return;
        }
        final boolean explains = KhandaqCommunity.explainsItself(groupId);
        // The mark is read only for a group that explains itself: any other chat asks nothing of the database.
        final boolean shows = explains && KhandaqCommunity.showsCard(true, member, CommunityAutoJoin.hintSeen());
        if (!shows)
        {
            card.setVisibility(View.GONE);
            return;
        }
        final TextView words = card.findViewById(R.id.air_community_card_words);
        final String text = card.getContext().getString(R.string.air_community_hint_card,
                                                        NameRules.isolate(KhandaqCommunity.DISPLAY_NAME));
        if (!text.contentEquals(words.getText()))
        {
            words.setText(text);
        }
        card.findViewById(R.id.air_community_card_got_it).setOnClickListener(v -> {
            CommunityAutoJoin.dismissHint();
            card.setVisibility(View.GONE);
        });
        if (card.getTag(R.id.air_community_card) == null)
        {
            card.setTag(R.id.air_community_card, Boolean.TRUE);
            card.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitHeight(card));
        }
        card.setVisibility(View.VISIBLE);
    }

    /** Holds the card to HEIGHT_SHARE of the chat it stands in: its words scroll past that. */
    static void fitHeight(final View card)
    {
        final View parent = (View) card.getParent();
        final View scroll = card.findViewById(R.id.air_community_card_scroll);
        final View words = card.findViewById(R.id.air_community_card_words);
        if ((parent == null) || (scroll == null) || (words == null) || (parent.getHeight() <= 0))
        {
            return;
        }
        final int around = card.getHeight() - scroll.getHeight();
        final int room = Math.max(((TextView) words).getLineHeight(),
                                  (int) (parent.getHeight() * HEIGHT_SHARE) - around);
        final int wanted = (words.getHeight() > room) ? room : ViewGroup.LayoutParams.WRAP_CONTENT;
        final ViewGroup.LayoutParams params = scroll.getLayoutParams();
        if (params.height != wanted)
        {
            params.height = wanted;
            scroll.post(() -> scroll.setLayoutParams(params));
        }
    }
}

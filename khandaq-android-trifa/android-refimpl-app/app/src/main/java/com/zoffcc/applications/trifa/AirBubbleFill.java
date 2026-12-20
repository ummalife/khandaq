package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import androidx.annotation.ColorRes;

/**
 * KHANDAQ (01.12.2026, #102): the colours of a bubble, by whose it is and what it is (design/DESIGN.md, "Bubbles: the
 * conversation on every client", Colours): the fill, the fill of an open menu, a choice and the light, the two inks,
 * the link and the plate cut into it. Ink-2 and ink-3 are not used inside a bubble, but for the time of a refused one.
 * Resource ids only, so it is the theme of the screen that answers the colour.
 */
enum AirBubbleFill
{
    /** Ours, at the end edge. */
    OWN(R.color.kq_bubble_own, R.color.kq_bubble_own_selected, R.color.kq_bubble_own_ink, R.color.kq_bubble_own_meta,
        R.color.kq_bubble_own_link, R.color.kq_bubble_own_plate),

    /** Theirs, at the start edge. */
    OTHER(R.color.kq_bubble_other, R.color.kq_bubble_other_selected, R.color.kq_bubble_other_ink,
          R.color.kq_bubble_other_meta, R.color.kq_bubble_other_link, R.color.kq_bubble_other_plate),

    /** A group message that mentions you keeps the selected ground it had, now as its fill. */
    MENTION(R.color.kq_selected, R.color.kq_bubble_other_selected, R.color.kq_bubble_other_ink,
            R.color.kq_bubble_other_meta, R.color.kq_bubble_other_link, R.color.kq_bubble_other),

    /** A private message in the group feed, ours or theirs; a mention of you in it changes nothing. */
    PRIVATE(R.color.kq_private_soft, R.color.kq_bubble_other_selected, R.color.kq_bubble_other_ink,
            R.color.kq_bubble_other_meta, R.color.kq_bubble_other_link, R.color.kq_bubble_other),

    /**
     * KHANDAQ (redesign v2, C03 delivery, 20.12.2026): a text of ours the network refused, as iOS and the kit's
     * refused bubble draw it: the failure fill ({@code danger-soft}), the words and links in ink and the time in the
     * second ink, which tokens.json holds to their rules on that fill, the red mark and Retry in danger. As on the
     * other fills of their own, a plate in it is the bubble of theirs and the selected fill theirs, where ink, the
     * second ink and danger keep 4.5:1 in every palette. Ours would take the second ink under 4.5:1 in 4 palettes of
     * 18, and iOS has no selected look to follow: its refused messages stand apart from the log, a press dims them
     * and a tap opens their actions.
     */
    REFUSED(R.color.kq_danger_soft, R.color.kq_bubble_other_selected, R.color.kq_ink, R.color.kq_ink_2, R.color.kq_ink,
            R.color.kq_bubble_other),

    /** A service line of a group: centred words on the service plate, of no side. */
    SERVICE(R.color.kq_service_plate, R.color.kq_bubble_other_selected, R.color.kq_ink_2, R.color.kq_ink_2,
            R.color.kq_ink_2, R.color.kq_bubble_other);

    @ColorRes
    final int fill;
    @ColorRes
    final int selected;
    @ColorRes
    final int ink;
    @ColorRes
    final int meta;
    @ColorRes
    final int link;
    @ColorRes
    final int plate;

    AirBubbleFill(@ColorRes final int fill, @ColorRes final int selected, @ColorRes final int ink,
                  @ColorRes final int meta, @ColorRes final int link, @ColorRes final int plate)
    {
        this.fill = fill;
        this.selected = selected;
        this.ink = ink;
        this.meta = meta;
        this.link = link;
        this.plate = plate;
    }

    /** The fill of a message: of a private one whoever wrote it and whomever it names, then by who wrote it. */
    static AirBubbleFill of(final boolean ours, final boolean privateMessage, final boolean mentionsYou)
    {
        if (privateMessage)
        {
            return PRIVATE;
        }
        if (ours)
        {
            return OWN;
        }
        return mentionsYou ? MENTION : OTHER;
    }
}

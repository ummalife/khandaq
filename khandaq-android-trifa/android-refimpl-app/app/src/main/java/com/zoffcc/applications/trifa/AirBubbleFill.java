package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import androidx.annotation.ColorRes;

/**
 * KHANDAQ (01.12.2026, #102): the colours of a bubble, by whose it is and what it is (design/DESIGN.md, "Bubbles: the
 * conversation on every client", Colours): the fill, the fill of an open menu, a choice and the light, the two inks,
 * the link and the plate cut into it. Ink-2 and ink-3 are not used inside a bubble. Resource ids only, so it is the
 * theme of the screen that answers the colour.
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

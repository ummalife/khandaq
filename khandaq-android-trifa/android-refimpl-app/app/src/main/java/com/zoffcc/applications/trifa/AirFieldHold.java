package com.zoffcc.applications.trifa;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (MSG-13; redesign v2, C03 Select, design/DESIGN.md Select): what stands in the place of the field of a chat.
 * The steps of an open search hold it (ChatSearchSession), and so does the bar of the messages picked while Select is
 * on (AirSelectBar), over the steps when both hold it. While either holds it, the field (the composer, with its words
 * in it) and the line under it are away, and the panel and the plate of a reply or an edit are told: each keeps its
 * own away while the place is held and draws it again as the chat says once it is not. Once neither holds it, the
 * field and the line come back as they stood before. Select takes the keyboard and the emoji panel down with the
 * field, and nothing here brings them back: the field comes back without the focus.
 */
final class AirFieldHold
{
    /** What a chat screen does for the place of its field. */
    interface Chat
    {
        /**
         * Its panel is told whether the place is held: it keeps the line under the field away while it is (a group's
         * also the field and the bar of a group read only), and draws them again as the chat's state says once not.
         */
        void panelHolds(boolean held);

        /** The keyboard and the emoji panel go down: Select takes the field. */
        void keyboardDown();

        /** How many messages Select has picked. */
        int picked();

        /** Select ends: its bar at the top goes, which lets this hold go (ToolbarActionMode). */
        void endSelect();

        /** The open search closes as its X on an empty query does, which lets this hold go. */
        void closeSearch();
    }

    @Nullable
    private final View composer;
    @Nullable
    private final View line;
    @Nullable
    private final View steps;
    @Nullable
    private final AirSelectBar bar;
    /** Whether this gives the field back itself, and the line: else the panel does, as the chat's state is then. */
    private final boolean composerBack;
    private final boolean lineBack;
    private final Chat chat;

    private boolean search = false;
    private boolean select = false;
    /** Whether the field and the line are away, and how they stood before they went. */
    private boolean away = false;
    private int composerBefore = View.VISIBLE;
    private int lineBefore = View.VISIBLE;

    AirFieldHold(@Nullable final View composer, @Nullable final View line, @Nullable final View steps,
                 @Nullable final AirSelectBar bar, final boolean composerBack, final boolean lineBack,
                 @NonNull final Chat chat)
    {
        this.composer = composer;
        this.line = line;
        this.steps = steps;
        this.bar = bar;
        this.composerBack = composerBack;
        this.lineBack = lineBack;
        this.chat = chat;
    }

    /** The steps of a search hold the place (they show once the search opens), or let it go (the search closed). */
    void search(final boolean holds)
    {
        search = holds;
        apply();
    }

    /**
     * Select's bar holds the place, the keyboard going down with the field, and counts the messages picked; or lets it
     * go. Its count, a live region, is said as the bar shows, and again the next time, even the same.
     */
    void select(final boolean holds)
    {
        if (select == holds)
        {
            return;
        }
        if (holds)
        {
            chat.keyboardDown();
        }
        select = holds;
        apply();
        if (bar != null)
        {
            if (holds)
            {
                bar.count(chat.picked());
            }
            else
            {
                bar.forget();
            }
        }
    }

    /** The messages picked changed: Select's bar counts them again. */
    void selectionChanged()
    {
        if (select && (bar != null))
        {
            bar.count(chat.picked());
        }
    }

    boolean searchHolds()
    {
        return search;
    }

    boolean selectHolds()
    {
        return select;
    }

    /**
     * Reply or Edit chosen while the place is held gives the field back at once with the plate: Select ends, as its
     * items do (a swipe to reply under it too), and an open search closes as its X on an empty query does (the
     * owner's word of 15.12.2026, as Telegram). ChatReplyPreviewController.closeTheSearch runs this.
     */
    void giveBack()
    {
        if (select)
        {
            chat.endSelect();
            // Let go here as well, should no bar at the top have been there to end.
            select(false);
        }
        if (search)
        {
            chat.closeSearch();
        }
    }

    private void apply()
    {
        final boolean held = search || select;
        if (held && !away)
        {
            away = true;
            composerBefore = away(composer);
            lineBefore = away(line);
        }
        else if (!held && away)
        {
            // Only what went comes back: a field the chat had put away before (a contact blocked) stays away.
            away = false;
            if (composerBack)
            {
                back(composer, composerBefore);
            }
            if (lineBack)
            {
                back(line, lineBefore);
            }
        }
        // Select's bar stands over the steps of an open search, which wait under it.
        if ((steps != null) && search)
        {
            steps.setVisibility(select ? View.GONE : View.VISIBLE);
        }
        if (bar != null)
        {
            bar.root.setVisibility(select ? View.VISIBLE : View.GONE);
        }
        // Told last, once the field and the line went or came back.
        chat.panelHolds(held);
        // The plate of a reply or an edit begun stands over the field, out of its view: it waits with the field and
        // comes back with it, as it was; one chosen while the place is held gives the field back (giveBack).
        ChatReplyPreviewController.searchHoldsTheField(held, this::giveBack);
    }

    private static int away(@Nullable final View view)
    {
        if (view == null)
        {
            return View.VISIBLE;
        }
        final int before = view.getVisibility();
        view.setVisibility(View.GONE);
        return before;
    }

    private static void back(@Nullable final View view, final int before)
    {
        if ((view != null) && (view.getVisibility() == View.GONE))
        {
            view.setVisibility(before);
        }
    }
}

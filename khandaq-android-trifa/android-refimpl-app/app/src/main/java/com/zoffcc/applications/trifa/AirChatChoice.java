package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * KHANDAQ (CNT-07, 12.12.2026): several chats of the list chosen at once and deleted with one question, as iOS
 * (ChatListController) and the desktop (Air::ChatChoice) have it: Select in the menu of a row starts it with that row,
 * a tap takes a chat in or out, the head over the list counts them, and Delete asks "Delete selected chats (N)?".
 * The chats chosen are the rows the list shows: a row that leaves the list (deleted, left, out of the filter or the
 * search, a contact with no conversation now) leaves the choice, and taking away the last chat chosen, or the last
 * row chosen leaving the list, ends it (docs/MESSAGE-MENU.md 5.1). Pure: AirFragment holds one and draws it.
 */
final class AirChatChoice
{
    private final Set<String> chosen = new HashSet<>();
    private boolean active;

    /**
     * Whether a row can be chosen: a conversation with a person, a group (Khandaq Community too) and Saved Messages,
     * the rows whose menu has Select (MESSAGE-MENU.md 5.1); not a contact with no conversation, which has nothing to
     * delete.
     */
    static boolean isChoosable(final AirModel.EntryKind kind)
    {
        return kind == AirModel.EntryKind.DIRECT || kind == AirModel.EntryKind.GROUP
               || kind == AirModel.EntryKind.SAVED;
    }

    /** A row of the list: as its kind says, and never a legacy conference, which has no Select either. */
    static boolean isChoosable(final AirModel.Entry entry)
    {
        return entry != null && isChoosable(entry.kind) && !entry.id.startsWith(AirRepository.CONFERENCE_PREFIX);
    }

    boolean isActive()
    {
        return active;
    }

    int count()
    {
        return chosen.size();
    }

    boolean contains(final String entryId)
    {
        return chosen.contains(entryId);
    }

    /** The chats chosen in the order given (the list's order); ids not in it are left out. */
    List<String> inOrder(final List<String> order)
    {
        final List<String> ordered = new ArrayList<>();
        for (final String id : order)
        {
            if (chosen.contains(id) && !ordered.contains(id))
            {
                ordered.add(id);
            }
        }
        return ordered;
    }

    /** Starts the choice with {@code entryId} chosen; a choice going on takes it in. */
    void start(final String entryId)
    {
        if (entryId == null || entryId.isEmpty())
        {
            return;
        }
        active = true;
        chosen.add(entryId);
    }

    /**
     * Chooses {@code entryId} or takes it away (a tap while choosing); a choice not going on starts with it. The last
     * one taken away ends the choice.
     */
    void toggle(final String entryId)
    {
        if (entryId == null || entryId.isEmpty())
        {
            return;
        }
        if (!active || !chosen.contains(entryId))
        {
            start(entryId);
            return;
        }
        chosen.remove(entryId);
        if (chosen.isEmpty())
        {
            end();
        }
    }

    /**
     * The rows the list can still choose from: a chat chosen that is not among them any more leaves the choice, and
     * none left ends it. Returns whether the choice changed.
     */
    boolean keep(final Collection<String> choosable)
    {
        if (!active)
        {
            return false;
        }
        final boolean changed = chosen.retainAll(new HashSet<>(choosable));
        if (chosen.isEmpty())
        {
            end();
            return true;
        }
        return changed;
    }

    void end()
    {
        active = false;
        chosen.clear();
    }
}

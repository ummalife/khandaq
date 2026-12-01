package com.zoffcc.applications.trifa;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * KHANDAQ (01.12.2026, inbox #102): which rows of a log stand in the selected fill because the menu of their message is
 * up (AirMessagePopup). Told by the ids of the messages, not by the views, so a row drawn again for another message
 * never keeps the fill. One message at a time: its row, or all the rows of its album; the rows of the next menu take
 * the place of the last one's. Pure: a change says which rows look different for it, and AirMenuHighlightUi draws them.
 */
final class AirMenuHighlight
{
    private final Set<Long> lit = new LinkedHashSet<>();

    /** The rows of the message {@code id}: its own, with all of its album's ({@code albumRows}, null for no album). */
    static Set<Long> rowsOf(final long id, final Collection<Long> albumRows)
    {
        final Set<Long> rows = new LinkedHashSet<>();
        rows.add(id);
        if (albumRows != null)
        {
            rows.addAll(albumRows);
        }
        return rows;
    }

    /** {@code rows} stand in the selected fill from now on, and no others. The rows that look different for it. */
    Set<Long> show(final Collection<Long> rows)
    {
        final Set<Long> now = new LinkedHashSet<>(rows);
        final Set<Long> changed = new LinkedHashSet<>(lit);
        changed.removeAll(now);
        for (final Long row : now)
        {
            if (!lit.contains(row))
            {
                changed.add(row);
            }
        }
        lit.clear();
        lit.addAll(now);
        return changed;
    }

    /** No row stands in the selected fill any more. The rows that did. */
    Set<Long> clear()
    {
        return show(Collections.emptySet());
    }

    /** Whether the row {@code id} stands in the selected fill. */
    boolean covers(final long id)
    {
        return lit.contains(id);
    }
}

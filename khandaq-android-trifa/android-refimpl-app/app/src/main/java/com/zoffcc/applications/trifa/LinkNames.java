package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (links, task 11): the one place a name inside a link meets docs/NAMES.md. A link's name is a hint anyone can
 * write, so it is read only through the names contract (NameRules) and shown as plain text, isolated, marked as given
 * by the link (docs/LINKS.md §4, §5, §7).
 */
final class LinkNames
{
    /**
     * Whether the functions below are the names contract itself: LinkVectorsTest then holds every display_name and
     * the name hints of the builder to the vectors.
     */
    static final boolean FULL_NAMES_CONTRACT = true;

    private LinkNames()
    {
    }

    /** A person's name from a link, or our own as others will see it: sanitize_incoming_name. */
    static String incoming(@Nullable final String raw)
    {
        return NameRules.sanitizeIncomingName(raw);
    }

    /** A group's name from a link: sanitize_display_text. */
    static String displayText(@Nullable final String raw)
    {
        return NameRules.sanitizeDisplayText(raw);
    }
}

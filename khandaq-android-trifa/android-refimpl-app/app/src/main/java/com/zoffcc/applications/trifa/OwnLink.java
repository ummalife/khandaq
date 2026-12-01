package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (links, task 11): our own link, as the profile shares it, copies it and shows it as a QR code
 * (docs/LINKS.md §5): the web form of our ID with our name as the hint. The name is only a hint: changing it later
 * breaks nothing, and Reset link (a new antispam) is what makes old links stop working.
 */
final class OwnLink
{
    private OwnLink()
    {
    }

    /**
     * The link for this ID and name; null without a whole ID (Tox not up yet). An ID that cannot make a link (it
     * never happens: Tox computes its check) gives the old "tox:" text, which every client still reads.
     */
    @Nullable
    static String of(@Nullable final String toxId, @Nullable final String name)
    {
        if (toxId == null || toxId.length() < KhandaqLink.TOX_ID_HEX)
        {
            return null;
        }
        final String id = toxId.substring(0, KhandaqLink.TOX_ID_HEX);
        try
        {
            return KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, id, name);
        }
        catch (IllegalArgumentException e)
        {
            return KhandaqLink.LEGACY_SCHEME + ":" + id;
        }
    }

    /** Our link now, with the name we have now; null while Tox has no ID. */
    @Nullable
    static String now()
    {
        return of(TRIFAGlobals.global_my_toxid, TRIFAGlobals.global_my_name);
    }

    /** "Add me on Khandaq: <link>", what Share profile sends. */
    static String shareText(final Context context, final String link)
    {
        return context.getString(R.string.link_share_text_format, link);
    }
}

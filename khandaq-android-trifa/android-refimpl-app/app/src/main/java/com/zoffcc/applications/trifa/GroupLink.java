package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.Locale;

/**
 * KHANDAQ (task 46, docs/LINKS.md section 5): the link of an open group, as its dossier copies it, shares it and shows
 * it as a QR code: the web form of its key with its name as the hint, which the builder cleans and cuts to 48 bytes.
 * Only an open group has one to give: its key is what lets anyone in, and the dossier of a group open by invitation
 * only shows no key (AirGroupModel.showsKey). A password the founder set never goes in it (docs/GROUP-SETTINGS.md
 * section 2, rule 5): the dossier says so under Share link.
 */
final class GroupLink
{
    private GroupLink()
    {
    }

    /** The link of the group with this key and name; null for a key that is not one. */
    @Nullable
    static String of(@Nullable final String groupKey, @Nullable final String name)
    {
        if (groupKey == null)
        {
            return null;
        }
        try
        {
            return KhandaqLink.buildLink(KhandaqLink.KIND_GROUP, groupKey, name);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    /**
     * What Share link sends (docs/LINKS.md section 5): "Join «G» on Khandaq: <link>" with the group's name as the app
     * shows it, isolated as every name put into a sentence (docs/NAMES.md section 6.2); "Join the group on Khandaq:
     * <link>" for a group with no name to show.
     */
    static String shareText(final Context context, @Nullable final String name, final String link)
    {
        return shareText(context.getString(R.string.link_group_share_text_format),
                         context.getString(R.string.link_group_share_text_unnamed_format), name, link);
    }

    /** {@link #shareText(Context, String, String)} in the two formats of the strings. */
    static String shareText(final String namedFormat, final String unnamedFormat, @Nullable final String name,
                            final String link)
    {
        final String shown = NameRules.sanitizeDisplayText(name).trim();
        return shown.isEmpty() ? String.format(Locale.ROOT, unnamedFormat, link)
                               : String.format(Locale.ROOT, namedFormat, NameRules.isolate(shown), link);
    }
}

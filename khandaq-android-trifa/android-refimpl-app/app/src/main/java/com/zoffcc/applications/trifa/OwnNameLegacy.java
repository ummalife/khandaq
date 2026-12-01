package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupDB;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (docs/NAMES.md §3.5): an own name kept from before the rules (the profile's, or the name a group's settings
 * gave you there) that validate_own_name refuses. The chat list asks at every start and whenever the profile changes;
 * it then carries a band with Fix, which comes back on every start until the name passes and can be put away for the
 * session. Nothing changes silently: what goes out stays as it is until the person saves another name.
 */
final class OwnNameLegacy
{
    private static final String TAG = "trifa.OwnNameLegacy";

    /** Put away by the person: gone until the next start of the app. */
    private static volatile boolean closedForSession = false;
    /** The band of the chat list while it is shown: told when an own name is saved. */
    @Nullable
    private static volatile Runnable listener;

    /** The name the band's Fix opens. */
    static final class Target
    {
        /** Null for the profile name; else the group whose own name for you breaks the rules. */
        @Nullable
        final String groupId;
        final String oldName;

        Target(@Nullable final String groupId, final String oldName)
        {
            this.groupId = groupId;
            this.oldName = oldName;
        }

        /** What the editor starts with: the name as updated clients already show it to others ("" for none). */
        String suggestion()
        {
            return NameRules.sanitizeIncomingName(oldName);
        }
    }

    private OwnNameLegacy()
    {
    }

    static void closeForSession()
    {
        closedForSession = true;
    }

    static boolean isClosedForSession()
    {
        return closedForSession;
    }

    static void listen(@Nullable final Runnable onSaved)
    {
        listener = onSaved;
    }

    /** Stops telling {@code onSaved}; a band shown since keeps its own listener. */
    static void stopListening(final Runnable onSaved)
    {
        if (listener == onSaved)
        {
            listener = null;
        }
    }

    /** An own name was saved: the band asks again (on the main thread) whether one still breaks the rules. */
    static void ownNameSaved()
    {
        final Runnable onSaved = listener;
        if (onSaved != null)
        {
            new Handler(Looper.getMainLooper()).post(onSaved);
        }
    }

    /**
     * The first own name that breaks the rules: the profile's, then a group's own name for you, in the order given;
     * null when every one passes. An empty profile name is no name yet, not a legacy one.
     */
    @Nullable
    static Target find(@Nullable final String profileName, @Nullable final Map<String, String> groupOwnNames)
    {
        if (breaksRules(profileName))
        {
            return new Target(null, profileName);
        }
        if (groupOwnNames != null)
        {
            for (final Map.Entry<String, String> e : groupOwnNames.entrySet())
            {
                if (breaksRules(e.getValue()))
                {
                    return new Target(e.getKey(), e.getValue());
                }
            }
        }
        return null;
    }

    /** {@link #find} for this profile: its name and the own names of the groups it is in. Reads the database. */
    @Nullable
    static Target findNow()
    {
        final Map<String, String> groupOwnNames = new LinkedHashMap<>();
        try
        {
            if (TrifaToxService.orma != null)
            {
                final List<GroupDB> groups = TrifaToxService.orma.selectFromGroupDB().toList();
                if (groups != null)
                {
                    for (final GroupDB g : groups)
                    {
                        if (g == null || g.group_identifier == null || HelperGroup.is_group_we_left(g.group_identifier))
                        {
                            continue;
                        }
                        final String own = HelperGroup.get_group_own_name(g.group_identifier);
                        if (own != null)
                        {
                            groupOwnNames.put(g.group_identifier, own);
                        }
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "findNow:EE:" + e.getMessage());
        }
        return find(TRIFAGlobals.global_my_name, groupOwnNames);
    }

    private static boolean breaksRules(@Nullable final String name)
    {
        return name != null && !name.trim().isEmpty()
               && !NameRules.validateOwnName(name, NameRules.Kind.DISPLAY).valid;
    }
}

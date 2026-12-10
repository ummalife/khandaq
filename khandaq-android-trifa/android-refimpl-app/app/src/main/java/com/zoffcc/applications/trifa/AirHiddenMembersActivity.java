package com.zoffcc.applications.trifa;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupDB;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.2): Settings > Privacy > Hidden in groups, as the
 * desktop's AirHiddenMembers. Every member whose messages this profile hides, oldest first: their name as this phone
 * knows it, the group's name and their key, each with Show their messages, which shows everything of theirs that is kept
 * at once.
 */
public final class AirHiddenMembersActivity extends AirScreenActivity implements GroupHiddenMembers.Listener
{
    /** One hidden member with the names read for them. */
    private static final class Shown
    {
        final GroupHiddenMembers.Entry entry;
        final String memberName;
        final String groupName;

        Shown(final GroupHiddenMembers.Entry entry, final String memberName, final String groupName)
        {
            this.entry = entry;
            this.memberName = memberName;
            this.groupName = groupName;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean destroyed = false;
    /** Counts the reads, so that an older one finishing late draws nothing. */
    private int reads = 0;

    @Override
    protected int screenTitle()
    {
        return R.string.air_hidden_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        GroupHiddenMembers.addListener(this);
        read();
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        GroupHiddenMembers.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onGroupHiddenMembersChanged(final String groupId, final String memberKey, final boolean hidden)
    {
        read();
    }

    /** The names come from the database and toxcore, off the main thread. */
    private void read()
    {
        final int read = ++reads;
        final List<GroupHiddenMembers.Entry> entries = GroupHiddenMembers.snapshot();
        final Thread thread = new Thread(() -> {
            final List<Shown> shown = new ArrayList<>(entries.size());
            for (final GroupHiddenMembers.Entry entry : entries)
            {
                shown.add(new Shown(entry, memberName(entry), groupName(entry.groupId)));
            }
            main.post(() -> {
                if (!destroyed && (read == reads))
                {
                    draw(shown);
                }
            });
        }, "air-hidden-names");
        thread.setDaemon(true);
        thread.start();
    }

    private void draw(final List<Shown> shown)
    {
        column.removeAllViews();
        if (shown.isEmpty())
        {
            AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, getString(R.string.air_hidden_empty)));
            return;
        }
        AirScreenKit.addSection(column, null, null,
                                AirScreenKit.body(this, getString(R.string.air_hidden_section_note)));
        final android.view.View[] cards = new android.view.View[shown.size()];
        for (int i = 0; i < shown.size(); i++)
        {
            cards[i] = card(shown.get(i));
        }
        AirScreenKit.addSection(column, null, null, cards);
    }

    /** The member's name, the group under it, the key, and Show their messages. */
    private LinearLayout card(final Shown shown)
    {
        final LinearLayout plate = AirScreenKit.plate(this);
        final int inset = getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        plate.setPaddingRelative(inset, inset, inset, inset);
        if (!TextUtils.isEmpty(shown.memberName))
        {
            final TextView name = AirScreenKit.body(this, shown.memberName);
            name.setTextColor(AirUi.color(this, R.color.kq_ink));
            plate.addView(name, AirScreenKit.matchWidth());
        }
        if (!TextUtils.isEmpty(shown.groupName))
        {
            plate.addView(AirScreenKit.note(this, shown.groupName), AirScreenKit.matchWidth());
        }
        final LinearLayout.LayoutParams keyParams = AirScreenKit.matchWidth();
        keyParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        plate.addView(AirScreenKit.keyText(this, shown.entry.memberKey), keyParams);
        final TextView show = AirScreenKit.button(this, getString(R.string.air_group_member_show), false);
        show.setOnClickListener(v -> {
            if (GroupHiddenMembers.setHidden(shown.entry.groupId, shown.entry.memberKey, false))
            {
                GroupHiddenMembers.afterChange(shown.entry.groupId, shown.entry.memberKey, false);
                toast(R.string.air_hidden_shown);
            }
        });
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        plate.addView(AirScreenKit.leading(show), params);
        return plate;
    }

    /** The member's name as this phone keeps it (docs/NAMES.md), isolated; empty when none. */
    private static String memberName(final GroupHiddenMembers.Entry entry)
    {
        try
        {
            final String name = HelperGroup.clean_group_peer_name(
                    HelperGroup.tox_group_peer_get_name__wrapper(entry.groupId, entry.memberKey), entry.memberKey);
            return TextUtils.isEmpty(name) ? "" : NameRules.isolate(name);
        }
        catch (Throwable e)
        {
            return "";
        }
    }

    /** The group's name as the chat list shows it; empty for a group this phone no longer has. */
    private static String groupName(final String groupId)
    {
        try
        {
            final List<GroupDB> found = TrifaToxService.orma.selectFromGroupDB().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).toList();
            if ((found == null) || found.isEmpty())
            {
                return "";
            }
            return HelperGroup.group_display_text(HelperGroup.get_group_display_name(groupId, found.get(0).name));
        }
        catch (Throwable e)
        {
            return "";
        }
    }
}

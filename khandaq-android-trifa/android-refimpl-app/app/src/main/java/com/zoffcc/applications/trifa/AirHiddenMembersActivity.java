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
        // KHANDAQ (redesign v2, C06): the members' rows of the group's dossier (the kit's .km-person) on one card.
        final android.view.View[] rows = new android.view.View[shown.size()];
        for (int i = 0; i < shown.size(); i++)
        {
            rows[i] = row(shown.get(i));
        }
        AirScreenKit.addSection(column, null, null, AirScreenKit.cardOf(this, rows));
    }

    /**
     * A member's row: their tile (the tile of a row, 44) at the start; their name, the group under it, the key and
     * Show their messages beside it.
     */
    private LinearLayout row(final Shown shown)
    {
        final android.content.res.Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_14);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_10);
        row.setPaddingRelative(side, vertical, side, vertical);
        final AirTileView tile = new AirTileView(this);
        tile.bind(AirTileView.Kind.PERSON, TextUtils.isEmpty(shown.memberName) ? shown.entry.memberKey
                                                                               : shown.memberName,
                  AirModel.Tone.index(shown.entry.memberKey));
        tile.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        row.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));
        final LinearLayout plate = new LinearLayout(this);
        plate.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout.LayoutParams plateParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT,
                                                                                    1f);
        plateParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(plate, plateParams);
        if (!TextUtils.isEmpty(shown.memberName))
        {
            final TextView name = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_BodyStrong, R.color.kq_ink);
            name.setText(shown.memberName);
            plate.addView(name, AirScreenKit.matchWidth());
        }
        if (!TextUtils.isEmpty(shown.groupName))
        {
            plate.addView(AirScreenKit.note(this, shown.groupName), AirScreenKit.matchWidth());
        }
        final LinearLayout.LayoutParams keyParams = AirScreenKit.matchWidth();
        keyParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        plate.addView(AirScreenKit.keyText(this, shown.entry.memberKey), keyParams);
        final TextView show = AirScreenKit.button(this, getString(R.string.air_group_member_show), false);
        show.setOnClickListener(v -> {
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the list read again now; refused while it does not read.
            final GroupHiddenMembers.Changed changed = GroupHiddenMembers.setHiddenByThePerson(
                    shown.entry.groupId, shown.entry.memberKey, false);
            if (changed == GroupHiddenMembers.Changed.NOT_READ)
            {
                toast(R.string.add_friend_failed_not_ready);
            }
            else if (changed == GroupHiddenMembers.Changed.CHANGED)
            {
                GroupHiddenMembers.afterChange(shown.entry.groupId, shown.entry.memberKey, false);
                toast(R.string.air_hidden_shown);
            }
        });
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        plate.addView(AirScreenKit.leading(show), params);
        return row;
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

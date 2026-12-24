package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 44): the ban list of a group, opened from the row Banned of its
 * settings, for a founder or a moderator: each key banned here, the newest ban first, by the name this device saw last
 * for it, else by the first 8 characters of the key, with the day of its ban and Unban. Unban asks once, and the list
 * says "No one is banned" once the last ban is lifted. The screen goes when we are no longer a manager of the group,
 * or the group is not held (rule 45).
 */
public final class AirGroupBansActivity extends AirScreenActivity implements GroupModeration.Listener
{
    static final String EXTRA_GROUP_ID = "group_id";
    /** A key with no name seen goes by this many of its first characters. */
    private static final int KEY_SHOWN = 8;

    /** One ban with the name read for its key. */
    private static final class Shown
    {
        final String key;
        final String name;
        final long atSeconds;

        Shown(final String key, final String name, final long atSeconds)
        {
            this.key = key;
            this.name = name;
            this.atSeconds = atSeconds;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean destroyed = false;
    /** Counts the reads, so that an older one finishing late draws nothing. */
    private int reads = 0;
    private String groupId;

    static void open(final Context context, final String groupId)
    {
        final Intent intent = new Intent(context, AirGroupBansActivity.class);
        intent.putExtra(EXTRA_GROUP_ID, groupId);
        context.startActivity(intent);
    }

    /** The name of a key as the list shows it: the one seen last, else its first 8 characters. */
    static String shownName(@Nullable final String seen, final String key)
    {
        if (!TextUtils.isEmpty(seen))
        {
            return seen;
        }
        final String upper = GroupPhotoRules.key(key);
        return upper.length() > KEY_SHOWN ? upper.substring(0, KEY_SHOWN) : upper;
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_group_moderation_banned_list;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final String id = GroupPhotoBook.id(getIntent().getStringExtra(EXTRA_GROUP_ID));
        if (id == null)
        {
            finish();
            return;
        }
        groupId = id;
        GroupModeration.addListener(this);
        read();
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        GroupModeration.removeListener(this);
        super.onDestroy();
    }

    @Override
    public void onGroupModerationChanged(final String changedId)
    {
        if (changedId != null && changedId.equalsIgnoreCase(groupId))
        {
            read();
        }
    }

    /** The bans and their names come from the moderation, the database and toxcore, off the main thread. */
    private void read()
    {
        final int read = ++reads;
        final String id = groupId;
        final Thread thread = new Thread(() -> {
            final GroupModeration.Here here = GroupModeration.here(id);
            final boolean manager = here != null && GroupPhotoRules.isManager(here.selfRole);
            final List<Shown> shown = new ArrayList<>();
            if (manager)
            {
                for (final GroupModerationRules.Entry entry : GroupModeration.bans(id))
                {
                    shown.add(new Shown(entry.keyHex(), seenName(id, entry.keyHex()), entry.at()));
                }
            }
            main.post(() -> {
                if (destroyed || read != reads)
                {
                    return;
                }
                if (!manager)
                {
                    finish();
                    return;
                }
                draw(shown);
            });
        }, "air-group-bans");
        thread.setDaemon(true);
        thread.start();
    }

    private void draw(final List<Shown> shown)
    {
        column.removeAllViews();
        if (shown.isEmpty())
        {
            AirScreenKit.addSection(column, null, null, AirScreenKit.body(
                    this, getString(R.string.air_group_moderation_no_one_banned)));
            return;
        }
        final android.view.View[] rows = new android.view.View[shown.size()];
        for (int i = 0; i < shown.size(); i++)
        {
            rows[i] = row(shown.get(i));
        }
        AirScreenKit.addSection(column, null, null, AirScreenKit.cardOf(this, rows));
    }

    /** A ban's row, as a member's row of the dossier: the tile, the name, the day of the ban, the key and Unban. */
    private LinearLayout row(final Shown shown)
    {
        final android.content.res.Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_14);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_10);
        row.setPaddingRelative(side, vertical, side, vertical);
        final AirTileView tile = new AirTileView(this);
        tile.bind(AirTileView.Kind.PERSON, shown.name, AirModel.Tone.index(shown.key));
        tile.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        row.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));
        final LinearLayout plate = new LinearLayout(this);
        plate.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout.LayoutParams plateParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        plateParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(plate, plateParams);
        final TextView name = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_BodyStrong, R.color.kq_ink);
        name.setText(NameRules.isolate(shown.name));
        plate.addView(name, AirScreenKit.matchWidth());
        // The time is unsigned in the entry: one past what a day can say shows none.
        final String day = shown.atSeconds > 0L && shown.atSeconds < Long.MAX_VALUE / 1000L
                           ? AirTranscript.dayText(this, shown.atSeconds * 1000L) : "";
        if (!TextUtils.isEmpty(day))
        {
            plate.addView(AirScreenKit.note(this, day), AirScreenKit.matchWidth());
        }
        final LinearLayout.LayoutParams keyParams = AirScreenKit.matchWidth();
        keyParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        plate.addView(AirScreenKit.keyText(this, shown.key), keyParams);
        final TextView unban = AirScreenKit.button(this, getString(R.string.air_group_moderation_unban), false);
        unban.setOnClickListener(v -> askUnban(shown));
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        plate.addView(AirScreenKit.leading(unban), params);
        return row;
    }

    /** Unban asks once; it is made off the main thread, then a toast says it, or why not, and the list is read anew. */
    private void askUnban(final Shown shown)
    {
        AirQuestion.ask(this, getString(R.string.air_group_moderation_unban_question, NameRules.isolate(shown.name)),
                        null, getString(R.string.air_group_moderation_unban), false, () -> unban(shown));
    }

    private void unban(final Shown shown)
    {
        GroupModerationSheet.moderateThen(groupId, new GroupModeration.Action().unban(shown.key), result -> {
            GroupMemberActions.toast(this, GroupModerationSheet.banWords(this, result, false, shown.name), null);
            if (!destroyed)
            {
                read();
            }
        });
    }

    /** The name this device saw last for the key in the group (docs/MEMBERS.md, docs/NAMES.md); empty for none. */
    private static String seenName(final String groupId, final String key)
    {
        try
        {
            final String name = HelperGroup.clean_group_peer_name(
                    HelperGroup.tox_group_peer_get_name__wrapper(groupId, key.toUpperCase(Locale.ROOT)), key);
            return shownName(name, key);
        }
        catch (Throwable e)
        {
            return shownName(null, key);
        }
    }
}

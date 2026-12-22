package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.NestedScrollView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (inbox #172, 21.12.2026; design/DESIGN.md, "Who reacted"): a long press on any chip of a group's message lists
 * who reacted with what, on a sheet from below (AirSheet) titled Who reacted: one row a reaction, you on top, then the
 * others in the order of the chips and, under each emoji, in the order they reacted; each row the member's face (the
 * row's tile, drawn as the rule of the tiles has it; the photo of the contact behind them where there is one), the
 * name ("You" for ours) and the emoji at the end. The members hidden here are on neither the chips nor the sheet (the
 * reactions it reads are those the chips show, GroupHiddenMembers.shownReactions). A tap on a chip still toggles that
 * reaction. A person's chat has no sheet: its chips say whose they are by their ground.
 */
final class AirReactionWho
{
    private static final String TAG = "trifa.AirReactionWho";

    /** The names and the photos are read off the main thread, one sheet after another. */
    private static final Executor READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "AirReactionWho");
        thread.setDaemon(true);
        return thread;
    });

    private AirReactionWho()
    {
    }

    /** A reaction of one member: who ({@link HelperMessageReaction#OWN_MARKER} for ours) and with what. */
    static final class Person
    {
        final String key;
        final String emoji;

        Person(final String key, final String emoji)
        {
            this.key = key;
            this.emoji = emoji;
        }

        boolean you()
        {
            return HelperMessageReaction.OWN_MARKER.equals(key);
        }

        @Override
        public String toString()
        {
            return key + " " + emoji;
        }
    }

    /**
     * Who reacted with what on a message, as the sheet lists them: ours on top, then the others in the order of the
     * chips and, under each emoji, in the order they reacted. An emoji the rules hide is left out, as on the chips, and
     * so is the entry of the times of a group's reactions, which holds no one.
     */
    static List<Person> people(@Nullable final String reactionsJson)
    {
        final List<Person> yours = new ArrayList<>();
        final List<Person> theirs = new ArrayList<>();
        try
        {
            if (reactionsJson != null && !reactionsJson.isEmpty())
            {
                final JSONArray entries = new JSONArray(reactionsJson);
                for (int i = 0; i < entries.length(); i++)
                {
                    final JSONObject entry = entries.getJSONObject(i);
                    final String emoji = entry.optString("e", "");
                    final JSONArray actors = entry.optJSONArray("p");
                    if (actors == null || actors.length() == 0 || !KhandaqEmojiShown.offered(emoji))
                    {
                        continue;
                    }
                    for (int j = 0; j < actors.length(); j++)
                    {
                        final String actor = actors.optString(j, "");
                        if (actor.isEmpty())
                        {
                            continue;
                        }
                        final Person person = new Person(actor, emoji);
                        (person.you() ? yours : theirs).add(person);
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "people:EE:" + e.getMessage());
        }
        yours.addAll(theirs);
        return yours;
    }

    /** Our name for the initials of our face. */
    static String ownName()
    {
        final String name = TRIFAGlobals.global_my_name;
        return name == null ? "" : name;
    }

    /**
     * A member of a group by their key, as the author of an entry of theirs is named (docs/NAMES.md section 5): the name
     * the group knows now, else the label of the key ("Member #A1B2C3"); "" with neither.
     */
    static String memberName(@Nullable final String groupId, final String key)
    {
        String named = null;
        try
        {
            named = HelperGroup.group_entry_author_name(groupId, key, null);
        }
        catch (Throwable ignored)
        {
            // No toxcore and no database to ask (a unit test): the label of the key.
        }
        final String label = HelperGroup.group_entry_author_label(named, key);
        return label == null ? "" : label;
    }

    /**
     * A long press on {@code chip}, a chip of a group's message whose reactions are {@code reactionsJson}, opens the
     * sheet; TalkBack says the long press as Who reacted.
     */
    static void holdToShow(final View chip, final String groupId, @Nullable final String reactionsJson)
    {
        chip.setOnLongClickListener(v -> {
            show(v, groupId, reactionsJson);
            return true;
        });
        ViewCompat.replaceAccessibilityAction(chip,
                                              AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                                              chip.getContext().getString(R.string.air_reaction_who_reacted), null);
    }

    /** A row of the sheet, read off the main thread. */
    static final class Row
    {
        final Person person;
        /** The name the row shows: "You" for ours. */
        final String name;
        /** The name of the initials of its tile. */
        final String tileName;
        @Nullable
        final ChatBubbleUiHelper.AvatarMeta photo;

        Row(final Person person, final String name, final String tileName,
            @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
        {
            this.person = person;
            this.name = name;
            this.tileName = tileName;
            this.photo = photo;
        }
    }

    /** Opens the sheet over the screen of {@code anchor}, once the names and the photos are read. */
    static void show(final View anchor, final String groupId, @Nullable final String reactionsJson)
    {
        final List<Person> people = people(reactionsJson);
        if (people.isEmpty())
        {
            return;
        }
        final Context context = anchor.getContext();
        final String you = context.getString(R.string.air_you);
        try
        {
            READER.execute(() -> {
                final List<Row> rows = new ArrayList<>();
                for (final Person person : people)
                {
                    if (person.you())
                    {
                        rows.add(new Row(person, you, ownName(), null));
                    }
                    else
                    {
                        final String name = memberName(groupId, person.key);
                        rows.add(new Row(person, name, name, AirMemberContacts.photoOf(groupId, person.key)));
                    }
                }
                // The main thread, not the chip's queue: a chip bound again in the meantime is a new one.
                new Handler(Looper.getMainLooper()).post(() -> open(context, rows));
            });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "show:EE:" + e.getMessage());
        }
    }

    /** The sheet itself, on the main thread: its title, then the rows, which scroll when they are many. */
    @Nullable
    static AirSheet open(final Context context, final List<Row> rows)
    {
        final AirSheet sheet = AirSheet.create(context, context.getString(R.string.air_reaction_who_reacted), null);
        if (sheet == null)
        {
            return null;
        }
        final LinearLayout list = new LinearLayout(sheet.context);
        list.setOrientation(LinearLayout.VERTICAL);
        for (final Row row : rows)
        {
            list.addView(row(sheet.context, row), AirScreenKit.matchWidth());
        }
        final NestedScrollView scroll = new NestedScrollView(sheet.context);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.WRAP_CONTENT));
        sheet.add(scroll, R.dimen.kq_space_8);
        sheet.show();
        return sheet;
    }

    /** A row: the member's tile, their name and their emoji at the end; TalkBack hears the name and the emoji. */
    static View row(final Context context, final Row row)
    {
        final Resources res = context.getResources();
        final LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_8);
        line.setPaddingRelative(0, vertical, 0, vertical);
        line.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android));
        line.setFocusable(true);
        line.setContentDescription(AirTranscript.spokenName(row.name) + SpokenJoin.of(context).parts
                                   + row.person.emoji);

        final AirTileView tile = new AirTileView(context);
        if (row.person.you())
        {
            tile.bind(AirTileView.Kind.ME, row.tileName, 0);
        }
        else
        {
            tile.bind(AirTileView.Kind.PERSON, row.tileName, AirModel.Tone.index(row.person.key));
            ChatBubbleUiHelper.show_member_photo(tile, row.photo);
        }
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        line.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

        final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_BodyMedium, R.color.kq_ink);
        name.setText(row.name);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams nameAt = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               1f);
        nameAt.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        line.addView(name, nameAt);

        final TextView emoji = AirScreenKit.text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        emoji.setText(row.person.emoji);
        emoji.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams emojiAt = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                ViewGroup.LayoutParams.WRAP_CONTENT);
        emojiAt.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        line.addView(emoji, emojiAt);
        return line;
    }
}

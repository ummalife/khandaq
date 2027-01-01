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
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (inbox #172, 21.12.2026; design/DESIGN.md, "Who reacted"): a long press on any chip of a group's message lists
 * who reacted with what, on a sheet from below (AirSheet) titled Who reacted: one row a reaction, you on top, then the
 * others in the order of the chips and, under each emoji, in the order they reacted; each row the member's face (the
 * row's tile, drawn as the rule of the tiles has it; the photo of the contact behind them where there is one), the
 * name ("You" for ours) and the emoji at the end. The members hidden here are on neither the chips nor the sheet (the
 * reactions it reads are those the chips show, GroupHiddenMembers.shownReactions). A tap on a chip still toggles that
 * reaction. A person's chat has no sheet: its chips say whose they are by their ground. KHANDAQ (MSG-46, 26.12.2026):
 * each row says under the name when the reaction was given, where this device kept it, and the line of reactions at
 * the bottom of the menu of a group's message ({@link #line}) opens the same sheet.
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

    /** A reaction of one member: who ({@link HelperMessageReaction#OWN_MARKER} for ours), with what and when. */
    static final class Person
    {
        final String key;
        final String emoji;
        /**
         * KHANDAQ (MSG-46): when it was given, in seconds, as the list shows it (HelperMessageReaction.shownAt); 0 when
         * this device kept no time for it.
         */
        final long at;

        Person(final String key, final String emoji)
        {
            this(key, emoji, 0);
        }

        Person(final String key, final String emoji, final long at)
        {
            this.key = key;
            this.emoji = emoji;
            this.at = at;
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
        return people(reactionsJson, HelperMessageReaction.nowSeconds(), null);
    }

    /**
     * {@link #people(String)}, each with when it was given, a time kept before this device kept that never later than
     * {@code nowSec}; and the emoji they gave into {@code emoji} (when not null), each once, in the order of the chips.
     */
    static List<Person> people(@Nullable final String reactionsJson, final long nowSec,
                               @Nullable final List<String> emoji)
    {
        final List<Person> yours = new ArrayList<>();
        final List<Person> theirs = new ArrayList<>();
        try
        {
            if (reactionsJson != null && !reactionsJson.isEmpty())
            {
                final JSONArray entries = new JSONArray(reactionsJson);
                final JSONObject times = HelperMessageReaction.timesEntry(entries);
                for (int i = 0; i < entries.length(); i++)
                {
                    final JSONObject entry = entries.getJSONObject(i);
                    final String given = entry.optString("e", "");
                    final JSONArray actors = entry.optJSONArray("p");
                    if (actors == null || actors.length() == 0 || !KhandaqEmojiShown.offered(given))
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
                        final Person person = new Person(actor, given,
                                                         HelperMessageReaction.shownAt(times, actor, nowSec));
                        (person.you() ? yours : theirs).add(person);
                        if (emoji != null && !emoji.contains(given))
                        {
                            emoji.add(given);
                        }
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

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the line of reactions at the bottom of the menu of a group's
     * message: as many reactions as the list of who reacted has rows, their emoji (three at most, each once, in the
     * order of the chips) and the faces of the members of its first rows (three at most, each once: you first).
     */
    static final class Line
    {
        /** The rows of the list: one a reaction, so a member twice in an album that holds two of theirs. */
        final int count;
        final List<String> emoji;
        /** The members whose faces the line shows, by key, ours as HelperMessageReaction.OWN_MARKER. */
        final List<String> faces;

        Line(final int count, final List<String> emoji, final List<String> faces)
        {
            this.count = count;
            this.emoji = emoji;
            this.faces = faces;
        }
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the line of reactions at the bottom of the menu of a message
     * whose reactions, as its chips show them, are {@code reactionsJson}: only in a group ({@code group}), and never
     * for a private message of one ({@code privateMessage}), which takes no reactions; null for no line.
     */
    @Nullable
    static Line menuLine(final boolean group, final boolean privateMessage, @Nullable final String reactionsJson)
    {
        return (group && !privateMessage) ? line(reactionsJson) : null;
    }

    /**
     * KHANDAQ (MSG-46): the line of reactions of a group's message whose reactions, as its chips show them, are
     * {@code reactionsJson}; null when its list would be empty, so no line.
     */
    @Nullable
    static Line line(@Nullable final String reactionsJson)
    {
        final List<String> emoji = new ArrayList<>();
        final List<Person> people = people(reactionsJson, HelperMessageReaction.nowSeconds(), emoji);
        if (people.isEmpty())
        {
            return null;
        }
        final List<String> faces = new ArrayList<>();
        for (final Person person : people)
        {
            if (faces.size() >= AirReactionFaces.MOST)
            {
                break;
            }
            if (!faces.contains(person.key))
            {
                faces.add(person.key);
            }
        }
        return new Line(people.size(), new ArrayList<>(emoji.subList(0, Math.min(emoji.size(), AirReactionFaces.MOST))),
                        faces);
    }

    /**
     * KHANDAQ (MSG-46): what TalkBack hears for the line of reactions: its emoji, its words ({@code words}, "3
     * reactions") and the names of its faces ({@code names}, "You" for ours), by the separator of the language.
     */
    static String spokenLine(final List<String> emoji, final String words, final List<String> names,
                             final SpokenJoin join)
    {
        final StringBuilder sentence = new StringBuilder();
        for (final String one : emoji)
        {
            sentence.append(one).append(' ');
        }
        sentence.append(words);
        for (final String name : names)
        {
            sentence.append(join.parts).append(AirTranscript.spokenName(name));
        }
        return sentence.toString();
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the line of reactions, a row of the kit as an item of the
     * menu (AirMessagePopup.itemRow): its emoji where an item has its icon, "3 reactions", then the faces at the end,
     * as large as an icon (AirReactionFaces). TalkBack hears one button: the emoji, the words and the names of the
     * faces; {@code tap} opens Who reacted.
     */
    static View menuRow(final Context context, final Line line, @Nullable final String groupId,
                        final View.OnClickListener tap)
    {
        final Resources res = context.getResources();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        row.setPaddingRelative(side, vertical, side, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_menu_row));
        row.setClickable(true);
        row.setFocusable(true);

        final TextView emoji = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        emoji.setText(TextUtils.join("", line.emoji));
        emoji.setMinWidth(res.getDimensionPixelSize(R.dimen.kq_size_icon));
        emoji.setGravity(Gravity.CENTER);
        emoji.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams emojiAt = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                ViewGroup.LayoutParams.WRAP_CONTENT);
        emojiAt.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));
        row.addView(emoji, emojiAt);

        final String words = AirUi.localDigits(context, res.getQuantityString(R.plurals.air_reactions_count, line.count,
                                                                             line.count));
        final TextView label = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        label.setText(words);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final AirReactionFaces faces = new AirReactionFaces(context, R.dimen.kq_size_icon);
        final List<String> names = faces.show(groupId, line.faces);
        final LinearLayout.LayoutParams facesAt = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                ViewGroup.LayoutParams.WRAP_CONTENT);
        facesAt.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));
        row.addView(faces, facesAt);

        AirUi.markAsButton(row);
        row.setContentDescription(spokenLine(line.emoji, words, names, SpokenJoin.of(context)));
        row.setOnClickListener(tap);
        return row;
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
        /** KHANDAQ (MSG-46): when the reaction was given, as the row writes it ("today at 20:34"); "" for none. */
        final String when;

        Row(final Person person, final String name, final String tileName,
            @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
        {
            this(person, name, tileName, photo, "");
        }

        Row(final Person person, final String name, final String tileName,
            @Nullable final ChatBubbleUiHelper.AvatarMeta photo, final String when)
        {
            this.person = person;
            this.name = name;
            this.tileName = tileName;
            this.photo = photo;
            this.when = when;
        }
    }

    /**
     * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.4): when a reaction was given ({@code atSec}, 0 for none), as the
     * line under the menu writes a moment: "today at 20:34", "yesterday at 20:34", "21 Dec at 20:34", with the year
     * for another year, by the system's clock and in the digits of the app's language; "" for none.
     */
    static String when(final Context context, final long atSec, final long nowMs, final Locale locale,
                       final AirMessageMenu.Words words)
    {
        return (atSec <= 0) ? "" : AirUi.localDigits(context, AirMessageMenu.momentText(atSec * 1000L, nowMs,
                                                                                        TimeZone.getDefault(),
                                                                                        locale, words));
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
        // KHANDAQ (MSG-46): the words a moment is written in, as the line under the menu writes it.
        final Locale locale = AirUi.locale(context);
        final AirMessageMenu.Words moments = AirMessagePopup.momentWords(context, locale);
        final long nowMs = System.currentTimeMillis();
        try
        {
            READER.execute(() -> {
                final List<Row> rows = new ArrayList<>();
                for (final Person person : people)
                {
                    final String when = when(context, person.at, nowMs, locale, moments);
                    if (person.you())
                    {
                        rows.add(new Row(person, you, ownName(), null, when));
                    }
                    else
                    {
                        final String name = memberName(groupId, person.key);
                        rows.add(new Row(person, name, name, AirMemberContacts.photoOf(groupId, person.key), when));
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

    /**
     * A row: the member's tile, their name and their emoji at the end; TalkBack hears the name and the emoji. KHANDAQ
     * (MSG-46): when it was given under the name, quiet, as the line under the menu, and after the emoji to TalkBack.
     */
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
        final SpokenJoin join = SpokenJoin.of(context);
        line.setContentDescription(AirTranscript.spokenName(row.name) + join.parts + row.person.emoji
                                   + (row.when.isEmpty() ? "" : join.parts + row.when));

        final AirTileView tile = new AirTileView(context);
        if (row.person.you())
        {
            tile.bind(AirTileView.Kind.ME, row.tileName, 0);
            // KHANDAQ (task 60): your photo over your tile where you set one.
            ChatBubbleUiHelper.show_own_photo(tile);
        }
        else
        {
            tile.bind(AirTileView.Kind.PERSON, row.tileName, AirModel.Tone.index(row.person.key));
            ChatBubbleUiHelper.show_member_photo(tile, row.photo);
        }
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        line.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

        final LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_BodyMedium, R.color.kq_ink);
        name.setText(row.name);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        words.addView(name, AirScreenKit.matchWidth());
        if (!row.when.isEmpty())
        {
            final TextView when = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
            when.setText(row.when);
            when.setMaxLines(1);
            when.setEllipsize(TextUtils.TruncateAt.END);
            when.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            words.addView(when, AirScreenKit.matchWidth());
        }
        final LinearLayout.LayoutParams nameAt = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               1f);
        nameAt.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        line.addView(words, nameAt);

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

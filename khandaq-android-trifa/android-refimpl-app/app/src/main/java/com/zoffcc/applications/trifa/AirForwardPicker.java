package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.icu.text.ListFormatter;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;

/**
 * KHANDAQ (wave 1, 30.11.2026): Forward goes to any chat, chosen from the chats of Air with a search over their names.
 * KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md): to several at once, as in WhatsApp and Signal: a tap marks a chat
 * (up to {@link AirForwardTargets#MAX_CHATS}), the bar under the list names the chats marked, holds a comment and Send,
 * and Send sends to all of them (AirForwardSend). The rows stand in the order of the rule (AirForwardTargets.rows):
 * Saved Messages, the pinned, then by the latest message, never by presence, so nothing moves while the person
 * chooses; a group where we may only read stays in its place, dimmed, with why. Conferences, the old groups, and the
 * groups left are not among the chats. The same picker takes a share from another app (ShareActivity).
 */
final class AirForwardPicker
{
    private static final String TAG = "trifa.AirForwardPicker";

    /** What Send of the picker hands on: the chats marked, in the order they were marked, and the comment. */
    interface Chosen
    {
        void send(List<AirForwardTargets.Chat> chats, String comment);
    }

    private AirForwardPicker()
    {
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): whether the row is a person's chat, and nothing else: no
     * group, so no Khandaq Community, and no Saved Messages. The files of a long send to a group go there instead.
     */
    static boolean isPerson(final AirModel.Entry entry)
    {
        return (entry != null) && (entry.id != null) && entry.id.startsWith(AirRepository.FRIEND_PREFIX)
               && (entry.id.length() > AirRepository.FRIEND_PREFIX.length());
    }

    private static boolean isForwardChat(final AirModel.Entry entry)
    {
        return AirRepository.SAVED_ID.equals(entry.id) || isPerson(entry)
               || (entry.id.startsWith(AirRepository.GROUP_PREFIX)
                   && entry.id.length() > AirRepository.GROUP_PREFIX.length());
    }

    /**
     * The chats of the list as the picker takes them: {@code left} (the groups left) gone, an old conference gone, and
     * a group whose Send is off now with {@code refusalOfGroup} (its group id) the words of why; "" when it takes one.
     */
    static List<AirForwardTargets.Chat> chatsOf(final List<AirModel.Entry> entries, final Set<String> left,
                                                final Function<String, String> refusalOfGroup)
    {
        final List<AirForwardTargets.Chat> chats = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            if ((entry == null) || (entry.id == null))
            {
                continue;
            }
            if (!isForwardChat(entry))
            {
                if (entry.id.startsWith(AirRepository.CONFERENCE_PREFIX))
                {
                    chats.add(AirForwardTargets.Chat.of(entry, "", AirForwardTargets.Gone.CONFERENCE));
                }
                continue;
            }
            final boolean group = entry.id.startsWith(AirRepository.GROUP_PREFIX);
            final boolean gone = left.contains(entry.id);
            final String refusal = (group && !gone)
                                   ? refusalOfGroup.apply(entry.id.substring(AirRepository.GROUP_PREFIX.length()))
                                   : "";
            chats.add(AirForwardTargets.Chat.of(entry, refusal,
                                                gone ? AirForwardTargets.Gone.LEFT : AirForwardTargets.Gone.NONE));
        }
        return chats;
    }

    /**
     * The chats to choose from, those whose name matches {@code query} (as the search of Air matches), in the order of
     * the rule: Saved Messages, the pinned, then by the latest message (AirForwardTargets.rows). {@code excluded}:
     * rows left out (the groups left).
     */
    static List<AirModel.Entry> candidates(final List<AirModel.Entry> entries, final Set<String> excluded,
                                           final String query)
    {
        return candidates(entries, excluded, query, AirForwardPicker::isForwardChat);
    }

    /** As above, of the chats {@code kind} takes (KHANDAQ, task 14: people only, {@link #isPerson}). */
    static List<AirModel.Entry> candidates(final List<AirModel.Entry> entries, final Set<String> excluded,
                                           final String query, final Predicate<AirModel.Entry> kind)
    {
        final List<AirModel.Entry> taken = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            if ((entry != null) && (entry.id != null) && kind.test(entry) && isForwardChat(entry))
            {
                taken.add(entry);
            }
        }
        final List<AirModel.Entry> ordered = new ArrayList<>();
        for (final AirForwardTargets.Chat chat : AirForwardTargets.rows(chatsOf(taken, excluded, id -> ""), null,
                                                                        query))
        {
            ordered.add(chat.entry);
        }
        return ordered;
    }

    /** The rows of the groups this profile left: a forward there would go nowhere. */
    static Set<String> leftGroups(final Map<String, AirRepository.Source> sources)
    {
        final Set<String> left = new HashSet<>();
        for (final Map.Entry<String, AirRepository.Source> row : sources.entrySet())
        {
            final GroupDB group = row.getValue() == null ? null : row.getValue().group;
            if (group != null && group.group_we_left)
            {
                left.add(row.getKey());
            }
        }
        return left;
    }

    /**
     * Why the group {@code groupId} takes no forward now, in the words of its row ("Read only"): we may only read
     * there, as its read-only bar says (AirGroupPanel). "" when its Send is on; a group still connecting keeps what it
     * is given until it is connected, as from its own field.
     */
    static String groupRefusal(final Context context, final String groupId)
    {
        try
        {
            final long number = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (number < 0)
            {
                return "";
            }
            final int role = MainActivity.tox_group_self_get_role(number);
            if (role < 0)
            {
                return "";
            }
            final AirGroupModel.ComposeRight right = AirGroupModel.ComposeRight.make(
                    role, MainActivity.tox_group_get_voice_state(number));
            return (right == AirGroupModel.ComposeRight.WRITE) ? "" : context.getString(R.string.air_forward_read_only);
        }
        catch (Throwable e)
        {
            // No toxcore (a test), or the group went meanwhile: its Send decides.
            return "";
        }
    }

    // ---- the sheet ----

    /**
     * KHANDAQ (inbox #122): Forward of a message menu or of the Select bar: the picker for what {@code source} holds,
     * or, when a file of it is not on this device yet, the words that say so, and nothing goes. Main thread.
     */
    static void forward(final Context context, @Nullable final AirForwardSend.Source source)
    {
        forward(context, source, null);
    }

    /**
     * KHANDAQ (14.12.2026, inbox #168): as {@link #forward(Context, AirForwardSend.Source)}, and {@code sent} runs once
     * Send went: the selection the messages were chosen in ends then, and stays when the picker is left without Send.
     */
    static void forward(final Context context, @Nullable final AirForwardSend.Source source,
                        @Nullable final Runnable sent)
    {
        if ((context == null) || (source == null))
        {
            return;
        }
        if (source.filesAway)
        {
            display_toast(context.getString(R.string.air_forward_files_away), false, 300);
            return;
        }
        open(context, source, sent);
    }

    /**
     * Opens the picker for the messages of {@code source}; Send sends them to every chat marked (AirForwardSend). A
     * private message of a group does not go back to that group: it is not listed. Main thread.
     */
    static void open(final Context context, final AirForwardSend.Source source)
    {
        open(context, source, null);
    }

    /** As {@link #open(Context, AirForwardSend.Source)}; {@code sent} runs after Send (inbox #168). */
    static void open(final Context context, final AirForwardSend.Source source, @Nullable final Runnable sent)
    {
        if ((context == null) || (source == null) || source.isEmpty())
        {
            return;
        }
        pick(context, context.getString(R.string.air_forward_title), source.privateOf, (chats, comment) -> {
            AirForwardSend.send(context, source, chats, comment);
            if (sent != null)
            {
                sent.run();
            }
        }, null);
    }

    /**
     * The picker of several chats, under {@code title}: {@code then} gets the chats marked and the comment once the
     * sheet closed after Send; {@code left} runs when it closes without Send, or when it cannot be shown. Main thread.
     */
    static void pick(final Context context, final CharSequence title, @Nullable final String privateOf,
                     final Chosen then, @Nullable final Runnable left)
    {
        pick(context, title, privateOf, null, null, null, then, left);
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 10 rule 3): the same picker for another verb than Send: only the
     * chats {@code kind} takes, the groups left not at all, a group dimmed with the words {@code refusal} gives for its
     * id, no comment, and {@code verb} on the button. {@code then} gets the chats marked (the comment empty). Main
     * thread.
     */
    static void pickFor(final Context context, final CharSequence title, final Predicate<AirModel.Entry> kind,
                        final Function<String, String> refusal, final String verb, final Chosen then,
                        @Nullable final Runnable left)
    {
        pick(context, title, null, kind, refusal, verb, then, left);
    }

    private static void pick(final Context context, final CharSequence title, @Nullable final String privateOf,
                             @Nullable final Predicate<AirModel.Entry> kind,
                             @Nullable final Function<String, String> refusal, @Nullable final String verb,
                             final Chosen then, @Nullable final Runnable left)
    {
        final AirSheet sheet = AirSheet.create(context, title, null);
        if (sheet == null)
        {
            if (left != null)
            {
                left.run();
            }
            return;
        }
        final Context themed = sheet.context;
        final Resources res = themed.getResources();
        sheet.withKeyboard();

        // KHANDAQ (redesign v2, C03 forward): the kit's search field; the search over the names is as before.
        final AirQueryField query = AirQueryField.inflate(themed, R.string.air_forward_search);
        final EditText search = query.input;
        sheet.add(query.root, R.dimen.kq_space_12);
        final TextView none = AirScreenKit.note(themed, themed.getString(R.string.air_forward_none));
        none.setVisibility(View.GONE);
        sheet.add(none, R.dimen.kq_space_12);

        // KHANDAQ (GRP-16, section 8): a group with topics asks for its place first; the picker of another verb
        // (task 31) chooses chats alone.
        final Choice choice = new Choice(privateOf, ((kind == null) && (verb == null)) ? AirForwardPicker::asksPlace
                                                                                        : null);
        final boolean[] loaded = {false};
        final Rows rows = new Rows(true, choice.chosen);
        rows.placeOf = choice::placeTitleOf;
        final RecyclerView list = list(themed, rows);
        sheet.add(list, R.dimen.kq_space_8).setLayoutParams(listParams(themed, 0.5f));

        // The bar: the chats marked, the comment and Send; it comes up with the first mark.
        final LinearLayout bar = new LinearLayout(themed);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setVisibility(View.GONE);
        final TextView names = AirScreenKit.text(themed, R.style.TextAppearance_KQ_Label, R.color.kq_ink_2);
        names.setMaxLines(1);
        names.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(names, AirScreenKit.matchWidth());
        final EditText comment = commentField(themed);
        final LinearLayout.LayoutParams commentParams = AirScreenKit.matchWidth();
        commentParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        if (verb == null)
        {
            bar.addView(comment, commentParams);
        }
        final TextView counter = AirScreenKit.text(themed, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        counter.setVisibility(View.GONE);
        bar.addView(counter, AirScreenKit.matchWidth());
        sheet.add(bar, R.dimen.kq_space_8);

        final TextView send = sheet.verb(verb != null ? verb : sendLabel(themed, 0), false, v -> {
            final List<AirForwardTargets.Chat> chats = choice.marked();
            if (chats.isEmpty())
            {
                return;
            }
            final String words = verb != null ? "" : String.valueOf(comment.getText());
            sheet.dismissThen(() -> then.send(chats, words));
        });
        send.setVisibility(View.GONE);
        sheet.cancel(left);
        if (left != null)
        {
            // Back and a tap outside leave it too; Send or Cancel put their own listener in place first.
            sheet.dialog.setOnDismissListener(d -> left.run());
        }

        final Runnable refresh = () -> {
            final List<AirForwardTargets.Chat> shown = choice.rows();
            rows.set(shown);
            none.setVisibility(shown.isEmpty() && loaded[0] ? View.VISIBLE : View.GONE);
            final List<AirForwardTargets.Chat> marked = choice.marked();
            bar.setVisibility(marked.isEmpty() ? View.GONE : View.VISIBLE);
            send.setVisibility(marked.isEmpty() ? View.GONE : View.VISIBLE);
            names.setText(namesOf(themed, marked));
            if (verb == null)
            {
                send.setText(sendLabel(themed, marked.size()));
                send.setContentDescription(sendSpoken(themed, marked.size()));
            }
        };
        rows.onTap = chat -> {
            switch (choice.tap(chat))
            {
                case FULL:
                    Toast.makeText(themed, R.string.air_forward_full, Toast.LENGTH_SHORT).show();
                    return;
                case DIMMED:
                    Toast.makeText(themed, chat.refusal, Toast.LENGTH_SHORT).show();
                    return;
                case PLACE:
                    choosePlace(context, chat, (place, placeTitle) -> {
                        if (!sheet.dialog.isShowing())
                        {
                            return;
                        }
                        if (choice.markIn(chat, place, placeTitle) == AirForwardTargets.Tap.FULL)
                        {
                            // After the read of the list and the sheet that closed, not as the answer to a tap on
                            // the screen in front: through the gate, as a lock may have come since.
                            ToastGate.show(themed.getApplicationContext(), themed.getText(R.string.air_forward_full),
                                           Toast.LENGTH_SHORT, ToastGate.Keep.UNTIL_UNLOCK);
                        }
                        refresh.run();
                    });
                    return;
                case MARKED:
                case UNMARKED:
                default:
                    refresh.run();
            }
        };
        search.addTextChangedListener(after(() -> {
            choice.search(String.valueOf(search.getText()));
            refresh.run();
        }));
        comment.addTextChangedListener(after(() -> showCounter(themed, counter, String.valueOf(comment.getText()))));

        final AirRepository.Data[] data = {AirRepository.snapshot()};
        final Runnable fill = () -> {
            rows.photos = data[0].photos;
            if (kind == null)
            {
                choice.fill(chatsOf(data[0].entries, leftGroups(data[0].sources), id -> groupRefusal(themed, id)));
            }
            else
            {
                final Set<String> gone = leftGroups(data[0].sources);
                final List<AirModel.Entry> taken = new ArrayList<>();
                for (final AirModel.Entry entry : data[0].entries)
                {
                    if (entry != null && entry.id != null && !gone.contains(entry.id) && kind.test(entry))
                    {
                        taken.add(entry);
                    }
                }
                choice.fill(chatsOf(taken, gone, refusal == null ? id -> "" : refusal));
            }
            loaded[0] = true;
            refresh.run();
        };
        if (data[0].loaded)
        {
            fill.run();
        }
        else
        {
            // Air has not built its list in this process yet (the chat was opened from a notification): it is built
            // once, on Air's own worker.
            AirRepository.buildThen(context, built -> {
                data[0] = built;
                fill.run();
            });
        }
        if (!sheet.show() && (left != null))
        {
            left.run();
        }
    }

    /**
     * KHANDAQ (task 14): the choice of one of the chats {@code kind} takes, under {@code title}, with the search over
     * their names; the groups left are never among them. {@code then} gets the chat chosen once the sheet closed;
     * {@code left} runs when it closes without one (Cancel, Back, a tap outside), or when it cannot be shown. Main
     * thread.
     */
    static void choose(final Context context, final CharSequence title, final Predicate<AirModel.Entry> kind,
                       final Consumer<AirModel.Entry> then, @Nullable final Runnable left)
    {
        final AirSheet sheet = AirSheet.create(context, title, null);
        if (sheet == null)
        {
            if (left != null)
            {
                left.run();
            }
            return;
        }
        final Context themed = sheet.context;
        sheet.withKeyboard();

        // KHANDAQ (redesign v2, C03 forward): the kit's search field; the search over the names is as before.
        final AirQueryField query = AirQueryField.inflate(themed, R.string.air_forward_search);
        final EditText search = query.input;
        sheet.add(query.root, R.dimen.kq_space_12);
        final TextView none = AirScreenKit.note(themed, themed.getString(R.string.air_forward_none));
        none.setVisibility(View.GONE);
        sheet.add(none, R.dimen.kq_space_12);

        final Rows rows = new Rows(false, new ArrayList<>());
        rows.onTap = chat -> sheet.dismissThen(() -> then.accept(chat.entry));
        final RecyclerView list = list(themed, rows);
        sheet.add(list, R.dimen.kq_space_8).setLayoutParams(listParams(themed, 0.55f));
        sheet.cancel(left);
        if (left != null)
        {
            // Back and a tap outside leave it too; a chat chosen or Cancel puts its own listener in place first.
            sheet.dialog.setOnDismissListener(d -> left.run());
        }

        final List<AirModel.Entry> all = new ArrayList<>();
        final Set<String> excluded = new HashSet<>();
        final boolean[] loaded = {false};
        final Runnable filter = () -> {
            final List<AirForwardTargets.Chat> shown = new ArrayList<>();
            for (final AirModel.Entry entry : candidates(all, excluded, search.getText().toString(), kind))
            {
                shown.add(AirForwardTargets.Chat.of(entry, "", AirForwardTargets.Gone.NONE));
            }
            rows.set(shown);
            none.setVisibility(shown.isEmpty() && loaded[0] ? View.VISIBLE : View.GONE);
        };
        final AirRepository.Data[] chats = {AirRepository.snapshot()};
        final Runnable fill = () -> {
            rows.photos = chats[0].photos;
            all.addAll(chats[0].entries);
            excluded.addAll(leftGroups(chats[0].sources));
            loaded[0] = true;
            filter.run();
        };
        search.addTextChangedListener(after(filter));

        if (chats[0].loaded)
        {
            fill.run();
        }
        else
        {
            AirRepository.buildThen(context, built -> {
                chats[0] = built;
                fill.run();
            });
        }
        if (!sheet.show() && (left != null))
        {
            left.run();
        }
    }

    /**
     * What the picker holds while it is open (section 5): the chats of the list as they were when it opened, the marks
     * in the order they were made, and the search. A search hides rows, never marks; a chat that is gone when the chats
     * are taken again takes its mark with it.
     */
    static final class Choice
    {
        /** The ids of the chats marked, in the order they were marked. */
        final List<String> chosen = new ArrayList<>();
        private final List<AirForwardTargets.Chat> all = new ArrayList<>();
        @Nullable
        private final String privateOf;
        @Nullable
        private String privateRow;
        private String query = "";
        /** KHANDAQ (GRP-16, section 8): whether a tap on a chat asks for its place first; null for never. */
        @Nullable
        private final Predicate<AirForwardTargets.Chat> asksPlace;
        /** The place chosen for each group marked that asked for one, and its title, by the id of the group's row. */
        private final Map<String, ForumTopicPlace> places = new HashMap<>();
        private final Map<String, String> placeTitles = new HashMap<>();

        /** {@code privateOf}: the group of a private message forwarded ("g:" + id), which is not listed; or null. */
        Choice(@Nullable final String privateOf)
        {
            this(privateOf, null);
        }

        /** As above; {@code asksPlace}: the chats a tap asks the place of before it marks them (section 8). */
        Choice(@Nullable final String privateOf, @Nullable final Predicate<AirForwardTargets.Chat> asksPlace)
        {
            this.privateOf = privateOf;
            this.privateRow = privateOf;
            this.asksPlace = asksPlace;
        }

        void fill(final List<AirForwardTargets.Chat> chats)
        {
            all.clear();
            all.addAll(chats);
            privateRow = rowOf(all, privateOf);
            final List<String> kept = AirForwardTargets.marked(chosen, all, privateRow);
            chosen.clear();
            chosen.addAll(kept);
            places.keySet().retainAll(kept);
            placeTitles.keySet().retainAll(kept);
        }

        void search(final String words)
        {
            query = (words == null) ? "" : words;
        }

        /** The rows the list shows now, in the order of the rule. */
        List<AirForwardTargets.Chat> rows()
        {
            return AirForwardTargets.rows(all, privateRow, query);
        }

        AirForwardTargets.Tap tap(final AirForwardTargets.Chat chat)
        {
            final AirForwardTargets.Tap tap = AirForwardTargets.tap(chosen, chat,
                                                                    (asksPlace != null) && asksPlace.test(chat));
            if (tap == AirForwardTargets.Tap.UNMARKED)
            {
                places.remove(chat.id);
                placeTitles.remove(chat.id);
            }
            return tap;
        }

        /** KHANDAQ (GRP-16, section 8): the place {@code place}, named {@code placeTitle}, chosen for {@code chat}. */
        AirForwardTargets.Tap markIn(final AirForwardTargets.Chat chat, final ForumTopicPlace place,
                                     final String placeTitle)
        {
            final AirForwardTargets.Tap tap = AirForwardTargets.markIn(chosen, chat);
            if (tap == AirForwardTargets.Tap.MARKED)
            {
                places.put(chat.id, place);
                placeTitles.put(chat.id, placeTitle);
            }
            return tap;
        }

        /** The title of the place chosen for the chat {@code id}, which its row says; null for none. */
        @Nullable
        String placeTitleOf(final String id)
        {
            return placeTitles.get(id);
        }

        /** The chats marked, in the order they were marked: what the bar names and Send sends to, each in its place. */
        List<AirForwardTargets.Chat> marked()
        {
            final List<AirForwardTargets.Chat> marked = chatsIn(all, chosen);
            for (int i = 0; i < marked.size(); i++)
            {
                final AirForwardTargets.Chat chat = marked.get(i);
                final ForumTopicPlace place = places.get(chat.id);
                if (place != null)
                {
                    marked.set(i, chat.in(place, placeTitles.get(chat.id)));
                }
            }
            return marked;
        }
    }

    /**
     * KHANDAQ (GRP-16, section 8): the places of a group with topics as its list shows them ({@code entries},
     * ForumTopicScreens.readList: General first, then its topics), each a row of the picker; a topic that
     * {@code closedToUs} says takes nothing of ours is dimmed with {@code closedWords}. A row of no place is left out.
     */
    static List<AirForwardTargets.Chat> placesOf(final List<AirModel.Entry> entries, final Predicate<String> closedToUs,
                                                 final String closedWords)
    {
        final List<AirForwardTargets.Chat> places = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            final ForumTopicPlace place = ((entry == null) || (entry.id == null)) ? null
                                          : ForumTopicScreens.placeOfEntry(entry.id);
            if (place == null)
            {
                continue;
            }
            final boolean closed = (place.topic != null) && closedToUs.test(place.topic);
            places.add(AirForwardTargets.Chat.of(entry, closed ? closedWords : "", AirForwardTargets.Gone.NONE));
        }
        return places;
    }

    /** What the choice of a place of a group gets: the place, and its title as its row shows it. Main thread. */
    interface PlaceChosen
    {
        void chosen(ForumTopicPlace place, String placeTitle);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): whether a tap on {@code chat} in the picker asks for
     * its place first: a group this device knows to have topics.
     */
    static boolean asksPlace(final AirForwardTargets.Chat chat)
    {
        return (chat.kind == AirForwardTargets.Kind.GROUP) && chat.id.startsWith(AirRepository.GROUP_PREFIX)
               && ForumTopicPlaces.knowsTopicsOf(chat.id.substring(AirRepository.GROUP_PREFIX.length()));
    }

    /**
     * KHANDAQ (GRP-16, section 8): the places of the group {@code group}, read off the main thread as its list of
     * topics reads them, in a sheet under its name; {@code then} gets the one tapped once the sheet closed. A group
     * whose list reads nothing goes into General. Main thread.
     */
    static void choosePlace(final Context context, final AirForwardTargets.Chat group, final PlaceChosen then)
    {
        final Context app = context.getApplicationContext();
        final String groupId = group.id.substring(AirRepository.GROUP_PREFIX.length());
        final String closed = context.getString(R.string.forum_topic_closed);
        final String general = context.getString(R.string.forum_topic_general);
        final Handler main = new Handler(Looper.getMainLooper());
        ForumTopicScreens.READS.execute(() -> {
            ForumTopicScreens.ListRead tried;
            try
            {
                tried = ForumTopicScreens.readList(app, groupId, group.title);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "choosePlace:EE:" + e.getClass().getSimpleName());
                tried = ForumTopicScreens.ListRead.EMPTY;
            }
            final ForumTopicScreens.ListRead read = tried;
            final List<AirForwardTargets.Chat> places = placesOf(read.entries,
                                                                 topic -> ForumTopicScreens.closedToUs(groupId, topic),
                                                                 closed);
            main.post(() -> {
                if (places.isEmpty())
                {
                    then.chosen(ForumTopicPlace.GENERAL, general);
                    return;
                }
                showPlaces(context, group, places, read.tiles, then);
            });
        });
    }

    /** The sheet of the places of {@code group}: a tap on one closes it and hands it to {@code then}. Main thread. */
    private static void showPlaces(final Context context, final AirForwardTargets.Chat group,
                                   final List<AirForwardTargets.Chat> places,
                                   final Map<String, ForumTopicScreens.Tile> tiles, final PlaceChosen then)
    {
        final AirSheet sheet = AirSheet.create(context, group.title, null);
        if (sheet == null)
        {
            return;
        }
        final Context themed = sheet.context;
        final Rows rows = new Rows(false, new ArrayList<>());
        rows.tiles = tiles;
        rows.onTap = place -> {
            if (place.dimmed())
            {
                Toast.makeText(themed, place.refusal, Toast.LENGTH_SHORT).show();
                return;
            }
            final ForumTopicPlace chosen = ForumTopicScreens.placeOfEntry(place.id);
            if (chosen != null)
            {
                sheet.dismissThen(() -> then.chosen(chosen, place.title));
            }
        };
        final RecyclerView list = list(themed, rows);
        sheet.add(list, R.dimen.kq_space_8).setLayoutParams(listParams(themed, 0.5f));
        sheet.cancel(null);
        rows.set(places);
        sheet.show();
    }

    /** What Send says on its button, and what a screen reader says of it, for {@code count} chats marked. */
    static String sendLabel(final Context context, final int count)
    {
        return context.getString(R.string.air_forward_send_format, count);
    }

    static String sendSpoken(final Context context, final int count)
    {
        return context.getString(R.string.air_forward_send_spoken, count);
    }

    // ---- after Send ----

    /**
     * What came of a forward (AirForwardTargets.result): the sound of a message sent, once, when something went; the
     * one chat chosen opens, with the words under its field; else the toast, or, when it names a chat that did not
     * take all of it, a sheet that stays until it is closed. Main thread.
     */
    static void told(final Context context, final AirForwardTargets.Result result,
                     final Map<String, AirForwardTargets.Chat> chats)
    {
        told(context, result, chats, null);
    }

    /**
     * {@link #told(Context, AirForwardTargets.Result, Map)}, and KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section
     * 6): {@code done} run once it is told, when its sheet is gone, else at once; null for nothing. The words of the
     * sheet that stands, null for none. Main thread.
     */
    @Nullable
    static String told(final Context context, final AirForwardTargets.Result result,
                       final Map<String, AirForwardTargets.Chat> chats, @Nullable final Runnable done)
    {
        if (result.sound)
        {
            KhandaqSounds.messageSent();
        }
        final String words = toastText(context, result.lines);
        if (result.open != null)
        {
            if (!words.isEmpty())
            {
                AirComposerNotice.sayOnReturn(words, result.held);
            }
            openChat(context, chats.get(result.open));
            runNow(done);
            return null;
        }
        if (words.isEmpty())
        {
            runNow(done);
            return null;
        }
        // SEC-01 (docs/DESIGN-spaces.md 7.1): what a forward came to can come after a lock did; it waits for it to go.
        if (!result.held)
        {
            display_toast(words, false, 300, ToastGate.Keep.UNTIL_UNLOCK);
            runNow(done);
            return null;
        }
        return tellHeld(context, words, done) ? words : null;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): the sheet of what a forward came to that names a chat,
     * {@code words} under Forward, with OK, and {@code done} run once it is gone; the toast instead when no screen can
     * show it, {@code done} run at once. True when the sheet stands. Main thread.
     */
    static boolean tellHeld(final Context context, final String words, @Nullable final Runnable done)
    {
        final Runnable once = new AirMenuBlur.Once(done);
        if (AirSheet.tell(context, context.getString(R.string.air_msg_forward), words, once))
        {
            return true;
        }
        ToastGate.show(context.getApplicationContext(), words, Toast.LENGTH_LONG, ToastGate.Keep.UNTIL_UNLOCK);
        once.run();
        return false;
    }

    private static void runNow(@Nullable final Runnable done)
    {
        if (done != null)
        {
            done.run();
        }
    }

    /** The lines of the toast in the words of the app, one under the other; chats named isolated (NAMES.md §6.2). */
    static String toastText(final Context context, final List<AirForwardTargets.ToastLine> lines)
    {
        final List<String> said = new ArrayList<>();
        for (final AirForwardTargets.ToastLine line : lines)
        {
            switch (line.kind)
            {
                case FORWARDED:
                    said.add(context.getString(R.string.air_forward_done_many, line.count));
                    break;
                case NOT_SENT:
                    said.add(context.getString(R.string.air_forward_not_sent, NameRules.isolate(line.title),
                                               line.refusal));
                    break;
                case DELETED:
                default:
                    said.add(context.getString(R.string.air_forward_deleted));
                    break;
            }
        }
        return TextUtils.join("\n", said);
    }

    private static void openChat(final Context context, @Nullable final AirForwardTargets.Chat chat)
    {
        if (chat == null)
        {
            return;
        }
        try
        {
            switch (chat.kind)
            {
                case SAVED:
                    FavoritesChatHelper.openChat(context);
                    break;
                case GROUP:
                    // KHANDAQ (GRP-16, section 8): a group with topics on the place chosen for it.
                    if (chat.place != null)
                    {
                        ForumTopicScreens.openPlace(context, chat.id.substring(AirRepository.GROUP_PREFIX.length()),
                                                    chat.place, chat.placeTitle);
                        break;
                    }
                    GroupMessageListActivity.show_messagelist_for_id(
                            context, chat.id.substring(AirRepository.GROUP_PREFIX.length()), null);
                    break;
                case PERSON:
                default:
                    MessageListActivity.show_messagelist_for_friend(
                            context, chat.id.substring(AirRepository.FRIEND_PREFIX.length()), null);
                    break;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "openChat:EE:" + e.getMessage());
        }
    }

    // ---- parts ----

    /** The chats of {@code ids} among {@code all}, in the order of {@code ids}. */
    static List<AirForwardTargets.Chat> chatsIn(final List<AirForwardTargets.Chat> all, final List<String> ids)
    {
        final Map<String, AirForwardTargets.Chat> byId = new HashMap<>();
        for (final AirForwardTargets.Chat chat : all)
        {
            byId.put(chat.id, chat);
        }
        final List<AirForwardTargets.Chat> chats = new ArrayList<>();
        for (final String id : ids)
        {
            final AirForwardTargets.Chat chat = byId.get(id);
            if (chat != null)
            {
                chats.add(chat);
            }
        }
        return chats;
    }

    /** The row of the group {@code privateOf} ("g:" + id) as the list writes it, whatever the case of its id. */
    @Nullable
    private static String rowOf(final List<AirForwardTargets.Chat> all, @Nullable final String privateOf)
    {
        if (privateOf == null)
        {
            return null;
        }
        for (final AirForwardTargets.Chat chat : all)
        {
            if (chat.id.equalsIgnoreCase(privateOf))
            {
                return chat.id;
            }
        }
        return privateOf;
    }

    /** The titles of the chats marked, isolated (NAMES.md §6.2), as a list in the language of the app. */
    private static String namesOf(final Context context, final List<AirForwardTargets.Chat> chats)
    {
        final List<String> titles = new ArrayList<>();
        for (final AirForwardTargets.Chat chat : chats)
        {
            titles.add(NameRules.isolate(chat.title));
        }
        if (titles.isEmpty())
        {
            return "";
        }
        try
        {
            return ListFormatter.getInstance(context.getResources().getConfiguration().getLocales().get(0))
                                .format(titles);
        }
        catch (Exception e)
        {
            return TextUtils.join(", ", titles);
        }
    }

    /**
     * The room of the comment as the composer of a person's chat counts it; past it the words go as several messages.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md section 3): characters against the 4096 of one message, not bytes.
     */
    private static void showCounter(final Context context, final TextView counter, final String text)
    {
        final String body = text.trim();
        final AirConversationModel.TextCounter said = body.isEmpty() ? null
                                                                     : AirConversationModel.textCounter(body, 0, false);
        if (said == null)
        {
            counter.setVisibility(View.GONE);
            return;
        }
        final Resources res = context.getResources();
        counter.setText((said.shows == AirConversationModel.TextCounter.Shows.LEFT)
                        ? res.getQuantityString(R.plurals.air_compose_chars_left, said.n, said.n)
                        : res.getQuantityString(R.plurals.air_compose_parts, said.n, said.n));
        counter.setVisibility(View.VISIBLE);
    }

    /** The comment of a forward: the design's field, up to five lines. */
    private static EditText commentField(final Context themed)
    {
        final Resources res = themed.getResources();
        final EditText comment = new EditText(themed);
        TextViewCompat.setTextAppearance(comment, R.style.TextAppearance_KQ_Body);
        comment.setTextColor(AirUi.color(themed, R.color.kq_ink));
        comment.setHintTextColor(AirUi.color(themed, R.color.kq_ink_3));
        comment.setBackgroundResource(R.drawable.air_bg_field);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_12);
        final int top = res.getDimensionPixelSize(R.dimen.kq_space_8);
        comment.setPaddingRelative(side, top, side, top);
        comment.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_field));
        comment.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        comment.setSingleLine(false);
        comment.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                             | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        comment.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        comment.setMinLines(1);
        comment.setMaxLines(5);
        comment.setHint(R.string.air_forward_comment_hint);
        return comment;
    }

    private static RecyclerView list(final Context themed, final Rows rows)
    {
        final RecyclerView list = new RecyclerView(themed);
        list.setLayoutManager(new LinearLayoutManager(themed));
        list.setAdapter(rows);
        list.setItemAnimator(null);
        // KHANDAQ (redesign v2, C03 forward): the kit's rule between two rows.
        list.addItemDecoration(new AirRowHairline(themed));
        // KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the rows follow the presence of the people while they show; the
        // chats are the ones Air read last, which can be long ago over a conversation.
        rows.showReach(AirContactReach.unread(AirNetworkActivity.stateNow()));
        final Consumer<AirContactReach> follow = rows::showReach;
        list.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(@NonNull final View view)
            {
                AirRepository.watchReach(follow);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull final View view)
            {
                AirRepository.unwatchReach(follow);
            }
        });
        return list;
    }

    private static LinearLayout.LayoutParams listParams(final Context themed, final float share)
    {
        final Resources res = themed.getResources();
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.height = Math.round(res.getDisplayMetrics().heightPixels * share);
        params.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        return params;
    }

    private static TextWatcher after(final Runnable changed)
    {
        return new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                changed.run();
            }
        };
    }

    /**
     * The rows of the sheet: a chat's tile, its name, a line under it (its reach, or why it takes no forward now), and,
     * where several are chosen, the round check at the end edge.
     */
    static final class Rows extends RecyclerView.Adapter<Rows.Holder>
    {
        /** The payload of a row whose presence alone changed ({@link #showReach}). */
        private static final Object REACH = new Object();

        private final boolean marks;
        private final List<String> chosen;
        private final List<AirForwardTargets.Chat> chats = new ArrayList<>();
        /** Who is online now; until {@link #showReach} the rows say the presence they came with. */
        private AirContactReach reach = AirContactReach.unread(AirModel.NetworkState.DIRECT);
        Consumer<AirForwardTargets.Chat> onTap = chat -> {
        };
        Map<String, ChatBubbleUiHelper.AvatarMeta> photos = Collections.emptyMap();
        /** KHANDAQ (GRP-16, section 8): the tiles of the places of a group with topics, by the id of their row. */
        Map<String, ForumTopicScreens.Tile> tiles = Collections.emptyMap();
        /** The title of the place chosen for a chat marked, by its id, which its line says; null for none. */
        Function<String, String> placeOf = id -> null;

        Rows(final boolean marks, final List<String> chosen)
        {
            this.marks = marks;
            this.chosen = chosen;
        }

        @SuppressLint("NotifyDataSetChanged")
        void set(final List<AirForwardTargets.Chat> next)
        {
            chats.clear();
            chats.addAll(next);
            notifyDataSetChanged();
        }

        /**
         * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): the presence known now. The rows it changes say it in
         * their places; no other is drawn again, and none moves while the person chooses.
         */
        void showReach(final AirContactReach now)
        {
            final AirContactReach before = reach;
            reach = now;
            for (int i = 0; i < chats.size(); i++)
            {
                final AirModel.Entry entry = chats.get(i).entry;
                if (entry != null && !before.shown(entry).sameRow(now.shown(entry)))
                {
                    notifyItemChanged(i, REACH);
                }
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final Context context = parent.getContext();
            final Resources res = context.getResources();
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.air_bg_row);
            // KHANDAQ (redesign v2, C03 forward): the kit's row, 10 over and under, its tile 40 (the kit's av 40).
            final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
            final int side = res.getDimensionPixelSize(R.dimen.kq_space_4);
            row.setPaddingRelative(side, vertical, side, vertical);
            row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_row_desk));
            row.setClickable(true);
            row.setFocusable(true);

            final AirTileView tile = new AirTileView(context);
            final int tileSide = res.getDimensionPixelSize(R.dimen.kq_size_tile_header);
            row.addView(tile, new LinearLayout.LayoutParams(tileSide, tileSide));

            final LinearLayout words = new LinearLayout(context);
            words.setOrientation(LinearLayout.VERTICAL);
            final LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            wordsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_spacing_row_gap));
            wordsParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_8));
            row.addView(words, wordsParams);
            final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(name, AirScreenKit.matchWidth());
            final TextView line = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
            line.setMaxLines(1);
            line.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(line, AirScreenKit.matchWidth());

            final ImageView check = new ImageView(context);
            final int checkSide = res.getDimensionPixelSize(R.dimen.kq_size_badge);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            check.setVisibility(marks ? View.VISIBLE : View.GONE);
            row.addView(check, new LinearLayout.LayoutParams(checkSide, checkSide));

            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            return new Holder(row, tile, name, line, check);
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position,
                                     @NonNull final List<Object> payloads)
        {
            if (payloads.isEmpty())
            {
                super.onBindViewHolder(holder, position, payloads);
                return;
            }
            bindReach(holder, chats.get(position), true);
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            final AirForwardTargets.Chat chat = chats.get(position);
            final Context context = holder.itemView.getContext();
            final boolean marked = chosen.contains(chat.id);
            final boolean dimmed = chat.dimmed() && !marked;
            final ForumTopicScreens.Tile topic = tiles.get(chat.id);
            if (topic != null)
            {
                holder.tile.bind(AirTileView.Kind.TOPIC, topic.glyph, topic.tone);
                holder.tile.photoView().setImageDrawable(null);
                holder.tile.showPhoto(false);
            }
            else
            {
                bindTile(holder.tile, chat.entry);
            }
            holder.tile.setAlpha(dimmed ? 0.5f : 1f);
            holder.name.setText(chat.title);
            holder.name.setTextColor(AirUi.color(context, dimmed ? R.color.kq_ink_3 : R.color.kq_ink));
            bindReach(holder, chat, false);
            if (marks)
            {
                AirUi.drawRoundCheck(context, holder.check, marked);
            }
            holder.itemView.setAccessibilityDelegate(new View.AccessibilityDelegate()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfo info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    if (marks)
                    {
                        info.setCheckable(true);
                        info.setChecked(marked);
                    }
                }
            });
            holder.itemView.setOnClickListener(v -> onTap.accept(chat));
        }

        /**
         * What the row says of presence: the online dot on a person's tile, its ring in the sheet's own ground, and the
         * line under the name (of a group that takes no forward now, why). A screen reader hears the name and the line.
         */
        private void bindReach(final Holder holder, final AirForwardTargets.Chat chat, final boolean animate)
        {
            final Context context = holder.itemView.getContext();
            final AirModel.Entry entry = chat.entry == null ? null : reach.shown(chat.entry);
            final boolean dot = entry != null && entry.presenceDot();
            holder.tile.setPresence(dot, AirUi.color(context, R.color.kq_raised), animate);
            final String line;
            final String place = placeOf.apply(chat.id);
            if (chat.dimmed())
            {
                line = chat.refusal;
            }
            else if (place != null)
            {
                line = place;
            }
            else if ((entry == null) || (chat.kind == AirForwardTargets.Kind.SAVED) || tiles.containsKey(chat.id))
            {
                line = "";
            }
            else
            {
                line = AirUi.reachText(context, entry.reach);
            }
            holder.line.setText(line);
            holder.line.setVisibility(TextUtils.isEmpty(line) ? View.GONE : View.VISIBLE);
            final String comma = SpokenJoin.of(context).parts;
            String spoken = TextUtils.isEmpty(line) ? chat.title : chat.title + comma + line;
            if (dot && chat.dimmed())
            {
                // The line says why the chat is not taken: a screen reader hears what the dot alone shows then.
                spoken += comma + context.getString(R.string.air_reach_live);
            }
            holder.itemView.setContentDescription(spoken);
        }

        private void bindTile(final AirTileView tile, @Nullable final AirModel.Entry entry)
        {
            if (entry == null)
            {
                return;
            }
            tile.bind(AirUi.tileKind(entry), entry.title, entry.tone);
            if (AirUi.isCommunity(entry))
            {
                tile.photoView().setImageDrawable(null);
                tile.showPhoto(false);
                tile.showCommunityLogo();
                return;
            }
            final ChatBubbleUiHelper.AvatarMeta photo = (entry.photoKey == null) ? null : photos.get(entry.photoKey);
            if ((photo != null) && photo.loadable)
            {
                tile.showPhoto(true);
                ChatBubbleUiHelper.load_peer_photo(tile.getContext(), photo, tile.photoView());
            }
            else
            {
                tile.photoView().setImageDrawable(null);
                tile.showPhoto(false);
            }
        }

        @Override
        public int getItemCount()
        {
            return chats.size();
        }

        static final class Holder extends RecyclerView.ViewHolder
        {
            final AirTileView tile;
            final TextView name;
            final TextView line;
            final ImageView check;

            Holder(final View row, final AirTileView tile, final TextView name, final TextView line,
                   final ImageView check)
            {
                super(row);
                this.tile = tile;
                this.name = name;
                this.line = line;
                this.check = check;
            }
        }
    }
}

package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;

/**
 * KHANDAQ (wave 1, 30.11.2026): Forward goes to any chat, chosen from the chats of Air with a search over their names:
 * Saved Messages first, then the rows in the order of the list. It sends the text of the messages as Forward to Saved
 * Messages did, each under the line that says whose it was (an arrow and the name; the group as well in Saved Messages
 * only), and as a message of this device's own: to a person as a text from the field, to a group as a caption goes.
 * Files are not sent again (as before): the menu offers Forward on texts only. Conferences, the old groups, and the
 * groups left are not among the chats.
 */
final class AirForwardPicker
{
    private static final String TAG = "trifa.AirForwardPicker";

    /** Where a forward goes: the app sends it; the tests record it. */
    interface Sink
    {
        void toSaved(String text);

        void toFriend(String publicKey, String text);

        void toGroup(String groupId, String text);
    }

    private AirForwardPicker()
    {
    }

    /**
     * Sends {@code text} to the chat of the row {@code entryId} of Air ({@link AirRepository#SAVED_ID}, "f:" + public
     * key, "g:" + group id). False, with nothing sent, for no text or a row that is no chat a forward goes to.
     */
    static boolean send(final String entryId, final FavoritesChatHelper.ForwardText text, final Sink sink)
    {
        if (entryId == null || text == null || text.isEmpty())
        {
            return false;
        }
        if (AirRepository.SAVED_ID.equals(entryId))
        {
            sink.toSaved(text.toSaved);
            return true;
        }
        if (entryId.startsWith(AirRepository.FRIEND_PREFIX)
            && entryId.length() > AirRepository.FRIEND_PREFIX.length())
        {
            sink.toFriend(entryId.substring(AirRepository.FRIEND_PREFIX.length()), text.toPeople);
            return true;
        }
        if (entryId.startsWith(AirRepository.GROUP_PREFIX) && entryId.length() > AirRepository.GROUP_PREFIX.length())
        {
            sink.toGroup(entryId.substring(AirRepository.GROUP_PREFIX.length()), text.toPeople);
            return true;
        }
        return false;
    }

    /** Whether the row is a chat a forward goes to: Saved Messages, a person, a group of today's kind. */
    static boolean takesForward(final AirModel.Entry entry, final Set<String> excluded)
    {
        return (entry != null) && !excluded.contains(entry.id) && isForwardChat(entry);
    }

    private static boolean isForwardChat(final AirModel.Entry entry)
    {
        return AirRepository.SAVED_ID.equals(entry.id) || entry.id.startsWith(AirRepository.FRIEND_PREFIX)
               || entry.id.startsWith(AirRepository.GROUP_PREFIX);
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

    /**
     * The chats to choose from, those whose name matches {@code query} (as the search of Air matches): Saved Messages
     * first, then the others in the order of the list (pinned, online, away). {@code excluded}: rows left out (the
     * groups left).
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
        final List<AirModel.Entry> chats = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            if ((entry != null) && !excluded.contains(entry.id) && kind.test(entry))
            {
                chats.add(entry);
            }
        }
        final AirModel.Snapshot snapshot = AirModel.ListBuilder.build(chats, Collections.<AirModel.Request>emptyList(),
                                                                      null, AirModel.Filter.ALL, query);
        final List<AirModel.Entry> ordered = new ArrayList<>();
        AirModel.Entry saved = null;
        for (final AirModel.Section section : snapshot.sections)
        {
            for (final AirModel.Item item : section.items)
            {
                if (item.entry == null)
                {
                    continue;
                }
                if (item.entry.kind == AirModel.EntryKind.SAVED)
                {
                    saved = item.entry;
                }
                else
                {
                    ordered.add(item.entry);
                }
            }
        }
        if (saved != null)
        {
            ordered.add(0, saved);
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

    // ---- the sheet ----

    /** Opens the choice of a chat for {@code text}, the messages to forward with their lines of origin. Main thread. */
    static void open(final Context context, final FavoritesChatHelper.ForwardText text)
    {
        if (context == null || text == null || text.isEmpty())
        {
            return;
        }
        choose(context, context.getString(R.string.air_forward_title), AirForwardPicker::isForwardChat,
               chosen -> deliver(context, chosen, text), null);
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
        final Resources res = themed.getResources();
        sheet.withKeyboard();

        final EditText search = new EditText(themed);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_FILTER);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        search.setSingleLine(true);
        TextViewCompat.setTextAppearance(search, R.style.TextAppearance_KQ_Body);
        search.setTextColor(AirUi.color(themed, R.color.kq_ink));
        search.setHintTextColor(AirUi.color(themed, R.color.kq_ink_3));
        search.setHint(R.string.air_forward_search);
        search.setBackgroundResource(R.drawable.air_bg_field);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_12);
        final int top = res.getDimensionPixelSize(R.dimen.kq_space_8);
        search.setPaddingRelative(side, top, side, top);
        search.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_field));
        search.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        sheet.add(search, R.dimen.kq_space_12);

        final TextView none = AirScreenKit.note(themed, themed.getString(R.string.air_forward_none));
        none.setVisibility(View.GONE);
        sheet.add(none, R.dimen.kq_space_12);

        final Rows rows = new Rows(chosen -> sheet.dismissThen(() -> then.accept(chosen)));
        final RecyclerView list = new RecyclerView(themed);
        list.setLayoutManager(new LinearLayoutManager(themed));
        list.setAdapter(rows);
        list.setItemAnimator(null);
        final LinearLayout.LayoutParams listParams = AirScreenKit.matchWidth();
        listParams.height = Math.round(res.getDisplayMetrics().heightPixels * 0.55f);
        listParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        sheet.add(list, R.dimen.kq_space_8).setLayoutParams(listParams);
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
            final List<AirModel.Entry> shown = candidates(all, excluded, search.getText().toString(), kind);
            rows.set(shown);
            none.setVisibility(shown.isEmpty() && loaded[0] ? View.VISIBLE : View.GONE);
        };
        final AirRepository.Data[] chats = {AirRepository.snapshot()};
        final Runnable fill = () -> {
            all.addAll(chats[0].entries);
            excluded.addAll(leftGroups(chats[0].sources));
            loaded[0] = true;
            filter.run();
        };
        search.addTextChangedListener(new TextWatcher()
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
                filter.run();
            }
        });

        if (chats[0].loaded)
        {
            fill.run();
        }
        else
        {
            // Air has not built its list in this process yet (the chat was opened from a notification): it is built
            // once, on Air's own worker.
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

    /** The text goes to the chosen chat, with the sound of a message sent and a word that it went. */
    private static void deliver(final Context context, final AirModel.Entry chosen,
                                final FavoritesChatHelper.ForwardText text)
    {
        final Context app = context.getApplicationContext();
        // KHANDAQ (docs/NAMES.md §6.2): the chat's name (cleaned, AirRepository) isolated in "Forwarded to X".
        final String title = NameRules.isolate(chosen.title);
        final boolean sent = send(chosen.id, text, new Sink()
        {
            @Override
            public void toSaved(final String forwarded)
            {
                // Says "saved" itself (R.string.forward_to_favorites_done).
                FavoritesChatHelper.forwardTextToFavorites(context, forwarded);
            }

            @Override
            public void toFriend(final String publicKey, final String forwarded)
            {
                MessageListActivity.send_caption_text(publicKey, forwarded, forwarded);
                display_toast(context.getString(R.string.air_forward_done, title), false, 300);
            }

            @Override
            public void toGroup(final String groupId, final String forwarded)
            {
                // Off the main thread, as a caption or a location pin: a group still connecting is waited for.
                final Thread send = new Thread(() -> MediaSendPreviewHelper.sendGroupCaption(app, groupId, forwarded),
                                               "grp-forward-send");
                send.setDaemon(true);
                send.start();
                display_toast(context.getString(R.string.air_forward_done, title), false, 300);
            }
        });
        if (sent)
        {
            KhandaqSounds.messageSent();
        }
        else
        {
            Log.i(TAG, "deliver: not a chat a forward goes to");
        }
    }

    /** The rows of the sheet: a chat's name, and its reach in a few words under it. */
    private static final class Rows extends RecyclerView.Adapter<Rows.Holder>
    {
        interface Pick
        {
            void picked(AirModel.Entry entry);
        }

        private final Pick pick;
        private final List<AirModel.Entry> entries = new ArrayList<>();

        Rows(final Pick pick)
        {
            this.pick = pick;
        }

        @SuppressLint("NotifyDataSetChanged")
        void set(final List<AirModel.Entry> next)
        {
            entries.clear();
            entries.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final Context context = parent.getContext();
            final Resources res = context.getResources();
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.air_bg_row);
            final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_8);
            final int side = res.getDimensionPixelSize(R.dimen.kq_space_4);
            row.setPaddingRelative(side, vertical, side, vertical);
            row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android));
            row.setClickable(true);
            row.setFocusable(true);
            final TextView name = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, AirScreenKit.matchWidth());
            final TextView reach = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
            reach.setMaxLines(1);
            reach.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(reach, AirScreenKit.matchWidth());
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            return new Holder(row, name, reach);
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            final AirModel.Entry entry = entries.get(position);
            final Context context = holder.itemView.getContext();
            holder.name.setText(entry.title);
            final String reach = entry.kind == AirModel.EntryKind.SAVED ? "" : AirUi.reachText(context, entry.reach);
            holder.reach.setText(reach);
            holder.reach.setVisibility(TextUtils.isEmpty(reach) ? View.GONE : View.VISIBLE);
            holder.itemView.setContentDescription(TextUtils.isEmpty(reach) ? entry.title : entry.title + ", " + reach);
            holder.itemView.setOnClickListener(v -> pick.picked(entry));
        }

        @Override
        public int getItemCount()
        {
            return entries.size();
        }

        static final class Holder extends RecyclerView.ViewHolder
        {
            final TextView name;
            final TextView reach;

            Holder(final View row, final TextView name, final TextView reach)
            {
                super(row);
                this.name = name;
                this.reach = reach;
            }
        }
    }
}

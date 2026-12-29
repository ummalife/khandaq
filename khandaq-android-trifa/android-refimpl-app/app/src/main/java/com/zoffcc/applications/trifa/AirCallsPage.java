package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.os.BundleCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (redesign v2, C07; the owner's decision of 16.12.2026): the page of the Calls tab, the kit's {@code calls}.
 * The call entries the conversations keep (AirCallHistory), newest first, under their day, each day a box of rows on
 * the page's ground; a row is the person (the chat list's name, photo and online dot), the glyph and the words of the
 * call with its length after the app's separator, and the time it ended. A tap opens the conversation with the person; there is no call
 * button on a row (a call from the history would be one tap from an unwanted call; the conversation has the call
 * buttons). The "+" of the bar is the kit's New call: the existing contact picker (FriendSelectSingleActivity, the
 * people offline too), then the conversation with the one chosen places the call as its own button does
 * (MessageListActivity.call_friend_from_chat); nothing is called before a person is chosen.
 *
 * <p>Nothing is stored or written: the entries are read on a thread of the page's own when the tab comes on screen
 * (the host back in the foreground too, so a call that just ended is there), at most {@link AirCallHistory#MAX_ROWS};
 * the names, photos and dots are the chat list's (AirRepository's snapshot, built once if the list has not been),
 * never a read of the database in a row's binding. A call with a person the chat list does not show (a contact
 * removed) is left out, as its conversation is. Nothing runs while the page is hidden; its scroll is kept across a
 * rebuild.
 */
public final class AirCallsPage extends Fragment implements AirTabPage
{
    private static final String TAG = "trifa.AirCallsPage";
    private static final String STATE_LIST = "air_calls_list";

    private static final int TYPE_DAY = 0;
    private static final int TYPE_CALL = 1;

    /** The reads of the entries, one at a time, off the main thread; shut with the page. */
    @Nullable
    private ExecutorService reader = null;
    @Nullable
    private Handler main = null;
    /** Each load takes the next ticket; a result whose ticket is not the last is dropped (the tab left meanwhile). */
    private int ticket = 0;
    @Nullable
    private RecyclerView list = null;
    @Nullable
    private LinearLayoutManager layout = null;
    @Nullable
    private View empty = null;
    @Nullable
    private Rows rows = null;
    /** The list's scroll from before a rebuild, put back once the entries are there. */
    @Nullable
    private Parcelable listState = null;
    /** New call: the contact picker, whose answer opens the conversation with the one chosen to call them. */
    private final ActivityResultLauncher<Intent> pickPerson =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onPersonPicked);

    public AirCallsPage()
    {
    }

    @Override
    public void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        main = new Handler(Looper.getMainLooper());
        reader = Executors.newSingleThreadExecutor(work -> {
            final Thread thread = new Thread(work, "air-calls");
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        if (savedInstanceState != null)
        {
            listState = BundleCompat.getParcelable(savedInstanceState, STATE_LIST, Parcelable.class);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState)
    {
        return inflater.inflate(R.layout.air_calls_page, container, false);
    }

    @Override
    public void onViewCreated(@NonNull final View view, @Nullable final Bundle savedInstanceState)
    {
        super.onViewCreated(view, savedInstanceState);
        list = view.findViewById(R.id.air_calls_list);
        empty = view.findViewById(R.id.air_calls_empty);
        // KHANDAQ (QA 18.12.2026): the kit's empty state, the phone on its badge, the title, New call as the action.
        AirAdapter.groundEmptyBadge(empty);
        ((ImageView) empty.findViewById(R.id.air_empty_glyph)).setImageResource(R.drawable.kq_ic_phone);
        ((TextView) empty.findViewById(R.id.air_empty_title)).setText(R.string.air_calls_empty);
        empty.findViewById(R.id.air_empty_body).setVisibility(View.GONE);
        final TextView emptyAction = empty.findViewById(R.id.air_empty_action);
        emptyAction.setText(R.string.air_call_new);
        AirUi.markAsButton(emptyAction);
        emptyAction.setOnClickListener(v -> pickPersonToCall());
        layout = new LinearLayoutManager(view.getContext());
        rows = new Rows();
        list.setLayoutManager(layout);
        list.setAdapter(rows);
        final View newCall = view.findViewById(R.id.air_calls_new);
        TooltipCompat.setTooltipText(newCall, newCall.getContentDescription());
        newCall.setOnClickListener(v -> pickPersonToCall());
        // KHANDAQ (task 56, level 4): on a person's bars the bar of the page in its roles.
        AirBars.ground(view.findViewById(R.id.air_calls_bar), view.getContext(), AirBars.BAR);
        AirBars.text(view.findViewById(R.id.air_calls_title), view.getContext(), AirBars.INK);
        AirBars.iconButton(view.findViewById(R.id.air_calls_new), view.getContext(), AirBars.INK_2);
    }

    /** New call: the existing contact picker, the people offline too (a call to them offers to wait). */
    private void pickPersonToCall()
    {
        final Intent intent = new Intent(requireContext(), FriendSelectSingleActivity.class);
        intent.putExtra("offline", 1);
        pickPerson.launch(intent);
    }

    private void onPersonPicked(final ActivityResult result)
    {
        final Intent data = result.getData();
        if ((result.getResultCode() != Activity.RESULT_OK) || (data == null) || (data.getData() == null))
        {
            return;
        }
        final String key = pickedPersonKey(data.getData().toString());
        final Context context = getContext();
        if ((key != null) && (context != null))
        {
            MessageListActivity.call_friend_from_chat(context, key);
        }
    }

    /**
     * KHANDAQ (redesign v2, C07; W6): the length of a call after its words as the kit writes it, "Incoming call, a
     * middle dot, 0:42": the app's separator (AirForward.DOT, as the gallery's captions and a file's kind and size
     * have it) before the length; TalkBack hears the length alone (AirCallHistory.spoken). Null without a length.
     */
    @Nullable
    static String lengthShown(@Nullable final String length)
    {
        return (length == null) ? null : AirForward.DOT + length;
    }

    /**
     * The person the picker gives, "0:" and their key; null for anything else (a group, which it is not asked to
     * list, or a key of another length).
     */
    @Nullable
    static String pickedPersonKey(@Nullable final String picked)
    {
        if ((picked == null) || !picked.startsWith("0:"))
        {
            return null;
        }
        final String key = picked.substring(2);
        return key.matches("[0-9A-Fa-f]{" + (ToxVars.TOX_PUBLIC_KEY_SIZE * 2) + "}") ? key : null;
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        final Parcelable state = ((layout != null) && (listState == null)) ? layout.onSaveInstanceState() : listState;
        if (state != null)
        {
            outState.putParcelable(STATE_LIST, state);
        }
    }

    @Override
    public void onDestroyView()
    {
        ticket++;
        if ((layout != null) && (listState == null))
        {
            listState = layout.onSaveInstanceState();
        }
        if (list != null)
        {
            list.setAdapter(null);
        }
        list = null;
        layout = null;
        empty = null;
        rows = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy()
    {
        ticket++;
        if (reader != null)
        {
            reader.shutdownNow();
            reader = null;
        }
        if (main != null)
        {
            main.removeCallbacksAndMessages(null);
        }
        super.onDestroy();
    }

    @Override
    public void onTabShown()
    {
        load();
    }

    @Override
    public void onTabHidden()
    {
        // A read still under way is dropped when it comes back; nothing else runs for this page.
        ticket++;
    }

    @Override
    public void onTabReselected()
    {
        if (list != null)
        {
            list.smoothScrollToPosition(0);
        }
    }

    // ---- loading ----

    private void load()
    {
        final Context context = getContext();
        final ExecutorService work = reader;
        final Handler back = main;
        if ((context == null) || (work == null) || (back == null) || (getView() == null))
        {
            return;
        }
        final int mine = ++ticket;
        final Context app = context.getApplicationContext();
        try
        {
            work.execute(() -> {
                final List<AirCallHistory.Entry> entries = read(app);
                back.post(() -> {
                    if (mine == ticket)
                    {
                        withChats(mine, entries);
                    }
                });
            });
        }
        catch (RejectedExecutionException e)
        {
            // The page is going away.
        }
    }

    /** The call entries, newest first; null while the database cannot be read (no profile open yet). */
    @Nullable
    private static List<AirCallHistory.Entry> read(final Context context)
    {
        if (TrifaToxService.orma == null)
        {
            return null;
        }
        try
        {
            final List<Message> found = TrifaToxService.orma.selectFromMessage()
                    .resend_countEq(HelperCall.LOCAL_CALL_LOG_RESEND_COUNT).message_idEq(-1)
                    .orderBySent_timestampDesc().limit(AirCallHistory.MAX_ROWS).toList();
            return AirCallHistory.entries(found, new AirCallHistory.Source()
            {
                @Override
                public HelperCall.StoredCall stored(final Message m)
                {
                    return HelperCall.storedCall(context, m);
                }

                @Override
                public boolean shown(final Message m)
                {
                    return !AutoDeleteFriend.hidden(m);
                }
            });
        }
        catch (Throwable e)
        {
            // A half-read database (a profile switching, a migration) must never take the screen down.
            Log.i(TAG, "read:EE:" + e);
            return null;
        }
    }

    /** The entries with the chat list's people: its snapshot, or the list built once if it has not been yet. */
    private void withChats(final int mine, @Nullable final List<AirCallHistory.Entry> entries)
    {
        if (entries == null)
        {
            return;
        }
        final AirRepository.Data data = AirRepository.snapshot();
        if (data.loaded)
        {
            show(entries, data);
            return;
        }
        final Context context = getContext();
        if (context == null)
        {
            return;
        }
        AirRepository.buildThen(context, built -> {
            if (mine == ticket)
            {
                show(entries, built);
            }
        });
    }

    private void show(final List<AirCallHistory.Entry> entries, final AirRepository.Data data)
    {
        if ((rows == null) || (list == null) || (empty == null) || (layout == null))
        {
            return;
        }
        final Map<String, AirModel.Entry> chats = new HashMap<>();
        for (final AirModel.Entry chat : data.entries)
        {
            chats.put(chat.id, chat);
        }
        final List<Item> next = items(entries, chats, TimeZone.getDefault());
        rows.set(next, data.photos);
        final boolean none = next.isEmpty();
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        if ((listState != null) && !none)
        {
            layout.onRestoreInstanceState(listState);
            listState = null;
        }
    }

    // ---- rules (pure, AirCallsPageTest) ----

    /** A line of the list: a day over its box, or a call in it with its place in the box. */
    static final class Item
    {
        /** The day's time (its newest call) for a day; 0 for a call. */
        final long dayMs;
        /** Whether a day is the first of the list (nothing above it). */
        final boolean firstDay;
        @Nullable
        final AirCallHistory.Entry call;
        @Nullable
        final AirModel.Entry chat;
        /** A call's place in its day's box: the first has no hairline over it; the first and the last round it. */
        final boolean first;
        final boolean last;

        private Item(final long dayMs, final boolean firstDay, @Nullable final AirCallHistory.Entry call,
                     @Nullable final AirModel.Entry chat, final boolean first, final boolean last)
        {
            this.dayMs = dayMs;
            this.firstDay = firstDay;
            this.call = call;
            this.chat = chat;
            this.first = first;
            this.last = last;
        }

        boolean isDay()
        {
            return call == null;
        }
    }

    /**
     * The lines of the list: the calls whose person the chat list shows ({@code chats} by its ids), by day, newest
     * first, each day over its calls.
     */
    static List<Item> items(final List<AirCallHistory.Entry> entries, final Map<String, AirModel.Entry> chats,
                            final TimeZone zone)
    {
        if ((entries == null) || entries.isEmpty())
        {
            return Collections.emptyList();
        }
        final List<AirCallHistory.Entry> kept = new ArrayList<>(entries.size());
        for (final AirCallHistory.Entry e : entries)
        {
            if (chats.containsKey(chatId(e)))
            {
                kept.add(e);
            }
        }
        final List<Item> out = new ArrayList<>();
        for (final AirCallHistory.Day day : AirCallHistory.byDay(kept, zone))
        {
            out.add(new Item(day.timeMs, out.isEmpty(), null, null, false, false));
            final int count = day.entries.size();
            for (int i = 0; i < count; i++)
            {
                final AirCallHistory.Entry e = day.entries.get(i);
                out.add(new Item(0L, false, e, chats.get(chatId(e)), i == 0, i == count - 1));
            }
        }
        return out;
    }

    /** The id of the person's chat in the chat list (AirRepository's entries). */
    static String chatId(final AirCallHistory.Entry e)
    {
        return AirRepository.FRIEND_PREFIX + e.personKey;
    }

    /**
     * The outline of a call in its day's box, {top, bottom}, rounded by {@code radius}: drawn past the row's edge
     * where the box goes on, so only the box's own corners (the first row's top, the last one's bottom) are rounded.
     */
    static int[] boxEdges(final boolean first, final boolean last, final int height, final int radius)
    {
        return new int[]{first ? 0 : -radius, last ? height : height + radius};
    }

    /** The kit's large text (.zoom, any size above the default): the time goes under the words, the name to 2 lines. */
    static boolean timeUnderName(final float fontScale)
    {
        return fontScale > 1f;
    }

    /** The glyph before the words of a call. */
    static int glyphOf(final AirCallHistory.Entry e)
    {
        switch (AirCallHistory.glyph(e))
        {
            case MISSED:
                return R.drawable.kq_ic_phone_missed;
            case INCOMING:
                return R.drawable.kq_ic_phone_incoming;
            case OUTGOING:
                return R.drawable.kq_ic_phone_outgoing;
            default:
                return R.drawable.kq_ic_phone;
        }
    }

    // ---- the list ----

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private List<Item> items = Collections.emptyList();
        private Map<String, ChatBubbleUiHelper.AvatarMeta> photos = Collections.emptyMap();

        void set(final List<Item> next, final Map<String, ChatBubbleUiHelper.AvatarMeta> nextPhotos)
        {
            items = next;
            photos = nextPhotos;
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount()
        {
            return items.size();
        }

        @Override
        public int getItemViewType(final int position)
        {
            return items.get(position).isDay() ? TYPE_DAY : TYPE_CALL;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_DAY)
            {
                return new DayHolder(inflater.inflate(R.layout.air_calls_day, parent, false));
            }
            return new CallHolder(inflater.inflate(R.layout.air_calls_row, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final Item item = items.get(position);
            if (holder instanceof DayHolder)
            {
                ((DayHolder) holder).bind(item);
            }
            else
            {
                ((CallHolder) holder).bind(item, photos);
            }
        }
    }

    private static final class DayHolder extends RecyclerView.ViewHolder
    {
        private final TextView day;
        private final int gap;

        DayHolder(final View view)
        {
            super(view);
            day = (TextView) view;
            gap = view.getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        }

        void bind(final Item item)
        {
            day.setText(AirTranscript.dayText(day.getContext(), item.dayMs));
            final int top = item.firstDay ? 0 : gap;
            if (day.getPaddingTop() != top)
            {
                day.setPaddingRelative(day.getPaddingStart(), top, day.getPaddingEnd(), day.getPaddingBottom());
            }
        }
    }

    private static final class CallHolder extends RecyclerView.ViewHolder
    {
        private final View rule;
        private final AirTileView tile;
        private final LinearLayout lines;
        private final LinearLayout body;
        private final TextView name;
        private final ImageView glyph;
        private final TextView words;
        private final TextView length;
        private final TextView time;
        private final int radius;
        private final int timeGap;
        private final int lineGap;
        private boolean first = false;
        private boolean last = false;
        @Nullable
        private String personKey = null;

        CallHolder(final View view)
        {
            super(view);
            rule = view.findViewById(R.id.air_calls_row_rule);
            tile = view.findViewById(R.id.air_calls_row_tile);
            lines = view.findViewById(R.id.air_calls_row_lines);
            body = view.findViewById(R.id.air_calls_row_body);
            name = view.findViewById(R.id.air_calls_row_name);
            glyph = view.findViewById(R.id.air_calls_row_glyph);
            words = view.findViewById(R.id.air_calls_row_words);
            length = view.findViewById(R.id.air_calls_row_length);
            time = view.findViewById(R.id.air_calls_row_time);
            radius = view.getResources().getDimensionPixelSize(R.dimen.kq_radius_card_phone);
            timeGap = view.getResources().getDimensionPixelSize(R.dimen.kq_space_12);
            lineGap = view.getResources().getDimensionPixelSize(R.dimen.kq_space_2);
            view.setOutlineProvider(new ViewOutlineProvider()
            {
                @Override
                public void getOutline(final View row, final Outline outline)
                {
                    final int[] edges = boxEdges(first, last, row.getHeight(), radius);
                    outline.setRoundRect(0, edges[0], row.getWidth(), edges[1], radius);
                }
            });
            view.setClipToOutline(true);
            AirUi.markAsButton(view);
            view.setOnClickListener(v -> {
                final String key = personKey;
                if (key != null)
                {
                    FriendListHolder.show_messagelist_acticvity_for_friend(v.getContext(), key);
                }
            });
        }

        void bind(final Item item, final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
        {
            final AirCallHistory.Entry call = item.call;
            final AirModel.Entry chat = item.chat;
            if ((call == null) || (chat == null))
            {
                return;
            }
            final Context context = itemView.getContext();
            personKey = call.personKey;
            if ((first != item.first) || (last != item.last))
            {
                first = item.first;
                last = item.last;
                itemView.invalidateOutline();
            }
            rule.setVisibility(item.first ? View.GONE : View.VISIBLE);

            AirAdapter.bindTile(tile, chat, photos);
            tile.setPresence(chat.presenceDot(), AirUi.color(context, R.color.kq_surface), false);
            name.setText(chat.title);

            final AirCallHistory.Words said = wordsOf(context);
            final String meta = AirCallHistory.metaWords(call, said);
            final String metaLength = AirCallHistory.metaLength(call, said);
            final int ink = AirUi.color(context, AirCallHistory.danger(call) ? R.color.kq_danger : R.color.kq_ink_2);
            glyph.setImageResource(glyphOf(call));
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(ink));
            words.setText(meta);
            words.setTextColor(ink);
            length.setText(lengthShown(metaLength));
            length.setVisibility((metaLength == null) ? View.GONE : View.VISIBLE);
            final String clock = AirUi.localDigits(context, MessageClock.timeOfDay(context, call.timeMs));
            time.setText(clock);
            placeTime(timeUnderName(context.getResources().getConfiguration().fontScale));

            itemView.setContentDescription(AirCallHistory.spoken(chat.title, meta, metaLength, clock,
                                                                 SpokenJoin.of(context)));
        }

        /** The time at the row's end, or under the words with large text (the kit's .zoom); the name then wraps. */
        private void placeTime(final boolean under)
        {
            name.setMaxLines(under ? 2 : 1);
            final ViewGroup parent = (ViewGroup) time.getParent();
            final ViewGroup wanted = under ? lines : body;
            if (parent == wanted)
            {
                return;
            }
            parent.removeView(time);
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
            if (under)
            {
                lp.topMargin = lineGap;
            }
            else
            {
                lp.setMarginStart(timeGap);
            }
            wanted.addView(time, lp);
        }

        private static AirCallHistory.Words wordsOf(final Context context)
        {
            return new AirCallHistory.Words()
            {
                @Override
                public String text(final int id)
                {
                    return context.getString(id);
                }

                @Override
                public String text(final int id, final String argument)
                {
                    return context.getString(id, argument);
                }

                @Override
                public String digits(final String ascii)
                {
                    return AirUi.localDigits(context, ascii);
                }
            };
        }
    }
}

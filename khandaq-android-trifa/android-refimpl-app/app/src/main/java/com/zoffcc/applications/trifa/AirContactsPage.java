package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.zoffcc.applications.sorm.FriendList;

import org.khandaq.messenger.R;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.BundleCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (redesign v2, C08; the owner's decision of 16.12.2026): the page of the Contacts tab, the kit's
 * {@code contacts}. Under its bar (the title, New contact) the search, Requests with their count and New contact on a
 * plate, then the people by name on theirs: each with the chat list's tile, photo and online dot and the words of
 * their reach (online in the live colour), a tap opening the conversation with them. While the search has words the
 * plate gives its place to the people it finds; the search matches the name as Air's does. KHANDAQ (inbox #242,
 * docs/MESSAGE-MENU.md 5.4): a long press on a person opens the menu of their row in the chat list, the chat list's
 * own (FriendListHolder.show_row_menu), without Select, since this list chooses no chats.
 *
 * <p>Nothing is read or stored here: the people, their photos and the requests are the chat list's (AirRepository's
 * snapshot, built once if the list has not been), never a read of the database in a row's binding. Requests opens the
 * chat list's Requests, as New contact's "Open Requests" does; New contact opens New contact. Nothing runs while the
 * page is hidden; while it shows it looks at the snapshot once a second and draws again only when it is a new one.
 */
public final class AirContactsPage extends Fragment implements AirTabPage
{
    private static final String STATE_QUERY = "air_contacts_query";
    private static final String STATE_LIST = "air_contacts_list";
    /** How often the page shown looks whether the chat list has a new snapshot (a reference compared, no work). */
    private static final long WATCH_MS = 1000L;

    @Nullable
    private Handler main = null;
    @Nullable
    private AirQueryField query = null;
    @Nullable
    private AirSettingRow requests = null;
    @Nullable
    private View plate = null;
    @Nullable
    private RecyclerView list = null;
    @Nullable
    private LinearLayoutManager layout = null;
    @Nullable
    private View empty = null;
    @Nullable
    private TextView emptyTitle = null;
    @Nullable
    private TextView emptyHint = null;
    @Nullable
    private People people = null;
    /** The snapshot drawn last; null before the first. */
    @Nullable
    private AirRepository.Data shown = null;
    /** Between onTabShown and onTabHidden. */
    private boolean onScreen = false;
    /** A build of the list for this page is under way (the chat list had none yet). */
    private boolean building = false;
    /** The words of the search from before a rebuild, put back once the field is there. */
    @Nullable
    private String savedQuery = null;
    /** The list's scroll from before a rebuild, put back once the people are there. */
    @Nullable
    private Parcelable listState = null;

    private final Runnable watch = new Runnable()
    {
        @Override
        public void run()
        {
            if (!onScreen || main == null)
            {
                return;
            }
            final AirRepository.Data data = AirRepository.snapshot();
            if (data.loaded && data != shown)
            {
                show(data);
            }
            main.postDelayed(this, WATCH_MS);
        }
    };

    public AirContactsPage()
    {
    }

    @Override
    public void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        main = new Handler(Looper.getMainLooper());
        if (savedInstanceState != null)
        {
            savedQuery = savedInstanceState.getString(STATE_QUERY);
            listState = BundleCompat.getParcelable(savedInstanceState, STATE_LIST, Parcelable.class);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState)
    {
        return inflater.inflate(R.layout.air_contacts_page, container, false);
    }

    @Override
    public void onViewCreated(@NonNull final View view, @Nullable final Bundle savedInstanceState)
    {
        super.onViewCreated(view, savedInstanceState);
        final Context context = view.getContext();
        view.findViewById(R.id.air_contacts_new).setOnClickListener(v -> openNewContact());
        // KHANDAQ (task 56, level 4): on a person's bars the bar of the page in its roles.
        AirBars.ground(view.findViewById(R.id.air_contacts_bar), context, AirBars.BAR);
        AirBars.text(view.findViewById(R.id.air_contacts_title), context, AirBars.INK);
        AirBars.iconButton(view.findViewById(R.id.air_contacts_new), context, AirBars.INK_2);

        final AirQueryField field = AirQueryField.bind(view.findViewById(R.id.air_query));
        // KHANDAQ (QA 18.12.2026, the kit's contacts): on this page of the ground the field stands on the surface.
        field.root.setBackgroundResource(R.drawable.air_bg_query_surface);
        field.input.setHint(R.string.chat_list_search_hint);
        if (savedQuery != null)
        {
            field.input.setText(savedQuery);
            savedQuery = null;
        }
        field.input.addTextChangedListener(new TextWatcher()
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
                redraw();
            }
        });
        field.input.setOnEditorActionListener((input, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH)
            {
                keyboardDown();
                return true;
            }
            return false;
        });
        query = field;

        final AirSettingRow requestsRow = new AirSettingRow(context, getString(R.string.air_filter_requests), true)
                .icon(R.drawable.kq_ic_user_round_plus);
        requestsRow.setOnClickListener(v -> AirBand.openRequests(v.getContext()));
        final AirSettingRow newContactRow = new AirSettingRow(context, getString(R.string.air_new_contact), true)
                .icon(R.drawable.kq_ic_scan);
        newContactRow.setOnClickListener(v -> openNewContact());
        final LinearLayout rows = AirScreenKit.plateOf(context, requestsRow);
        final View rule = new View(context);
        rule.setBackgroundColor(AirUi.color(context, R.color.kq_line));
        rule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        rows.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         getResources().getDimensionPixelSize(
                                                                 R.dimen.kq_stroke_hairline)));
        rows.addView(newContactRow, AirScreenKit.matchWidth());
        final FrameLayout place = view.findViewById(R.id.air_contacts_plate);
        place.addView(rows, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));
        requests = requestsRow;
        plate = place;

        list = view.findViewById(R.id.air_contacts_list);
        layout = new LinearLayoutManager(context);
        people = new People();
        list.setLayoutManager(layout);
        list.setAdapter(people);
        // A row that changed is drawn in its place, without a cross-fade.
        list.setItemAnimator(null);
        list.addItemDecoration(new AirRowHairline(context));
        list.setClipToOutline(true);
        empty = view.findViewById(R.id.air_contacts_empty);
        emptyTitle = view.findViewById(R.id.air_contacts_empty_title);
        emptyHint = view.findViewById(R.id.air_contacts_empty_hint);
        shown = null;
        if (onScreen)
        {
            refresh();
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        final String words = query != null ? query.input.getText().toString() : savedQuery;
        if (!TextUtils.isEmpty(words))
        {
            outState.putString(STATE_QUERY, words);
        }
        final Parcelable state = ((layout != null) && (listState == null)) ? layout.onSaveInstanceState() : listState;
        if (state != null)
        {
            outState.putParcelable(STATE_LIST, state);
        }
    }

    @Override
    public void onDestroyView()
    {
        stopWatching();
        if (query != null)
        {
            savedQuery = query.input.getText().toString();
        }
        if ((layout != null) && (listState == null))
        {
            listState = layout.onSaveInstanceState();
        }
        if (list != null)
        {
            list.setAdapter(null);
        }
        query = null;
        requests = null;
        plate = null;
        list = null;
        layout = null;
        empty = null;
        emptyTitle = null;
        emptyHint = null;
        people = null;
        shown = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy()
    {
        onScreen = false;
        if (main != null)
        {
            main.removeCallbacksAndMessages(null);
        }
        super.onDestroy();
    }

    // ---- the tab ----

    @Override
    public void onTabShown()
    {
        onScreen = true;
        refresh();
        stopWatching();
        if (main != null)
        {
            main.postDelayed(watch, WATCH_MS);
        }
    }

    @Override
    public void onTabHidden()
    {
        onScreen = false;
        stopWatching();
        // The keyboard of the search goes with the page; its words stay for the next time.
        if (query != null && query.input.hasFocus())
        {
            keyboardDown();
        }
    }

    /** Contacts tapped while the page shows: back to the top of the people, at once with reduced motion. */
    @Override
    public void onTabReselected()
    {
        if (list == null)
        {
            return;
        }
        if (AirUi.reducedMotion())
        {
            list.scrollToPosition(0);
        }
        else
        {
            list.smoothScrollToPosition(0);
        }
    }

    /** Back while the search has words: the words go and the whole list is back. */
    @Override
    public boolean onTabBack()
    {
        if (query != null && query.input.length() > 0)
        {
            query.input.setText("");
            return true;
        }
        return false;
    }

    // ---- the people ----

    private void stopWatching()
    {
        if (main != null)
        {
            main.removeCallbacks(watch);
        }
    }

    /** The chat list's snapshot, or the list built once if it has not been yet. */
    private void refresh()
    {
        final Context context = getContext();
        if (context == null || getView() == null)
        {
            return;
        }
        final AirRepository.Data data = AirRepository.snapshot();
        if (data.loaded)
        {
            if (data != shown)
            {
                show(data);
            }
            return;
        }
        if (building)
        {
            return;
        }
        building = true;
        AirRepository.buildThen(context, built -> {
            building = false;
            if (onScreen && built.loaded && shown == null && getView() != null)
            {
                show(built);
            }
        });
    }

    /** The words of the search changed: the same snapshot again, through them. */
    private void redraw()
    {
        if (shown != null)
        {
            show(shown);
        }
    }

    private void show(final AirRepository.Data data)
    {
        final Context context = getContext();
        if (context == null || people == null || list == null || query == null || requests == null || plate == null
            || empty == null || emptyTitle == null || emptyHint == null || layout == null)
        {
            return;
        }
        shown = data;
        final String words = query.input.getText().toString();
        final boolean searching = !words.trim().isEmpty();
        final List<AirModel.Entry> found = people(data.entries, words, byName(context));
        people.set(found, data.photos, data.sources);
        requests.setCount(data.requests.size());
        plate.setVisibility(searching ? View.GONE : View.VISIBLE);

        final boolean none = found.isEmpty();
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        if (none)
        {
            emptyTitle.setText(searching ? R.string.air_empty_no_match_title : R.string.empty_state_contacts_title);
            emptyHint.setText(R.string.empty_state_contacts_hint);
            emptyHint.setVisibility(searching ? View.GONE : View.VISIBLE);
        }
        else if (listState != null)
        {
            layout.onRestoreInstanceState(listState);
            listState = null;
        }
    }

    private void openNewContact()
    {
        final Activity activity = getActivity();
        if (activity instanceof MainActivity)
        {
            ((MainActivity) activity).open_add_friend(null);
        }
        else if (activity != null)
        {
            activity.startActivity(new Intent(activity, AirNewContactActivity.class));
        }
    }

    /** The keyboard of the search down and the field left, so it does not come back with the page. */
    private void keyboardDown()
    {
        final Context context = getContext();
        if (context == null || query == null)
        {
            return;
        }
        final InputMethodManager keyboard = context.getSystemService(InputMethodManager.class);
        if (keyboard != null)
        {
            keyboard.hideSoftInputFromWindow(query.input.getWindowToken(), 0);
        }
        query.input.clearFocus();
    }

    /** Names in the order of the app's language, case and marks aside. */
    private static Comparator<String> byName(final Context context)
    {
        final Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        final Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.PRIMARY);
        return collator::compare;
    }

    // ---- rules (pure, AirContactsPageTest) ----

    /**
     * The people of the chat list: the persons with a conversation and the contacts without one (no group, no Saved
     * Messages), whose name holds the words of the search as Air's search reads them (case and marks aside), by name
     * and then by key so the order holds between two snapshots.
     */
    static List<AirModel.Entry> people(final List<AirModel.Entry> entries, @Nullable final String words,
                                       final Comparator<String> byName)
    {
        if (entries == null || entries.isEmpty())
        {
            return Collections.emptyList();
        }
        final String needle = AirModel.fold(words == null ? "" : words.trim());
        final List<AirModel.Entry> out = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            if (!isPerson(entry))
            {
                continue;
            }
            if (!needle.isEmpty() && !AirModel.fold(entry.title).contains(needle))
            {
                continue;
            }
            out.add(entry);
        }
        Collections.sort(out, (a, b) -> {
            final int name = byName.compare(a.title, b.title);
            return name != 0 ? name : a.id.compareTo(b.id);
        });
        return out;
    }

    static boolean isPerson(final AirModel.Entry entry)
    {
        return entry.kind == AirModel.EntryKind.DIRECT || entry.kind == AirModel.EntryKind.CONTACT;
    }

    /** The words under the name: the reach as the chat list says it; the live colour while the person is online. */
    static int reachColor(final AirModel.Entry entry)
    {
        return entry.reach.showsOnline() ? R.color.kq_live : R.color.kq_ink_2;
    }

    /**
     * Whether the row says Online with the live dot (the kit's "● Online"): a person online by either link. Whether
     * the link is direct or through a relay is in their profile, not on this list.
     */
    static boolean saysOnline(final AirModel.Reach reach)
    {
        return reach.dot(AirPresence.Tile.PERSON);
    }

    /** The words under the name: Online for a person online, else the reach as the chat list says it. */
    static String reachWords(final Context context, final AirModel.Reach reach)
    {
        return saysOnline(reach) ? context.getString(R.string.air_you_presence_online)
                                 : AirUi.reachText(context, reach);
    }

    /**
     * What TalkBack says of a row: the name isolated, then the words of the reach when there are any, after the
     * separator of the language ({@code join}).
     */
    static String spoken(final String name, final String reach, final SpokenJoin join)
    {
        final String said = AirTranscript.spokenName(name);
        return reach.isEmpty() ? said : said + join.parts + reach;
    }

    // ---- the list ----

    /** The people of the page; not private, for the tests of its rows (AirContactsRowMenuTest). */
    static final class People extends RecyclerView.Adapter<PersonHolder>
    {
        private List<AirModel.Entry> items = Collections.emptyList();
        private Map<String, ChatBubbleUiHelper.AvatarMeta> photos = Collections.emptyMap();
        private Map<String, AirRepository.Source> sources = Collections.emptyMap();

        void set(final List<AirModel.Entry> next, final Map<String, ChatBubbleUiHelper.AvatarMeta> nextPhotos,
                 final Map<String, AirRepository.Source> nextSources)
        {
            final List<AirModel.Entry> before = items;
            items = next;
            photos = nextPhotos;
            sources = nextSources;
            // KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): a snapshot comes at every change of anybody's
            // presence; only the rows that read differently are drawn again.
            AirAdapter.rowChanges(before, next).dispatchUpdatesTo(this);
        }

        @Override
        public int getItemCount()
        {
            return items.size();
        }

        @NonNull
        @Override
        public PersonHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new PersonHolder(LayoutInflater.from(parent.getContext())
                                                  .inflate(R.layout.air_contacts_row, parent, false), this);
        }

        @Override
        public void onBindViewHolder(@NonNull final PersonHolder holder, final int position)
        {
            holder.bind(items.get(position), photos);
        }

        @Nullable
        String keyOf(final String id)
        {
            final FriendList friend = friendOf(id);
            return friend == null ? null : friend.tox_public_key_string;
        }

        /** The contact of a row, as the chat list's snapshot holds them; null for one gone from it. */
        @Nullable
        FriendList friendOf(final String id)
        {
            final AirRepository.Source source = sources.get(id);
            return source == null ? null : source.friend;
        }
    }

    static final class PersonHolder extends RecyclerView.ViewHolder
    {
        private final AirTileView tile;
        private final TextView name;
        private final TextView reach;
        @Nullable
        private String id = null;
        /** The person has a conversation: their row of the chat list is not a contact's (AirFragment.onMenu asks so). */
        private boolean conversation = false;

        PersonHolder(final View view, final People people)
        {
            super(view);
            tile = view.findViewById(R.id.air_contacts_row_tile);
            name = view.findViewById(R.id.air_contacts_row_name);
            reach = view.findViewById(R.id.air_contacts_row_reach);
            AirUi.markAsButton(view);
            view.setOnClickListener(v -> {
                final String key = id == null ? null : people.keyOf(id);
                if (key != null)
                {
                    FriendListHolder.show_messagelist_acticvity_for_friend(v.getContext(), key);
                }
            });
            // KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a long press opens the menu of the person's row in the chat
            // list, the one AirFragment.onMenu opens there, without Select: this list chooses no chats. TalkBack offers
            // it as the row's long press, as on a row of the chat list.
            view.setOnLongClickListener(v -> id != null
                                             && FriendListHolder.show_row_menu(v, people.friendOf(id), conversation,
                                                                               null));
        }

        void bind(final AirModel.Entry entry, final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
        {
            final Context context = itemView.getContext();
            // The dot fades only when the same person's presence changes, never when a holder is reused for another.
            final boolean same = entry.id.equals(id);
            id = entry.id;
            conversation = entry.kind != AirModel.EntryKind.CONTACT;
            AirAdapter.bindTile(tile, entry, photos);
            tile.setPresence(entry.presenceDot(), AirUi.color(context, R.color.kq_surface), same);
            name.setText(AirAdapter.peopleWords(context, entry.title, KqType.SEMIBOLD));
            final String words = reachWords(context, entry.reach);
            reach.setText(words);
            reach.setTextColor(AirUi.color(context, reachColor(entry)));
            // The live dot before Online; TalkBack reads the words only.
            reach.setCompoundDrawablesRelativeWithIntrinsicBounds(saysOnline(entry.reach) ? R.drawable.air_bg_dot : 0,
                                                                  0, 0, 0);
            reach.setVisibility(words.isEmpty() ? View.GONE : View.VISIBLE);
            itemView.setContentDescription(spoken(entry.title, words, SpokenJoin.of(context)));
        }
    }
}

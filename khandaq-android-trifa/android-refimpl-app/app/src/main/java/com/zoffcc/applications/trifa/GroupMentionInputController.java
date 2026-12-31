package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.PopupWindow;

import com.vanniktech.emoji.EmojiEditText;

import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperGroup.collect_group_members_for_display;
import static com.zoffcc.applications.trifa.HelperGroup.dedupe_group_members_for_display;

/** @mention autocomplete popup for group chat input. */
final class GroupMentionInputController
{
    interface GroupIdProvider
    {
        String getGroupId();
    }

    private Activity activity;
    private EmojiEditText inputField;
    private View anchorView;
    private GroupIdProvider groupIdProvider;
    private PopupWindow popupWindow;
    private RecyclerView mentionList;
    private MentionAdapter adapter;
    private int mentionStart = -1;
    private boolean suppressWatcher;
    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the members online, by their keys in upper case, as the header of
     * the conversation counts them (AirGroupPanel.show); nobody before its first read and while our node is offline.
     */
    private Set<String> online = Collections.emptySet();
    /**
     * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): the founder and the moderators by their key, from the
     * header's read, while the group's member list is hidden from us; empty otherwise.
     */
    private Set<String> managers = Collections.emptySet();
    /**
     * KHANDAQ (task 48): the members of the "@" being typed, read when it was typed and kept while its query is. Each
     * letter after it read them all again, on the main thread: toxcore's list and a query of the database for each.
     */
    private AtMembers atMembers;
    /**
     * KHANDAQ (GRP-38): how long the list's window is in sight before it says its number. A screen reader hears no
     * change of a window that comes before its first frame is on the screen, a little after the app draws it.
     */
    static final long SHOWN_MS = 500L;
    /**
     * KHANDAQ (GRP-38, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): how many members the list offers, said by its plate
     * (group_mention_picker) once its window has been in sight for {@link #SHOWN_MS}, and again as a letter changes
     * that number; the focus stays in the field where the person types.
     */
    private SpokenOnce listSpoken;
    /** The number the list says, or waits to say; -1 while it is not up. */
    private int spokenCount = -1;
    /** Whether the words of a list that came wait for its window: to come into sight, then {@link #SHOWN_MS}. */
    private boolean waitsForWindow = false;
    private final ViewTreeObserver.OnPreDrawListener untilInSight = this::untilInSight;
    private final Runnable sayOnceShown = this::sayOnceShown;

    void bind(final Activity activity,
              final EmojiEditText inputField,
              final View anchorView,
              final GroupIdProvider groupIdProvider)
    {
        this.activity = activity;
        this.inputField = inputField;
        this.anchorView = anchorView;
        this.groupIdProvider = groupIdProvider;

        final View content = LayoutInflater.from(activity).inflate(R.layout.group_mention_picker, null, false);
        mentionList = content.findViewById(R.id.group_mention_list);
        mentionList.setLayoutManager(new LinearLayoutManager(activity));
        // KHANDAQ (redesign v2, C04): the kit's hairlines between the member rows.
        mentionList.addItemDecoration(new AirRowHairline(activity));
        adapter = new MentionAdapter(this::insertMention);
        mentionList.setAdapter(adapter);

        popupWindow = new PopupWindow(content,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                false);
        popupWindow.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popupWindow.setOutsideTouchable(true);
        // KHANDAQ (26.11.2026): Air's plate carries its own line instead of a shadow (air_bg_mention_list).
        popupWindow.setElevation(0f);
        // KHANDAQ (GRP-38): the plate says the number. A text view is important for accessibility from the start; the
        // plate is made so, or its first words would go out as a change of what it holds, which SpokenOnce holds back.
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        listSpoken = new SpokenOnce(content);

        inputField.addTextChangedListener(new TextWatcher()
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
                if (suppressWatcher)
                {
                    return;
                }
                updateMentionQuery(s);
            }
        });
    }

    /**
     * KHANDAQ (PRS-01): the group as the header of the conversation shows it now. In an open list the members who came
     * online or went say it in their rows, and none moves.
     */
    void showGroup(final AirGroupPanel.Snapshot group)
    {
        online = onlineKeys(group.members, AirNetworkActivity.stateNow());
        managers = group.listHidden ? group.managers : Collections.emptySet();
        if (adapter != null)
        {
            adapter.showOnline(online);
        }
    }

    /** The keys of the members with the online dot (AirPresence), none of them ours. */
    static Set<String> onlineKeys(final List<AirGroupModel.Member> members, final AirModel.NetworkState ownNode)
    {
        final Set<String> keys = new HashSet<>();
        for (final AirGroupModel.Member member : members)
        {
            if (AirPresence.dot(member.self ? AirPresence.Tile.OWN : AirPresence.Tile.MEMBER, member.online,
                                AirConversationModel.nodeOnline(ownNode), member.approximate))
            {
                keys.add(member.publicKey);
            }
        }
        return keys;
    }

    private static boolean isOnline(final Set<String> keys, final HelperGroup.GroupMemberDisplay member)
    {
        return member.pubkey != null && keys.contains(member.pubkey.trim().toUpperCase(Locale.ROOT));
    }

    void dismiss()
    {
        hide();
        // KHANDAQ (task 48): and its "@" is over: the next one reads the members again.
        atMembers = null;
    }

    /** KHANDAQ (task 48): the list hidden while its "@" goes on: no member matches the query yet. */
    private void hide()
    {
        // KHANDAQ (GRP-38): nothing of its number waits as it goes; a list that comes again says it again.
        forgetCount();
        if (popupWindow != null && popupWindow.isShowing())
        {
            popupWindow.dismiss();
        }
        mentionStart = -1;
    }

    private void updateMentionQuery(final Editable text)
    {
        if (inputField == null || text == null)
        {
            dismiss();
            return;
        }

        final int cursor = Math.max(0, inputField.getSelectionStart());
        if (cursor <= 0)
        {
            dismiss();
            return;
        }

        int atIndex = -1;
        for (int i = cursor - 1; i >= 0; i--)
        {
            final char c = text.charAt(i);
            if (c == '@')
            {
                if (i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1)))
                {
                    atIndex = i;
                }
                break;
            }
            if (Character.isWhitespace(c))
            {
                break;
            }
        }

        if (atIndex < 0)
        {
            dismiss();
            return;
        }

        mentionStart = atIndex;
        final String query = text.subSequence(atIndex + 1, cursor).toString();
        if (query.contains("\n") || query.contains(" "))
        {
            dismiss();
            return;
        }

        final String groupId = groupIdProvider == null ? null : groupIdProvider.getGroupId();
        if (groupId == null || groupId.equals("-1"))
        {
            dismiss();
            return;
        }

        // The handles are made from every member of the group, so a twin's handle does not depend on who the
        // query leaves in the list; the list, the row and the inserted text all take theirs from this map.
        final AtMembers read = membersOf(groupId, atIndex);
        final List<HelperGroup.GroupMemberDisplay> all = read.all;
        final Map<String, String> handles = read.handles;
        // KHANDAQ (PRS-01): online first by the same word as the dot on their tiles.
        final Set<String> now = online;
        List<HelperGroup.GroupMemberDisplay> filtered = matchingMembers(all, handles, query,
                                                                        member -> isOnline(now, member));
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): while the list is hidden from us, the founder, the
        // moderators and the authors this device keeps in the group's log; a mention typed by hand stays one.
        if (GroupHiddenList.hiddenFrom(groupId))
        {
            filtered = mentionable(filtered, managers, GroupHiddenList.authors(groupId));
        }
        if (filtered.isEmpty())
        {
            // KHANDAQ (task 48): its "@" goes on; a letter taken back may match again.
            hide();
            return;
        }

        adapter.setMembers(filtered, handles, now);
        showPopup();
    }

    /** KHANDAQ (task 48): the members of the "@" at {@code at} in the group's field, read once for it. */
    private AtMembers membersOf(final String groupId, final int at)
    {
        if (atMembers == null || atMembers.at != at || !atMembers.groupId.equals(groupId))
        {
            atMembers = new AtMembers(groupId, at,
                                      dedupe_group_members_for_display(collect_group_members_for_display(groupId)));
        }
        return atMembers;
    }

    /** KHANDAQ (task 48): the members of one "@", and their handles, as they were when it was typed. */
    static final class AtMembers
    {
        final String groupId;
        final int at;
        final List<HelperGroup.GroupMemberDisplay> all;
        final Map<String, String> handles;

        AtMembers(final String groupId, final int at, final List<HelperGroup.GroupMemberDisplay> all)
        {
            this.groupId = groupId;
            this.at = at;
            this.all = all;
            this.handles = GroupMentionHelper.mentionHandles(all);
        }
    }

    /**
     * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): of the members "@" offers, in their order, those a member
     * who sees the list hidden may still pick: the founder, the moderators ({@code managers}) and the authors of a
     * message this device keeps in the group's log ({@code authors}), keys in upper case.
     */
    static List<HelperGroup.GroupMemberDisplay> mentionable(final List<HelperGroup.GroupMemberDisplay> members,
                                                            final Set<String> managers, final Set<String> authors)
    {
        final List<HelperGroup.GroupMemberDisplay> kept = new ArrayList<>();
        for (final HelperGroup.GroupMemberDisplay member : members)
        {
            final String key = member == null || member.pubkey == null ? ""
                                                                     : member.pubkey.trim().toUpperCase(Locale.ROOT);
            if (!key.isEmpty() && GroupHiddenListRules.mentionable(true, managers.contains(key), authors.contains(key)))
            {
                kept.add(member);
            }
        }
        return kept;
    }

    static List<HelperGroup.GroupMemberDisplay> matchingMembers(final List<HelperGroup.GroupMemberDisplay> all,
                                                                final String query)
    {
        return matchingMembers(all, GroupMentionHelper.mentionHandles(all), query, member -> member.online);
    }

    /**
     * KHANDAQ (26.11.2026): the members a query after "@" offers, as Telegram does: yourself left out, a
     * handle that starts with the query or a name that holds it, in any script, without regard to case or
     * accents; online first, then by name.
     */
    static List<HelperGroup.GroupMemberDisplay> matchingMembers(final List<HelperGroup.GroupMemberDisplay> all,
                                                                final Map<String, String> handles,
                                                                final String query,
                                                                final Predicate<HelperGroup.GroupMemberDisplay> online)
    {
        final List<HelperGroup.GroupMemberDisplay> result = new ArrayList<>();
        final String q = fold(query);
        for (int i = 0; i < all.size(); i++)
        {
            final HelperGroup.GroupMemberDisplay member = all.get(i);
            if (member == null || member.self)
            {
                continue;
            }

            final String handle = GroupMentionHelper.handleOf(handles, member);
            if (q.isEmpty() || fold(handle).startsWith(q) || fold(member.name).contains(q))
            {
                result.add(member);
            }
        }

        final Collator byName = Collator.getInstance();
        byName.setStrength(Collator.PRIMARY);
        Collections.sort(result, (a, b) -> {
            if (online.test(a) != online.test(b))
            {
                return online.test(a) ? -1 : 1;
            }
            return byName.compare(a.name == null ? "" : a.name, b.name == null ? "" : b.name);
        });
        return result;
    }

    /** Lower case without accents, for matching what is typed after "@" in any script. */
    static String fold(final String text)
    {
        if (text == null || text.isEmpty())
        {
            return "";
        }
        final String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        final StringBuilder sb = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++)
        {
            final char c = decomposed.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK)
            {
                sb.append(c);
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private void showPopup()
    {
        if (popupWindow == null || anchorView == null || activity == null)
        {
            return;
        }

        // KHANDAQ (26.11.2026): as high as its rows, up to four and a half, so a fifth shows there is more to
        // scroll; one member used to stand in a plate as high as five.
        final int row = activity.getResources().getDimensionPixelSize(R.dimen.group_mention_row_height);
        final int padding = mentionList.getPaddingTop() + mentionList.getPaddingBottom();
        final int maxHeight = row * 9 / 2 + padding;
        mentionList.getLayoutParams().height = adapter.getItemCount() > 4 ? maxHeight
                                                                          : ViewGroup.LayoutParams.WRAP_CONTENT;
        mentionList.requestLayout();

        anchorView.post(() -> {
            final View content = popupWindow.getContentView();
            content.measure(
                    View.MeasureSpec.makeMeasureSpec(anchorView.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
            final int popupHeight = content.getMeasuredHeight();
            // KHANDAQ (GRP-38): the list stays in its window as a letter narrows it, moved to stand over the field
            // again: a window shown anew at each letter would say the number anew at each.
            final boolean comes = !popupWindow.isShowing();
            if (comes)
            {
                // Nothing of the plate is told on its way into sight, before its words.
                listSpoken.hold();
                popupWindow.showAsDropDown(anchorView, 0, -(anchorView.getHeight() + popupHeight));
            }
            else
            {
                popupWindow.update(anchorView, 0, -(anchorView.getHeight() + popupHeight), -1, -1);
            }
            // KHANDAQ (task 18, A12b): Block screenshots covers the list of members as the screen under it.
            ScreenshotGuard.mark(popupWindow);
            sayCount(comes);
        });
    }

    /**
     * KHANDAQ (GRP-38, docs/SPOKEN.md section 4): the number of members the list offers, said by its plate when the
     * list comes or a letter changed that number: by a list that comes once its window has been in sight for
     * {@link #SHOWN_MS}, by one that stays at once. A letter that keeps the number says nothing.
     */
    private void sayCount(final boolean comes)
    {
        final int offered = adapter.getItemCount();
        if (comes)
        {
            forgetCount();
            spokenCount = offered;
            waitsForWindow = true;
            popupWindow.getContentView().getViewTreeObserver().addOnPreDrawListener(untilInSight);
            return;
        }
        if (offered == spokenCount)
        {
            return;
        }
        spokenCount = offered;
        if (!waitsForWindow)
        {
            listSpoken.say(membersWords(offered));
        }
    }

    /** Each frame of the list's window until it is in sight: then its words wait {@link #SHOWN_MS} more. */
    private boolean untilInSight()
    {
        final View content = popupWindow.getContentView();
        if (content.isAttachedToWindow() && (content.getWindowVisibility() == View.VISIBLE) && content.isShown())
        {
            content.getViewTreeObserver().removeOnPreDrawListener(untilInSight);
            anchorView.postDelayed(sayOnceShown, SHOWN_MS);
        }
        return true;
    }

    /** The words of a list that came, its window in sight for {@link #SHOWN_MS}: the number it offers by then. */
    private void sayOnceShown()
    {
        waitsForWindow = false;
        if (popupWindow.isShowing() && (spokenCount > 0))
        {
            listSpoken.say(membersWords(spokenCount));
        }
    }

    /** Nothing of the list's number waits any more: the list goes, or comes anew. */
    private void forgetCount()
    {
        if (popupWindow == null)
        {
            return;
        }
        popupWindow.getContentView().getViewTreeObserver().removeOnPreDrawListener(untilInSight);
        anchorView.removeCallbacks(sayOnceShown);
        waitsForWindow = false;
        spokenCount = -1;
    }

    /** "3 members", "1 member". */
    private String membersWords(final int count)
    {
        return activity.getResources().getQuantityString(R.plurals.air_group_members_count, count, count);
    }

    private void insertMention(final HelperGroup.GroupMemberDisplay member)
    {
        if (inputField == null || mentionStart < 0 || member == null)
        {
            dismiss();
            return;
        }

        final Editable editable = inputField.getText();
        if (editable == null)
        {
            dismiss();
            return;
        }

        final int cursor = Math.max(mentionStart, inputField.getSelectionStart());
        final String handle = adapter.handleOf(member);
        final String token = GroupMentionHelper.insertMentionToken(handle);

        suppressWatcher = true;
        try
        {
            editable.replace(mentionStart, cursor, token);
            inputField.setSelection(mentionStart + token.length());
        }
        finally
        {
            suppressWatcher = false;
        }

        dismiss();
    }

    /**
     * KHANDAQ (UX-1): a member of the list as TalkBack says it, the name and the handle each isolated, so that an
     * Arabic one does not turn the line of an English interface, nor a Latin one an Arabic line (docs/NAMES.md §6.2);
     * between them the separator of the language ({@code join}).
     */
    static String spokenMember(final String name, final String handle, final SpokenJoin join)
    {
        return NameRules.isolate(name) + join.parts + NameRules.isolate("@" + handle);
    }

    static final class MentionAdapter extends RecyclerView.Adapter<MentionAdapter.Holder>
    {
        /** The payload of a row whose member came online or went ({@link #showOnline}). */
        private static final Object ONLINE = new Object();

        private final List<HelperGroup.GroupMemberDisplay> members = new ArrayList<>();
        private final Consumer<HelperGroup.GroupMemberDisplay> choose;
        private Map<String, String> handles = new HashMap<>();
        private Set<String> online = Collections.emptySet();

        MentionAdapter(final Consumer<HelperGroup.GroupMemberDisplay> choose)
        {
            this.choose = choose;
        }

        void setMembers(final List<HelperGroup.GroupMemberDisplay> items, final Map<String, String> byKey,
                        final Set<String> onlineKeys)
        {
            members.clear();
            if (items != null)
            {
                members.addAll(items);
            }
            handles = byKey == null ? new HashMap<>() : byKey;
            online = onlineKeys;
            notifyDataSetChanged();
        }

        /**
         * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): who is online now, by key: only the rows of the
         * members who came online or went are drawn again, each in its place.
         */
        void showOnline(final Set<String> onlineKeys)
        {
            final Set<String> before = online;
            online = onlineKeys;
            for (int i = 0; i < members.size(); i++)
            {
                if (isOnline(before, members.get(i)) != isOnline(onlineKeys, members.get(i)))
                {
                    notifyItemChanged(i, ONLINE);
                }
            }
        }

        String handleOf(final HelperGroup.GroupMemberDisplay member)
        {
            return GroupMentionHelper.handleOf(handles, member);
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.group_mention_picker_row, parent, false);
            return new Holder(row);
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
            bindOnline(holder, members.get(position), true);
        }

        /** KHANDAQ (PRS-01): the online dot, its ring in the ground of the list; the row has no words for it. */
        private void bindOnline(final Holder holder, final HelperGroup.GroupMemberDisplay member, final boolean stood)
        {
            final Context context = holder.itemView.getContext();
            final boolean dot = isOnline(online, member);
            holder.tile.setPresence(dot, AirUi.color(context, R.color.kq_raised), stood);
            final String handle = handleOf(member);
            final SpokenJoin join = SpokenJoin.of(context);
            final String spoken = spokenMember(displayName(member, handle), handle, join);
            holder.itemView.setContentDescription(dot ? spoken + join.parts + context.getString(R.string.air_reach_live)
                                                      : spoken);
        }

        private static String displayName(final HelperGroup.GroupMemberDisplay member, final String handle)
        {
            final String displayName = member.name == null ? handle : member.name;
            final int paren = displayName.indexOf(" (");
            return paren > 0 ? displayName.substring(0, paren) : displayName;
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            final HelperGroup.GroupMemberDisplay member = members.get(position);
            final String handle = handleOf(member);
            final String displayName = displayName(member, handle);

            holder.nameView.setText(displayName);
            holder.handleView.setText("@" + handle);
            // The member's tile, in the tone the group's own tiles give them (keyed on the member key).
            holder.tile.bind(AirTileView.Kind.PERSON, displayName,
                             AirModel.Tone.index(member.pubkey == null || member.pubkey.isEmpty() ? displayName
                                                                                                   : member.pubkey));
            bindOnline(holder, member, false);
            holder.itemView.setOnClickListener(v -> choose.accept(member));
        }

        @Override
        public int getItemCount()
        {
            return members.size();
        }

        static final class Holder extends RecyclerView.ViewHolder
        {
            final AirTileView tile;
            final android.widget.TextView nameView;
            final android.widget.TextView handleView;

            Holder(final View itemView)
            {
                super(itemView);
                tile = itemView.findViewById(R.id.group_mention_tile);
                nameView = itemView.findViewById(R.id.group_mention_name);
                handleView = itemView.findViewById(R.id.group_mention_handle);
            }
        }
    }
}

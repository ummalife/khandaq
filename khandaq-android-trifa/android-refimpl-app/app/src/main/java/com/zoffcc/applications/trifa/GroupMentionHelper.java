package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import androidx.annotation.Nullable;

import com.luseen.autolinklibrary.AutoLinkOnClickListener;
import com.luseen.autolinklibrary.EmojiTextViewLinks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.HelperGroup.collect_group_members_for_display;
import static com.zoffcc.applications.trifa.HelperGroup.dedupe_group_members_for_display;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_public_key;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;

/** Encode/decode @mention metadata in group message text (wire + local DB). */
final class GroupMentionHelper
{
    static final String MENTION_BLOCK_PREFIX = "[KQ|m|";
    static final String MENTION_BLOCK_SUFFIX = "][KQ/m]";

    /**
     * KHANDAQ (26.11.2026): a mention is "@" and a handle in any script, as handles are made from names in
     * any script (mentionHandleFromName). It was ASCII only, so a Cyrillic or Arabic handle picked from the
     * list went out without the mention block: no mark and no notification on the other side.
     */
    static final Pattern MENTION_TOKEN = Pattern.compile("@([\\p{L}\\p{M}\\p{N}_]+)");

    static final class MentionEntry
    {
        public String pubkey;
        public String handle;
    }

    static final class ParsedGroupText
    {
        @Nullable
        public MessageReplyHelper.ReplyMeta reply;
        public List<MentionEntry> mentions = new ArrayList<>();
        public String bodyText = "";
    }

    private GroupMentionHelper()
    {
    }

    static ParsedGroupText parse(final String rawText)
    {
        return withMentions(MessageReplyHelper.parse(rawText));
    }

    /**
     * The mentions at the start of what the head of a reply leaves (parse). KHANDAQ (GRP-16): after the block of a
     * topic, which MessageReplyHelper.parse reads first.
     */
    static ParsedGroupText withMentions(final MessageReplyHelper.ParsedMessage replyParsed)
    {
        final ParsedGroupText parsed = new ParsedGroupText();
        parsed.reply = replyParsed.reply;

        String body = replyParsed.bodyText == null ? "" : replyParsed.bodyText;
        if (body.startsWith(MENTION_BLOCK_PREFIX))
        {
            final int blockEnd = body.indexOf(MENTION_BLOCK_SUFFIX);
            if (blockEnd > 0)
            {
                final String payload = body.substring(MENTION_BLOCK_PREFIX.length(), blockEnd);
                parsed.mentions = parseMentionPayload(payload);
                final int bodyStart = blockEnd + MENTION_BLOCK_SUFFIX.length();
                body = bodyStart < body.length() ? trimLeading(body.substring(bodyStart)) : "";
            }
            else
            {
                final int lineEnd = body.indexOf('\n');
                body = lineEnd >= 0 ? trimLeading(body.substring(lineEnd + 1)) : "";
            }
        }

        parsed.bodyText = body;
        return parsed;
    }

    /** KHANDAQ (#T5): clean a stored raw message text for the clipboard — strips the reply header
     *  ([KQ|…][KQ/end]) and the @mention block ([KQ|m|…][KQ/m]) so Copy yields only the visible text
     *  instead of leaking the raw wire markers (which then paste back into the input field). */
    static String cleanForClipboard(final String rawText)
    {
        if (rawText == null)
        {
            return "";
        }
        final String body = parse(rawText).bodyText;
        return body == null ? rawText : body;
    }

    static String encodeMentionsBlock(final String bodyText, final List<MentionEntry> mentions)
    {
        if (mentions == null || mentions.isEmpty())
        {
            return bodyText == null ? "" : bodyText;
        }

        final StringBuilder sb = new StringBuilder();
        sb.append(MENTION_BLOCK_PREFIX);
        for (int i = 0; i < mentions.size(); i++)
        {
            if (i > 0)
            {
                sb.append(';');
            }
            final MentionEntry entry = mentions.get(i);
            sb.append(sanitizeField(entry.pubkey)).append(':').append(sanitizeField(entry.handle));
        }
        sb.append(MENTION_BLOCK_SUFFIX).append('\n');
        sb.append(bodyText == null ? "" : bodyText);
        return sb.toString();
    }

    static List<MentionEntry> collectMentionsForOutgoing(final String bodyText, final String groupIdentifier)
    {
        final List<MentionEntry> result = new ArrayList<>();
        if (TextUtils.isEmpty(bodyText) || TextUtils.isEmpty(groupIdentifier))
        {
            return result;
        }

        // KHANDAQ (ANR, 2026-08-26): the member walk below enumerates every peer in the group,
        // with JNI and SQLCipher behind it, and it ran on the main thread for every outgoing group
        // message - including the overwhelming majority that mention nobody. MENTION_TOKEN starts
        // with a literal '@' and so cannot match without one, which makes this guard exactly
        // equivalent to running the walk and finding nothing.
        if (bodyText.indexOf('@') < 0)
        {
            return result;
        }

        final List<HelperGroup.GroupMemberDisplay> members =
                dedupe_group_members_for_display(collect_group_members_for_display(groupIdentifier));
        final Map<String, String> handles = mentionHandles(members);
        final Matcher matcher = MENTION_TOKEN.matcher(bodyText);
        final Set<String> seenPubkeys = new HashSet<>();

        while (matcher.find())
        {
            final String token = matcher.group(1);
            if (token == null || token.isEmpty())
            {
                continue;
            }

            final String pubkeyKey = keyOfHandle(handles, token);
            if (pubkeyKey == null)
            {
                continue;
            }
            if (seenPubkeys.contains(pubkeyKey))
            {
                continue;
            }
            seenPubkeys.add(pubkeyKey);

            final MentionEntry entry = new MentionEntry();
            entry.pubkey = pubkeyKey;
            entry.handle = token;
            result.add(entry);
        }

        return result;
    }

    /** Key characters a handle two members would share gets: 4, and 8 when that still leaves two alike. */
    private static final int SHORT_KEY_DIGITS = 4;
    private static final int LONG_KEY_DIGITS = 8;

    /**
     * KHANDAQ (26.11.2026): the handle of every member, by the member's key in upper case, made as iOS and
     * desktop make them (DESIGN-group-contacts-private-mentions.md): the handle of the name, else "u" and the
     * first 8 characters of the key. A handle two members would share, in any case of its letters, gets "_" and
     * the first 4 characters of the key for each of them, and 8 when that still leaves two alike.
     *
     * The first member used to keep the bare handle and the next one got the suffix, so the handle followed
     * the order of the list. And the list, the inserted text and the mention block each made their own: the
     * list offered "@Ali" for both twins, the second one picked went out as "@Ali", and the block named the first.
     * One map, in no order, names everyone alike on every client and in every place here.
     */
    static Map<String, String> mentionHandles(@Nullable final List<HelperGroup.GroupMemberDisplay> members)
    {
        final Map<String, String> base = new LinkedHashMap<>();
        if (members != null)
        {
            for (final HelperGroup.GroupMemberDisplay member : members)
            {
                final String key = keyOf(member);
                if (key == null || base.containsKey(key))
                {
                    continue;
                }
                final String handle = nameHandleOf(member);
                base.put(key, handle.isEmpty() ? NameRules.mentionHandle("", key) : handle);
            }
        }
        final Map<String, String> handles = new LinkedHashMap<>(base);
        for (final int digits : new int[]{SHORT_KEY_DIGITS, LONG_KEY_DIGITS})
        {
            final Map<String, Integer> uses = new HashMap<>();
            for (final String handle : handles.values())
            {
                final String folded = handle.toLowerCase(Locale.ROOT);
                final Integer seen = uses.get(folded);
                uses.put(folded, seen == null ? 1 : seen + 1);
            }
            for (final Map.Entry<String, String> entry : handles.entrySet())
            {
                final Integer seen = uses.get(entry.getValue().toLowerCase(Locale.ROOT));
                if (seen != null && seen > 1)
                {
                    entry.setValue(base.get(entry.getKey()) + "_" + head(entry.getKey(), digits));
                }
            }
        }
        return handles;
    }

    /** The handle of this member in that map, or the handle of their name when the map does not have them. */
    static String handleOf(final Map<String, String> handles, final HelperGroup.GroupMemberDisplay member)
    {
        final String key = keyOf(member);
        final String handle = key == null ? null : handles.get(key);
        if (handle != null)
        {
            return handle;
        }
        final String fromName = member == null ? "" : nameHandleOf(member);
        return fromName.isEmpty() ? "user" : fromName;
    }

    /**
     * KHANDAQ (docs/NAMES.md §4): the handle of a member's name, without the tag of a same name (§5.5) and the
     * "(You)" of our own row; "" for a member without a name (its label, "Member #A1B2C3", makes no handle).
     */
    private static String nameHandleOf(final HelperGroup.GroupMemberDisplay member)
    {
        String name = HelperGroup.untagged_member_name(member);
        if (name == null)
        {
            return "";
        }
        final int paren = name.indexOf(" (");
        if (paren > 0)
        {
            name = name.substring(0, paren);
        }
        if (HelperGroup.is_short_hex_peer_id(name, member.pubkey))
        {
            return "";
        }
        return mentionHandleFromName(name);
    }

    private static final Pattern KEY_HEX = Pattern.compile("[0-9A-Fa-f]{64}");

    /**
     * KHANDAQ (docs/NAMES.md §4): the entries of a received [KQ|m|key:handle] block this client may use: a key of 64
     * hex, a handle incoming_handle accepts, and that handle the one this client derives for that key's member
     * ({@code handles}, from mentionHandles). Any other entry is left out, and its "@…" stays plain text.
     */
    static List<MentionEntry> acceptedMentions(@Nullable final List<MentionEntry> entries,
                                               @Nullable final Map<String, String> handles)
    {
        final List<MentionEntry> accepted = new ArrayList<>();
        if (entries == null || handles == null)
        {
            return accepted;
        }
        for (final MentionEntry entry : entries)
        {
            if (entry == null || entry.pubkey == null || !KEY_HEX.matcher(entry.pubkey).matches())
            {
                continue;
            }
            final String handle = NameRules.incomingHandle(entry.handle);
            final String derived = handles.get(entry.pubkey.toUpperCase(Locale.ROOT));
            if (handle != null && handle.equals(derived))
            {
                accepted.add(entry);
            }
        }
        return accepted;
    }

    /**
     * Whether the block of a received text names {@code key} by an entry §4 lets us use. Reads the member list. KHANDAQ
     * (GRP-38): no place of the app asks it now (mentionsUs); it stays as it was, with its tests.
     */
    static boolean blockNamesKey(@Nullable final ParsedGroupText parsed, @Nullable final String groupIdentifier,
                                 @Nullable final String key)
    {
        if (parsed == null || parsed.mentions.isEmpty() || TextUtils.isEmpty(groupIdentifier) || key == null)
        {
            return false;
        }
        final Map<String, String> handles = mentionHandles(
                dedupe_group_members_for_display(collect_group_members_for_display(groupIdentifier)));
        for (final MentionEntry entry : acceptedMentions(parsed.mentions, handles))
        {
            if (entry.pubkey.equalsIgnoreCase(key))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (parity GRP-08, docs/DESIGN-group-mentions-hidden.md section 1): whether a block lists a key this profile
     * had in the group before {@code selfKey}, the one it has now (OwnGroupKeys). Such a key names us by itself, as the
     * chat list counts it (GRP-15, docs/DESIGN-chatlist-badges.md 2.2): no member has it now, so no handle can be
     * derived for it (docs/NAMES.md §4, which the key we have now still goes by). Without a key now, none does.
     */
    static boolean listsPreviousOwnKey(@Nullable final List<MentionEntry> entries,
                                       @Nullable final String groupIdentifier, @Nullable final String selfKey)
    {
        if (entries == null || entries.isEmpty() || TextUtils.isEmpty(groupIdentifier) || TextUtils.isEmpty(selfKey))
        {
            return false;
        }
        final List<String> ours = OwnGroupKeys.keysOf(groupIdentifier);
        for (final MentionEntry entry : entries)
        {
            if (entry != null && OwnGroupKeys.isPrevious(ours, selfKey, entry.pubkey))
            {
                return true;
            }
        }
        return false;
    }

    /** The key whose handle the token is, without regard to case; of two alike, the lower key, as on iOS. */
    @Nullable
    static String keyOfHandle(final Map<String, String> handles, @Nullable final String token)
    {
        if (token == null || token.isEmpty())
        {
            return null;
        }
        for (final Map.Entry<String, String> entry : new TreeMap<>(handles).entrySet())
        {
            if (entry.getValue().equalsIgnoreCase(token))
            {
                return entry.getKey();
            }
        }
        return null;
    }

    @Nullable
    private static String keyOf(@Nullable final HelperGroup.GroupMemberDisplay member)
    {
        if (member == null || member.pubkey == null)
        {
            return null;
        }
        final String key = member.pubkey.trim().toUpperCase(Locale.ROOT);
        return key.isEmpty() ? null : key;
    }

    private static String head(final String key, final int digits)
    {
        return key.length() <= digits ? key : key.substring(0, digits);
    }

    static String mentionHandleFromName(@Nullable final String displayName)
    {
        if (displayName == null || displayName.isEmpty())
        {
            return "";
        }

        String stripped = displayName;
        final int paren = stripped.indexOf(" (");
        if (paren > 0)
        {
            stripped = stripped.substring(0, paren);
        }

        // KHANDAQ (docs/NAMES.md §4): as every client derives it, from the CLEANED name: its words joined with "_"
        // (a mark stays with its letter); "" for a name that cleans to nothing.
        final String clean = NameRules.sanitizeIncomingName(stripped);
        return clean.isEmpty() ? "" : NameRules.mentionHandle(clean, null);
    }

    static String insertMentionToken(final String handle)
    {
        return "@" + handle + " ";
    }

    /**
     * KHANDAQ (26.11.2026): a text whose block does not name us mentions us by a whole @token that is our handle,
     * or the handle of our name: a sender that made handles in the order of its list wrote a twin's bare handle,
     * and an older one sent a Cyrillic mention with no block at all. A token the block already gave to someone
     * else is theirs, and "@Ali" is not found inside "@Alina" any more.
     * KHANDAQ (GRP-38): no place of the app asks it now (mentionsUs); it stays as it was, with its tests.
     */
    static boolean mentionsSelfByText(final ParsedGroupText parsed, final String selfHandle,
                                      @Nullable final String selfNameHandle)
    {
        if (parsed == null || parsed.bodyText == null || selfHandle == null || selfHandle.isEmpty())
        {
            return false;
        }
        final Set<String> taken = new HashSet<>();
        for (final MentionEntry entry : parsed.mentions)
        {
            if (entry.handle != null)
            {
                taken.add(entry.handle.toLowerCase(Locale.ROOT));
            }
        }
        final Matcher tokens = MENTION_TOKEN.matcher(parsed.bodyText);
        while (tokens.find())
        {
            final String token = tokens.group(1);
            if (taken.contains(token.toLowerCase(Locale.ROOT)))
            {
                continue;
            }
            if (token.equalsIgnoreCase(selfHandle)
                    || (selfNameHandle != null && !selfNameHandle.isEmpty() && token.equalsIgnoreCase(selfNameHandle)))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a text that came to the group mentions us (mentionsUs), with our key there as toxcore gives it now. Every
     * receive path asks it: the notification and its words, the switch Only when someone mentions you, the mute of the
     * group and of a topic, and the pace of toxcore.
     */
    static boolean isSelfMentioned(final String rawText, final String groupIdentifier)
    {
        if (TextUtils.isEmpty(rawText) || TextUtils.isEmpty(groupIdentifier))
        {
            return false;
        }
        // KHANDAQ (task 48): a text with no "@" and no block of mentions names nobody (mentionsUs). It read every
        // member of the group all the same, for each message that came, on toxcore's thread.
        if ((rawText.indexOf('@') < 0) && !rawText.contains(MENTION_BLOCK_PREFIX))
        {
            return false;
        }

        try
        {
            return mentionsUs(rawText, groupIdentifier, tox_group_self_get_public_key(
                    tox_group_by_groupid__wrapper(groupIdentifier)).toUpperCase(Locale.ENGLISH));
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1, tools/groups/mention_vectors.json): whether a
     * text of another member of the group mentions us, {@code selfKey} our key there now as toxcore gives it.
     *
     * <p>By its block: an entry of our key with a handle of ours, or one of a key this profile had in the group before
     * a rejoin (OwnGroupKeys), by itself and with no member read. By its own words: a whole token that is a handle of
     * ours, unless an entry of the block gives that token to another key. An entry counts with a key of 64 hex and a
     * handle NameRules.incomingHandle takes, whatever handle this device makes for its key: the sender says whom the
     * token names. A handle of ours is the handle of the name of our row in the group, alone or with "_" and the first
     * 4 or 8 hex of our key, in any case of its letters (NameRules.foldedCase): our handle here is one of them, and a
     * device that lists other members makes another. The own words are those after the block of a topic, the head and
     * the quote of a reply and the block; a forward has none (AirForward.ofLine), its words having been written for
     * another chat. Where the group gives no key of ours (a group we left: toxcore says "-1"), a key we had there names
     * us and the words name nobody.
     */
    static boolean mentionsUs(@Nullable final String rawText, @Nullable final String groupIdentifier,
                              @Nullable final String selfKey)
    {
        if (TextUtils.isEmpty(rawText) || TextUtils.isEmpty(groupIdentifier) || TextUtils.isEmpty(selfKey))
        {
            return false;
        }
        if ((rawText.indexOf('@') < 0) && !rawText.contains(MENTION_BLOCK_PREFIX))
        {
            return false;
        }
        try
        {
            final ParsedGroupText parsed = parse(rawText);
            final List<MentionEntry> entries = new ArrayList<>();
            for (final MentionEntry entry : parsed.mentions)
            {
                final String handle = ((entry.pubkey != null) && KEY_HEX.matcher(entry.pubkey).matches())
                                      ? NameRules.incomingHandle(entry.handle) : null;
                if (handle != null)
                {
                    final MentionEntry valid = new MentionEntry();
                    valid.pubkey = entry.pubkey.toUpperCase(Locale.ROOT);
                    valid.handle = handle;
                    entries.add(valid);
                }
            }
            // KHANDAQ (parity GRP-08): a key we had in the group before a rejoin names us by itself, no member read.
            if (listsPreviousOwnKey(entries, groupIdentifier, selfKey))
            {
                return true;
            }
            final String ourKey = selfKey.trim().toUpperCase(Locale.ROOT);
            if (!KEY_HEX.matcher(ourKey).matches())
            {
                return false;
            }
            final String body = (parsed.bodyText == null) ? "" : parsed.bodyText;
            final String words = (AirForward.ofLine(trimLeading(body)) != null) ? "" : body;
            boolean ourKeyListed = false;
            for (final MentionEntry entry : entries)
            {
                ourKeyListed |= entry.pubkey.equals(ourKey);
            }
            // Nothing else can name us: the members are not read.
            if (!ourKeyListed && (words.indexOf('@') < 0))
            {
                return false;
            }
            final Set<String> ours = handlesOfOurs(groupIdentifier, ourKey);
            final Set<String> taken = new HashSet<>();
            for (final MentionEntry entry : entries)
            {
                final String handle = NameRules.foldedCase(entry.handle);
                if (!entry.pubkey.equals(ourKey))
                {
                    taken.add(handle);
                }
                else if (ours.contains(handle))
                {
                    return true;
                }
            }
            final Matcher tokens = MENTION_TOKEN.matcher(words);
            while (tokens.find())
            {
                final String token = NameRules.foldedCase(tokens.group(1));
                if (ours.contains(token) && !taken.contains(token))
                {
                    return true;
                }
            }
            return false;
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    /**
     * The handles of ours in the group, their letters folded (mentionsUs): the handle of the name of the row of our
     * key, or "u" and the first 8 hex of the key for a name that makes none, alone and with "_" and the first 4 and 8
     * hex of our key. None when the group lists no row of our key. Reads the member list.
     */
    private static Set<String> handlesOfOurs(final String groupIdentifier, final String ourKey)
    {
        final Set<String> ours = new HashSet<>();
        for (final HelperGroup.GroupMemberDisplay member :
                dedupe_group_members_for_display(collect_group_members_for_display(groupIdentifier)))
        {
            if (ourKey.equals(keyOf(member)))
            {
                final String name = nameHandleOf(member);
                final String base = name.isEmpty() ? NameRules.mentionHandle("", ourKey) : name;
                ours.add(NameRules.foldedCase(base));
                for (final int digits : new int[]{SHORT_KEY_DIGITS, LONG_KEY_DIGITS})
                {
                    ours.add(NameRules.foldedCase(base + "_" + head(ourKey, digits)));
                }
                break;
            }
        }
        return ours;
    }

    static String notificationPreviewText(final String rawText)
    {
        final ParsedGroupText parsed = parse(rawText);
        if (parsed.bodyText == null || parsed.bodyText.isEmpty())
        {
            return "";
        }
        return parsed.bodyText.replace('\n', ' ').trim();
    }

    static void bindMessageText(final EmojiTextViewLinks textView,
                                final ParsedGroupText parsed,
                                final String groupIdentifier,
                                @Nullable final String searchHighlight,
                                final AutoLinkOnClickListener linkListener)
    {
        if (textView == null || parsed == null)
        {
            return;
        }

        // KHANDAQ (inbox #26, 27.11): the entry lays out at most the start of a long text (AirLongText); the
        // mentions are found in what it shows. The header of a forwarded message is a line of its own (AirForward).
        final String body = AirLongText.shown(parsed.bodyText == null ? "" : AirForward.words(parsed.bodyText),
                                              searchHighlight);
        showWords(textView, body, parsed.mentions, groupIdentifier, searchHighlight, linkListener);
        textView.setOnClickListener(null);
        textView.setClickable(true);
        textView.setLongClickable(true);
    }

    /**
     * KHANDAQ (GRP-38): {@code body}, the words of a message of the group or the caption of its file
     * (ChatCaptionHelper.show_caption), in {@code textView} with the links of a group's words, the places of
     * {@code searchHighlight} marked, and the members of {@code groupIdentifier} that {@code mentions}, the block
     * it came with, names drawn as DESIGN.md draws a mention. The view has the inks of its bubble by now.
     */
    static void showWords(final EmojiTextViewLinks textView, final String body,
                          @Nullable final List<MentionEntry> mentions, final String groupIdentifier,
                          @Nullable final String searchHighlight, final AutoLinkOnClickListener linkListener)
    {
        textView.setCustomRegex(TOXURL_PATTERN);
        // KHANDAQ (redesign, stage 5): a mention in ink, bold, as iOS draws it (link-text is ink there); the old
        // dark green vanished on the dark theme, on the selected ground of a message that mentions you. The ink is the
        // one of its bubble (#102), which the words have by now (AirTranscript.beforeGroupText; a caption,
        // ChatCaptionHelper.show_caption).
        textView.setMentionModeColor(textView.getCurrentTextColor());
        textView.addAutoLinkMode(ChatLinkModes.groupWords());

        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md sections 2 and 3.6): the words of a group's message are formatted; a
        // mention it holds is never a mark.
        final List<MentionEntry> effectiveMentions = effectiveMentions(body, mentions, groupIdentifier);
        textView.formatNextWords(mentionRanges(body, effectiveMentions));
        if (searchHighlight != null && !searchHighlight.isEmpty())
        {
            textView.setAutoLinkTextHighlight(body, searchHighlight);
        }
        else
        {
            textView.setAutoLinkText(body);
        }

        applyMentionSpans(textView, effectiveMentions);
        textView.setAutoLinkOnClickListener(linkListener);
    }

    static void openMentionFromMatchedText(final Context context, final String groupIdentifier,
                                           final String matchedText)
    {
        if (context == null || groupIdentifier == null || matchedText == null)
        {
            return;
        }

        final String handle = matchedText.replaceFirst("^\\s", "").replaceFirst("^@", "").trim();
        if (handle.isEmpty())
        {
            return;
        }

        final List<HelperGroup.GroupMemberDisplay> members =
                dedupe_group_members_for_display(collect_group_members_for_display(groupIdentifier));
        final String key = keyOfHandle(mentionHandles(members), handle);
        if (key == null)
        {
            return;
        }
        for (final HelperGroup.GroupMemberDisplay member : members)
        {
            if (key.equals(keyOf(member)))
            {
                GroupMessageListActivity.open_group_peer_info_activity(context, member.pubkey, groupIdentifier);
                return;
            }
        }
    }

    /** The mentions of {@code body} drawn as mentions: those of the block whose handle is the one we derive. */
    @Nullable
    private static List<MentionEntry> effectiveMentions(final String body, final List<MentionEntry> mentions,
                                                        final String groupIdentifier)
    {
        if (body == null || body.isEmpty())
        {
            return null;
        }

        List<MentionEntry> effectiveMentions;
        if (mentions != null && !mentions.isEmpty())
        {
            // KHANDAQ (docs/NAMES.md §4): an entry of the block is drawn only when its handle is the one we derive
            // for its key; the others stay plain text.
            effectiveMentions = groupIdentifier == null ? null : acceptedMentions(mentions, mentionHandles(
                    dedupe_group_members_for_display(collect_group_members_for_display(groupIdentifier))));
        }
        else
        {
            effectiveMentions = groupIdentifier == null ? null : collectMentionsForOutgoing(body, groupIdentifier);
        }

        return effectiveMentions;
    }

    /** Where the mentions stand in {@code body}: [start, end) of every @handle of each, in UTF-16 units. */
    @Nullable
    static List<int[]> mentionRanges(@Nullable final String body, @Nullable final List<MentionEntry> mentions)
    {
        if (body == null || mentions == null || mentions.isEmpty())
        {
            return null;
        }
        final List<int[]> ranges = new ArrayList<>();
        for (final MentionEntry entry : mentions)
        {
            if (entry == null || entry.handle == null || entry.handle.isEmpty())
            {
                continue;
            }
            final String token = "@" + entry.handle;
            for (int at = body.indexOf(token); at >= 0; at = body.indexOf(token, at + token.length()))
            {
                ranges.add(new int[]{at, at + token.length()});
            }
        }
        return ranges;
    }

    /**
     * Draws the mentions as DESIGN.md does, in the words as they are shown: Hide the marks may have taken marks out of
     * them (TextFormatOnWords), never out of a mention.
     */
    private static void applyMentionSpans(final EmojiTextViewLinks textView,
                                          @Nullable final List<MentionEntry> effectiveMentions)
    {
        if (effectiveMentions == null || effectiveMentions.isEmpty())
        {
            return;
        }

        final CharSequence current = textView.getText();
        if (!(current instanceof Spannable))
        {
            return;
        }

        final Spannable spannable = (Spannable) current;
        final String body = current.toString();
        final int mentionColor = textView.getCurrentTextColor();

        for (int i = 0; i < effectiveMentions.size(); i++)
        {
            final MentionEntry entry = effectiveMentions.get(i);
            if (entry == null || entry.handle == null)
            {
                continue;
            }

            final String token = "@" + entry.handle;
            int searchFrom = 0;
            while (searchFrom < body.length())
            {
                final int index = body.indexOf(token, searchFrom);
                if (index < 0)
                {
                    break;
                }

                final int end = index + token.length();
                spannable.setSpan(new StyleSpan(Typeface.BOLD), index, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                spannable.setSpan(new ForegroundColorSpan(mentionColor), index, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                searchFrom = end;
            }
        }
    }

    private static List<MentionEntry> parseMentionPayload(final String payload)
    {
        final List<MentionEntry> mentions = new ArrayList<>();
        if (payload == null || payload.isEmpty())
        {
            return mentions;
        }

        final String[] parts = payload.split(";");
        for (int i = 0; i < parts.length; i++)
        {
            final String part = parts[i];
            final int colon = part.indexOf(':');
            if (colon <= 0)
            {
                continue;
            }
            final MentionEntry entry = new MentionEntry();
            entry.pubkey = part.substring(0, colon).toUpperCase(Locale.ENGLISH);
            entry.handle = part.substring(colon + 1);
            mentions.add(entry);
        }
        return mentions;
    }

    private static String sanitizeField(@Nullable final String value)
    {
        if (value == null)
        {
            return "";
        }
        return value.replace("|", "").replace(";", "").replace(":", "").replace("\n", " ").trim();
    }

    private static String trimLeading(final String text)
    {
        int i = 0;
        while (i < text.length() && (text.charAt(i) == '\n' || text.charAt(i) == '\r'))
        {
            i++;
        }
        return text.substring(i);
    }
}

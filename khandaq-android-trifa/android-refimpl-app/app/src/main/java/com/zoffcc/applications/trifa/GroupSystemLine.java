package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import com.zoffcc.applications.sorm.GroupMessage;

import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (owner, 30.11.2026): a service line of a group that names a member ("Amina joined the group"), with the
 * name bound to the member's key in the group, so that a tap on it opens the member as a tap on an author does.
 *
 * <p>A new line is stored as its text has always been, with a block before it that says which line it is and whom it
 * names: {@code [KQ|s|1|joined|m<KEY>.<name in base64url>][KQ/s]\n} and then the line as it was shown when it was
 * written (search and older readers keep finding the words). The line is drawn again from the template of the language
 * shown now, and the place of each name is where the template has its placeholder, never where the name is found in
 * the words: two members of one name, a name that is also a word of the line, and a right-to-left template all keep
 * their names apart. A line stored before has no block: it is shown as it was, its name plain words.
 *
 * <p>Only a line this device wrote is read so (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, not brought by the history, K-01):
 * text another member sent is never taken for a service line, whatever it says.
 *
 * <p>A service line is never read as a message (NAMES.md 6, audit A-1): a name in it is words, whatever it looks like
 * (an address, a quote's header, a place, markup), and a line stored before is shown as display-safe words.
 */
final class GroupSystemLine
{
    static final String BLOCK_PREFIX = "[KQ|s|";
    static final String BLOCK_SUFFIX = "][KQ/s]";
    /** The version of the block; a block of another one is not read, and its line is shown as it was stored. */
    static final String VERSION = "1";

    /** FIRST STRONG ISOLATE and POP DIRECTIONAL ISOLATE: a name never reorders the words around it, nor they it. */
    static final char FSI = '\u2068';
    static final char PDI = '\u2069';

    /** Longer names are cut inside the name, so the rest of the line stays readable. */
    static final int NAME_MAX_CHARS = 32;
    static final String NAME_CUT = "\u2026";

    private static final Pattern MEMBER_KEY = Pattern.compile("[0-9A-F]{64}");
    /** Line breaks and tabs: a service line and a name in it are one line, their words apart. */
    private static final Pattern BREAKS = Pattern.compile("[\\t\\n\\x0B\\f\\r\\u0085\\u2028\\u2029]+");
    /**
     * The direction controls (ALM, LRM, RLM, the embeddings and overrides, the isolates) and the other control
     * characters: one in a name would turn the words around it, or close the isolate around it early (NAMES.md 8).
     */
    private static final Pattern CONTROLS =
            Pattern.compile("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\p{Cc}]");

    private GroupSystemLine()
    {
    }

    /** The lines that name a member, each with its template and what it is given: M a member, X a way out. */
    enum Kind
    {
        JOINED("joined", R.string.group_sys_peer_joined, "M"),
        LEFT("left", R.string.group_sys_peer_left, "MX"),
        RENAMED("renamed", R.string.group_sys_peer_renamed, "M"),
        NOW_MODERATOR("moderator", R.string.group_sys_peer_now_moderator, "M"),
        NOW_MEMBER("member", R.string.group_sys_peer_now_member, "M"),
        NOW_OBSERVER("observer", R.string.group_sys_peer_now_observer, "M"),
        // KHANDAQ (docs/GROUP-PHOTO.md rule 37): a founder or moderator changed or removed the group's photo.
        PHOTO_CHANGED("photo", R.string.group_sys_peer_changed_photo, "M"),
        PHOTO_REMOVED("photoRemoved", R.string.group_sys_peer_removed_photo, "M"),
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 26): a founder or moderator hid or showed the member list.
        LIST_HIDDEN("listHidden", R.string.group_sys_peer_hid_list, "M"),
        LIST_SHOWN("listShown", R.string.group_sys_peer_showed_list, "M");

        final String token;
        @StringRes
        final int words;
        final String signature;

        Kind(final String token, @StringRes final int words, final String signature)
        {
            this.token = token;
            this.words = words;
            this.signature = signature;
        }

        @Nullable
        static Kind ofToken(@Nullable final String token)
        {
            for (final Kind kind : values())
            {
                if (kind.token.equals(token))
                {
                    return kind;
                }
            }
            return null;
        }

        /** The line of a template, for the role lines whose template HelperGroup picks; null for none. */
        @Nullable
        static Kind ofWords(@StringRes final int words)
        {
            for (final Kind kind : values())
            {
                if (kind.words == words)
                {
                    return kind;
                }
            }
            return null;
        }
    }

    /** What a placeholder of a line is given: a member (their key and name) or a member's way out of the group. */
    static final class Arg
    {
        final boolean member;
        /** The member's key in the group, 64 hex digits in capitals; null when the group did not give it. */
        @Nullable
        final String key;
        final String name;
        final int exitType;

        private Arg(final boolean member, @Nullable final String key, @Nullable final String name, final int exitType)
        {
            this.member = member;
            this.key = key;
            this.name = name == null ? "" : name;
            this.exitType = exitType;
        }

        static Arg member(@Nullable final String key, @Nullable final String name)
        {
            return new Arg(true, memberKey(key), name, 0);
        }

        static Arg exit(final int exitType)
        {
            return new Arg(false, null, null, exitType);
        }
    }

    /** The words of a line in the language shown now. */
    interface Words
    {
        /** The template of the line, with its placeholders; null when there is none. */
        @Nullable
        String template(Kind kind);

        /** How a member left: on their own, removed, and so on. */
        String exitWord(int exitType);

        /** The label of a member's key for a name of nothing, "Member #%1$s" (NAMES.md 5.2); English by default. */
        default String memberLabelFormat()
        {
            return NameRulesText.memberLabelFormat(null);
        }
    }

    /** A name in a line: where it stands, whose it is, and the name in full (a long one is cut in the line). */
    static final class Name
    {
        final int start;
        final int end;
        @Nullable
        final String key;
        final String fullName;

        Name(final int start, final int end, @Nullable final String key, final String fullName)
        {
            this.start = start;
            this.end = end;
            this.key = key;
            this.fullName = fullName;
        }
    }

    /** A line as shown, with the names in it. */
    static final class Rendered
    {
        final String text;
        final List<Name> names;

        Rendered(final String text, final List<Name> names)
        {
            this.text = text == null ? "" : text;
            this.names = Collections.unmodifiableList(new ArrayList<>(names));
        }

        /** A line without names that are known: one stored before, or one without any. */
        static Rendered plain(@Nullable final String text)
        {
            return new Rendered(text, Collections.<Name>emptyList());
        }
    }

    /** What a stored line says: which line, its arguments, and the line as it was shown when it was stored. */
    static final class Stored
    {
        final Kind kind;
        final List<Arg> args;
        final String shownWhenStored;

        Stored(final Kind kind, final List<Arg> args, final String shownWhenStored)
        {
            this.kind = kind;
            this.args = Collections.unmodifiableList(new ArrayList<>(args));
            this.shownWhenStored = shownWhenStored;
        }
    }

    // ---- the words of the app ----

    static Words words(final Context context)
    {
        return new Words()
        {
            @Nullable
            @Override
            public String template(final Kind kind)
            {
                try
                {
                    return context.getString(kind.words);
                }
                catch (Exception e)
                {
                    return null;
                }
            }

            @Override
            public String exitWord(final int exitType)
            {
                return HelperGroup.group_exit_word(context, exitType);
            }

            @Override
            public String memberLabelFormat()
            {
                return NameRulesText.memberLabelFormat(context);
            }
        };
    }

    // ---- names ----

    /** A member's key as the block keeps it, in capitals; null for anything that is not one. */
    @Nullable
    static String memberKey(@Nullable final String key)
    {
        if (key == null)
        {
            return null;
        }
        final String upper = key.trim().toUpperCase(Locale.ROOT);
        return MEMBER_KEY.matcher(upper).matches() ? upper : null;
    }

    /**
     * Text a service line shows as it is (NAMES.md 8): on one line, without direction or other control characters,
     * without the spaces around it. A line stored before as finished words is shown so, and never read as a message.
     */
    static String displaySafe(@Nullable final String text)
    {
        if (text == null)
        {
            return "";
        }
        return CONTROLS.matcher(BREAKS.matcher(text).replaceAll(" ")).replaceAll("").trim();
    }

    /**
     * A member's name as a service line shows it in full. Every name of a service line passes here and then through
     * {@link #appendName}, so the cleaning of names others give themselves (NAMES.md 5) is done to all of them here:
     * sanitize_incoming_name of the name as it was stored, else the label of the key the block keeps ("Member
     * #A1B2C3", NAMES.md 5.2, {@code labelFormat} in the language shown now). A label or a bare key stored by an older
     * line counts as no name. Without a key there is no label: the cleaned name, or nothing.
     */
    static String shownName(@Nullable final String raw, @Nullable final String key, final String labelFormat)
    {
        final String member = memberKey(key);
        if (member == null)
        {
            return NameRules.sanitizeIncomingName(raw);
        }
        final String cleaned = HelperGroup.clean_group_peer_name(raw, member);
        return cleaned.isEmpty() ? NameRules.fallbackLabel(member, labelFormat) : cleaned;
    }

    /** The name as the line has room for it: a long one cut inside itself, whole characters only. */
    static String cutName(final String full)
    {
        if (full.length() <= NAME_MAX_CHARS)
        {
            return full;
        }
        final int cut = MessageSplitter.wholeCharacterCut(full, NAME_MAX_CHARS - NAME_CUT.length());
        int end = cut;
        while (end > 0 && Character.isWhitespace(full.charAt(end - 1)))
        {
            end--;
        }
        return full.substring(0, end) + NAME_CUT;
    }

    /**
     * The one place a member's name goes into a service line: as plain words between the isolates, so that neither
     * the name nor the line around it is read as markup or reordered by the other's direction. Returns where the name
     * stands, inside the isolates.
     */
    static Name appendName(final StringBuilder line, @Nullable final String rawName, @Nullable final String key,
                           final String labelFormat)
    {
        final String full = shownName(rawName, key, labelFormat);
        line.append(FSI);
        final int start = line.length();
        line.append(cutName(full));
        final int end = line.length();
        line.append(PDI);
        return new Name(start, end, memberKey(key), full);
    }

    // ---- drawing a line from its template ----

    /**
     * The line of {@code template} with {@code args} in its placeholders ({@code %1$s}, {@code %s}, {@code %%}); null
     * for a template with any other placeholder, or one that asks for an argument the line has not.
     */
    @Nullable
    static Rendered render(@Nullable final String template, final List<Arg> args, final Words words)
    {
        if (template == null || args == null)
        {
            return null;
        }
        final StringBuilder line = new StringBuilder(template.length() + 16);
        final List<Name> names = new ArrayList<>();
        final int length = template.length();
        int next = 0;
        for (int i = 0; i < length; i++)
        {
            final char c = template.charAt(i);
            if (c != '%')
            {
                line.append(c);
                continue;
            }
            if (i + 1 >= length)
            {
                return null;
            }
            if (template.charAt(i + 1) == '%')
            {
                line.append('%');
                i++;
                continue;
            }
            int at = i + 1;
            int digits = at;
            while (digits < length && Character.isDigit(template.charAt(digits)))
            {
                digits++;
            }
            final int index;
            if (digits > at)
            {
                if (digits >= length || template.charAt(digits) != '$')
                {
                    return null;
                }
                try
                {
                    index = Integer.parseInt(template.substring(at, digits)) - 1;
                }
                catch (NumberFormatException e)
                {
                    return null;
                }
                at = digits + 1;
            }
            else
            {
                index = next++;
            }
            if (at >= length || template.charAt(at) != 's' || index < 0 || index >= args.size())
            {
                return null;
            }
            final Arg arg = args.get(index);
            if (arg.member)
            {
                names.add(appendName(line, arg.name, arg.key, words == null ? NameRulesText.memberLabelFormat(null)
                                                                            : words.memberLabelFormat()));
            }
            else
            {
                line.append(words.exitWord(arg.exitType));
            }
            i = at;
        }
        return new Rendered(line.toString(), names);
    }

    // ---- storing and reading ----

    /** The text a new line of {@code kind} is stored with; null when its template cannot be drawn. */
    @Nullable
    static String compose(final Words words, final Kind kind, final List<Arg> args)
    {
        if (!fits(kind, args))
        {
            return null;
        }
        final Rendered shown = render(words.template(kind), args, words);
        if (shown == null)
        {
            return null;
        }
        final StringBuilder out = new StringBuilder(BLOCK_PREFIX).append(VERSION).append('|').append(kind.token);
        for (final Arg arg : args)
        {
            out.append('|');
            if (arg.member)
            {
                out.append('m').append(arg.key == null ? "" : arg.key).append('.').append(encodeName(arg.name));
            }
            else
            {
                out.append('x').append(arg.exitType);
            }
        }
        return out.append(BLOCK_SUFFIX).append('\n').append(shown.text).toString();
    }

    /** What a stored line says; null for a text without a block, or with one that is not of this version. */
    @Nullable
    static Stored parse(@Nullable final String text)
    {
        if (text == null || !text.startsWith(BLOCK_PREFIX))
        {
            return null;
        }
        final int end = text.indexOf(BLOCK_SUFFIX, BLOCK_PREFIX.length());
        if (end < 0)
        {
            return null;
        }
        final String[] fields = text.substring(BLOCK_PREFIX.length(), end).split("\\|", -1);
        if (fields.length < 2 || !VERSION.equals(fields[0]))
        {
            return null;
        }
        final Kind kind = Kind.ofToken(fields[1]);
        if (kind == null || fields.length - 2 != kind.signature.length())
        {
            return null;
        }
        final List<Arg> args = new ArrayList<>(kind.signature.length());
        for (int i = 0; i < kind.signature.length(); i++)
        {
            final Arg arg = parseArg(kind.signature.charAt(i), fields[i + 2]);
            if (arg == null)
            {
                return null;
            }
            args.add(arg);
        }
        int body = end + BLOCK_SUFFIX.length();
        if (body < text.length() && text.charAt(body) == '\n')
        {
            body++;
        }
        return new Stored(kind, args, text.substring(body));
    }

    @Nullable
    private static Arg parseArg(final char expected, final String field)
    {
        if (expected == 'M')
        {
            final int dot = field.indexOf('.');
            if (!field.startsWith("m") || dot < 1)
            {
                return null;
            }
            final String key = field.substring(1, dot);
            if (!key.isEmpty() && !MEMBER_KEY.matcher(key).matches())
            {
                return null;
            }
            final String name = decodeName(field.substring(dot + 1));
            return name == null ? null : Arg.member(key.isEmpty() ? null : key, name);
        }
        if (expected == 'X')
        {
            if (!field.startsWith("x") || field.length() < 2 || field.length() > 6)
            {
                return null;
            }
            try
            {
                return Arg.exit(Integer.parseInt(field.substring(1)));
            }
            catch (NumberFormatException e)
            {
                return null;
            }
        }
        return null;
    }

    private static boolean fits(final Kind kind, @Nullable final List<Arg> args)
    {
        if (args == null || args.size() != kind.signature.length())
        {
            return false;
        }
        for (int i = 0; i < args.size(); i++)
        {
            if (args.get(i).member != (kind.signature.charAt(i) == 'M'))
            {
                return false;
            }
        }
        return true;
    }

    private static String encodeName(final String name)
    {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(name.getBytes(StandardCharsets.UTF_8));
    }

    @Nullable
    private static String decodeName(final String encoded)
    {
        try
        {
            return new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    // ---- a row of the conversation ----

    /**
     * A service line this device wrote (HelperGroup.add_system_message_to_group_chat): never one the history brought
     * (K-01), and never a member's text. A member's text gets the service line's key too when toxcore could not give
     * the sender's ("-1"), but a text to the group always has toxcore's message id, a private one is private, and a
     * file is a file.
     */
    static boolean isLocalSystemRow(@Nullable final GroupMessage m)
    {
        return m != null && TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey) && m.direction == 0
               && !m.was_synced && m.TRIFA_SYNC_TYPE == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value
               && m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value
               && m.private_message == 0 && (m.message_id_tox == null || m.message_id_tox.isEmpty());
    }

    /**
     * The line of a row as shown now, with the members it names; null for a row that is not a stored line of this
     * kind (a line stored before, one without names, any other row). A line whose template cannot be drawn now, or
     * one asked for without the words of the app, is shown as it was stored, its names plain words.
     */
    @Nullable
    static Rendered renderRow(@Nullable final Words words, @Nullable final GroupMessage m)
    {
        if (!isLocalSystemRow(m))
        {
            return null;
        }
        final Stored stored = parse(m.text);
        if (stored == null)
        {
            return null;
        }
        final Rendered now = words == null ? null : render(words.template(stored.kind), stored.args, words);
        return now != null ? now : Rendered.plain(stored.shownWhenStored);
    }

    /** Whether a name of a service line opens the member: a member's key in the group, and not our own. */
    static boolean opensMember(@Nullable final String key, @Nullable final String selfKey)
    {
        final String member = memberKey(key);
        return member != null && (selfKey == null || !member.equalsIgnoreCase(selfKey.trim()));
    }
}

package com.zoffcc.applications.trifa;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (redesign v2, C02; as iOS's AirGroupKey and AirGroupKeyVerdict): what the key field of "Join a group" holds:
 * nothing yet, the start of a key, a person's ID, something that is not a key, a group already on this device, or a key
 * to join with. The field takes the key typed, pasted or scanned, with the spacing of its groups, the link of a group
 * ("khandaq:group:", "khandaq://group/"; since task 46 its link of today, https://khandaq.org/g#... and
 * khandaq://g/...) and the full-width letters and digits of a Chinese or Japanese keyboard.
 */
final class AirGroupKeyVerdict
{
    /** The characters of a group's key: its chat id in hex. */
    static final int LENGTH = 64;
    private static final String[] PREFIXES = {"KHANDAQ:GROUP:", "KHANDAQ://GROUP/"};

    enum Kind
    {
        EMPTY,
        /** Hex characters so far, fewer than a key has. */
        PARTIAL,
        /** A person's ID (76 characters): a person is added with New contact. */
        PERSON_ID,
        NOT_KEY,
        /** A group already on this device: it opens. */
        MEMBER,
        OK
    }

    final Kind kind;
    /** The key, upper case, for MEMBER and OK; null otherwise. */
    @Nullable
    final String key;
    /** The hex characters typed, for PARTIAL. */
    final int typed;

    private AirGroupKeyVerdict(final Kind kind, @Nullable final String key, final int typed)
    {
        this.kind = kind;
        this.key = key;
        this.typed = typed;
    }

    /**
     * The characters after a known prefix, upper case, without any spacing; full-width ones as the ordinary.
     * KHANDAQ (parity GRP-30): the spacing is Unicode's White_Space, as iOS and the desktop take it (docs/LINKS.md
     * section 6): the next line, U+0085, is spacing, the separators U+001C to U+001F are not.
     */
    static String clean(@Nullable final String raw)
    {
        if (raw == null)
        {
            return "";
        }
        final String half = Normalizer.normalize(raw, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
        final StringBuilder kept = new StringBuilder(half.length());
        for (int i = 0; i < half.length(); i++)
        {
            final char c = half.charAt(i);
            if (!KhandaqLink.isWhiteSpace(c))
            {
                kept.append(c);
            }
        }
        final String text = kept.toString();
        for (final String prefix : PREFIXES)
        {
            if (text.startsWith(prefix))
            {
                return text.substring(prefix.length());
            }
        }
        return text;
    }

    /** Only 0-9 and A-F: toxcore reads the key byte by byte. */
    static boolean isHex(final String text)
    {
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')))
            {
                return false;
            }
        }
        return true;
    }

    /** The verdict of {@code raw}; {@code isMember} says whether a whole key is a group on this device. */
    static AirGroupKeyVerdict of(@Nullable final String raw, final Predicate<String> isMember)
    {
        final String text = clean(raw);
        if (text.isEmpty())
        {
            return new AirGroupKeyVerdict(Kind.EMPTY, null, 0);
        }
        if (!isHex(text))
        {
            // KHANDAQ (task 46): a link of today pasted whole (docs/LINKS.md section 6): a group's reads as its key, a
            // person's says it is a person's.
            final String linked = KhandaqLink.groupKeyIn(raw);
            if (linked != null)
            {
                return isMember.test(linked) ? new AirGroupKeyVerdict(Kind.MEMBER, linked, 0)
                                             : new AirGroupKeyVerdict(Kind.OK, linked, 0);
            }
            return KhandaqLink.findLink(raw).isPerson() ? new AirGroupKeyVerdict(Kind.PERSON_ID, null, 0)
                                                        : new AirGroupKeyVerdict(Kind.NOT_KEY, null, 0);
        }
        if (text.length() == AirNewContactModel.LENGTH)
        {
            return new AirGroupKeyVerdict(Kind.PERSON_ID, null, 0);
        }
        if (text.length() < LENGTH)
        {
            return new AirGroupKeyVerdict(Kind.PARTIAL, null, text.length());
        }
        if (text.length() != LENGTH)
        {
            return new AirGroupKeyVerdict(Kind.NOT_KEY, null, 0);
        }
        return isMember.test(text) ? new AirGroupKeyVerdict(Kind.MEMBER, text, 0)
                                   : new AirGroupKeyVerdict(Kind.OK, text, 0);
    }

    /** The key to join with: only a whole key of a group not on this device. */
    @Nullable
    String joinKey()
    {
        return kind == Kind.OK ? key : null;
    }
}

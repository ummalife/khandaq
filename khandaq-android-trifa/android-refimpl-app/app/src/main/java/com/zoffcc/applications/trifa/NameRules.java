package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * KHANDAQ (docs/NAMES.md, contract v2): the one rule for names on Android, a port of the reference
 * tools/names/name_vectors_check.py. Pure Java; the words of the errors and of the fallback label come from the
 * resources (NameRulesText).
 *
 * <ul>
 * <li>{@link #validateOwnName}: the name a person types for themselves (§3);</li>
 * <li>{@link #sanitizeIncomingName}: a name from anybody else (§5), never fails, may be "";</li>
 * <li>{@link #sanitizeDisplayText}: group names, topics and file names (§8);</li>
 * <li>{@link #mentionHandle} / {@link #incomingHandle}: @handles (§4);</li>
 * <li>{@link #isolate}: FSI ... PDI around a name put into a sentence (§6.2).</li>
 * </ul>
 * Code points are classified by the contract's table (NameCharClasses), never by the Unicode data of the phone.
 */
final class NameRules
{
    static final int CONTRACT_VERSION = 2;
    static final int MAX_CODE_POINTS = 64;
    static final int MAX_UTF8_BYTES = 128;
    static final int MAX_MARKS_PER_LETTER = 4;
    static final int FALLBACK_KEY_HEX_CHARS = 6;

    static final char SPACE = '_';
    static final char WHITESPACE = 'W';
    static final char INVISIBLE = 'I';
    static final char UNSUPPORTED = 'U';
    /** A decimal digit of any script (Nd); one range of the table is one system of ten digits. */
    static final char DIGIT = 'D';
    /** Any other number: a superscript, a circled number, a Roman numeral, a fraction (Nl, No). */
    static final char NUMBER = 'N';
    static final char PUNCTUATION = 'P';
    static final char SYMBOL = 'S';
    static final char EMOJI = 'E';
    static final char COMPAT = 'C';
    static final char LETTER = 'L';
    static final char MARK = 'M';

    static final char FSI = '\u2068';
    static final char PDI = '\u2069';
    /** LEFT-TO-RIGHT ISOLATE: the mark of a key in a label, which is always read left to right. */
    static final char LRI = '\u2066';

    static final String CODE_EMPTY = "empty";
    static final String CODE_TOO_LONG = "too_long";
    static final String CODE_MARKUP = "markup";
    static final String CODE_DIGIT = "digit";
    static final String CODE_PUNCTUATION = "punctuation";
    static final String CODE_SYMBOL = "symbol";
    static final String CODE_EMOJI = "emoji";
    static final String CODE_SPACE = "space";
    static final String CODE_DOUBLE_SPACE = "double_space";
    static final String CODE_INVISIBLE = "invisible";
    static final String CODE_UNSUPPORTED = "unsupported";
    static final String CODE_MARK_WITHOUT_LETTER = "mark_without_letter";
    static final String CODE_TOO_MANY_MARKS = "too_many_marks";
    static final String CODE_COMPAT_CHAR = "compat_char";
    static final String CODE_MIXED_SCRIPT = "mixed_script";
    static final String CODE_NO_LETTER = "no_letter";
    static final String CODE_MIXED_DIGITS = "mixed_digits";
    static final String CODE_USERNAME_SPACE = "username_space";

    /** What validateOwnName checks: a display name, or a single word (a future username). */
    enum Kind
    {
        DISPLAY, USERNAME
    }

    /** Who a fallback label names (§5.2). */
    enum Role
    {
        MEMBER, CONTACT
    }

    /** The verdict of validateOwnName: valid with the normalized name, or the first error with its params. */
    static final class Verdict
    {
        final boolean valid;
        @Nullable
        final String code;
        /** Exactly what goes to tox_self_set_name / tox_group_self_set_name; null when invalid. */
        @Nullable
        final String normalized;
        /** char / word (String), remove / max (Integer), codepoint (String, for logs only). */
        @NonNull
        final Map<String, Object> params;

        private Verdict(final boolean valid, @Nullable final String code, @Nullable final String normalized,
                        @NonNull final Map<String, Object> params)
        {
            this.valid = valid;
            this.code = code;
            this.normalized = normalized;
            this.params = Collections.unmodifiableMap(params);
        }

        static Verdict ok(final String normalized)
        {
            return new Verdict(true, null, normalized, new LinkedHashMap<String, Object>());
        }

        static Verdict error(final String code, final Object... keyValues)
        {
            final Map<String, Object> params = new LinkedHashMap<>();
            for (int i = 0; i + 1 < keyValues.length; i += 2)
            {
                params.put((String) keyValues[i], keyValues[i + 1]);
            }
            return new Verdict(false, code, null, params);
        }

        @Override
        public String toString()
        {
            return valid ? "valid" : code + params;
        }
    }

    // ---- the table ------------------------------------------------------------------------------------------------

    private static final int[] STARTS;
    private static final char[] CLASSES;
    private static final int[] SCRIPT_INDEX;

    static
    {
        final String r = NameCharClasses.RANGES;
        final int n = r.length() / 9;
        STARTS = new int[n];
        CLASSES = new char[n];
        SCRIPT_INDEX = new int[n];
        for (int i = 0; i < n; i++)
        {
            final int at = i * 9;
            STARTS[i] = hex(r, at, at + 6);
            CLASSES[i] = r.charAt(at + 6);
            SCRIPT_INDEX[i] = hex(r, at + 7, at + 9);
        }
    }

    private static int hex(final String s, final int from, final int to)
    {
        int v = 0;
        for (int i = from; i < to; i++)
        {
            v = (v << 4) | Character.digit(s.charAt(i), 16);
        }
        return v;
    }

    private static int rangeOf(final int cp)
    {
        int i = Arrays.binarySearch(STARTS, cp);
        return i >= 0 ? i : -i - 2;
    }

    /** The class of one code point (§2); outside U+0000..U+10FFFF: unsupported. */
    static char classify(final int cp)
    {
        if (cp < 0 || cp > 0x10FFFF)
        {
            return UNSUPPORTED;
        }
        return CLASSES[rangeOf(cp)];
    }

    /** The Unicode Script of a letter, mark, digit or styled one of them; "" for any other class. */
    static String scriptOf(final int cp)
    {
        if (cp < 0 || cp > 0x10FFFF)
        {
            return "";
        }
        return NameCharClasses.SCRIPTS[SCRIPT_INDEX[rangeOf(cp)]];
    }

    private static boolean neutral(final String script)
    {
        return "Common".equals(script) || "Inherited".equals(script);
    }

    /** A letter of a script, not a Common one (U+30FC, U+02BC, U+0640). */
    private static boolean realLetter(final int cp)
    {
        return classify(cp) == LETTER && !neutral(scriptOf(cp));
    }

    /** The zero of the ten digits a digit belongs to, -1 for anything else: one range is one system. */
    private static int digitSystem(final int cp)
    {
        return classify(cp) == DIGIT ? STARTS[rangeOf(cp)] : -1;
    }

    /**
     * The ASCII form of the only punctuation a name keeps, and only between two letters: a hyphen (U+002D, U+2010)
     * and an apostrophe (U+0027, U+2019). 0 for anything else.
     */
    private static char connector(final int cp)
    {
        switch (cp)
        {
            case 0x002D:
            case 0x2010:
                return '-';
            case 0x0027:
            case 0x2019:
                return '\'';
            default:
                return 0;
        }
    }

    private static final List<Set<String>> SCRIPT_COMBOS = Arrays.asList(
            set("Han", "Hiragana", "Katakana"), // Japanese
            set("Han", "Bopomofo"),             // Chinese
            set("Han", "Hangul"));              // Korean

    private static Set<String> set(final String... items)
    {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(items)));
    }

    private static boolean scriptsFit(final Set<String> scripts)
    {
        if (scripts.size() <= 1)
        {
            return true;
        }
        for (final Set<String> combo : SCRIPT_COMBOS)
        {
            if (combo.containsAll(scripts))
            {
                return true;
            }
        }
        return false;
    }

    /** The scripts of the letters, marks and digits of text, without Common and Inherited. */
    private static Set<String> realScripts(final String text)
    {
        final Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < text.length(); )
        {
            final int cp = text.codePointAt(i);
            final String sc = scriptOf(cp);
            if (!sc.isEmpty() && !neutral(sc))
            {
                out.add(sc);
            }
            i += Character.charCount(cp);
        }
        return out;
    }

    // ---- small helpers --------------------------------------------------------------------------------------------

    static String nfc(final String text)
    {
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }

    /** UTF-8 bytes of text; a lone surrogate counts 3, as the reference counts it (surrogatepass). */
    static int utf8Length(final String text)
    {
        int bytes = 0;
        for (int i = 0; i < text.length(); )
        {
            final int cp = text.codePointAt(i);
            bytes += utf8Length(cp);
            i += Character.charCount(cp);
        }
        return bytes;
    }

    private static int utf8Length(final int cp)
    {
        if (cp < 0x80)
        {
            return 1;
        }
        if (cp < 0x800)
        {
            return 2;
        }
        return cp < 0x10000 ? 3 : 4;
    }

    static int codePointCount(final String text)
    {
        return text.codePointCount(0, text.length());
    }

    private static String cp(final int cp)
    {
        return new String(Character.toChars(cp));
    }

    private static String codepointLabel(final int cp)
    {
        return String.format(Locale.ROOT, "U+%04X", cp);
    }

    /** §6.2: a name, group name or file name put into a sentence. */
    static String isolate(@Nullable final String text)
    {
        return FSI + (text == null ? "" : text) + PDI;
    }

    /**
     * Tox bytes as text, every invalid sequence as U+FFFD (the maximal subparts of Unicode §3.9, as the reference's
     * decode("utf-8", "replace")); never stops at NUL. Done here, not by the platform, so that the JVM of the tests
     * and every Android version decode alike.
     */
    static String decodeWire(@Nullable final byte[] raw)
    {
        if (raw == null)
        {
            return "";
        }
        final StringBuilder out = new StringBuilder(raw.length);
        int i = 0;
        while (i < raw.length)
        {
            final int b0 = raw[i] & 0xFF;
            if (b0 < 0x80)
            {
                out.append((char) b0);
                i++;
                continue;
            }
            int need;
            int cp;
            int lo = 0x80;
            int hi = 0xBF;
            if (b0 >= 0xC2 && b0 <= 0xDF)
            {
                need = 1;
                cp = b0 & 0x1F;
            }
            else if (b0 >= 0xE0 && b0 <= 0xEF)
            {
                need = 2;
                cp = b0 & 0x0F;
                if (b0 == 0xE0)
                {
                    lo = 0xA0;
                }
                else if (b0 == 0xED)
                {
                    hi = 0x9F;
                }
            }
            else if (b0 >= 0xF0 && b0 <= 0xF4)
            {
                need = 3;
                cp = b0 & 0x07;
                if (b0 == 0xF0)
                {
                    lo = 0x90;
                }
                else if (b0 == 0xF4)
                {
                    hi = 0x8F;
                }
            }
            else
            {
                out.append('\ufffd');
                i++;
                continue;
            }
            int j = i + 1;
            boolean ok = true;
            for (int k = 0; k < need; k++, j++)
            {
                if (j >= raw.length)
                {
                    ok = false;
                    break;
                }
                final int b = raw[j] & 0xFF;
                if (b < lo || b > hi)
                {
                    ok = false;
                    break;
                }
                cp = (cp << 6) | (b & 0x3F);
                lo = 0x80;
                hi = 0xBF;
            }
            if (ok)
            {
                out.appendCodePoint(cp);
                i = j;
            }
            else
            {
                // The maximal subpart: the lead byte and the continuation bytes that were valid so far.
                out.append('\ufffd');
                i = j;
            }
        }
        return out.toString();
    }

    // ---- 1. own name (§3) -----------------------------------------------------------------------------------------

    /** Python's \s (str.isspace) between a scheme and its colon. */
    private static final String PY_SPACE = "[\\t\\n\\x0B\\f\\r\\x{1C}-\\x{1F} \\x{85}\\x{A0}\\x{1680}\\x{2000}-\\x{200A}"
                                           + "\\x{2028}\\x{2029}\\x{202F}\\x{205F}\\x{3000}]";
    /** The reference's (?i) for these letters: i also matches U+0130 / U+0131, s also U+017F. */
    private static final String JS = "[jJ][aA][vV][aA][sS\\x{17F}][cC][rR][iI\\x{130}\\x{131}][pP][tT]";
    private static final String VBS = "[vV][bB][sS\\x{17F}][cC][rR][iI\\x{130}\\x{131}][pP][tT]";
    private static final Pattern MARKUP = Pattern.compile(
            "[<>]|&(?:[A-Za-z][A-Za-z0-9]*|#[0-9]+|#[xX][0-9A-Fa-f]+);|(?:" + JS + "|" + VBS + ")" + PY_SPACE + "*:");

    private static String trimSpaces(final String text)
    {
        int start = 0;
        int end = text.length();
        while (start < end)
        {
            final int cp = text.codePointAt(start);
            final char cls = classify(cp);
            if (cls != SPACE && cls != WHITESPACE)
            {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start)
        {
            final int cp = text.codePointBefore(end);
            final char cls = classify(cp);
            if (cls != SPACE && cls != WHITESPACE)
            {
                break;
            }
            end -= Character.charCount(cp);
        }
        return text.substring(start, end);
    }

    /**
     * Checks a name the person typed for themselves (§3.1). The first failure is the verdict; on success
     * {@link Verdict#normalized} is exactly what is sent and stored.
     */
    static Verdict validateOwnName(@Nullable final String text, final Kind kind)
    {
        final String s = trimSpaces(nfc(text == null ? "" : text));
        if (s.isEmpty())
        {
            return Verdict.error(CODE_EMPTY);
        }
        if (MARKUP.matcher(s).find())
        {
            return Verdict.error(CODE_MARKUP);
        }

        char prev = 0;
        int marks = 0;
        int lastMark = -1;
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            i += Character.charCount(ch);
            final char cls = classify(ch);
            switch (cls)
            {
                case SPACE:
                    if (kind == Kind.USERNAME)
                    {
                        return Verdict.error(CODE_USERNAME_SPACE);
                    }
                    if (prev == SPACE)
                    {
                        return Verdict.error(CODE_DOUBLE_SPACE);
                    }
                    prev = SPACE;
                    break;
                case WHITESPACE:
                    return Verdict.error(CODE_SPACE);
                case INVISIBLE:
                    return Verdict.error(CODE_INVISIBLE, "codepoint", codepointLabel(ch));
                case UNSUPPORTED:
                    return Verdict.error(CODE_UNSUPPORTED, "codepoint", codepointLabel(ch));
                case NUMBER:
                    return Verdict.error(CODE_DIGIT, "char", cp(ch));
                case EMOJI:
                    return Verdict.error(CODE_EMOJI);
                case PUNCTUATION:
                    if (connector(ch) == 0 || (prev != LETTER && prev != MARK) || i >= s.length()
                        || classify(s.codePointAt(i)) != LETTER)
                    {
                        return Verdict.error(CODE_PUNCTUATION, "char", cp(ch));
                    }
                    prev = PUNCTUATION;
                    break;
                case SYMBOL:
                    return Verdict.error(CODE_SYMBOL, "char", cp(ch));
                case COMPAT:
                    return Verdict.error(CODE_COMPAT_CHAR, "char", cp(ch));
                case LETTER:
                    prev = LETTER;
                    marks = 0;
                    lastMark = -1;
                    break;
                case DIGIT:
                    prev = DIGIT;
                    break;
                default: // MARK
                    if (prev != LETTER && prev != MARK)
                    {
                        return Verdict.error(CODE_MARK_WITHOUT_LETTER, "codepoint", codepointLabel(ch));
                    }
                    if (marks >= MAX_MARKS_PER_LETTER || ch == lastMark)
                    {
                        return Verdict.error(CODE_TOO_MANY_MARKS, "max", MAX_MARKS_PER_LETTER);
                    }
                    prev = MARK;
                    marks++;
                    lastMark = ch;
                    break;
            }
        }

        final String name = connectorsInAscii(s);
        if (!hasLetter(name))
        {
            return Verdict.error(CODE_NO_LETTER);
        }
        int system = -1;
        for (int i = 0; i < name.length(); )
        {
            final int ch = name.codePointAt(i);
            i += Character.charCount(ch);
            final int own = digitSystem(ch);
            if (own >= 0 && system >= 0 && own != system)
            {
                return Verdict.error(CODE_MIXED_DIGITS, "char", cp(ch));
            }
            if (own >= 0)
            {
                system = own;
            }
        }
        for (final String word : name.split(" ", -1))
        {
            // Part by part: a part with letters has one of a script.
            int firstLetter = -1;
            boolean real = false;
            for (int i = 0; i < word.length(); )
            {
                final int ch = word.codePointAt(i);
                i += Character.charCount(ch);
                if (classify(ch) == LETTER)
                {
                    firstLetter = firstLetter < 0 ? ch : firstLetter;
                    real = real || realLetter(ch);
                }
                if (firstLetter >= 0 && !real && (i == word.length() || connector(word.codePointAt(i)) != 0))
                {
                    return Verdict.error(CODE_SYMBOL, "char", cp(firstLetter));
                }
                if (connector(ch) != 0)
                {
                    firstLetter = -1;
                    real = false;
                }
            }
            if (!scriptsFit(realScripts(word)))
            {
                return Verdict.error(CODE_MIXED_SCRIPT, "word", word);
            }
        }

        final int remove = overLimit(name);
        if (remove > 0)
        {
            return Verdict.error(CODE_TOO_LONG, "remove", remove);
        }
        return Verdict.ok(name);
    }

    private static String connectorsInAscii(final String s)
    {
        final StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++)
        {
            // Every connector is in the BMP, and no half of a pair is one.
            final char form = connector(s.charAt(i));
            out.append(form != 0 ? form : s.charAt(i));
        }
        return out.toString();
    }

    private static boolean hasLetter(final String s)
    {
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            if (classify(ch) == LETTER)
            {
                return true;
            }
            i += Character.charCount(ch);
        }
        return false;
    }

    /** How many code points must go from the end so that s fits both limits (0 when it fits). */
    private static int overLimit(final String s)
    {
        int cps = codePointCount(s);
        int size = utf8Length(s);
        int end = s.length();
        int remove = 0;
        while (cps > MAX_CODE_POINTS || size > MAX_UTF8_BYTES)
        {
            final int last = s.codePointBefore(end);
            size -= utf8Length(last);
            end -= Character.charCount(last);
            cps--;
            remove++;
        }
        return remove;
    }

    // ---- 2. a name from somebody else (§5) ------------------------------------------------------------------------

    private static final int CACHE_SIZE = 512;
    private static final Map<String, String> CLEANED = new LinkedHashMap<String, String>(64, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, String> eldest)
        {
            return size() > CACHE_SIZE;
        }
    };

    /** sanitize_incoming_name of raw Tox bytes. */
    static String sanitizeIncomingName(@Nullable final byte[] raw)
    {
        return sanitizeIncomingName(decodeWire(raw));
    }

    /**
     * What is shown for a name this device did not type itself (§5.1). Never fails; "" means the fallback label
     * ({@link #displayName}). The result is "" or passes validateOwnName unchanged, and cleaning it again changes
     * nothing.
     */
    static String sanitizeIncomingName(@Nullable final String raw)
    {
        if (raw == null || raw.isEmpty())
        {
            return "";
        }
        synchronized (CLEANED)
        {
            final String known = CLEANED.get(raw);
            if (known != null)
            {
                return known;
            }
        }
        final String cleaned = clean(raw);
        synchronized (CLEANED)
        {
            CLEANED.put(raw, cleaned);
        }
        return cleaned;
    }

    private static String clean(final String raw)
    {
        String s = cleanParts(fold(nfc(raw)));
        while (true)
        {
            final String cut = cutToLimits(s);
            if (cut.equals(s))
            {
                return s;
            }
            s = cleanParts(cut);
        }
    }

    /** A run of letters, marks and digits, and what stands before it: a connector, or a space. */
    private static final class Part
    {
        final char joiner;
        String text;

        Part(final char joiner, final String text)
        {
            this.joiner = joiner;
            this.text = text;
        }
    }

    /** The parts of a name; two separators in a row have an empty part between them. */
    private static List<Part> parts(final String s)
    {
        final List<Part> out = new ArrayList<>();
        final StringBuilder current = new StringBuilder();
        char joiner = ' ';
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            i += Character.charCount(ch);
            final char cls = classify(ch);
            if (cls == INVISIBLE || cls == UNSUPPORTED || cls == COMPAT)
            {
                continue;
            }
            if (cls == LETTER || cls == MARK || cls == DIGIT)
            {
                current.appendCodePoint(ch);
            }
            else // SPACE, WHITESPACE, NUMBER, PUNCTUATION, SYMBOL, EMOJI
            {
                out.add(new Part(joiner, current.toString()));
                current.setLength(0);
                final char form = connector(ch);
                joiner = form != 0 ? form : ' ';
            }
        }
        out.add(new Part(joiner, current.toString()));
        return out;
    }

    /**
     * Drops the digits of every system but the one most digits of the name belong to; of equals, the one that comes
     * first.
     */
    private static void keepOneDigitSystem(final List<Part> parts)
    {
        final Map<Integer, Integer> count = new LinkedHashMap<>(); // in order of appearance
        for (final Part part : parts)
        {
            for (int i = 0; i < part.text.length(); )
            {
                final int ch = part.text.codePointAt(i);
                i += Character.charCount(ch);
                final int system = digitSystem(ch);
                if (system >= 0)
                {
                    final Integer known = count.get(system);
                    count.put(system, known == null ? 1 : known + 1);
                }
            }
        }
        if (count.size() < 2)
        {
            return;
        }
        int best = -1;
        int bestCount = 0;
        for (final Map.Entry<Integer, Integer> one : count.entrySet())
        {
            if (one.getValue() > bestCount)
            {
                best = one.getKey();
                bestCount = one.getValue();
            }
        }
        for (final Part part : parts)
        {
            final StringBuilder kept = new StringBuilder(part.text.length());
            for (int i = 0; i < part.text.length(); )
            {
                final int ch = part.text.codePointAt(i);
                i += Character.charCount(ch);
                final int system = digitSystem(ch);
                if (system < 0 || system == best)
                {
                    kept.appendCodePoint(ch);
                }
            }
            part.text = settle(kept.toString());
        }
    }

    /** Steps 3 to 5 of §5.1. */
    private static String cleanParts(final String s)
    {
        final List<Part> parts = parts(s);
        for (final Part part : parts)
        {
            part.text = settle(filterPart(markRules(part.text)));
        }
        keepOneDigitSystem(parts);

        final StringBuilder out = new StringBuilder(s.length());
        String before = ""; // the part right before this one
        Set<String> scripts = new LinkedHashSet<>(); // of the word so far
        for (final Part part : parts)
        {
            if (!part.text.isEmpty())
            {
                final Set<String> own = realScripts(part.text);
                final Set<String> together = new LinkedHashSet<>(scripts);
                together.addAll(own);
                if (part.joiner != ' ' && endsWithLetterOrMark(before)
                    && classify(part.text.codePointAt(0)) == LETTER && scriptsFit(together))
                {
                    out.append(part.joiner);
                    scripts = together;
                }
                else
                {
                    if (out.length() > 0)
                    {
                        out.append(' ');
                    }
                    scripts = own;
                }
                out.append(part.text);
            }
            before = part.text;
        }
        final String cleaned = out.toString();
        return hasLetter(cleaned) ? cleaned : "";
    }

    private static boolean endsWithLetterOrMark(final String text)
    {
        if (text.isEmpty())
        {
            return false;
        }
        final char cls = classify(text.codePointBefore(text.length()));
        return cls == LETTER || cls == MARK;
    }

    /** NFC may reorder or compose marks the filter left: NFC and the mark rule until both hold. */
    private static String settle(final String part)
    {
        String s = part;
        while (true)
        {
            final String settled = markRules(nfc(s));
            if (settled.equals(s))
            {
                return s;
            }
            s = settled;
        }
    }

    private static String fold(final String s)
    {
        boolean any = false;
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            if (classify(ch) == COMPAT)
            {
                any = true;
                break;
            }
            i += Character.charCount(ch);
        }
        if (!any)
        {
            return s;
        }
        final StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            i += Character.charCount(ch);
            if (classify(ch) == COMPAT)
            {
                out.append(Normalizer.normalize(cp(ch), Normalizer.Form.NFKC));
            }
            else
            {
                out.appendCodePoint(ch);
            }
        }
        return nfc(out.toString());
    }

    /** A word as [letter + its marks, ...]; a space, a digit, a connector or any other non-mark starts a cluster. */
    private static List<String> clusters(final String word)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < word.length(); )
        {
            final int ch = word.codePointAt(i);
            i += Character.charCount(ch);
            if (!out.isEmpty() && classify(ch) == MARK)
            {
                out.set(out.size() - 1, out.get(out.size() - 1) + cp(ch));
            }
            else
            {
                out.add(cp(ch));
            }
        }
        return out;
    }

    /**
     * Keeps the letters of the part's dominant script (set); drops the others with their marks, and the digits of
     * other scripts. A part without a letter of a real script keeps only its digits.
     */
    private static String filterPart(final String word)
    {
        final List<String> clusters = clusters(word);
        final List<String> real = new ArrayList<>();
        final StringBuilder digits = new StringBuilder();
        for (final String c : clusters)
        {
            final int head = c.codePointAt(0);
            if (realLetter(head))
            {
                real.add(scriptOf(head));
            }
            else if (classify(head) == DIGIT)
            {
                digits.appendCodePoint(head);
            }
        }
        if (real.isEmpty())
        {
            return digits.toString();
        }
        if (scriptsFit(realScripts(word)))
        {
            return word;
        }
        final List<Set<String>> candidates = new ArrayList<>();
        for (final String sc : new LinkedHashSet<>(real))
        {
            candidates.add(Collections.singleton(sc));
        }
        final Set<String> present = new HashSet<>(real);
        for (final Set<String> combo : SCRIPT_COMBOS)
        {
            for (final String sc : combo)
            {
                if (present.contains(sc))
                {
                    candidates.add(combo);
                    break;
                }
            }
        }
        Set<String> best = null;
        int bestCount = -1;
        boolean bestFirst = false;
        for (final Set<String> group : candidates)
        {
            int count = 0;
            for (final String sc : real)
            {
                if (group.contains(sc))
                {
                    count++;
                }
            }
            final boolean first = group.contains(real.get(0));
            // The first of equal scores wins, as max() in the reference.
            if (count > bestCount || (count == bestCount && first && !bestFirst))
            {
                best = group;
                bestCount = count;
                bestFirst = first;
            }
        }
        final StringBuilder out = new StringBuilder(word.length());
        for (final String cluster : clusters)
        {
            final int head = cluster.codePointAt(0);
            final String sc = scriptOf(head);
            if (neutral(sc) || best.contains(sc))
            {
                out.appendCodePoint(head);
                for (int i = Character.charCount(head); i < cluster.length(); )
                {
                    final int m = cluster.codePointAt(i);
                    i += Character.charCount(m);
                    final String ms = scriptOf(m);
                    if (neutral(ms) || best.contains(ms))
                    {
                        out.appendCodePoint(m);
                    }
                }
            }
        }
        return out.toString();
    }

    /** Marks only after a letter, at most MAX_MARKS_PER_LETTER, never the same twice in a row. */
    private static String markRules(final String word)
    {
        final StringBuilder out = new StringBuilder(word.length());
        boolean afterLetter = false;
        int marks = 0;
        int lastMark = -1;
        for (int i = 0; i < word.length(); )
        {
            final int ch = word.codePointAt(i);
            i += Character.charCount(ch);
            final char cls = classify(ch);
            if (cls == MARK)
            {
                if (afterLetter && marks < MAX_MARKS_PER_LETTER && ch != lastMark)
                {
                    out.appendCodePoint(ch);
                    marks++;
                    lastMark = ch;
                }
            }
            else
            {
                out.appendCodePoint(ch);
                afterLetter = cls == LETTER;
                marks = 0;
                lastMark = -1;
            }
        }
        return out.toString();
    }

    /** Cuts before a letter (with its marks), a digit, a connector or a space so that both limits hold. */
    private static String cutToLimits(final String s)
    {
        int cps = 0;
        int size = 0;
        int end = 0;
        for (final String cluster : clusters(s))
        {
            cps += codePointCount(cluster);
            size += utf8Length(cluster);
            if (cps > MAX_CODE_POINTS || size > MAX_UTF8_BYTES)
            {
                break;
            }
            end += cluster.length();
        }
        return s.substring(0, end);
    }

    /** The key part of a fallback label: the last 6 hex digits of the key, upper case. */
    static String fallbackKeyTag(@Nullable final String publicKeyHex)
    {
        final String key = publicKeyHex == null ? "" : publicKeyHex.trim();
        final String tail = key.length() > FALLBACK_KEY_HEX_CHARS ? key.substring(key.length() - FALLBACK_KEY_HEX_CHARS)
                                                                  : key;
        return tail.toUpperCase(Locale.ROOT);
    }

    /**
     * §5.2: the cleaned name, or the label for a name that cleans to nothing ("Member #A1B2C3"); the label's words
     * come from {@code labelFormat}, a format with one %s for the key part.
     */
    static String displayName(@Nullable final String raw, @Nullable final String publicKeyHex,
                              @NonNull final String labelFormat)
    {
        final String cleaned = sanitizeIncomingName(raw);
        return cleaned.isEmpty() ? fallbackLabel(publicKeyHex, labelFormat) : cleaned;
    }

    /**
     * KHANDAQ (task 25, batch 0): a label format ("عضو #%1$s") with the mark of the key between LRI and PDI, for a
     * right-to-left language, where "#A1B2C3" read "A1B2C3#". On the screen only: the label is never stored or sent,
     * and a forward that writes one takes it {@link #withoutKeyTagIsolates}.
     */
    static String isolateKeyTag(final String labelFormat)
    {
        return labelFormat.replace("#%1$s", LRI + "#%1$s" + PDI);
    }

    /** The label (or a line holding one) without the isolates {@link #isolateKeyTag} put around a key's mark. */
    static String withoutKeyTagIsolates(@Nullable final String text)
    {
        return text == null ? null : KEY_TAG_ISOLATED.matcher(text).replaceAll("$1");
    }

    private static final java.util.regex.Pattern KEY_TAG_ISOLATED =
            java.util.regex.Pattern.compile("\u2066(#[0-9A-Fa-f]+)\u2069");

    static String fallbackLabel(@Nullable final String publicKeyHex, @NonNull final String labelFormat)
    {
        return String.format(Locale.ROOT, labelFormat, fallbackKeyTag(publicKeyHex));
    }

    /**
     * Whether text is a key-derived label of this key: the bare short id (stored as a placeholder by older versions)
     * or a fallback label ending in " #" + the short id. "#" never occurs in a cleaned name.
     */
    static boolean isKeyLabel(@Nullable final String text, @Nullable final String publicKeyHex)
    {
        if (text == null || publicKeyHex == null || publicKeyHex.trim().length() < FALLBACK_KEY_HEX_CHARS)
        {
            return false;
        }
        final String tag = fallbackKeyTag(publicKeyHex);
        final String t = withoutKeyTagIsolates(text).trim();
        return t.equalsIgnoreCase(tag) || t.toUpperCase(Locale.ROOT).endsWith("#" + tag);
    }

    // ---- the same name, another person (§5.5) ------------------------------------------------------------------------

    /**
     * What two shown names are compared by: letter case folded, what looks like a digit as that digit, a hyphen and an
     * apostrophe as a space ("0leg" and "Oleg" have one key). Only compared; never shown, kept or sent.
     */
    static String sharedNameKey(final String cleanName)
    {
        final String s = nfc(foldedCase(cleanName));
        final StringBuilder key = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            i += Character.charCount(ch);
            key.appendCodePoint(connector(ch) != 0 ? ' ' : lookAlikeDigit(ch));
        }
        return key.toString();
    }

    /**
     * Every code point of {@code text} case folded ({@link #foldCase}): what two names (§5.5) and a handle and a token
     * of a mention (§4; docs/DESIGN-group-mentions-hidden.md section 1) are compared by.
     */
    static String foldedCase(final String text)
    {
        final StringBuilder folded = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); )
        {
            final int ch = text.codePointAt(i);
            i += Character.charCount(ch);
            folded.appendCodePoint(foldCase(ch));
        }
        return folded.toString();
    }

    /**
     * Simple case folding of one code point, without a locale. By way of upper case, so that both forms of a letter
     * with three (final sigma, long s) meet; U+0130 and U+0131 would become "i" that way, and are their own forms.
     */
    private static int foldCase(final int cp)
    {
        return cp == 0x0130 || cp == 0x0131 ? cp : Character.toLowerCase(Character.toUpperCase(cp));
    }

    /**
     * The ASCII digit a case-folded code point is or looks like, whatever its script: the Arabic and the Persian
     * digits, which are drawn alike, and the letters that pass for a digit. Anything else as it is: a letter never
     * becomes a letter.
     */
    private static int lookAlikeDigit(final int cp)
    {
        if (cp >= 0x0660 && cp <= 0x0669)
        {
            return '0' + (cp - 0x0660);
        }
        if (cp >= 0x06F0 && cp <= 0x06F9)
        {
            return '0' + (cp - 0x06F0);
        }
        switch (cp)
        {
            case 0x006F: // o
            case 0x043E: // Cyrillic o
                return '0';
            case 0x0069: // i
            case 0x006C: // l
            case 0x0456: // Cyrillic Byelorussian-Ukrainian i
            case 0x04CF: // Cyrillic palochka
            case 0x0627: // alef
            case 0x0623: // alef with hamza above
            case 0x0625: // alef with hamza below
            case 0x0622: // alef with madda
            case 0x0671: // alef wasla
                return '1';
            case 0x0437: // Cyrillic ze
                return '3';
            case 0x0647: // Arabic heh
                return '5';
            case 0x0431: // Cyrillic be
                return '6';
            default:
                return cp;
        }
    }

    // ---- mentions (§4) --------------------------------------------------------------------------------------------

    /** The @handle derived from a CLEANED name; empty -> "u" + the first 8 hex of the key, upper case. */
    static String mentionHandle(@Nullable final String cleanName, @Nullable final String publicKeyHex)
    {
        if (cleanName != null && !cleanName.isEmpty())
        {
            return cleanName.replace(' ', '_').replace('-', '_').replace('\'', '_');
        }
        final String key = publicKeyHex == null ? "" : publicKeyHex.trim();
        return "u" + key.substring(0, Math.min(8, key.length())).toUpperCase(Locale.ROOT);
    }

    /** A handle from a received [KQ|m|key:handle] entry, NFC, or null when it may not be used. */
    @Nullable
    static String incomingHandle(@Nullable final String handle)
    {
        if (handle == null)
        {
            return null;
        }
        final String h = nfc(handle);
        final int n = codePointCount(h);
        if (n < 1 || n > MAX_CODE_POINTS)
        {
            return null;
        }
        for (int i = 0; i < h.length(); )
        {
            final int ch = h.codePointAt(i);
            i += Character.charCount(ch);
            final char cls = classify(ch);
            if (ch != '_' && cls != LETTER && cls != MARK && cls != DIGIT)
            {
                return null;
            }
        }
        return h;
    }

    // ---- 3. group names, topics, file names (§8) -----------------------------------------------------------------

    private static boolean bidiControl(final int cp)
    {
        return cp == 0x061C || cp == 0x200E || cp == 0x200F || (cp >= 0x202A && cp <= 0x202E)
               || (cp >= 0x2066 && cp <= 0x2069);
    }

    private static boolean displayKeepsInvisible(final int cp)
    {
        return cp == 0x200C || cp == 0x200D || (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0100 && cp <= 0xE01EF)
               || (cp >= 0xE0020 && cp <= 0xE007F) || cp == 0x180B || cp == 0x180C || cp == 0x180D || cp == 0x180F;
    }

    static String sanitizeDisplayText(@Nullable final byte[] raw)
    {
        return sanitizeDisplayText(decodeWire(raw));
    }

    /**
     * Text that keeps its own rules (a group name, a topic, a file name) but is shown only as plain text: no bidi
     * controls, no control or invisible characters (emoji joiners and selectors stay), one line.
     */
    static String sanitizeDisplayText(@Nullable final String raw)
    {
        if (raw == null || raw.isEmpty())
        {
            return "";
        }
        final String s = nfc(raw);
        final StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); )
        {
            final int ch = s.codePointAt(i);
            i += Character.charCount(ch);
            if (bidiControl(ch))
            {
                continue;
            }
            final char cls = classify(ch);
            if (cls == SPACE || cls == WHITESPACE)
            {
                if (out.length() > 0 && out.charAt(out.length() - 1) != ' ')
                {
                    out.append(' ');
                }
            }
            else if (displayKeepsInvisible(ch))
            {
                out.appendCodePoint(ch);
            }
            else if (cls != INVISIBLE && cls != UNSUPPORTED)
            {
                out.appendCodePoint(ch);
            }
        }
        int start = 0;
        int end = out.length();
        while (start < end && out.charAt(start) == ' ')
        {
            start++;
        }
        while (end > start && out.charAt(end - 1) == ' ')
        {
            end--;
        }
        return out.substring(start, end);
    }

    /**
     * A name a file carries that says nothing to a person (HelperFiletransfer.looksLikeInternalFtName): none, a size
     * ("1234 bytes"), a voice note's own name (voice_ and its digits, .file.m4a; or a path to it), a hash or an id of
     * 32 hex digits or more, or a long name of ids joined by "_". Where it would stand, the kind of the file is said.
     */
    static boolean isInternalFileName(@Nullable final String name)
    {
        if ((name == null) || name.isEmpty())
        {
            return true;
        }
        if (name.contains(" bytes"))
        {
            return true;
        }
        if (AutoDownloadPreference.isVoiceNoteName(name.substring(name.lastIndexOf('/') + 1)))
        {
            return true;
        }
        if (name.length() >= 32 && name.matches("(?i)[0-9A-F]+"))
        {
            return true;
        }
        return (name.length() > 48) && name.contains("_");
    }

    /**
     * KHANDAQ (12.12.2026, docs/NAMES.md section 8): a file's name as its entry shows it and TalkBack says it, the
     * display-safe name, or "" when the file has none and the word File stands in its place: an empty name, or one with
     * nothing before its last dot but dots and spaces (".pdf", ".", "..."). ".tar.gz" and "a." are names. Vectors:
     * file_name_cases; the reference is shown_file_name.
     */
    static String shownFileName(@Nullable final String raw)
    {
        return named(sanitizeDisplayText(raw));
    }

    static String shownFileName(@Nullable final byte[] raw)
    {
        return named(sanitizeDisplayText(raw));
    }

    private static String named(final String name)
    {
        final int dot = name.lastIndexOf('.');
        final int stemEnd = (dot < 0) ? name.length() : dot;
        for (int i = 0; i < stemEnd; i++)
        {
            final char c = name.charAt(i);
            if (c != '.' && c != ' ')
            {
                return name;
            }
        }
        return "";
    }

    private NameRules()
    {
    }
}

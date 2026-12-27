package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * KHANDAQ (links, task 11): the link contract v1 on Android (docs/LINKS.md): parse_link, find_link, build_link,
 * route and pending_decision of tools/links/link_vectors_check.py, test for test in the same order. Every way a link
 * reaches the app (a VIEW intent, the Play install referrer, Paste, the profile's own link) goes through this one
 * parser; nothing here touches Android, the network or the database, so LinkVectorsTest runs it on the JVM.
 * <p>
 * A link never does anything by itself: {@link #route} only says whether to keep it for later, show a card or say
 * why not. The card sends a request, joins or unblocks only on a tap (LinkCardActivity).
 */
final class KhandaqLink
{
    static final int CONTRACT_VERSION = 1;

    static final String HOST = "khandaq.org";
    static final String APP_SCHEME = "khandaq";
    static final String LEGACY_SCHEME = "tox";
    static final String ANDROID_PACKAGE = "com.khandaq.messenger";
    static final String PLAY_DETAILS_URL = "https://play.google.com/store/apps/details?id=" + ANDROID_PACKAGE;

    static final int MAX_INPUT_CHARS = 2048;
    static final int CHECK_HEX_CHARS = 6;
    static final long PENDING_TTL_SECONDS = 7L * 24L * 3600L;
    static final int TOX_ID_HEX = 76;
    static final int KEY_HEX = 64;
    static final int LABEL_HEX = 6;

    static final String KIND_PERSON = "u";
    static final String KIND_GROUP = "g";

    // ---- what parse_link can refuse with, and the one message each maps to ----

    static final String CODE_EMPTY = "empty";
    static final String CODE_BAD_CHARS = "bad_chars";
    static final String CODE_TOO_LONG = "too_long";
    static final String CODE_NOT_A_LINK = "not_a_link";
    static final String CODE_FOREIGN_SCHEME = "foreign_scheme";
    static final String CODE_FOREIGN_HOST = "foreign_host";
    static final String CODE_DAMAGED = "damaged";
    static final String CODE_UNSUPPORTED_KIND = "unsupported_kind";
    static final String CODE_UNSUPPORTED_VERSION = "unsupported_version";
    static final String CODE_UNSUPPORTED_FORM = "unsupported_form";
    static final String CODE_NO_LINK = "no_link";

    static final String MESSAGE_DAMAGED = "damaged";
    static final String MESSAGE_UPDATE = "update";
    static final String MESSAGE_NOT_KHANDAQ = "not_khandaq";

    static final String FORM_WEB = "web";
    static final String FORM_SCHEME = "scheme";
    static final String FORM_TOX = "tox";
    static final String FORM_KHANDAQ_GROUP = "khandaq_group";
    static final String FORM_KHANDAQ_ADD = "khandaq_add";

    // ---- what the app knows about the target (route's input) and what a card shows (its output) ----

    static final String RELATION_SELF = "self";
    static final String RELATION_BLOCKED = "blocked";
    static final String RELATION_FRIEND = "friend";
    static final String RELATION_REQUEST_SENT = "request_sent";
    static final String RELATION_REQUEST_RECEIVED = "request_received";
    static final String RELATION_MEMBER = "member";
    static final String RELATION_NONE = "none";

    static final String CARD_CONTACT = "contact";
    static final String CARD_GROUP = "group";

    static final String STATE_SELF = "self";
    static final String STATE_BLOCKED = "blocked";
    static final String STATE_CONTACT = "contact";
    static final String STATE_REQUEST_SENT = "request_sent";
    static final String STATE_REQUEST_RECEIVED = "request_received";
    static final String STATE_NOT_CONTACT = "not_contact";
    static final String STATE_MEMBER = "member";
    static final String STATE_NOT_MEMBER = "not_member";

    static final String ACTION_UNBLOCK = "unblock";
    static final String ACTION_OPEN_CHAT = "open_chat";
    static final String ACTION_ACCEPT_REQUEST = "accept_request";
    static final String ACTION_ADD_CONTACT = "add_contact";
    static final String ACTION_OPEN_GROUP = "open_group";
    static final String ACTION_JOIN_GROUP = "join_group";

    static final String NAME_FROM_OWN = "own";
    static final String NAME_FROM_LOCAL = "local";
    static final String NAME_FROM_LINK = "link";

    /** One kind of link: the highest body version this client reads, the ID's hex length, the name hint's bytes. */
    static final class Kind
    {
        final int maxVersion;
        final int idHex;
        final int nameMaxBytes;

        Kind(final int maxVersion, final int idHex, final int nameMaxBytes)
        {
            this.maxVersion = maxVersion;
            this.idHex = idHex;
            this.nameMaxBytes = nameMaxBytes;
        }
    }

    static final Map<String, Kind> KINDS;
    /** Letters that are taken but have no handler yet: they parse as unsupported_kind like any unknown letter. */
    static final List<String> RESERVED_KINDS = Collections.unmodifiableList(java.util.Arrays.asList("c", "m", "s"));
    static final Map<String, String> ERROR_MESSAGES;

    static
    {
        final Map<String, Kind> kinds = new HashMap<>();
        kinds.put(KIND_PERSON, new Kind(1, TOX_ID_HEX, 64));
        kinds.put(KIND_GROUP, new Kind(1, KEY_HEX, 48));
        KINDS = Collections.unmodifiableMap(kinds);
        final Map<String, String> messages = new HashMap<>();
        messages.put(CODE_EMPTY, null);
        messages.put(CODE_BAD_CHARS, MESSAGE_DAMAGED);
        messages.put(CODE_TOO_LONG, MESSAGE_DAMAGED);
        messages.put(CODE_NOT_A_LINK, MESSAGE_NOT_KHANDAQ);
        messages.put(CODE_FOREIGN_SCHEME, MESSAGE_NOT_KHANDAQ);
        messages.put(CODE_FOREIGN_HOST, MESSAGE_NOT_KHANDAQ);
        messages.put(CODE_DAMAGED, MESSAGE_DAMAGED);
        messages.put(CODE_UNSUPPORTED_KIND, MESSAGE_UPDATE);
        messages.put(CODE_UNSUPPORTED_VERSION, MESSAGE_UPDATE);
        messages.put(CODE_UNSUPPORTED_FORM, MESSAGE_UPDATE);
        messages.put(CODE_NO_LINK, MESSAGE_NOT_KHANDAQ);
        ERROR_MESSAGES = Collections.unmodifiableMap(messages);
    }

    /** ASCII white space, trimmed from both ends of a link; nothing else is (and around a bare ID, QrCodes). */
    static final String ASCII_WHITESPACE = " \t\n\r\f\u000B";
    /** Wrappers around a link in a sentence, removed before it is parsed. */
    private static final String LEADING_WRAPPERS = "<([{\"'«“‘„";
    private static final String TRAILING_WRAPPERS = ">)]}\"'».,;:!?“”’";

    private static final Pattern SCHEME_RE = Pattern.compile("[A-Za-z][A-Za-z0-9+.\\-]*");
    private static final Pattern BODY_RE = Pattern.compile("[A-Za-z0-9_\\-.]+");
    private static final Pattern SEGMENT_RE = Pattern.compile("[A-Za-z0-9_\\-]+");
    private static final Pattern VERSION_RE = Pattern.compile("[1-9][0-9]{0,2}");
    private static final Pattern UPPER_HEX_RE = Pattern.compile("[0-9A-F]+");
    private static final Pattern ANY_HEX_RE = Pattern.compile("[0-9A-Fa-f]+");

    private KhandaqLink()
    {
    }

    // ---- the result of parse_link ----

    /** A target (ok) or a refusal with its code; for a refusal every other field is null. */
    static final class Result
    {
        final boolean ok;
        @Nullable
        final String code;
        @Nullable
        final String detail;
        @Nullable
        final String kind;
        final int version;
        @Nullable
        final String form;
        /** u: the whole Tox ID, upper case; g: null. */
        @Nullable
        final String toxId;
        /** u: the 64-hex public key; g: null. */
        @Nullable
        final String publicKey;
        @Nullable
        final String nospam;
        /** g: the 64-hex group chat id, upper case; u: null. */
        @Nullable
        final String groupKey;
        /** The name the link gives, as decoded; null without one. Shown only as displayName. */
        @Nullable
        final String nameHint;
        /** The web form of the same target and hint: what is stored as pending and copied. */
        @Nullable
        final String canonical;
        /** The hint through docs/NAMES.md (LinkNames); "" without a hint: the card shows the label then. */
        @Nullable
        final String displayName;
        /** "#" and the last six hex digits of the key (NAMES §5.2): recognition, never a security check. */
        @Nullable
        final String label;

        private Result(final String code, @Nullable final String detail)
        {
            this.ok = false;
            this.code = code;
            this.detail = detail;
            this.kind = null;
            this.version = 0;
            this.form = null;
            this.toxId = null;
            this.publicKey = null;
            this.nospam = null;
            this.groupKey = null;
            this.nameHint = null;
            this.canonical = null;
            this.displayName = null;
            this.label = null;
        }

        private Result(final String kind, final int version, final String form, final String ident,
                       @Nullable final String hint)
        {
            this.ok = true;
            this.code = null;
            this.detail = null;
            this.kind = kind;
            this.version = version;
            this.form = form;
            final boolean person = KIND_PERSON.equals(kind);
            this.toxId = person ? ident : null;
            this.publicKey = person ? ident.substring(0, KEY_HEX) : null;
            this.nospam = person ? ident.substring(KEY_HEX, KEY_HEX + 8) : null;
            this.groupKey = person ? null : ident;
            this.nameHint = hint;
            this.canonical = web(kind, body(kind, ident, hint));
            if (hint == null)
            {
                this.displayName = "";
            }
            else
            {
                this.displayName = person ? LinkNames.incoming(hint) : LinkNames.displayText(hint);
            }
            this.label = keyLabel(ident.substring(0, KEY_HEX));
        }

        boolean isPerson()
        {
            return ok && KIND_PERSON.equals(kind);
        }

        boolean isGroup()
        {
            return ok && KIND_GROUP.equals(kind);
        }

        /** The 64-hex key the target is known by: a person's public key or a group's chat id. */
        @Nullable
        String key()
        {
            return isPerson() ? publicKey : groupKey;
        }

        /** The message key of a refusal (damaged, update, not_khandaq), null for empty and for a target. */
        @Nullable
        String message()
        {
            return ok ? null : ERROR_MESSAGES.get(code);
        }
    }

    private static Result fail(final String code)
    {
        return new Result(code, null);
    }

    private static Result damaged(final String detail)
    {
        return new Result(CODE_DAMAGED, detail);
    }

    // ---- small pieces ----

    /** The 2-byte checksum of a Tox ID: XOR of the even and of the odd bytes of key and nospam. */
    static boolean toxChecksumOk(final String toxIdHex)
    {
        final byte[] data = hexBytes(toxIdHex);
        if (data.length != TOX_ID_HEX / 2)
        {
            return false;
        }
        final int[] check = {0, 0};
        for (int i = 0; i < 36; i++)
        {
            check[i % 2] ^= data[i] & 0xFF;
        }
        return check[0] == (data[36] & 0xFF) && check[1] == (data[37] & 0xFF);
    }

    /** The last segment of every body: SHA-256 of "kind#body-before-the-check", first 3 bytes, upper-case hex. */
    static String linkCheck(final String kind, final String bodyWithoutCheck)
    {
        final byte[] digest;
        try
        {
            digest = MessageDigest.getInstance("SHA-256").digest(
                    (kind + "#" + bodyWithoutCheck).getBytes(StandardCharsets.US_ASCII));
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException(e);
        }
        return hex(digest, CHECK_HEX_CHARS / 2);
    }

    static String keyLabel(final String keyHex)
    {
        return "#" + keyHex.substring(keyHex.length() - LABEL_HEX).toUpperCase(Locale.ROOT);
    }

    static String b64urlEncode(final byte[] data)
    {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    /** The bytes, or null unless the text is the one canonical unpadded base64url spelling of them. */
    @Nullable
    static byte[] b64urlDecodeStrict(final String text)
    {
        if (text.isEmpty() || text.length() % 4 == 1 || !SEGMENT_RE.matcher(text).matches())
        {
            return null;
        }
        final byte[] data;
        try
        {
            data = java.util.Base64.getUrlDecoder().decode(text);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
        return b64urlEncode(data).equals(text) ? data : null;
    }

    /** The name hint of a body: strict base64url, 1..maxBytes bytes, strict UTF-8 (no overlong, no CESU), no NUL. */
    @Nullable
    static String decodeNameHint(final String segment, final int maxBytes)
    {
        final byte[] data = b64urlDecodeStrict(segment);
        if (data == null || data.length < 1 || data.length > maxBytes)
        {
            return null;
        }
        for (final byte b : data)
        {
            if (b == 0)
            {
                return null;
            }
        }
        try
        {
            return StandardCharsets.UTF_8.newDecoder()
                                         .onMalformedInput(CodingErrorAction.REPORT)
                                         .onUnmappableCharacter(CodingErrorAction.REPORT)
                                         .decode(ByteBuffer.wrap(data))
                                         .toString();
        }
        catch (CharacterCodingException e)
        {
            return null;
        }
    }

    private static int firstOf(final String text, final String chars)
    {
        for (int i = 0; i < text.length(); i++)
        {
            if (chars.indexOf(text.charAt(i)) >= 0)
            {
                return i;
            }
        }
        return text.length();
    }

    private static boolean isKindLetter(final char c)
    {
        return c >= 'a' && c <= 'z';
    }

    static String trimAscii(final String text)
    {
        int start = 0;
        int end = text.length();
        while (start < end && ASCII_WHITESPACE.indexOf(text.charAt(start)) >= 0)
        {
            start++;
        }
        while (end > start && ASCII_WHITESPACE.indexOf(text.charAt(end - 1)) >= 0)
        {
            end--;
        }
        return text.substring(start, end);
    }

    // ---- parse ----

    /** Parses one link. The order of the tests is part of the contract (docs/LINKS.md §4). */
    static Result parseLink(@Nullable final String text)
    {
        final String s = trimAscii(text == null ? "" : text);
        if (s.isEmpty())
        {
            return fail(CODE_EMPTY);
        }
        for (int i = 0; i < s.length(); i++)
        {
            final char c = s.charAt(i);
            if (c < 0x21 || c > 0x7E)
            {
                return fail(CODE_BAD_CHARS);
            }
        }
        if (s.length() > MAX_INPUT_CHARS)
        {
            return fail(CODE_TOO_LONG);
        }
        final int colon = s.indexOf(':');
        if (colon <= 0 || !SCHEME_RE.matcher(s.substring(0, colon)).matches())
        {
            return fail(CODE_NOT_A_LINK);
        }
        final String scheme = s.substring(0, colon).toLowerCase(Locale.ROOT);
        final String rest = s.substring(colon + 1);
        if ("https".equals(scheme))
        {
            return parseWeb(rest);
        }
        if (APP_SCHEME.equals(scheme))
        {
            return parseApp(rest);
        }
        if (LEGACY_SCHEME.equals(scheme))
        {
            return parseTox(rest);
        }
        return fail(CODE_FOREIGN_SCHEME);
    }

    private static Result parseWeb(final String afterScheme)
    {
        if (!afterScheme.startsWith("//"))
        {
            return fail(CODE_NOT_A_LINK);
        }
        String rest = afterScheme.substring(2);
        final int end = firstOf(rest, "/?#");
        final String authority = rest.substring(0, end);
        rest = rest.substring(end);
        // No userinfo, no port, no trailing dot, no other host: compared as a whole, without case.
        if (!HOST.equals(authority.toLowerCase(Locale.ROOT)))
        {
            return fail(CODE_FOREIGN_HOST);
        }
        final int hashAt = rest.indexOf('#');
        final String fragment = hashAt == -1 ? null : rest.substring(hashAt + 1);
        final String beforeFragment = hashAt == -1 ? rest : rest.substring(0, hashAt);
        final int queryAt = beforeFragment.indexOf('?');
        // The query is ignored, whatever it holds.
        final String path = queryAt == -1 ? beforeFragment : beforeFragment.substring(0, queryAt);
        final String kind;
        if (path.length() == 2 && path.charAt(0) == '/' && isKindLetter(path.charAt(1)))
        {
            kind = path.substring(1);
        }
        else if (path.length() >= 3 && path.charAt(0) == '/' && isKindLetter(path.charAt(1)) && path.charAt(2) == '/')
        {
            // /<kind>/<alias>: reserved for a future registry of short names.
            return fail(CODE_UNSUPPORTED_FORM);
        }
        else
        {
            return fail(CODE_NOT_A_LINK);
        }
        if (fragment == null || fragment.isEmpty())
        {
            return damaged("body");
        }
        return parseBody(kind, fragment, FORM_WEB);
    }

    private static Result parseApp(final String afterScheme)
    {
        if (afterScheme.length() >= 6 && "group:".equals(afterScheme.substring(0, 6).toLowerCase(Locale.ROOT)))
        {
            return legacyGroup(afterScheme.substring(6), FORM_KHANDAQ_GROUP);
        }
        if (!afterScheme.startsWith("//"))
        {
            return fail(CODE_NOT_A_LINK);
        }
        final String rest = afterScheme.substring(2);
        final int end = firstOf(rest, "/?#");
        final String host = rest.substring(0, end).toLowerCase(Locale.ROOT);
        final String tail = rest.substring(end);
        if (host.length() == 1 && isKindLetter(host.charAt(0)))
        {
            if (!tail.startsWith("/"))
            {
                return damaged("body");
            }
            final String body = tail.substring(1);
            if (body.isEmpty() || firstOf(body, "/?#") != body.length())
            {
                return damaged("body");
            }
            return parseBody(host, body, FORM_SCHEME);
        }
        if ("group".equals(host))
        {
            final String path = tail.substring(0, firstOf(tail, "?#"));
            if (!path.startsWith("/"))
            {
                return damaged("id");
            }
            final String key = path.endsWith("/") && path.length() > 1 ? path.substring(1, path.length() - 1)
                                                                        : path.substring(1);
            return legacyGroup(key, FORM_KHANDAQ_GROUP);
        }
        if ("add".equals(host))
        {
            final String path = tail.substring(0, firstOf(tail, "?#"));
            if (!path.isEmpty() && !"/".equals(path))
            {
                return damaged("id");
            }
            final int queryAt = tail.indexOf('?');
            String query = "";
            if (queryAt != -1)
            {
                query = tail.substring(queryAt + 1);
                final int hashAt = query.indexOf('#');
                if (hashAt != -1)
                {
                    query = query.substring(0, hashAt);
                }
            }
            String value = null;
            for (final String pair : query.split("&", -1))
            {
                final int eq = pair.indexOf('=');
                final String name = eq == -1 ? pair : pair.substring(0, eq);
                if ("id".equals(name.toLowerCase(Locale.ROOT)))
                {
                    value = eq == -1 ? "" : pair.substring(eq + 1);
                    break;
                }
            }
            if (value == null)
            {
                return damaged("id");
            }
            return legacyContact(value, FORM_KHANDAQ_ADD);
        }
        return fail(CODE_NOT_A_LINK);
    }

    private static Result parseTox(final String afterScheme)
    {
        String payload = afterScheme.startsWith("//") ? afterScheme.substring(2) : afterScheme;
        payload = payload.substring(0, firstOf(payload, "?#"));
        int end = payload.length();
        while (end > 0 && payload.charAt(end - 1) == '/')
        {
            end--;
        }
        payload = payload.substring(0, end);
        if (payload.length() == TOX_ID_HEX)
        {
            return legacyContact(payload, FORM_TOX);
        }
        if (payload.length() == KEY_HEX)
        {
            // Android has always read tox:<64 hex> as a public group (the old ToxLink); kept.
            return legacyGroup(payload, FORM_TOX);
        }
        return damaged("id");
    }

    private static Result legacyContact(final String hexText, final String form)
    {
        if (hexText.length() != TOX_ID_HEX || !ANY_HEX_RE.matcher(hexText).matches())
        {
            return damaged("id");
        }
        final String toxId = hexText.toUpperCase(Locale.ROOT);
        if (!toxChecksumOk(toxId))
        {
            return damaged("tox_checksum");
        }
        return new Result(KIND_PERSON, 1, form, toxId, null);
    }

    private static Result legacyGroup(final String hexText, final String form)
    {
        if (hexText.length() != KEY_HEX || !ANY_HEX_RE.matcher(hexText).matches())
        {
            return damaged("id");
        }
        return new Result(KIND_GROUP, 1, form, hexText.toUpperCase(Locale.ROOT), null);
    }

    private static Result parseBody(final String kind, final String body, final String form)
    {
        // 1. The envelope every kind and version keeps: <version>.<field>[.<field>...].<check>
        if (!BODY_RE.matcher(body).matches())
        {
            return damaged("body");
        }
        final String[] segments = body.split("\\.", -1);
        if (segments.length < 3)
        {
            return damaged("body");
        }
        for (final String segment : segments)
        {
            if (segment.isEmpty())
            {
                return damaged("body");
            }
        }
        if (!VERSION_RE.matcher(segments[0]).matches())
        {
            return damaged("body");
        }
        final String check = segments[segments.length - 1];
        if (check.length() != CHECK_HEX_CHARS || !UPPER_HEX_RE.matcher(check).matches())
        {
            return damaged("body");
        }
        // 2. The check covers the whole body, so a cut or an edit anywhere is caught here.
        if (!check.equals(linkCheck(kind, body.substring(0, body.length() - (CHECK_HEX_CHARS + 1)))))
        {
            return damaged("check");
        }
        // 3. Only now: does this client know the kind and the version?
        final Kind spec = KINDS.get(kind);
        if (spec == null)
        {
            return fail(CODE_UNSUPPORTED_KIND);
        }
        final int version = Integer.parseInt(segments[0]);
        if (version > spec.maxVersion)
        {
            return fail(CODE_UNSUPPORTED_VERSION);
        }
        // 4. Fields of version 1: <id>[.<name hint>]
        final int fields = segments.length - 2;
        if (fields != 1 && fields != 2)
        {
            return damaged("segments");
        }
        final String ident = segments[1];
        if (ident.length() != spec.idHex || !UPPER_HEX_RE.matcher(ident).matches())
        {
            return damaged("id");
        }
        if (KIND_PERSON.equals(kind) && !toxChecksumOk(ident))
        {
            return damaged("tox_checksum");
        }
        String hint = null;
        if (fields == 2)
        {
            hint = decodeNameHint(segments[2], spec.nameMaxBytes);
            if (hint == null)
            {
                return damaged("name");
            }
        }
        return new Result(kind, version, form, ident, hint);
    }

    // ---- build ----

    /**
     * What goes into a link for {@code name} ("" = no hint segment). u: the name as other clients show it, then whole
     * words while they fit in 64 UTF-8 bytes (a first word over that means no hint). g: the group name as shown, cut
     * at a code point to 48 bytes, spaces trimmed.
     */
    static String nameHint(final String kind, @Nullable final String name)
    {
        if (name == null || name.isEmpty())
        {
            return "";
        }
        if (KIND_PERSON.equals(kind))
        {
            final int max = KINDS.get(KIND_PERSON).nameMaxBytes;
            final List<String> kept = new ArrayList<>();
            for (final String word : LinkNames.incoming(name).split(" ", -1))
            {
                if (word.isEmpty())
                {
                    break;
                }
                kept.add(word);
                if (utf8Length(String.join(" ", kept)) > max)
                {
                    kept.remove(kept.size() - 1);
                    break;
                }
            }
            return String.join(" ", kept);
        }
        String text = LinkNames.displayText(name);
        final int max = KINDS.get(KIND_GROUP).nameMaxBytes;
        while (utf8Length(text) > max)
        {
            text = text.substring(0, text.offsetByCodePoints(text.length(), -1));
        }
        int start = 0;
        int end = text.length();
        while (start < end && text.charAt(start) == ' ')
        {
            start++;
        }
        while (end > start && text.charAt(end - 1) == ' ')
        {
            end--;
        }
        return text.substring(start, end);
    }

    static int utf8Length(final String text)
    {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String body(final String kind, final String ident, @Nullable final String hint)
    {
        final StringBuilder head = new StringBuilder("1.").append(ident);
        if (hint != null && !hint.isEmpty())
        {
            head.append('.').append(b64urlEncode(hint.getBytes(StandardCharsets.UTF_8)));
        }
        return head + "." + linkCheck(kind, head.toString());
    }

    private static String web(final String kind, final String body)
    {
        return "https://" + HOST + "/" + kind + "#" + body;
    }

    private static String scheme(final String kind, final String body)
    {
        return APP_SCHEME + "://" + kind + "/" + body;
    }

    /** The ID of a kind, upper case; refused (never repaired) when its length, hex or Tox checksum is wrong. */
    static String checkedIdent(final String kind, final String ident)
    {
        final Kind spec = KINDS.get(kind);
        if (spec == null)
        {
            throw new IllegalArgumentException("unknown kind " + kind);
        }
        final String upper = ident == null ? "" : ident.toUpperCase(Locale.ROOT);
        if (upper.length() != spec.idHex || !UPPER_HEX_RE.matcher(upper).matches())
        {
            throw new IllegalArgumentException("bad id");
        }
        if (KIND_PERSON.equals(kind) && !toxChecksumOk(upper))
        {
            throw new IllegalArgumentException("bad Tox ID checksum");
        }
        return upper;
    }

    /** The canonical link: the web form, shared, shown as a QR code and copied. */
    static String buildLink(final String kind, final String ident, @Nullable final String name)
    {
        return web(kind, body(kind, checkedIdent(kind, ident), nameHint(kind, name)));
    }

    /** The app scheme form, as the invitation page's "Open in Khandaq" builds it. */
    static String buildSchemeLink(final String kind, final String ident, @Nullable final String name)
    {
        return scheme(kind, body(kind, checkedIdent(kind, ident), nameHint(kind, name)));
    }

    /**
     * The Play listing with an install referrer, as the invitation page builds it: the scheme link WITHOUT the name,
     * which is all InstallReferrerOnce gets back (docs/LINKS.md §9.1). Kept here so this port checks every vector.
     */
    static String playStoreUrl(final String kind, final String ident)
    {
        return PLAY_DETAILS_URL + "&referrer=" + percentEncode(scheme(kind, body(kind, checkedIdent(kind, ident), null)));
    }

    /** "Open in Khandaq" of the invitation page on Android: the app by package, Play with the referrer without it. */
    static String androidIntentUrl(final String kind, final String ident, @Nullable final String name)
    {
        final String checked = checkedIdent(kind, ident);
        return "intent://" + kind + "/" + body(kind, checked, nameHint(kind, name)) + "#Intent;scheme=" + APP_SCHEME
               + ";package=" + ANDROID_PACKAGE + ";S.browser_fallback_url=" + percentEncode(playStoreUrl(kind, checked))
               + ";end";
    }

    /** Percent-encoding of everything but the RFC 3986 unreserved characters (Python's quote(text, safe="")). */
    static String percentEncode(final String text)
    {
        final StringBuilder out = new StringBuilder();
        for (final byte b : text.getBytes(StandardCharsets.UTF_8))
        {
            final int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.'
                || c == '_' || c == '~')
            {
                out.append((char) c);
            }
            else
            {
                out.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
                   .append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return out.toString();
    }

    // ---- find in pasted text ----

    /**
     * Unicode White_Space (PropList.txt): what separates words when a link is looked for in pasted text, and the
     * spacing that the key field of Join a group, the ID field of New contact and the command line drop (GRP-30).
     */
    static boolean isWhiteSpace(final int cp)
    {
        return (cp >= 0x09 && cp <= 0x0D) || cp == 0x20 || cp == 0x85 || cp == 0xA0 || cp == 0x1680
               || (cp >= 0x2000 && cp <= 0x200A) || cp == 0x2028 || cp == 0x2029 || cp == 0x202F || cp == 0x205F
               || cp == 0x3000;
    }

    private static List<String> words(final String text)
    {
        final List<String> words = new ArrayList<>();
        final StringBuilder word = new StringBuilder();
        int i = 0;
        while (i < text.length())
        {
            final int cp = text.codePointAt(i);
            if (isWhiteSpace(cp))
            {
                if (word.length() > 0)
                {
                    words.add(word.toString());
                    word.setLength(0);
                }
            }
            else
            {
                word.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        if (word.length() > 0)
        {
            words.add(word.toString());
        }
        return words;
    }

    private static String unwrap(final String word)
    {
        int start = 0;
        int end = word.length();
        while (start < end && LEADING_WRAPPERS.indexOf(word.charAt(start)) >= 0)
        {
            start++;
        }
        while (end > start && TRAILING_WRAPPERS.indexOf(word.charAt(end - 1)) >= 0)
        {
            end--;
        }
        return word.substring(start, end);
    }

    /**
     * The first link in pasted text that parses; else the first of our links that does not (so the app can say
     * "damaged" or "update"); else no_link. A word counts only if it starts with one of our schemes once the wrappers
     * around it are gone: a link glued to a word or inside another address is not dug out.
     */
    static Result findLink(@Nullable final String text)
    {
        return findLink(text, null);
    }

    /**
     * As {@link #findLink(String)}; {@code taken}, when given, gets the word the result was read from, the wrappers
     * around it gone: the link as the text holds it, for a form that reads links itself (QrCodes). Nothing for no_link.
     */
    static Result findLink(@Nullable final String text, @Nullable final StringBuilder taken)
    {
        Result refused = null;
        String refusedWord = null;
        for (final String word : words(text == null ? "" : text))
        {
            final String candidate = unwrap(word);
            final String low = candidate.toLowerCase(Locale.ROOT);
            if (!(low.startsWith("https://") || low.startsWith(APP_SCHEME + ":") || low.startsWith(LEGACY_SCHEME + ":")))
            {
                continue;
            }
            final Result result = parseLink(candidate);
            if (result.ok)
            {
                if (taken != null)
                {
                    taken.append(candidate);
                }
                return result;
            }
            final String message = result.message();
            if (refused == null && (MESSAGE_DAMAGED.equals(message) || MESSAGE_UPDATE.equals(message))
                && !CODE_BAD_CHARS.equals(result.code) && !CODE_TOO_LONG.equals(result.code))
            {
                refused = result;
                refusedWord = candidate;
            }
        }
        if (refused == null)
        {
            return fail(CODE_NO_LINK);
        }
        if (taken != null)
        {
            taken.append(refusedWord);
        }
        return refused;
    }

    /**
     * KHANDAQ (task 46): the key of the group whose link of today, its web or app form, {@link #findLink} finds in
     * {@code text}; null when the link found is a person's, a legacy one (read where it always was), damaged or too
     * new, or there is none.
     */
    @Nullable
    static String groupKeyIn(@Nullable final String text)
    {
        final Result found = findLink(text);
        return found.isGroup() && (FORM_WEB.equals(found.form) || FORM_SCHEME.equals(found.form)) ? found.groupKey
                                                                                                    : null;
    }

    // ---- route ----

    /** Where the app is when a link reaches it. */
    enum AppState
    {
        /** First launch: no profile yet. */
        NO_PROFILE,
        /** Sign-in, password, PIN or biometric lock on screen, or owed. */
        LOCKED,
        READY
    }

    /** What the app knows about a parsed target: blocked, friend, request_sent, request_received, member or none. */
    interface Relations
    {
        String relationOf(Result link);
    }

    enum Do
    {
        IGNORE, STORE_PENDING, SHOW_ERROR, SHOW_CARD
    }

    /** What route() decides. Fields that do not belong to the decision are null. */
    static final class Decision
    {
        final Do action;
        @Nullable
        final String pending;
        @Nullable
        final String message;
        @Nullable
        final String code;
        @Nullable
        final Result link;
        @Nullable
        final String card;
        @Nullable
        final String state;
        final List<String> actions;
        @Nullable
        final String nameFrom;

        private Decision(final Do action, @Nullable final String pending, @Nullable final String message,
                         @Nullable final String code, @Nullable final Result link, @Nullable final String card,
                         @Nullable final String state, final List<String> actions, @Nullable final String nameFrom)
        {
            this.action = action;
            this.pending = pending;
            this.message = message;
            this.code = code;
            this.link = link;
            this.card = card;
            this.state = state;
            this.actions = actions;
            this.nameFrom = nameFrom;
        }

        static Decision ignore()
        {
            return new Decision(Do.IGNORE, null, null, null, null, null, null, Collections.emptyList(), null);
        }
    }

    /**
     * What the app does with a link that reached it (docs/LINKS.md §7). Not ready: a link of ours is kept as pending
     * (a refused one too, so the person hears why after the unlock); anything else is ignored. Ready: a card for the
     * relation, or the reason it cannot be opened. {@code relations} is asked only for a target, when ready.
     */
    static Decision route(@Nullable final String text, final AppState app, @Nullable final String selfPublicKey,
                          final Relations relations)
    {
        final String raw = text == null ? "" : text;
        final Result result = parseLink(raw);
        final boolean ready = app == AppState.READY;
        if (!result.ok)
        {
            final String message = result.message();
            if (message == null)
            {
                return Decision.ignore();
            }
            if (!ready)
            {
                if (CODE_DAMAGED.equals(result.code) || CODE_UNSUPPORTED_KIND.equals(result.code)
                    || CODE_UNSUPPORTED_VERSION.equals(result.code) || CODE_UNSUPPORTED_FORM.equals(result.code))
                {
                    return new Decision(Do.STORE_PENDING, trimAscii(raw), null, null, null, null, null,
                                        Collections.emptyList(), null);
                }
                return Decision.ignore();
            }
            return new Decision(Do.SHOW_ERROR, null, message, result.code, result, null, null, Collections.emptyList(),
                                null);
        }
        if (!ready)
        {
            return new Decision(Do.STORE_PENDING, result.canonical, null, null, result, null, null,
                                Collections.emptyList(), null);
        }
        if (result.isPerson())
        {
            final String self = selfPublicKey == null ? "" : selfPublicKey.toUpperCase(Locale.ROOT);
            final String relation = result.publicKey.equals(self) ? RELATION_SELF : relations.relationOf(result);
            final String state;
            final List<String> actions;
            final String nameFrom;
            switch (relation == null ? RELATION_NONE : relation)
            {
                case RELATION_SELF:
                    state = STATE_SELF;
                    actions = Collections.emptyList();
                    nameFrom = NAME_FROM_OWN;
                    break;
                case RELATION_BLOCKED:
                    state = STATE_BLOCKED;
                    actions = Collections.singletonList(ACTION_UNBLOCK);
                    nameFrom = NAME_FROM_LINK;
                    break;
                case RELATION_FRIEND:
                    state = STATE_CONTACT;
                    actions = Collections.singletonList(ACTION_OPEN_CHAT);
                    nameFrom = NAME_FROM_LOCAL;
                    break;
                case RELATION_REQUEST_SENT:
                    state = STATE_REQUEST_SENT;
                    actions = Collections.singletonList(ACTION_OPEN_CHAT);
                    nameFrom = NAME_FROM_LOCAL;
                    break;
                case RELATION_REQUEST_RECEIVED:
                    state = STATE_REQUEST_RECEIVED;
                    actions = Collections.singletonList(ACTION_ACCEPT_REQUEST);
                    nameFrom = NAME_FROM_LINK;
                    break;
                default:
                    state = STATE_NOT_CONTACT;
                    actions = Collections.singletonList(ACTION_ADD_CONTACT);
                    nameFrom = NAME_FROM_LINK;
                    break;
            }
            return new Decision(Do.SHOW_CARD, null, null, null, result, CARD_CONTACT, state, actions, nameFrom);
        }
        final boolean member = RELATION_MEMBER.equals(relations.relationOf(result));
        return new Decision(Do.SHOW_CARD, null, null, null, result, CARD_GROUP, member ? STATE_MEMBER : STATE_NOT_MEMBER,
                            Collections.singletonList(member ? ACTION_OPEN_GROUP : ACTION_JOIN_GROUP),
                            member ? NAME_FROM_LOCAL : NAME_FROM_LINK);
    }

    /**
     * A pending link is delivered once, if it is younger than the TTL by the wall clock. A time in the future (the
     * clock went back) is not trusted: the link is dropped.
     */
    static boolean pendingDeliverable(final long storedAtSeconds, final long nowSeconds)
    {
        final long age = nowSeconds - storedAtSeconds;
        return age >= 0 && age < PENDING_TTL_SECONDS;
    }

    // ---- hex ----

    private static byte[] hexBytes(final String hex)
    {
        if (hex == null || hex.length() % 2 != 0)
        {
            return new byte[0];
        }
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            final int hi = Character.digit(hex.charAt(2 * i), 16);
            final int lo = Character.digit(hex.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0)
            {
                return new byte[0];
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String hex(final byte[] data, final int count)
    {
        final StringBuilder out = new StringBuilder(count * 2);
        for (int i = 0; i < count; i++)
        {
            out.append(Character.toUpperCase(Character.forDigit((data[i] >> 4) & 0xF, 16)))
               .append(Character.toUpperCase(Character.forDigit(data[i] & 0xF, 16)));
        }
        return out.toString();
    }
}

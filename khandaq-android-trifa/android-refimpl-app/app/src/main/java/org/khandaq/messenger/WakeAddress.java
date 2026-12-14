package org.khandaq.messenger;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 2, rules A1 to A7): a contact's address for a wake, as the bytes after the id of
 * their packet 181 give it, read as the contract reads it (tools/wake/build_wake_vectors.py, read_address), or the rule
 * that refuses it. Only the two shapes of our relay are an address; every other host, the third-party relays the phone
 * woke before included, is refused, since a wake there would give this phone's address and the moment it writes to a
 * server Khandaq does not run, and their old shape carries the token in the URL. A wake is built from what this keeps
 * (the kind, the id and the capability), never from the URL as it came (A7).
 */
public final class WakeAddress
{
    /** A1: the most bytes of a packet 181 after its id. */
    public static final int MAX_BYTES = 1372;
    /** A3: a token address of our relay. */
    public static final String TOKEN_PREFIX = KhandaqPush.RELAY_BASE + "/toxfcm/fcm.php?";
    /** A3: a route address of our relay. */
    public static final String ROUTE_PREFIX = KhandaqPush.RELAY_BASE + "/wake?";

    private static final Pattern ROUTE = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_\\-:.]{10,4096}");
    private static final Pattern CAP = Pattern.compile("[A-Za-z0-9_\\-]{16,256}");

    public static final String KIND_TOKEN = "token";
    public static final String KIND_ROUTE = "route";

    /** "token" or "route". */
    public final String kind;
    /** The token, its escapes decoded, or the route id. */
    public final String id;
    /** The capability, or "" when the address has none. */
    public final String cap;

    private WakeAddress(final String kind, final String id, final String cap)
    {
        this.kind = kind;
        this.id = id;
        this.cap = cap;
    }

    public boolean isRoute()
    {
        return KIND_ROUTE.equals(kind);
    }

    /** What a read gives: an address, or the name of the rule that refused the bytes (the vectors' names). */
    public static final class Read
    {
        public final WakeAddress address;
        public final String refusal;

        private Read(final WakeAddress address, final String refusal)
        {
            this.address = address;
            this.refusal = refusal;
        }
    }

    private static Read refused(final String rule)
    {
        return new Read(null, rule);
    }

    /** The address a stored or published URL names, or null. */
    public static WakeAddress of(final String url)
    {
        return (url == null) ? null : read(url.getBytes(StandardCharsets.UTF_8)).address;
    }

    /** A1 to A6 over the bytes after the id of a packet 181. */
    public static Read read(final byte[] raw)
    {
        if (raw == null || raw.length == 0 || raw.length > MAX_BYTES)
        {
            return refused("size");
        }
        final String text;
        try
        {
            text = StandardCharsets.UTF_8.newDecoder()
                                         .onMalformedInput(CodingErrorAction.REPORT)
                                         .onUnmappableCharacter(CodingErrorAction.REPORT)
                                         .decode(ByteBuffer.wrap(raw))
                                         .toString();
        }
        catch (CharacterCodingException e)
        {
            return refused("utf8");
        }
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c < 0x21 || c > 0x7E || c == '@' || c == '\\' || c == '#')
            {
                return refused("character");
            }
        }
        final String kind;
        if (text.startsWith(TOKEN_PREFIX))
        {
            kind = KIND_TOKEN;
        }
        else if (text.startsWith(ROUTE_PREFIX))
        {
            kind = KIND_ROUTE;
        }
        else
        {
            return refused("prefix");
        }
        final Map<String, String> pairs = new HashMap<>();
        // -1: an empty pair at the end is a pair, as the reference splits it.
        for (final String pair : text.substring(text.indexOf('?') + 1).split("&", -1))
        {
            final int eq = pair.indexOf('=');
            if (eq <= 0)
            {
                return refused("query");
            }
            final String name = pair.substring(0, eq);
            if (pairs.containsKey(name))
            {
                return refused("twice");
            }
            pairs.put(name, pair.substring(eq + 1));
        }
        final boolean route = KIND_ROUTE.equals(kind);
        if (route ? (!pairs.containsKey("r") || pairs.containsKey("id"))
                  : (!pairs.containsKey("id") || pairs.containsKey("r")))
        {
            return refused("shape");
        }
        final String id;
        if (route)
        {
            id = pairs.get("r");
            if (!ROUTE.matcher(id).matches())
            {
                return refused("route");
            }
        }
        else
        {
            id = percentDecoded(pairs.get("id"));
            if (id == null || !TOKEN.matcher(id).matches())
            {
                return refused("token");
            }
        }
        final String cap = pairs.get("cap");
        if (cap != null && !CAP.matcher(cap).matches())
        {
            return refused("cap");
        }
        return new Read(new WakeAddress(kind, id, (cap == null) ? "" : cap), "");
    }

    /**
     * %XX of two hex digits each, as the relay's query parser reads them, the bytes then UTF-8; anything else after a %
     * refuses the value (null). A "+" is no space here.
     */
    static String percentDecoded(final String value)
    {
        final ByteBuffer out = ByteBuffer.allocate(value.length() * 4);
        int at = 0;
        while (at < value.length())
        {
            final char c = value.charAt(at);
            if (c == '%')
            {
                if (at + 3 > value.length())
                {
                    return null;
                }
                if (!isHexDigit(value.charAt(at + 1)) || !isHexDigit(value.charAt(at + 2)))
                {
                    return null;
                }
                out.put((byte) ((Character.digit(value.charAt(at + 1), 16) << 4) | Character.digit(value.charAt(at + 2), 16)));
                at += 3;
            }
            else
            {
                out.put(String.valueOf(c).getBytes(StandardCharsets.UTF_8));
                at++;
            }
        }
        out.flip();
        try
        {
            final CharBuffer chars = StandardCharsets.UTF_8.newDecoder()
                                                           .onMalformedInput(CodingErrorAction.REPORT)
                                                           .onUnmappableCharacter(CodingErrorAction.REPORT)
                                                           .decode(out);
            return chars.toString();
        }
        catch (CharacterCodingException e)
        {
            return null;
        }
    }

    /** Character.digit takes the digits of every script; the relay takes ASCII ones only. */
    private static boolean isHexDigit(final char c)
    {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}

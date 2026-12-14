package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 31, 13.12.2026): the rules of auto-delete (docs/AUTO-DELETE.md) against every case of
 * tools/auto-delete/auto_delete_vectors.json, read from the repository: the periods and their names, the three packets
 * byte by byte and the ones a reader drops, who has a timer, the timer of a chat with a person (a packet that comes, a
 * change made here, two devices run through changes and deliveries), our own timer in a group, the end of a message,
 * which of two ends is kept, the ends sent again to a member who joins, the time left, serves and backups, and the
 * default timer of a chat that begins (AutoDelete).
 */
public class AutoDeleteVectorsTest
{
    private static final String VECTORS = "../../../tools/auto-delete/auto_delete_vectors.json";

    private static JsonObject constants;
    private static JsonObject cases;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject vectors = JsonParser.parseString(
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        constants = vectors.getAsJsonObject("constants");
        cases = vectors.getAsJsonObject("cases");
    }

    private static JsonArray family(final String name)
    {
        final JsonArray a = cases.getAsJsonArray(name);
        assertTrue(name + " has cases", a.size() > 0);
        return a;
    }

    private static byte[] unhex(final String s)
    {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++)
        {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    private static long[] longs(final JsonArray a)
    {
        final long[] out = new long[a.size()];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = a.get(i).getAsLong();
        }
        return out;
    }

    private static boolean flag(final JsonObject o, final String key, final boolean otherwise)
    {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : otherwise;
    }

    private static int changer(final JsonElement e)
    {
        if (e == null || e.isJsonNull())
        {
            return AutoDelete.Timer.NOBODY;
        }
        return "me".equals(e.getAsString()) ? AutoDelete.Timer.ME : AutoDelete.Timer.THEM;
    }

    private static AutoDelete.Timer timer(final JsonObject o)
    {
        return new AutoDelete.Timer(o.get("period").getAsLong(), o.get("version").getAsLong(), changer(o.get("changer")),
                                    o.get("at").getAsLong(), o.get("default").getAsBoolean());
    }

    private static String line(final JsonElement e)
    {
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static Boolean maybe(final JsonElement e)
    {
        return e == null || e.isJsonNull() ? null : e.getAsBoolean();
    }

    // ---------------------------------------------------------------------------------------------

    @Test
    public void the_constants_are_the_contracts()
    {
        assertEquals(constants.get("minPeriod").getAsLong(), AutoDelete.MIN_PERIOD);
        assertEquals(constants.get("maxPeriod").getAsLong(), AutoDelete.MAX_PERIOD);
        assertEquals(constants.get("hour").getAsLong(), AutoDelete.HOUR);
        assertEquals(constants.get("day").getAsLong(), AutoDelete.DAY);
        assertEquals(constants.get("week").getAsLong(), AutoDelete.WEEK);
        assertEquals(constants.get("month").getAsLong(), AutoDelete.MONTH);
        assertEquals(constants.get("year").getAsLong(), AutoDelete.YEAR);
        assertArrayEquals(longs(constants.getAsJsonArray("offered")), AutoDelete.OFFERED);
        assertArrayEquals(longs(constants.getAsJsonArray("other")), AutoDelete.OTHER);
        assertEquals(constants.get("serveMarginMs").getAsLong(), AutoDelete.SERVE_MARGIN_MS);
        assertEquals(constants.get("keptChanges").getAsInt(), AutoDelete.KEPT_CHANGES);
        assertEquals(constants.get("resendMost").getAsInt(), AutoDelete.RESEND_MOST);
        assertEquals(constants.get("resendWindowMs").getAsLong(), AutoDelete.RESEND_WINDOW_MS);
        assertEquals(constants.get("unconfirmedAfterMs").getAsLong(), AutoDelete.UNCONFIRMED_AFTER_MS);
        assertEquals(constants.get("personSettingId").getAsInt(), AutoDelete.PKT_TIMER);
        assertEquals(constants.get("personTagId").getAsInt(), AutoDelete.PKT_END);
        assertEquals(constants.get("groupTagId").getAsInt(), AutoDelete.NGC_PKT_END);
    }

    @Test
    public void a_period_is_taken_and_named_as_the_contract_says()
    {
        for (final JsonElement e : family("periods"))
        {
            final JsonObject c = e.getAsJsonObject();
            final long seconds = c.get("seconds").getAsLong();
            final boolean valid = c.get("valid").getAsBoolean();
            assertEquals("valid " + seconds, valid, seconds == 0 || AutoDelete.validPeriod(seconds));
            if (valid)
            {
                final JsonObject n = c.getAsJsonObject("label");
                assertEquals("name of " + seconds,
                             new AutoDelete.Name(n.get("unit").getAsString(), n.get("count").getAsLong()),
                             AutoDelete.name(seconds));
            }
        }
    }

    @Test
    public void each_packet_is_built_and_read_byte_for_byte()
    {
        for (final JsonElement e : family("packets"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final JsonObject f = c.getAsJsonObject("fields");
            final JsonObject r = c.getAsJsonObject("read");
            final byte[] data = unhex(c.get("hex").getAsString());
            switch (c.get("kind").getAsString())
            {
                case "personSetting":
                {
                    final byte[] built = AutoDelete.timerPacket(f.get("period").getAsLong(), f.get("version").getAsLong(),
                                                                f.get("at").getAsLong(), flag(f, "byReceiver", false),
                                                                flag(f, "default", false));
                    assertEquals(id, c.get("hex").getAsString(), AutoDelete.hex(built));
                    final AutoDelete.TimerPacket t = AutoDelete.readTimer(data, data.length);
                    assertNotNull(id, t);
                    assertEquals(id, r.get("period").getAsLong(), t.period);
                    assertEquals(id, r.get("version").getAsLong(), t.version);
                    assertEquals(id, r.get("at").getAsLong(), t.atMs);
                    assertEquals(id, r.get("byReceiver").getAsBoolean(), t.byReceiver);
                    assertEquals(id, r.get("default").getAsBoolean(), t.byDefault);
                    break;
                }
                case "personTag":
                {
                    final int kind = "text".equals(f.get("kind").getAsString()) ? AutoDelete.KIND_TEXT
                                                                                 : AutoDelete.KIND_FILE;
                    final byte[] built = AutoDelete.endPacket(kind, unhex(f.get("anchor").getAsString()),
                                                              f.get("sent").getAsLong(), f.get("period").getAsLong());
                    assertEquals(id, c.get("hex").getAsString(), AutoDelete.hex(built));
                    final AutoDelete.EndPacket t = AutoDelete.readEnd(data, data.length);
                    assertNotNull(id, t);
                    assertEquals(id, r.get("kind").getAsInt(), t.kind);
                    assertEquals(id, r.get("anchor").getAsString(), t.anchorHex());
                    assertEquals(id, r.get("sent").getAsLong(), t.sentSeconds);
                    assertEquals(id, r.get("period").getAsLong(), t.period);
                    break;
                }
                case "groupTag":
                {
                    final boolean text = "text".equals(f.get("kind").getAsString());
                    final byte[] anchor = text ? AutoDelete.textAnchor(f.get("messageId").getAsLong())
                                               : unhex(f.get("anchor").getAsString());
                    final byte[] built = AutoDelete.groupEndPacket(text ? AutoDelete.KIND_TEXT : AutoDelete.KIND_FILE,
                                                                   anchor, unhex(f.get("author").getAsString()),
                                                                   f.get("sent").getAsLong(),
                                                                   f.get("period").getAsLong());
                    assertEquals(id, c.get("hex").getAsString(), AutoDelete.hex(built));
                    final AutoDelete.EndPacket t = AutoDelete.readGroupEnd(data, data.length);
                    assertNotNull(id, t);
                    assertEquals(id, r.get("kind").getAsInt(), t.kind);
                    assertEquals(id, r.get("anchor").getAsString(), t.anchorHex());
                    assertEquals(id, r.get("author").getAsString(), t.authorHex());
                    assertEquals(id, r.get("sent").getAsLong(), t.sentSeconds);
                    assertEquals(id, r.get("period").getAsLong(), t.period);
                    break;
                }
                default:
                    throw new AssertionError("an unknown kind of packet: " + id);
            }
        }
    }

    @Test
    public void a_reader_drops_what_the_contract_drops()
    {
        int kept = 0;
        for (final JsonElement e : family("drops"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            final byte[] data = unhex(c.get("hex").getAsString());
            final Object read;
            switch (c.get("kind").getAsString())
            {
                case "personSetting":
                    read = AutoDelete.readTimer(data, data.length);
                    break;
                case "personTag":
                    read = AutoDelete.readEnd(data, data.length);
                    break;
                case "groupTag":
                    read = AutoDelete.readGroupEnd(data, data.length);
                    break;
                default:
                    throw new AssertionError("an unknown kind of packet: " + id);
            }
            if (c.get("read").isJsonNull())
            {
                assertNull(id + ": " + c.get("why").getAsString(), read);
            }
            else
            {
                assertNotNull(id + ": " + c.get("why").getAsString(), read);
                kept++;
            }
        }
        assertEquals("one packet whose unknown flag bits are ignored", 1, kept);
    }

    @Test
    public void who_has_a_timer()
    {
        for (final JsonElement e : family("may"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            final String chat = f.get("chat").getAsString();
            final boolean offers = AutoDelete.offersTimer("person".equals(chat), "saved".equals(chat),
                                                          flag(f, "community", false), flag(f, "contact", true),
                                                          flag(f, "blocked", false), flag(f, "member", true),
                                                          f.has("role") ? f.get("role").getAsString() : null);
            assertEquals(c.get("name").getAsString(), "control".equals(c.get("expect").getAsString()), offers);
        }
    }

    @Test
    public void a_packet_165_that_comes()
    {
        for (final JsonElement e : family("person"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final byte[] data = unhex(c.get("hex").getAsString());
            final AutoDelete.Outcome got = AutoDelete.take(timer(c.getAsJsonObject("held")), data, data.length,
                                                           c.get("meKeyLower").getAsBoolean());
            final JsonObject x = c.getAsJsonObject("expect");
            assertEquals(name, timer(x.getAsJsonObject("held")), got.held);
            assertEquals(name, line(x.get("line")), got.line);
            assertEquals(name, x.get("answers").getAsBoolean(), got.sends);
            assertEquals(name, maybe(x.get("confirmed")), got.confirmed);
        }
    }

    @Test
    public void a_change_made_here()
    {
        for (final JsonElement e : family("set"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject x = c.getAsJsonObject("expect");
            final long period = c.get("period").getAsLong();
            final boolean byDefault = c.get("default").getAsBoolean();
            if ("person".equals(c.get("chat").getAsString()))
            {
                final AutoDelete.Outcome got = AutoDelete.set(timer(c.getAsJsonObject("held")), period,
                                                              c.get("now").getAsLong(), byDefault);
                assertEquals(name, timer(x.getAsJsonObject("held")), got.held);
                assertEquals(name, line(x.get("line")), got.line);
                assertEquals(name, x.get("sends").getAsBoolean(), got.sends);
            }
            else
            {
                final long held = c.get("held").getAsLong();
                final String got = AutoDelete.ownLine(held, period, byDefault);
                assertEquals(name, line(x.get("line")), got);
                assertEquals(name, x.get("held").getAsLong(), got == null ? held : period);
                assertTrue(name + ": our own timer sends nothing", !x.get("sends").getAsBoolean());
            }
        }
    }

    /** Two devices of one chat, A with the lower key, as the reference runs them. */
    private static final class Pair
    {
        final Map<String, AutoDelete.Timer> held = new HashMap<>();
        final Map<String, List<String>> lines = new HashMap<>();
        final Map<String, Boolean> confirmed = new HashMap<>();
        final Map<String, List<byte[]>> wire = new HashMap<>();
        boolean connected = true;

        Pair()
        {
            for (final String d : new String[]{"A", "B"})
            {
                held.put(d, AutoDelete.Timer.NONE);
                lines.put(d, new ArrayList<>());
                confirmed.put(d, null);
                wire.put(d, new ArrayList<>());
            }
        }

        static String other(final String d)
        {
            return "A".equals(d) ? "B" : "A";
        }

        void step(final JsonObject s)
        {
            final String who = s.get("who").getAsString();
            final long now = s.get("now").getAsLong();
            switch (s.get("do").getAsString())
            {
                case "set":
                {
                    final AutoDelete.Outcome o = AutoDelete.set(held.get(who), s.get("period").getAsLong(), now,
                                                                flag(s, "default", false));
                    held.put(who, o.held);
                    if (o.line != null)
                    {
                        lines.get(who).add(o.line);
                        confirmed.put(who, false);
                    }
                    if (o.sends && connected)
                    {
                        wire.get(other(who)).add(AutoDelete.timerPacket(o.held));
                    }
                    break;
                }
                case "deliver":
                {
                    if (wire.get(who).isEmpty())
                    {
                        break;
                    }
                    final byte[] p = wire.get(who).remove(0);
                    final AutoDelete.Outcome o = AutoDelete.take(held.get(who), p, p.length, "A".equals(who));
                    held.put(who, o.held);
                    if (o.line != null)
                    {
                        lines.get(who).add(o.line);
                    }
                    if (o.confirmed != null)
                    {
                        confirmed.put(who, o.confirmed);
                    }
                    if (o.sends)
                    {
                        wire.get(other(who)).add(AutoDelete.timerPacket(o.held));
                    }
                    break;
                }
                case "forget":
                    held.put(who, AutoDelete.Timer.NONE);
                    confirmed.put(who, null);
                    break;
                case "disconnect":
                    connected = false;
                    wire.get("A").clear();
                    wire.get("B").clear();
                    break;
                case "connect":
                    connected = true;
                    for (final String d : new String[]{"A", "B"})
                    {
                        if (held.get(d).version > 0)
                        {
                            wire.get(other(d)).add(AutoDelete.timerPacket(held.get(d)));
                        }
                    }
                    break;
                default:
                    throw new AssertionError("an unknown step " + s);
            }
        }

        void check(final String name, final String d, final JsonObject x)
        {
            final AutoDelete.Timer t = held.get(d);
            assertEquals(name + " " + d + " period", x.get("period").getAsLong(), t.period);
            assertEquals(name + " " + d + " version", x.get("version").getAsLong(), t.version);
            final String changer = t.changer == AutoDelete.Timer.NOBODY ? null
                                   : (t.changer == AutoDelete.Timer.ME ? d : other(d));
            assertEquals(name + " " + d + " changer", line(x.get("changer")), changer);
            final List<String> want = new ArrayList<>();
            for (final JsonElement l : x.getAsJsonArray("lines"))
            {
                want.add(l.getAsString());
            }
            assertEquals(name + " " + d + " lines", want, lines.get(d));
            assertEquals(name + " " + d + " confirmed", maybe(x.get("confirmed")), confirmed.get(d));
            assertEquals(name + " " + d + " waiting", x.get("waiting").getAsInt(), wire.get(d).size());
        }
    }

    @Test
    public void two_devices_settle_on_one_timer()
    {
        for (final JsonElement e : family("scenarios"))
        {
            final JsonObject c = e.getAsJsonObject();
            final Pair pair = new Pair();
            for (final JsonElement s : c.getAsJsonArray("steps"))
            {
                pair.step(s.getAsJsonObject());
            }
            final JsonObject x = c.getAsJsonObject("expect");
            pair.check(c.get("name").getAsString(), "A", x.getAsJsonObject("A"));
            pair.check(c.get("name").getAsString(), "B", x.getAsJsonObject("B"));
        }
    }

    @Test
    public void when_a_message_goes()
    {
        for (final JsonElement e : family("expiry"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject f = c.getAsJsonObject("facts");
            final String chat = f.get("chat").getAsString();
            final boolean ours = f.get("ours").getAsBoolean();
            final long time = f.get("time").getAsLong();
            final long arrived = f.has("arrived") ? f.get("arrived").getAsLong() : time;
            AutoDelete.EndPacket end = null;
            if (f.has("tag"))
            {
                final JsonObject t = f.getAsJsonObject("tag");
                end = new AutoDelete.EndPacket(AutoDelete.KIND_TEXT, new byte[32], null, t.get("sent").getAsLong(),
                                               t.get("period").getAsLong());
            }
            final List<AutoDelete.Change> changes = new ArrayList<>();
            if (f.has("changes"))
            {
                for (final JsonElement ch : f.getAsJsonArray("changes"))
                {
                    final JsonObject o = ch.getAsJsonObject();
                    changes.add(new AutoDelete.Change(o.get("version").getAsLong(), o.get("period").getAsLong(),
                                                      o.get("at").getAsLong()));
                }
            }
            final long expires;
            if ("saved".equals(chat))
            {
                expires = 0L;
            }
            else if ("group".equals(chat))
            {
                expires = AutoDelete.groupEnd(ours, arrived, end);
            }
            else
            {
                expires = AutoDelete.personEnd(ours, time, arrived, end, changes);
            }
            final JsonObject x = c.getAsJsonObject("expect");
            assertEquals(name, x.get("expires").isJsonNull() ? 0L : x.get("expires").getAsLong(), expires);
            assertEquals(name, x.get("keep").getAsBoolean(), AutoDelete.keeps(expires, f.get("now").getAsLong()));
        }
    }

    @Test
    public void a_device_keeps_the_newest_changes_of_a_chat_with_a_person()
    {
        List<AutoDelete.Change> kept = new ArrayList<>();
        for (long v = 20; v >= 1; v--)
        {
            kept = AutoDelete.keep(kept, new AutoDelete.Change(v, v * AutoDelete.HOUR, 1_000L * v));
        }
        assertEquals(constants.get("keptChanges").getAsInt(), kept.size());
        assertEquals("the oldest kept is version 5", 5L, kept.get(0).version);
        assertEquals("the newest kept is version 20", 20L, kept.get(kept.size() - 1).version);
    }

    private static AutoDelete.HeldEnd end(final JsonElement e)
    {
        if (e == null || e.isJsonNull())
        {
            return null;
        }
        final JsonObject o = e.getAsJsonObject();
        return new AutoDelete.HeldEnd(o.get("firstHand").getAsBoolean(), o.get("expires").getAsLong());
    }

    @Test
    public void the_authors_end_is_final()
    {
        for (final JsonElement e : family("ends"))
        {
            final JsonObject c = e.getAsJsonObject();
            final AutoDelete.HeldEnd got = AutoDelete.takeEnd(end(c.get("held")), end(c.get("incoming")));
            final AutoDelete.HeldEnd want = end(c.get("expect"));
            assertEquals(c.get("name").getAsString(), want.firstHand, got.firstHand);
            assertEquals(c.get("name").getAsString(), want.expiresMs, got.expiresMs);
        }
    }

    @Test
    public void the_ends_sent_again_to_a_member_who_joins()
    {
        for (final JsonElement e : family("resend"))
        {
            final JsonObject c = e.getAsJsonObject();
            final List<AutoDelete.Own> own = new ArrayList<>();
            for (final JsonElement m : c.getAsJsonArray("own"))
            {
                final JsonObject o = m.getAsJsonObject();
                own.add(new AutoDelete.Own(o.get("id").getAsString(), o.get("sent").getAsLong(),
                                           o.get("expires").getAsLong()));
            }
            final List<String> got = new ArrayList<>();
            for (final AutoDelete.Own m : AutoDelete.resend(own, c.get("now").getAsLong()))
            {
                got.add(m.id);
            }
            final List<String> want = new ArrayList<>();
            for (final JsonElement id : c.getAsJsonArray("expect"))
            {
                want.add(id.getAsString());
            }
            assertEquals(c.get("name").getAsString(), want, got);
        }
    }

    /**
     * Section 6, rules 2 and 3a (main, 14.12.2026): the end of a private message of a group, kind 3, with the id its
     * author gave it; which private text of its author it names; and that it never goes again to a member who joins.
     */
    @Test
    public void the_ends_of_private_messages()
    {
        assertEquals(constants.get("kindPrivate").getAsInt(), AutoDelete.KIND_PRIVATE);
        assertEquals(constants.get("privateBindMs").getAsLong(), AutoDelete.PRIVATE_BIND_MS);
        int packets = 0;
        int binds = 0;
        int resends = 0;
        for (final JsonElement e : family("privateEnds"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            switch (c.get("type").getAsString())
            {
                case "packet":
                {
                    final byte[] data = unhex(c.get("hex").getAsString());
                    final AutoDelete.EndPacket t = "groupTag".equals(c.get("kind").getAsString())
                                                   ? AutoDelete.readGroupEnd(data, data.length)
                                                   : AutoDelete.readEnd(data, data.length);
                    if (c.get("read").isJsonNull())
                    {
                        assertNull(name + ": " + c.get("why").getAsString(), t);
                    }
                    else
                    {
                        final JsonObject r = c.getAsJsonObject("read");
                        assertNotNull(name, t);
                        assertEquals(name, r.get("kind").getAsInt(), t.kind);
                        assertEquals(name, r.get("anchor").getAsString(), t.anchorHex());
                        assertEquals(name, r.get("author").getAsString(), t.authorHex());
                        assertEquals(name, r.get("sent").getAsLong(), t.sentSeconds);
                        assertEquals(name, r.get("period").getAsLong(), t.period);
                        assertEquals(name, c.get("hex").getAsString(), AutoDelete.hex(AutoDelete.groupEndPacket(
                                t.kind, t.anchor, t.author, t.sentSeconds, t.period)));
                    }
                    packets++;
                    break;
                }
                case "bind":
                {
                    final List<AutoDelete.PrivateText> texts = new ArrayList<>();
                    for (final JsonElement t : c.getAsJsonArray("texts"))
                    {
                        final JsonObject o = t.getAsJsonObject();
                        texts.add(new AutoDelete.PrivateText(o.get("arrived").getAsLong(), line(o.get("anchor"))));
                    }
                    final JsonObject end = c.getAsJsonObject("end");
                    final int got = AutoDelete.bindPrivate(texts, end.get("anchor").getAsString(),
                                                           end.get("arrived").getAsLong(),
                                                           end.get("privately").getAsBoolean(),
                                                           end.get("firstHand").getAsBoolean());
                    final JsonObject want = c.getAsJsonObject("expect");
                    assertEquals(name, want.get("binds").isJsonNull() ? -1 : want.get("binds").getAsInt(), got);
                    assertEquals(name, want.get("takesAnchor").getAsBoolean(),
                                 got >= 0 && texts.get(got).anchorHex == null);
                    binds++;
                    break;
                }
                case "resend":
                {
                    final List<AutoDelete.Own> own = new ArrayList<>();
                    for (final JsonElement m : c.getAsJsonArray("own"))
                    {
                        final JsonObject o = m.getAsJsonObject();
                        own.add(new AutoDelete.Own(o.get("id").getAsString(), o.get("sent").getAsLong(),
                                                   o.get("expires").getAsLong(), flag(o, "private", false)));
                    }
                    final List<String> got = new ArrayList<>();
                    for (final AutoDelete.Own m : AutoDelete.resend(own, c.get("now").getAsLong()))
                    {
                        got.add(m.id);
                    }
                    final List<String> want = new ArrayList<>();
                    for (final JsonElement id : c.getAsJsonArray("expect"))
                    {
                        want.add(id.getAsString());
                    }
                    assertEquals(name, want, got);
                    resends++;
                    break;
                }
                default:
                    throw new AssertionError("an unknown case: " + name);
            }
        }
        assertEquals(5, packets);
        assertEquals(10, binds);
        assertEquals(1, resends);
    }

    @Test
    public void a_relayed_end_is_taken_only_from_the_member_who_served_its_row()
    {
        assertEquals(constants.get("relayWindowMs").getAsLong(), AutoDelete.RELAY_WINDOW_MS);
        int cases = 0;
        int taken = 0;
        for (final JsonElement e : family("relayed"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final JsonObject end = c.getAsJsonObject("end");
            final JsonObject row = c.getAsJsonObject("row");
            final String servedBy = row.get("servedBy").isJsonNull() ? null : row.get("servedBy").getAsString();
            final boolean got = AutoDelete.takesGroupEnd(end.get("from").getAsString(), end.get("author").getAsString(),
                                                         end.get("privately").getAsBoolean(),
                                                         end.get("arrived").getAsLong(), servedBy,
                                                         row.get("stored").getAsLong());
            assertEquals(name, c.get("expect").getAsBoolean(), got);
            cases++;
            taken += got ? 1 : 0;
        }
        assertEquals(10, cases);
        assertEquals(4, taken);
    }

    @Test
    public void the_time_left_under_the_menu()
    {
        for (final JsonElement e : family("remaining"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject x = c.getAsJsonObject("expect");
            assertEquals("left " + c.get("leftSeconds").getAsLong(),
                         new AutoDelete.Name(x.get("unit").getAsString(), x.get("count").getAsLong()),
                         AutoDelete.remaining(c.get("expires").getAsLong(), c.get("now").getAsLong()));
        }
    }

    @Test
    public void serves_and_backups()
    {
        for (final JsonElement e : family("serve"))
        {
            final JsonObject c = e.getAsJsonObject();
            final long expires = c.get("expires").isJsonNull() ? 0L : c.get("expires").getAsLong();
            final long now = c.get("now").getAsLong();
            assertEquals(c.get("name").getAsString(), c.get("serves").getAsBoolean(), AutoDelete.serves(expires, now));
            assertEquals(c.get("name").getAsString(), c.get("backup").getAsBoolean(), AutoDelete.keeps(expires, now));
        }
    }

    @Test
    public void the_default_of_a_chat_that_begins()
    {
        for (final JsonElement e : family("newChat"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String kind = c.get("kind").getAsString();
            final long period = c.get("default").getAsLong();
            final long now = c.get("now").getAsLong();
            final JsonObject x = c.getAsJsonObject("expect");
            final String name = kind + " " + period;
            final AutoDelete.Timer person = AutoDelete.defaultTimer(kind, period, now);
            if (x.get("person").isJsonNull())
            {
                assertNull(name, person);
            }
            else
            {
                assertEquals(name, timer(x.getAsJsonObject("person")), person);
            }
            final long own = AutoDelete.defaultOwn(kind, period);
            assertEquals(name, x.get("own").isJsonNull() ? 0L : x.get("own").getAsLong(), own);
            final String wantLine = line(x.get("line"));
            final String gotLine = person != null ? AutoDelete.OUR_DEFAULT
                                   : (own != 0 ? AutoDelete.ownLine(0, own, true) : null);
            assertEquals(name, wantLine, gotLine);
            assertEquals(name, x.get("sends").getAsBoolean(), person != null);
        }
    }
}

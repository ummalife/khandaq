package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.StringReader;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 15): the update manifest of every platform, https://khandaq.org/downloads/khandaq-update.json
 * (docs/UPDATES.md), and whether the window of a new version shows.
 *
 * <p>A port of tools/updates/update_reference.py, run against its vectors (update_vectors.json) by
 * UpdateVectorsTest: what the app keeps of a manifest whose signature verified, the builds and versions it compares,
 * the rollout bucket, the notes it shows, and decide. The reader knows every platform, as the reference does, so
 * that the one set of vectors holds for it; the app looks only at android and its own channel. Pure Java, no Android
 * runtime: nothing here touches the network, the disk or the settings.
 */
final class UpdatePolicy
{
    static final String MANIFEST_URL = "https://khandaq.org/downloads/khandaq-update.json";
    static final String SIGNATURE_URL = MANIFEST_URL + ".sig";
    /** The schema the manifest names; a file of another one is not read. */
    static final String SCHEMA = "khandaq-update/2";
    /** What its signature is made for: neither the desktop's older manifest nor a download. */
    static final String NAMESPACE = "khandaq-update";

    static final int MANIFEST_LIMIT = 128 * 1024;
    static final int SIGNATURE_LIMIT = 4 * 1024;
    static final long SERIAL_LIMIT = (1L << 53) - 1;
    static final long BUILD_LIMIT = 2_100_000_000L;
    static final long ARTIFACT_LIMIT = 1L << 30;
    /** UTF-16 units, as String.length() counts them. */
    static final int NOTES_LIMIT = 500;
    static final int DETAIL_LIMIT = 300;
    /** The most hours a manifest may name; the app clamps further (remindSeconds). */
    static final int REMIND_LIMIT = 8760;
    /** A minimum blocks only while the last verified fetch is at most this old... */
    static final long FRESH_SECONDS = 7L * 24 * 3600;
    /** ...and not further ahead of the clock than this. */
    static final long SKEW_SECONDS = 300;

    static final String ANDROID = "android";
    static final String PLAY = "play";
    static final String DIRECT = "direct";
    static final String REGULAR = "regular";
    static final String IMPORTANT = "important";

    private static final List<String> PHONES = Arrays.asList("android", "ios");
    private static final Map<String, List<String>> CHANNELS = new LinkedHashMap<>();
    private static final Map<String, String> DESKTOP_FILES = new LinkedHashMap<>();
    private static final List<String> KINDS = Arrays.asList(REGULAR, IMPORTANT);
    private static final List<String> REASONS = Arrays.asList("security", "compatibility");
    private static final List<String> LANGUAGES = Arrays.asList("en", "ru", "ar", "zh-Hans");

    static
    {
        CHANNELS.put("android", Arrays.asList(PLAY, DIRECT));
        CHANNELS.put("ios", Arrays.asList("appstore", "testflight"));
        CHANNELS.put("windows", Arrays.asList("installer", "zip"));
        CHANNELS.put("macos", Collections.singletonList("zip"));
        CHANNELS.put("linux", Arrays.asList("deb", "portable"));
        DESKTOP_FILES.put("windows/installer", "khandaq-windows-installer.exe");
        DESKTOP_FILES.put("windows/zip", "khandaq-windows-x86_64.zip");
        DESKTOP_FILES.put("macos/zip", "khandaq-macos.zip");
        DESKTOP_FILES.put("linux/deb", "khandaq-messenger_amd64.deb");
        DESKTOP_FILES.put("linux/portable", "khandaq-linux-x86_64-portable.tar.gz");
    }

    // [0-9] and not \d: only the ASCII digits.
    private static final Pattern VERSION =
            Pattern.compile("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");
    private static final Pattern BUILD = Pattern.compile("[1-9][0-9]{0,9}");
    private static final Pattern OS_VERSION = Pattern.compile("(0|[1-9][0-9]{0,5})(?:\\.(0|[1-9][0-9]{0,5})){0,2}");
    private static final Pattern DATE = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern NOTES_URL = Pattern.compile("https://khandaq\\.org(?:[/?#][\\x21-\\x7E]*)?");

    private UpdatePolicy()
    {
    }

    // ---- versions and builds ----

    /** "0.2.98": three decimal parts of at most nine digits, no leading zeros, nothing around; else null. */
    static long[] parseVersion(final String text)
    {
        if (text == null)
        {
            return null;
        }
        final Matcher found = VERSION.matcher(text);
        if (!found.matches())
        {
            return null;
        }
        return new long[]{Long.parseLong(found.group(1)), Long.parseLong(found.group(2)),
                          Long.parseLong(found.group(3))};
    }

    /** A build as text (versionCode, CFBundleVersion): digits without a leading zero, 1 to BUILD_LIMIT; else null. */
    static long[] parseBuild(final String text)
    {
        if (text == null || !BUILD.matcher(text).matches())
        {
            return null;
        }
        final long number = Long.parseLong(text);
        return number <= BUILD_LIMIT ? new long[]{number} : null;
    }

    static boolean isPhone(final String platform)
    {
        return PHONES.contains(platform);
    }

    /** The running copy or a kept value on its platform's axis: a build on the phones, a version elsewhere. */
    static long[] parseAxis(final String platform, final String text)
    {
        return isPhone(platform) ? parseBuild(text) : parseVersion(text);
    }

    /** Negative, zero or positive as a is below, equal to or above b (both on one axis). */
    static int compare(final long[] a, final long[] b)
    {
        final int parts = Math.min(a.length, b.length);
        for (int i = 0; i < parts; i++)
        {
            if (a[i] != b[i])
            {
                return a[i] < b[i] ? -1 : 1;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** "10840", "0.2.98": as the rollout bucket and the reminder spell it. */
    static String axisText(final String platform, final long[] axis)
    {
        if (isPhone(platform))
        {
            return Long.toString(axis[0]);
        }
        return axis[0] + "." + axis[1] + "." + axis[2];
    }

    /** A device's system: an API level on Android, "N[.N[.N]]" elsewhere; else null. */
    static long[] parseOs(final String platform, final String text)
    {
        if (ANDROID.equals(platform))
        {
            return parseBuild(text);
        }
        if (text == null || !OS_VERSION.matcher(text).matches())
        {
            return null;
        }
        final String[] parts = text.split("\\.", -1);
        final long[] out = new long[3];
        for (int i = 0; i < parts.length; i++)
        {
            out[i] = Long.parseLong(parts[i]);
        }
        return out;
    }

    // ---- JSON values, as Python's json and the reference take them ----

    /**
     * A JSON number that is a whole number in [low, high]: 7, 7.0 and 7e0 alike, never true or "7"; else null. A
     * number with a point or an exponent is a double first, as Python reads it, so 1.0000000000000001 is 1 there too.
     */
    static Long wholeNumber(final JsonElement value, final long low, final long high)
    {
        if (value == null || !value.isJsonPrimitive())
        {
            return null;
        }
        final JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (!primitive.isNumber())
        {
            return null;
        }
        final String text = primitive.getAsString();
        final long number;
        if (text.indexOf('.') >= 0 || text.indexOf('e') >= 0 || text.indexOf('E') >= 0)
        {
            final double real;
            try
            {
                real = Double.parseDouble(text);
            }
            catch (NumberFormatException e)
            {
                return null;
            }
            if (Double.isNaN(real) || Double.isInfinite(real) || real != Math.rint(real))
            {
                return null;
            }
            if (real < low || real > high)
            {
                return null;
            }
            number = (long) real;
        }
        else
        {
            final BigInteger whole;
            try
            {
                whole = new BigInteger(text);
            }
            catch (NumberFormatException e)
            {
                return null;
            }
            if (whole.compareTo(BigInteger.valueOf(low)) < 0 || whole.compareTo(BigInteger.valueOf(high)) > 0)
            {
                return null;
            }
            number = whole.longValue();
        }
        return number >= low && number <= high ? number : null;
    }

    private static String text(final JsonElement value)
    {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
        {
            return null;
        }
        return value.getAsString();
    }

    private static boolean isString(final JsonElement value)
    {
        return text(value) != null;
    }

    /** Python's str.isspace() for one code point: what strip() takes away. */
    private static boolean pythonSpace(final int c)
    {
        return (c >= 0x09 && c <= 0x0D) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680
               || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F
               || c == 0x3000;
    }

    /** Text a window may show as it is: at most limit UTF-16 units, not only spaces, no control character but \n. */
    static boolean plainText(final String text, final int limit)
    {
        if (text == null || text.length() > limit)
        {
            return false;
        }
        boolean words = false;
        for (int i = 0; i < text.length(); )
        {
            final int c = text.codePointAt(i);
            if ((c < 0x20 && c != '\n') || (c >= 0x7F && c <= 0x9F))
            {
                return false;
            }
            words |= !pythonSpace(c);
            i += Character.charCount(c);
        }
        return words;
    }

    static boolean validDate(final String text)
    {
        if (text == null)
        {
            return false;
        }
        final Matcher found = DATE.matcher(text);
        if (!found.matches())
        {
            return false;
        }
        final int year = Integer.parseInt(found.group(1));
        if (year < 1)
        {
            // Python's date starts at year 1.
            return false;
        }
        try
        {
            LocalDate.of(year, Integer.parseInt(found.group(2)), Integer.parseInt(found.group(3)));
            return true;
        }
        catch (DateTimeException e)
        {
            return false;
        }
    }

    /** https://khandaq.org, then nothing or a path, query or fragment of printable ASCII. */
    static boolean notesUrlOk(final String value)
    {
        return value != null && NOTES_URL.matcher(value).matches();
    }

    // ---- the manifest, as the app reads it once its signature verified ----

    static final class Minimum
    {
        long[] axis;
        /** "security" or "compatibility". */
        String reason;
        /** Language to text, only those a window may show. */
        final Map<String, String> detail = new LinkedHashMap<>();
    }

    static final class Entry
    {
        long[] axis;
        String version;
        String released;
        /** "regular" or "important". */
        String kind;
        int rollout;
        int remindHours;
        /** Null for none. */
        long[] minOs;
        /** Language to text, only those a window may show. */
        final Map<String, String> notes = new LinkedHashMap<>();
        /** Null for none. */
        String notesUrl;
        /** The desktop channels: the download beside the manifest. */
        String file;
        long size;
        String sha256;
        /** Null for none. */
        Minimum minimum;
    }

    static final class Platform
    {
        boolean enabled;
        /** By channel; only the channels this platform has. */
        final Map<String, Entry> channels = new LinkedHashMap<>();
    }

    static final class Manifest
    {
        long serial;
        boolean enabled;
        final Map<String, Platform> platforms = new LinkedHashMap<>();
        /** "platform/channel: why" or "platform: why" for what was dropped, for the log. */
        final List<String> dropped = new ArrayList<>();
    }

    /** The channels of each platform, as the manifest names them; empty for a platform it does not know. */
    static List<String> channelsOf(final String platform)
    {
        final List<String> channels = CHANNELS.get(platform);
        return channels == null ? Collections.emptyList() : channels;
    }

    static List<String> platforms()
    {
        return new ArrayList<>(CHANNELS.keySet());
    }

    /** The languages the contract knows with a text a window may show; anything else is passed over. */
    private static void texts(final JsonElement value, final int limit, final Map<String, String> out)
    {
        if (value == null || !value.isJsonObject())
        {
            return;
        }
        final JsonObject object = value.getAsJsonObject();
        for (final String language : LANGUAGES)
        {
            final String words = text(object.get(language));
            if (plainText(words, limit))
            {
                out.put(language, words);
            }
        }
    }

    /** minOs as a manifest gives it: an API level (number) on Android, "N[.N[.N]]" text elsewhere; Linux none. */
    private static long[] minOs(final String platform, final JsonElement value)
    {
        if ("linux".equals(platform))
        {
            return null;
        }
        if (ANDROID.equals(platform))
        {
            final Long level = wholeNumber(value, 1, BUILD_LIMIT);
            return level == null ? null : new long[]{level};
        }
        final String words = text(value);
        return words == null ? null : parseOs(platform, words);
    }

    /** The entry the app keeps, or null with the reason in why[0]. */
    static Entry readEntry(final String platform, final String channel, final JsonElement value,
                           final String[] why)
    {
        if (value == null || !value.isJsonObject())
        {
            why[0] = "not an object";
            return null;
        }
        final JsonObject object = value.getAsJsonObject();
        final Entry entry = new Entry();
        final boolean phone = isPhone(platform);
        if (phone)
        {
            final Long build = wholeNumber(object.get("build"), 1, BUILD_LIMIT);
            if (build == null)
            {
                why[0] = "no build";
                return null;
            }
            entry.axis = new long[]{build};
        }
        entry.version = text(object.get("version"));
        final long[] version = parseVersion(entry.version);
        if (version == null)
        {
            why[0] = "no version";
            return null;
        }
        if (!phone)
        {
            entry.axis = version;
        }
        entry.released = text(object.get("released"));
        if (!validDate(entry.released))
        {
            why[0] = "no released date";
            return null;
        }
        entry.kind = text(object.get("kind"));
        if (!KINDS.contains(entry.kind))
        {
            why[0] = "no kind";
            return null;
        }
        final Long rollout = wholeNumber(object.get("rollout"), 0, 100);
        if (rollout == null)
        {
            why[0] = "no rollout";
            return null;
        }
        entry.rollout = rollout.intValue();
        final Long remind = wholeNumber(object.get("remindHours"), 1, REMIND_LIMIT);
        if (remind == null)
        {
            why[0] = "no remindHours";
            return null;
        }
        entry.remindHours = remind.intValue();
        if (object.has("minOs"))
        {
            // A system floor that cannot be read could be one the device is below: no offer.
            entry.minOs = minOs(platform, object.get("minOs"));
            if (entry.minOs == null)
            {
                why[0] = "bad minOs";
                return null;
            }
        }
        texts(object.get("notes"), NOTES_LIMIT, entry.notes);
        final String notesUrl = text(object.get("notesUrl"));
        if (notesUrlOk(notesUrl))
        {
            entry.notesUrl = notesUrl;
        }
        if (!phone)
        {
            final String file = text(object.get("file"));
            if (file == null || !file.equals(DESKTOP_FILES.get(platform + "/" + channel)))
            {
                why[0] = "not the file of this channel";
                return null;
            }
            final Long size = wholeNumber(object.get("size"), 1, ARTIFACT_LIMIT);
            if (size == null)
            {
                why[0] = "no size";
                return null;
            }
            final String sha256 = text(object.get("sha256"));
            if (sha256 == null || !SHA256.matcher(sha256).matches())
            {
                why[0] = "no sha256";
                return null;
            }
            entry.file = file;
            entry.size = size;
            entry.sha256 = sha256;
        }
        entry.minimum = readMinimum(platform, object.get("minimum"), entry.axis);
        return entry;
    }

    /** The minimum of an entry, or null: absent, malformed, of an unknown reason, or above the entry itself. */
    static Minimum readMinimum(final String platform, final JsonElement value, final long[] latest)
    {
        if (value == null || !value.isJsonObject())
        {
            return null;
        }
        final JsonObject object = value.getAsJsonObject();
        final String reason = text(object.get("reason"));
        if (!REASONS.contains(reason))
        {
            return null;
        }
        final long[] floor;
        if (isPhone(platform))
        {
            final Long build = wholeNumber(object.get("build"), 1, BUILD_LIMIT);
            floor = build == null ? null : new long[]{build};
        }
        else
        {
            floor = parseVersion(text(object.get("version")));
        }
        if (floor == null || compare(floor, latest) > 0)
        {
            return null;
        }
        final Minimum minimum = new Minimum();
        minimum.axis = floor;
        minimum.reason = reason;
        texts(object.get("detail"), DETAIL_LIMIT, minimum.detail);
        return minimum;
    }

    /** Strict UTF-8, as Python decodes the bytes: a malformed sequence refuses the file, never turns into U+FFFD. */
    private static String utf8(final byte[] data)
    {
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

    /** The JSON of text as RFC 8259 writes it, nothing after it; null when it is not that. */
    static JsonElement parseJson(final String text)
    {
        try
        {
            final JsonReader reader = new JsonReader(new StringReader(text));
            reader.setStrictness(Strictness.STRICT);
            final JsonElement root = JsonParser.parseReader(reader);
            return reader.peek() == JsonToken.END_DOCUMENT ? root : null;
        }
        catch (Exception | StackOverflowError e)
        {
            return null;
        }
    }

    /**
     * What the app keeps of manifest bytes whose signature verified; null for a file it refuses whole (not UTF-8
     * JSON, another schema, no serial, enabled or platforms). A platform or an entry that is not right is dropped
     * alone; notes, a notes address or a minimum's detail that is not right are passed over, and a minimum that is
     * not right goes alone: none of these ever drops an offer or blocks anyone.
     */
    static Manifest read(final byte[] data)
    {
        if (data == null || data.length > MANIFEST_LIMIT)
        {
            return null;
        }
        final String text = utf8(data);
        // A byte order mark is not JSON (RFC 8259 section 8.1), and Python's json refuses it; Gson skips it.
        if (text == null || text.startsWith("﻿"))
        {
            return null;
        }
        final JsonElement parsed = parseJson(text);
        if (parsed == null || !parsed.isJsonObject())
        {
            return null;
        }
        final JsonObject root = parsed.getAsJsonObject();
        if (!SCHEMA.equals(text(root.get("schema"))))
        {
            return null;
        }
        final Long serial = wholeNumber(root.get("serial"), 1, SERIAL_LIMIT);
        final JsonElement enabled = root.get("enabled");
        if (serial == null || enabled == null || !enabled.isJsonPrimitive() || !enabled.getAsJsonPrimitive().isBoolean())
        {
            return null;
        }
        final JsonElement platforms = root.get("platforms");
        if (platforms == null || !platforms.isJsonObject())
        {
            return null;
        }
        final Manifest kept = new Manifest();
        kept.serial = serial;
        kept.enabled = enabled.getAsBoolean();
        for (final Map.Entry<String, List<String>> known : CHANNELS.entrySet())
        {
            final String platform = known.getKey();
            final JsonElement value = platforms.getAsJsonObject().get(platform);
            if (value == null)
            {
                continue;
            }
            if (value.isJsonNull())
            {
                // Python's dict.get gives None for a null as for a key that is not there.
                continue;
            }
            final JsonElement on = value.isJsonObject() ? value.getAsJsonObject().get("enabled") : null;
            final JsonElement channels = value.isJsonObject() ? value.getAsJsonObject().get("channels") : null;
            if (on == null || !on.isJsonPrimitive() || !on.getAsJsonPrimitive().isBoolean() || channels == null
                || !channels.isJsonObject())
            {
                kept.dropped.add(platform + ": not a platform");
                continue;
            }
            final Platform group = new Platform();
            group.enabled = on.getAsBoolean();
            for (final String channel : known.getValue())
            {
                if (!channels.getAsJsonObject().has(channel))
                {
                    continue;
                }
                final String[] why = new String[1];
                final Entry entry = readEntry(platform, channel, channels.getAsJsonObject().get(channel), why);
                if (entry == null)
                {
                    kept.dropped.add(platform + "/" + channel + ": " + why[0]);
                }
                else
                {
                    group.channels.put(channel, entry);
                }
            }
            kept.platforms.put(platform, group);
        }
        return kept;
    }

    /** A verified manifest is taken at or above the highest serial verified before (0 for none). */
    static boolean serialOk(final long serial, final long highest)
    {
        return highest <= 0 || serial >= highest;
    }

    // ---- rollout ----

    /** 0 to 99 from the install's own 32 random bytes and the release; -1 for a seed of another length. */
    static int bucket(final byte[] seed, final String platform, final String channel, final String axisText)
    {
        if (seed == null || seed.length != 32)
        {
            return -1;
        }
        try
        {
            final MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(seed);
            sha256.update(("khandaq-update-rollout/" + platform + "/" + channel + "/" + axisText)
                                  .getBytes(StandardCharsets.US_ASCII));
            final byte[] digest = sha256.digest();
            final long first = ((digest[0] & 0xFFL) << 24) | ((digest[1] & 0xFFL) << 16) | ((digest[2] & 0xFFL) << 8)
                               | (digest[3] & 0xFFL);
            return (int) (first % 100);
        }
        catch (Exception e)
        {
            return -1;
        }
    }

    // ---- notes ----

    /**
     * The notes language for an interface language: zh-Hans for simplified Chinese (zh, zh_CN, zh-rCN, zh-Hans),
     * nothing for traditional; else the base language ("ru" for "ru-RU").
     */
    static String notesLanguage(final String tag)
    {
        if (tag == null || tag.isEmpty())
        {
            return null;
        }
        final String[] parts = strip(tag).split("[-_]", -1);
        final String base = parts[0].toLowerCase(Locale.ROOT);
        if (!"zh".equals(base))
        {
            return base;
        }
        for (int i = 1; i < parts.length; i++)
        {
            String part = parts[i].toLowerCase(Locale.ROOT);
            if (parts[i].length() == 3 && (parts[i].charAt(0) == 'r' || parts[i].charAt(0) == 'R'))
            {
                int skip = 0;
                while (skip < part.length() && part.charAt(skip) == 'r')
                {
                    skip++;
                }
                part = part.substring(skip);
            }
            if ("hant".equals(part) || "tw".equals(part) || "hk".equals(part) || "mo".equals(part))
            {
                return null;
            }
        }
        return "zh-Hans";
    }

    private static String strip(final String text)
    {
        int start = 0;
        int end = text.length();
        while (start < end && pythonSpace(text.charAt(start)))
        {
            start++;
        }
        while (end > start && pythonSpace(text.charAt(end - 1)))
        {
            end--;
        }
        return text.substring(start, end);
    }

    /** The language whose notes a window shows: the interface's, else English, else null. */
    static String pickNotes(final Map<String, String> notes, final String tag)
    {
        if (notes == null || notes.isEmpty())
        {
            return null;
        }
        final String wanted = notesLanguage(tag);
        if (wanted != null && notes.containsKey(wanted))
        {
            return wanted;
        }
        return notes.containsKey("en") ? "en" : null;
    }

    // ---- the decision ----

    /** How long Later hides a version: remindHours clamped, regular to [24, 720], important to [8, 168]. */
    static long remindSeconds(final String kind, final int remindHours)
    {
        final boolean important = IMPORTANT.equals(kind);
        final int low = important ? 8 : 24;
        final int high = important ? 168 : 720;
        return Math.min(Math.max(remindHours, low), high) * 3600L;
    }

    static long laterUntil(final String kind, final int remindHours, final long now)
    {
        return now + remindSeconds(kind, remindHours);
    }

    /** The last verified fetch is recent enough for a minimum to block. fetchedAt below 0: never. */
    static boolean fresh(final long fetchedAt, final long now)
    {
        return fetchedAt >= 0 && fetchedAt <= now + SKEW_SECONDS && now - fetchedAt <= FRESH_SECONDS;
    }

    enum Store
    {
        /** Every channel but Google Play's, and Play when it cannot say. */
        UNKNOWN,
        AVAILABLE,
        NOT_AVAILABLE,
    }

    enum Action
    {
        NONE,
        /** About says a version is out; no window. */
        BADGE,
        PROMPT,
        /** A screen over the app with Update only. */
        REQUIRED,
    }

    static final class Situation
    {
        /** The verified manifest; null for none. */
        Manifest manifest;
        /** When it was last fetched and verified, in seconds since the epoch; -1 for never. */
        long fetchedAt = -1;
        long now;
        String platform = ANDROID;
        /** Null when this copy has no channel. */
        String channel;
        /** The running build or version, as text. */
        String running;
        /** The device's system, as text; null for unknown. */
        String os;
        byte[] seed;
        /** The highest axis value a verified manifest has shown on this channel; null for none. */
        String highestSeen;
        /** Later, by the axis text of the version it was pressed for: until when, in seconds. */
        final Map<String, Long> laterUntil = new LinkedHashMap<>();
        boolean shownThisSession;
        /** A call, a voice recording or a file transfer. */
        boolean busy;
        /** The person pressed Check for updates. */
        boolean manual;
        Store store = Store.UNKNOWN;
    }

    static final class Decision
    {
        final Action action;
        /** "regular" or "important" for a badge or a prompt; null otherwise. */
        final String kind;
        /** The minimum's reason for required and required-busy; null otherwise. */
        final String reason;
        /** The reason code of docs/UPDATES.md section 7, for the tests and the log. */
        final String why;

        Decision(final Action action, final String why, final String kind, final String reason)
        {
            this.action = action;
            this.why = why;
            this.kind = kind;
            this.reason = reason;
        }

        @Override
        public String toString()
        {
            return action.name().toLowerCase(Locale.ROOT) + "/" + why + "/" + kind + "/" + reason;
        }
    }

    private static Decision out(final Action action, final String why)
    {
        return new Decision(action, why, null, null);
    }

    /** What the app does now (docs/UPDATES.md section 7). */
    static Decision decide(final Situation situation)
    {
        final String platform = situation.platform;
        final Manifest manifest = situation.manifest;
        if (manifest == null)
        {
            return out(Action.NONE, "no-manifest");
        }
        if (!manifest.enabled)
        {
            return out(Action.NONE, "disabled");
        }
        if (situation.channel == null)
        {
            return out(Action.NONE, "no-channel");
        }
        final Platform group = manifest.platforms.get(platform);
        if (group == null)
        {
            return out(Action.NONE, "no-entry");
        }
        if (!group.enabled)
        {
            return out(Action.NONE, "platform-disabled");
        }
        final Entry entry = group.channels.get(situation.channel);
        if (entry == null)
        {
            return out(Action.NONE, "no-entry");
        }
        final long[] running = parseAxis(platform, situation.running);
        if (running == null)
        {
            return out(Action.NONE, "no-channel");
        }
        if (compare(entry.axis, running) <= 0)
        {
            return out(Action.NONE, "up-to-date");
        }
        final long[] seen = situation.highestSeen == null ? null : parseAxis(platform, situation.highestSeen);
        if (seen != null && compare(entry.axis, seen) < 0)
        {
            return out(Action.NONE, "older-than-seen");
        }
        if (entry.minOs != null)
        {
            final long[] device = situation.os == null ? null : parseOs(platform, situation.os);
            if (device == null || compare(device, entry.minOs) < 0)
            {
                return out(Action.NONE, "os-too-old");
            }
        }

        // Play knows its staged rollout and its device targeting: when it says this device gets no update now,
        // nothing is offered and nothing is required. Only Play on its channel can say.
        final boolean play = ANDROID.equals(platform) && PLAY.equals(situation.channel);
        final Store store = play && situation.store != null ? situation.store : Store.UNKNOWN;
        if (store == Store.NOT_AVAILABLE)
        {
            return out(Action.NONE, "store-not-ready");
        }

        final long now = situation.now;
        final boolean below = entry.minimum != null && compare(running, entry.minimum.axis) < 0;
        if (below && fresh(situation.fetchedAt, now))
        {
            if (situation.busy)
            {
                return new Decision(Action.BADGE, "required-busy", null, entry.minimum.reason);
            }
            return new Decision(Action.REQUIRED, "required", null, entry.minimum.reason);
        }
        // A minimum known only from a stale fetch asks as an important update, of everyone.
        final String kind = below ? IMPORTANT : entry.kind;
        if (!below && !situation.manual)
        {
            if (store == Store.AVAILABLE)
            {
                // Play's rollout already chose this device; the manifest's rollout 0 still pauses.
                if (entry.rollout == 0)
                {
                    return out(Action.NONE, "rollout");
                }
            }
            else
            {
                final int at = bucket(situation.seed, platform, situation.channel, axisText(platform, entry.axis));
                if (at < 0 || at >= entry.rollout)
                {
                    return out(Action.NONE, "rollout");
                }
            }
        }
        if (situation.busy)
        {
            return new Decision(Action.BADGE, "busy", kind, null);
        }
        if (situation.manual)
        {
            return new Decision(Action.PROMPT, "manual", kind, null);
        }
        if (situation.shownThisSession)
        {
            return new Decision(Action.BADGE, "session", kind, null);
        }
        final Long until = situation.laterUntil.get(axisText(platform, entry.axis));
        if (until != null && now < until && until <= now + remindSeconds(kind, Integer.MAX_VALUE))
        {
            return new Decision(Action.BADGE, "later", kind, null);
        }
        return new Decision(Action.PROMPT, "prompt", kind, null);
    }
}

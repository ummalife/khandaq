package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md sections 6 and 7): what a file under way says, its speed and its time left.
 * The speed of a pass (TransferRates) as the entry sees the bytes; the words of the time left for every vector of
 * {@code etaWords}, in the four languages from the resources, with the plural rules of each; where the entry and the
 * group's redraw call them (comments left out).
 *
 * <p>The entry said only what was left in bytes: "900 MB left". Its speed in the old view was counted from the start
 * of the transfer, so it was wrong after a resume, and it had no time left.
 */
public class TransferProgressWordsTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final String FILE = "m7";

    @Test
    public void looks_a_second_apart_are_the_samples_of_the_vectors()
    {
        // rates: [1000, 0, 0] -> [1000.0, 700.0, 490.0].
        final TransferRates rates = new TransferRates();
        assertEquals(0.0, rates.moving(FILE, 0L, 0L, 100_000L).bytesPerSecond, 0.0);
        assertEquals(1000.0, rates.moving(FILE, 1000L, 1000L, 100_000L).bytesPerSecond, 1e-9);
        assertEquals(700.0, rates.moving(FILE, 2000L, 1000L, 100_000L).bytesPerSecond, 1e-9);
        assertEquals(490.0, rates.moving(FILE, 3000L, 1000L, 100_000L).bytesPerSecond, 1e-9);
    }

    @Test
    public void a_look_within_the_second_takes_no_sample_and_a_gap_counts_evenly()
    {
        final TransferRates rates = new TransferRates();
        rates.moving(FILE, 0L, 0L, 100_000L);
        assertEquals("half a second", 0.0, rates.moving(FILE, 500L, 500L, 100_000L).bytesPerSecond, 0.0);
        assertEquals(1000.0, rates.moving(FILE, 1000L, 1000L, 100_000L).bytesPerSecond, 1e-9);
        // Four seconds unseen (the row scrolled away) with 8000 bytes: four samples of 2000.
        final double after = rates.moving(FILE, 5000L, 9000L, 100_000L).bytesPerSecond;
        final double expected = 0.3 * 2000 + 0.7 * (0.3 * 2000 + 0.7 * (0.3 * 2000 + 0.7 * (0.3 * 2000 + 0.7 * 1000)));
        assertEquals(expected, after, 1e-6);
        // An hour unseen with nothing: as good as 0, in 30 samples at most.
        assertTrue(rates.moving(FILE, 3_605_000L, 9000L, 100_000L).bytesPerSecond < 0.1);
    }

    @Test
    public void the_time_left_comes_3_s_into_a_pass_and_a_stop_or_fewer_bytes_start_another()
    {
        // 10 kB/s, over the speed that counts as 0 (TransferRates.STILL_BYTES_PER_SECOND).
        final TransferRates rates = new TransferRates();
        rates.moving(FILE, 0L, 0L, 100_000L);
        rates.moving(FILE, 1000L, 10_000L, 100_000L);
        assertEquals(-1L, rates.moving(FILE, 2000L, 20_000L, 100_000L).etaSeconds);
        assertEquals("ceil(70000 / 10000)", 7L, rates.moving(FILE, 3000L, 30_000L, 100_000L).etaSeconds);

        // Paused, waiting or failed (the entry stops the pass): the speed and the time start again.
        rates.stopped(FILE);
        final TransferRates.Figures resumed = rates.moving(FILE, 60_000L, 30_000L, 100_000L);
        assertEquals(0.0, resumed.bytesPerSecond, 0.0);
        assertEquals(-1L, resumed.etaSeconds);
        assertEquals(-1L, rates.moving(FILE, 62_000L, 50_000L, 100_000L).etaSeconds);
        assertEquals("ceil(40000 / 10000)", 4L, rates.moving(FILE, 63_000L, 60_000L, 100_000L).etaSeconds);

        // A transfer offered again from its start.
        assertEquals(-1L, rates.moving(FILE, 64_000L, 0L, 100_000L).etaSeconds);
        // A speed of 0 has no time left.
        final TransferRates still = new TransferRates();
        for (long t = 0L; t <= 5000L; t += 1000L)
        {
            assertEquals(-1L, still.moving(FILE, t, 0L, 100_000L).etaSeconds);
        }
    }


    @Test
    public void two_gib_at_the_pace_of_a_relay_take_about_nine_hours()
    {
        // eta: 2 GiB at 64 KiB/s is 32768 s from its start; the relay pace of a group file (NgcUploadPace).
        final TransferRates rates = new TransferRates();
        long done = 0L;
        TransferRates.Figures figures = null;
        for (long t = 0L; t <= 5000L; t += 1000L)
        {
            figures = rates.moving(FILE, t, done, 2L * 1024L * 1024L * 1024L);
            done += 65_536L;
        }
        assertEquals(32_768L - 5L, figures.etaSeconds);
        assertEquals(LargeFileRules.EtaWords.Kind.HOURS_MINUTES, LargeFileRules.etaWords(figures.etaSeconds).kind);
        assertEquals(9L, LargeFileRules.etaWords(figures.etaSeconds).hours);
    }

    @Test
    public void at_most_64_files_are_kept()
    {
        final TransferRates rates = new TransferRates();
        for (int i = 0; i <= TransferRates.KEPT; i++)
        {
            rates.moving("m" + i, 0L, 0L, 1000L);
        }
        assertEquals(TransferRates.KEPT, rates.size());
        rates.stopped("m" + TransferRates.KEPT);
        assertEquals(TransferRates.KEPT - 1, rates.size());
    }

    @Test
    public void the_time_left_in_words_in_four_languages()
    {
        final String[][] expected = {
                {"values", "less than a minute", "1 min", "2 min", "59 min", "1 h 0 min", "1 h 30 min", "23 h 59 min",
                 "more than a day"},
                {"values-ru", "меньше минуты", "1 мин", "2 мин", "59 мин", "1 ч 0 мин", "1 ч 30 мин", "23 ч 59 мин",
                 "больше суток"},
                {"values-ar", "أقل من دقيقة", "1 دقيقة", "2 دقيقتان", "59 دقيقة", "1 ساعة و0 دقيقة", "1 ساعة و30 دقيقة",
                 "23 ساعة و59 دقيقة", "أكثر من يوم"},
                {"values-zh-rCN", "不到一分钟", "1 分钟", "2 分钟", "59 分钟", "1 小时 0 分钟", "1 小时 30 分钟",
                 "23 小时 59 分钟", "超过一天"},
        };
        // One vector of each answer: 0, 46, 90, 3569, 3570, 5399, 86369, 86370 seconds.
        final long[] seconds = {0L, 46L, 90L, 3569L, 3570L, 5399L, 86369L, 86370L};
        for (final String[] language : expected)
        {
            final String strings = read(RES + language[0] + "/strings_air_files.xml");
            for (int i = 0; i < seconds.length; i++)
            {
                assertEquals(language[0] + " " + seconds[i], language[i + 1], words(strings, language[0], seconds[i]));
            }
            // Every vector has its words.
            for (final JsonElement e : vectors().getAsJsonArray("etaWords"))
            {
                assertTrue(words(strings, language[0], e.getAsJsonObject().get("seconds").getAsLong()).length() > 0);
            }
        }
    }

    @Test
    public void the_line_of_a_file_under_way_in_four_languages()
    {
        final String[][] expected = {
                {"values", "1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left"},
                {"values-ru", "1.2 GB из 2.1 GB, 3.4 MB/с, осталось 5 мин"},
                {"values-ar", "1.2 GB من 2.1 GB، 3.4 MB/ث، المتبقي 5 دقائق"},
                {"values-zh-rCN", "1.2 GB / 2.1 GB，3.4 MB/秒，剩余 5 分钟"},
        };
        for (final String[] language : expected)
        {
            final String strings = read(RES + language[0] + "/strings_air_files.xml");
            final String format = string(strings, "air_file_progress_format", language[0]);
            assertEquals(language[0], language[1], String.format(Locale.ROOT, format, "1.2 GB", "2.1 GB", "3.4 MB",
                                                                 words(strings, language[0], 300L)));
        }
    }

    @Test
    public void the_time_of_a_long_group_send_in_four_languages()
    {
        // KHANDAQ (task 14, docs/LARGE-FILES.md sections 3 and 7): 2 GiB over a relay, then past a day; an estimate,
        // said as the time to reach everyone (task 24, D2).
        final String[][] expected = {
                {"values", "About 9 h 6 min to reach everyone.", "More than a day to reach everyone.",
                 "Send to the group?", "Send in a personal chat", "A personal chat takes files up to 2 GB.",
                 "\u2068Amina\u2069 is blocked on this device: the files were not sent."},
                {"values-ru", "Доставка всем займёт около 9 ч 6 мин.", "Доставка всем займёт больше суток.",
                 "Отправить в группу?", "Отправить в личный чат", "В личный чат можно отправить файл до 2 GB.",
                 "Контакт \u2068Amina\u2069 заблокирован на этом устройстве: файлы не отправлены."},
                {"values-ar", "سيستغرق الوصول إلى الجميع نحو 9 ساعات و6 دقائق.",
                 "سيستغرق الوصول إلى الجميع أكثر من يوم.", "إرسال إلى المجموعة؟", "أرسِل في محادثة خاصة",
                 "تقبل المحادثة الخاصة ملفات حتى 2 GB.", "\u2068Amina\u2069 محظور على هذا الجهاز: لم تُرسَل الملفات."},
                {"values-zh-rCN", "送达所有人大约需要 9 小时 6 分钟。", "送达所有人需要超过一天。", "发送到群组？", "在私聊中发送",
                 "私聊可发送的文件最大为 2 GB。", "\u2068Amina\u2069 已在此设备上被屏蔽：文件未发送。"},
        };
        final long relayed = LargeFileRules.longSendSeconds(LargeFileRules.CAP_BYTES, 1, true);
        final long pastADay = LargeFileRules.longSendSeconds(LargeFileRules.CAP_BYTES, 30, false);
        for (final String[] language : expected)
        {
            final String strings = read(RES + language[0] + "/strings_air_files.xml");
            final String about = string(strings, "air_file_long_send_time_format", language[0]);
            final String moreThanDay = string(strings, "air_file_long_send_more_than_day", language[0]);
            assertEquals(language[0], language[1], GroupLongSend.timeLine(relayed, about, moreThanDay,
                                                                          words(strings, language[0], relayed)));
            assertEquals(language[0], language[2], GroupLongSend.timeLine(pastADay, about, moreThanDay,
                                                                          words(strings, language[0], pastADay)));
            assertEquals(language[0], language[3], string(strings, "air_file_long_send_title", language[0]));
            assertEquals(language[0], language[4], string(strings, "air_file_long_send_personal", language[0]));
            assertEquals(language[0], language[5], String.format(
                    Locale.ROOT, string(strings, "air_file_long_send_personal_limit_format", language[0]), "2 GB"));
            assertEquals(language[0], language[6], String.format(
                    Locale.ROOT, string(strings, "air_file_long_send_blocked_format", language[0]),
                    NameRules.isolate("Amina")));
            // Every case of the vectors has its line.
            for (final JsonElement e : vectors().getAsJsonArray("longSendAsk"))
            {
                final long seconds = e.getAsJsonObject().getAsJsonObject("expect").get("seconds").getAsLong();
                assertTrue(GroupLongSend.timeLine(seconds, about, moreThanDay, words(strings, language[0], seconds))
                                        .length() > 0);
            }
        }
    }

    @Test
    public void the_entry_measures_a_file_under_way_and_stops_it_otherwise() throws IOException
    {
        final String entry = AntispamOnRequestTest.code(read(JAVA + "AirFileEntry.java"));
        final String direct = body(entry, "static void applyDirectState(");
        assertTrue(direct.contains("sayLeft(context, e, directRateKey(m));"));
        final int stopped = direct.indexOf("TransferRates.SHARED.stopped(directRateKey(m));");
        assertTrue(direct.indexOf("if (!e.measured)") < stopped);
        assertTrue(stopped < direct.lastIndexOf("render(context, new Views(itemRoot), e);"));
        final String group = body(entry, "static void applyGroupState(");
        assertTrue(group.contains("sayLeft(context, e, groupRateKey(m));"));
        assertTrue(group.indexOf("if (!e.measured)") < group.indexOf("TransferRates.SHARED.stopped(groupRateKey(m));"));
        final String say = body(entry, "private static void sayLeft(").replaceAll("\\s+", " ");
        assertTrue(say.contains("e.measured = true;"));
        assertTrue(say.contains(
                "TransferRates.SHARED.moving(rateKey, SystemClock.elapsedRealtime(), e.done, e.total)"));
        assertTrue(say.contains("R.string.air_file_progress_format"));
        assertTrue(say.contains("R.string.air_file_left_format"));
        // A group's progress steps are drawn at most twice a second, as a person's are.
        assertEquals(500L, HelperGroupSteps.interval());
        assertTrue(AntispamOnRequestTest.code(read(JAVA + "HelperGroup.java")).contains(
                "progressOnly ? PROGRESS_STEP_MIN_INTERVAL_MS : PROGRESS_REFRESH_MIN_INTERVAL_MS"));
    }

    /** HelperGroup.PROGRESS_STEP_MIN_INTERVAL_MS, read from the source: the class needs the native tox to load. */
    private static final class HelperGroupSteps
    {
        static long interval()
        {
            final Matcher m = Pattern.compile("static final long PROGRESS_STEP_MIN_INTERVAL_MS = (\\d+)L;")
                                     .matcher(read(JAVA + "HelperGroup.java"));
            assertTrue(m.find());
            return Long.parseLong(m.group(1));
        }
    }

    /** The time left in the words of one language, as AirFileEntry.etaText says it there (TransferRates.etaText). */
    private static String words(final String strings, final String language, final long seconds)
    {
        final Map<String, String> minutes = plurals(strings, "air_file_eta_minutes", language);
        final Map<String, String> hours = plurals(strings, "air_file_eta_hours", language);
        final IntFunction<String> minuteWords = n -> String.format(Locale.ROOT, form(minutes, language, n), n);
        final IntFunction<String> hourWords = n -> String.format(Locale.ROOT, form(hours, language, n), n);
        return TransferRates.etaText(LargeFileRules.etaWords(seconds),
                                    string(strings, "air_file_eta_less_than_minute", language), minuteWords,
                                    hourWords, string(strings, "air_file_eta_hours_minutes_format", language),
                                    string(strings, "air_file_eta_more_than_day", language));
    }

    /** The form of {@code n} by the plural rules of CLDR, as Android picks it. */
    private static String form(final Map<String, String> forms, final String language, final int n)
    {
        final String quantity;
        if (language.equals("values-ar"))
        {
            final int h = n % 100;
            quantity = (n == 0) ? "zero" : (n == 1) ? "one" : (n == 2) ? "two"
                       : (h >= 3 && h <= 10) ? "few" : (h >= 11) ? "many" : "other";
        }
        else if (language.equals("values-ru"))
        {
            final int t = n % 10;
            final int h = n % 100;
            quantity = (t == 1 && h != 11) ? "one" : (t >= 2 && t <= 4 && (h < 12 || h > 14)) ? "few" : "many";
        }
        else if (language.equals("values"))
        {
            quantity = (n == 1) ? "one" : "other";
        }
        else
        {
            quantity = "other";
        }
        final String text = forms.get(quantity);
        assertTrue(language + " has no form " + quantity, text != null);
        return text;
    }

    private static Map<String, String> plurals(final String strings, final String name, final String language)
    {
        final Matcher block = Pattern.compile("<plurals name=\"" + name + "\">(.*?)</plurals>", Pattern.DOTALL)
                                     .matcher(strings);
        assertTrue(language + " has no " + name, block.find());
        final Map<String, String> forms = new HashMap<>();
        final Matcher item = Pattern.compile("<item quantity=\"(\\w+)\">([^<]*)</item>").matcher(block.group(1));
        while (item.find())
        {
            forms.put(item.group(1), item.group(2));
        }
        return forms;
    }

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
    }

    private static com.google.gson.JsonObject vectors()
    {
        return JsonParser.parseString(read(VECTORS)).getAsJsonObject();
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            if (text.charAt(i) == '{')
            {
                depth++;
            }
            else if (text.charAt(i) == '}' && --depth == 0)
            {
                return text.substring(at, i + 1);
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}

package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (parity X-2, item A4; docs/PARITY-settings.md "One order, one set of names", docs/DESIGN-spaces.md 7.1, 7.3
 * and 13.2): Android's Settings and lock in the contract's words and order. The words are read against
 * tools/settings/settings_words.json, the vectors check_settings_words.py reads for every client; the order against
 * the code that builds each screen, as the other settings tests read it (the unit tests run without the app's
 * resources).
 */
public class SettingsContractWordsTest
{
    private static final String WORDS = "../../../tools/settings/settings_words.json";
    private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+)\\$[sd]");

    /** The English of an Android string or of one item of an array, placeholders as {1}, entities read. */
    private static String english(final JsonElement key)
    {
        if (key.isJsonObject())
        {
            final JsonObject item = key.getAsJsonObject();
            final String array = read(RES + "values/strings_air_settings.xml") + read(RES + "values/strings.xml");
            final Matcher found = Pattern.compile("<string-array name=\"" + Pattern.quote(item.get("array").getAsString())
                                                  + "\"[^>]*>(.*?)</string-array>", Pattern.DOTALL).matcher(array);
            assertTrue(item.toString(), found.find());
            final Matcher items = Pattern.compile("<item>(.*?)</item>").matcher(found.group(1));
            final List<String> all = new ArrayList<>();
            while (items.find())
            {
                all.add(items.group(1));
            }
            return words(all.get(item.get("index").getAsInt()));
        }
        final String text = string("values", key.getAsString());
        assertNotNull(key.getAsString(), text);
        return words(text);
    }

    private static String words(final String xml)
    {
        return PLACEHOLDER.matcher(xml.replace("&amp;", "&").replace("\\'", "'")).replaceAll("{$1}");
    }

    /** The contract's English for Android: its own, else the phones', else the one of every client. */
    private static String contract(final JsonElement en)
    {
        if (!en.isJsonObject())
        {
            return en.getAsString();
        }
        final JsonObject by = en.getAsJsonObject();
        for (final String who : new String[]{"android", "phones"})
        {
            if (by.has(who))
            {
                return by.get(who).getAsString();
            }
        }
        return null;
    }

    @Test
    public void every_row_android_has_says_the_contracts_words()
    {
        final JsonObject vectors = JsonParser.parseString(read(WORDS)).getAsJsonObject();
        final List<String> differ = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("words"))
        {
            final JsonObject word = element.getAsJsonObject();
            final JsonElement key = word.get("android");
            final String wanted = contract(word.get("en"));
            if (key == null || key.isJsonNull() || wanted == null)
            {
                continue;
            }
            assertFalse(word.get("id").getAsString() + " waits to be added on Android",
                        key.isJsonPrimitive() && "new".equals(key.getAsString()));
            final String said = english(key);
            checked++;
            if (!wanted.equals(said))
            {
                differ.add(word.get("id").getAsString() + ": '" + said + "'");
            }
        }
        assertTrue("rows read: " + checked, checked >= 75);
        assertTrue("rows that say other words: " + differ, differ.isEmpty());
    }

    /** DESIGN-spaces.md 13.2: the rows in its order, no heading, the note under the first group while a lock is set. */
    @Test
    public void the_lock_screen_has_the_rows_of_13_2_in_their_order()
    {
        final String lock = java("AirLockSettingsActivity.java");
        assertFalse("no heading over the first group", lock.contains("R.string.air_security_pin_section"));
        assertTrue("App lock's sentence under it", lock.contains(
                "new AirSettingRow(this, getString(R.string.pd_lock_title), false) .detail(getString(AppLockHelper.vaultOn ? "
                + "R.string.air_lock_section_note : R.string.air_security_pin_note));"));
        final String create = body(lock, "protected void onCreate(");
        final int first = create.indexOf("AirScreenKit.plateOf(this, lockRow, timeoutRow, formatRow, changeRow, "
                                         + "biometricRow(), levelRow()), recentsNote);");
        final int keys = create.indexOf("keyGroup = AirScreenKit.addSection(column, null, null, "
                                        + "AirScreenKit.plateOf(this, recoveryRow, eraseTenRow));");
        final int space = create.indexOf("AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, spaceRow));");
        final int erase = create.indexOf("AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, eraseRow));");
        assertTrue("1 to 6, then 7 and 8, then the second space, Erase everything last: " + first + " " + keys + " "
                   + space + " " + erase, first > 0 && keys > first && space > keys && erase > space);
        assertTrue(create.contains(".danger().icon(R.drawable.kq_ic_trash_2) "
                                   + ".detail(getString(R.string.air_lock_erase_everything_detail));"));
        final String shown = body(lock, "private void showTimeoutRow()");
        assertTrue(shown.contains("recentsNote.setVisibility(lockSwitch.isChecked() ? View.VISIBLE : View.GONE);"));
        assertTrue(shown.contains("keyGroup.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);"));
        // The second space: its interval, its PIN and its biometrics with the note, its key, Delete this space.
        final String second = body(lock, "private void buildSecondSpace()");
        final int own = second.indexOf("AirScreenKit.addSection(column, null, null, "
                                       + "AirScreenKit.plateOf(this, timeoutRow, changeRow, biometricRow), recentsNote());");
        final int key = second.indexOf("AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, recoveryRow));");
        final int delete = second.indexOf("AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, deleteRow));");
        assertTrue(own + " " + key + " " + delete, own > 0 && key > own && delete > key);
    }

    /** DESIGN-spaces.md 7.3: the tries left stay with the wait's words for the whole wait. */
    @Test
    public void the_lock_screen_keeps_the_tries_left_with_the_wait()
    {
        final String pin = java("PinActivity.java");
        assertTrue(body(pin, "private void refuseWrong(").contains("triesLeft = result.remaining;"));
        assertTrue(body(pin, "private String waitWords(final long seconds)").contains(
                "withTriesLeft(getString(R.string.air_lock_wait, time), triesLeft >= 0 ? triesLeftWords() : null)"));
        assertTrue(body(pin, "private void endWait()").contains("triesLeft = -1;"));
        assertTrue("a wait the lock shows again keeps them", body(pin, "private void checkWait()").contains(
                "final int remaining = left > 0 ? lock.remaining() : -1;"));
        // With the vault a PIN can be recovered: the words of the PIN record before it never show (13.2).
        assertTrue(pin.contains("showNote(!vault ? getString(R.string.air_pin_set_note) "
                                + ": format == LockVault.FORMAT_SIX ? setNote() : null);"));
    }

    /** Privacy: Lock after Incognito keyboard and Block screenshots (the section's preferences), before Blocked. */
    @Test
    public void privacy_puts_lock_after_block_screenshots()
    {
        final String privacy = body(java("SettingsTabFragment.java"), "private void addPrivacyRows(");
        final int lock = privacy.indexOf("AirScreenKit.addSection(sectionBottom, null, null, AirScreenKit.plateOf(context, lock));");
        final int blocked = privacy.indexOf("AirScreenKit.addSection(sectionBottom, null, getString(R.string.air_blocked_section_note)");
        assertTrue(lock + " " + blocked, lock > 0 && blocked > lock);
        assertFalse(privacy.contains("AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, lock));"));
    }

    /** Notifications (decision X-7): Notify, content, Sound, Sound while Busy; Groups; Background notification last. */
    @Test
    public void notifications_end_with_the_background_notification_after_groups()
    {
        final String rows = body(java("SettingsTabFragment.java"), "private void addNotificationRows(");
        assertTrue(rows.contains("notificationsPlate = AirScreenKit.plateOf(context, allow, notify);"));
        assertTrue(rows.indexOf("AirScreenKit.plateOf(context, allow, notify);")
                   < rows.indexOf("getString(R.string.air_settings_notify_level_note), preview);"));
        assertTrue(rows.indexOf("getString(R.string.air_settings_notify_level_note), preview);")
                   < rows.indexOf("AirScreenKit.plateOf(context, sound, busySound)"));
        final int groups = rows.indexOf("getString(R.string.air_settings_groups_title)");
        final int background = rows.indexOf("AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, background));");
        assertTrue(groups + " " + background, groups > 0 && background > groups);
    }

    /** The keys the preferences of a section draw, in their order, the undrawn ones left out. */
    private static List<String> drawn(final int plate) throws ReflectiveOperationException
    {
        final Class<?> fragment = SettingsActivity.GeneralPreferenceFragment.class;
        final Field keys = fragment.getDeclaredField("SECTION_KEYS");
        keys.setAccessible(true);
        final Field hidden = fragment.getDeclaredField("NOT_DRAWN_KEYS");
        hidden.setAccessible(true);
        final List<String> notDrawn = Arrays.asList((String[]) hidden.get(null));
        final List<String> out = new ArrayList<>();
        for (final String key : ((String[][]) keys.get(null))[plate])
        {
            if (!notDrawn.contains(key))
            {
                out.add(key);
            }
        }
        return out;
    }

    /** Calls: the shared rows in their order, a platform's own after them; Camera resolution first in Call video. */
    @Test
    public void calls_have_the_rows_of_every_client_first() throws ReflectiveOperationException
    {
        assertEquals(Arrays.asList("higher_audio_quality", "aec_active", "rnnoise_active", "gainprocessing_active",
                                   "allow_screen_off_in_audio_call"), drawn(3));
        assertEquals("video_cam_resolution", drawn(4).get(0));
        assertEquals(SettingsSection.CALLS, SettingsActivity.GeneralPreferenceFragment.sectionOf("video_cam_resolution"));
    }

    /** Network: the own proxy's switch, Proxy type, the address and the port, the last three only while it is on. */
    @Test
    public void the_proxy_has_its_type_and_shows_its_rows_only_while_on() throws ReflectiveOperationException
    {
        final List<String> network = drawn(5);
        final int on = network.indexOf("own_proxy_enabled");
        assertEquals(Arrays.asList("own_proxy_enabled", "own_proxy_type", "own_proxy_host", "own_proxy_port"),
                     network.subList(on, on + 4));
        final java.lang.reflect.Method follows = SettingsActivity.GeneralPreferenceFragment.class.getDeclaredMethod(
                "followsProxySwitch", String.class);
        follows.setAccessible(true);
        for (final String key : new String[]{"own_proxy_type", "own_proxy_host", "own_proxy_port"})
        {
            assertEquals(key, Boolean.TRUE, follows.invoke(null, key));
        }
        for (final String key : new String[]{"own_proxy_enabled", "orbot_enabled", "force_udp_only", "network_diagnostics"})
        {
            assertEquals(key, Boolean.FALSE, follows.invoke(null, key));
        }
        final String prefs = read(RES + "xml/pref_general.xml");
        final int type = prefs.indexOf("android:key=\"own_proxy_type\"");
        final String row = prefs.substring(prefs.lastIndexOf("<ListPreference", type), prefs.indexOf("/>", type));
        assertTrue(row, row.contains("android:defaultValue=\"socks5\""));
        assertTrue(row, row.contains("android:title=\"@string/air_pref_own_proxy_type_title\""));
        final String arrays = read(RES + "values/strings.xml");
        assertTrue(arrays.contains("<string-array name=\"air_pref_own_proxy_type_entries\" translatable=\"false\">\n"
                                   + "        <item>SOCKS5</item>\n    </string-array>"));
        assertTrue(arrays.contains("<string-array name=\"air_pref_own_proxy_type_values\" translatable=\"false\">\n"
                                   + "        <item>socks5</item>\n    </string-array>"));
        // A switch without an address asks for it in its field and turns on once it is saved (the rows are hidden).
        final String settings = java("SettingsActivity.java");
        assertTrue(settings.contains("askOwnProxy(prefOwnProxy, prefTor, prefDirectOnly, prefOwnProxyHost, "
                                     + "prefOwnProxyPort, refusal);"));
        assertTrue(body(settings, "private void askOwnProxy(").contains(
                "edit(refusal == SocksProxy.Refusal.NO_ADDRESS ? host : port, () -> {"));
    }

    /**
     * Download attachments: its line, and the choices in their order over the same stored values, so a mode kept
     * before reads the same: 0 Never, 1 Wi-Fi only, 2 Always (it said "Wi-Fi &amp; mobile data"), 2 by default.
     */
    @Test
    public void download_attachments_keeps_every_stored_mode()
    {
        final String tab = java("SettingsTabFragment.java");
        final String row = body(tab, "private View attachmentDownloadChoices(");
        // KHANDAQ (redesign v2, C11): the choices inline under their heading, the line under them.
        assertTrue(tab.contains("AirScreenKit.addSection(sectionTop, getString(R.string.settings_attachment_download), "
                                + "getString(R.string.air_settings_attachments_note), "
                                + "attachmentDownloadChoices(context, prefs));"));
        assertTrue(row.contains("rows[i] = new AirSettingRow(context, getString(modeLabels[i]), false).asChoice();"));
        assertTrue(row.contains("if (Callstate.state != 0) { return; }"));
        assertTrue(row.contains("MainActivity.PREF__attachment_download_mode = which;"));
        assertTrue(row.contains("final int[] modeLabels = {R.string.settings_dl_never, R.string.settings_dl_wifi, "
                                + "R.string.settings_dl_always};"));
        assertTrue(row.contains("prefs.getInt(\"attachment_download_mode\", 2)"));
        assertTrue(row.contains("prefs.edit().putInt(\"attachment_download_mode\", which).apply();"));
        // What each stored mode does is what it did: Always takes a file on mobile data, Wi-Fi only waits for Wi-Fi.
        final long file = 5L * 1024L * 1024L;
        assertFalse(AutoDownloadPreference.comesByItself(0, true, file, false, false));
        assertFalse(AutoDownloadPreference.comesByItself(1, false, file, false, false));
        assertTrue(AutoDownloadPreference.comesByItself(1, true, file, false, false));
        assertTrue(AutoDownloadPreference.comesByItself(2, false, file, false, false));
        assertEquals("Always", string("values", "settings_dl_always"));
    }

    /** Appearance: "Exact size" under Message size and under Interface size; TalkBack hears the whole name. */
    @Test
    public void the_exact_size_row_says_exact_size_under_both_headings()
    {
        final String exact = body(java("AirTextSettings.java"), "private View exactRow(");
        assertTrue(exact.contains("title.setText(R.string.air_settings_message_size_exact);"));
        assertTrue(exact.contains("slider.setContentDescription(name);"));
        assertTrue(exact.contains("R.string.air_settings_interface_size_exact"));
    }

    /** The new lines are in the four languages of the app, the proxy's without "SOCKS5" (its type says it now). */
    @Test
    public void the_new_words_are_in_the_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_settings_attachments_note", "air_lock_erase_everything_detail",
                                                  "air_pref_own_proxy_type_title"})
            {
                assertNotNull(folder + " " + name, string(folder, name));
            }
            for (final String name : new String[]{"air_pref_own_proxy_summary", "air_pref_own_proxy_port_summary"})
            {
                assertFalse(folder + " " + name, string(folder, name).contains("SOCKS5"));
            }
            // The lines of the call switches end as Audio quality's does: the sentence of the next call.
            final String quality = string(folder, "air_pref_call_quality_summary");
            for (final String name : new String[]{"air_pref_noise_summary", "air_pref_auto_level_summary"})
            {
                final String line = string(folder, name);
                assertTrue(folder + " " + name + ": " + line, line.length() > 10 && !line.equals(quality));
            }
        }
    }
}

package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): where a text's preview waits for its
 * chat on Android and how it gets there (PushRows). It waits sealed as it came, and no word of it is in the clear; at
 * most 128 wait, the one that came first goes first; a contact deleted and a profile wiped take theirs with them; the
 * profile takes each into its chat as it opens, one that its key does not open is dropped, and none waits after. The
 * keys the profile took are digests that go after 49 hours. A row from a push has Copy only in its menu. Nothing of it
 * goes into a backup or a transfer of the device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushRowsTest
{
    private static final String SENDER = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final String OTHER = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String HASH = "1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A";
    private static final String PID = "0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f";
    private static final String WORDS = "Meet me at the gate of the old mosque";
    private static final String MAIN = "src/main/";

    private Context context;
    private InMemoryOrma db;
    private Context contextBefore;

    @Before
    public void setUp()
    {
        context = RuntimeEnvironment.getApplication();
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = context;
        db = null;
        TrifaToxService.orma = null;
        assertNotNull(PushPreviewStore.masterKey(context));
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        MainActivity.context_s = contextBefore;
        PushPreviewStore.wipeAll(context);
    }

    // ---- where a preview waits ----

    @Test
    public void a_preview_waits_sealed_as_it_came_and_no_word_of_it_is_in_the_clear()
    {
        final long ts = System.currentTimeMillis() / 1000L - 30L;
        final PushPreviewPayload p = PushPreviewPayload.text(WORDS, HASH, "sailor", ts);
        final byte[] json = p.toJson();
        final String sealed = PushPreviewCrypto.seal(keyOf(SENDER), json);

        final long before = System.currentTimeMillis();
        PushRows.keep(context, SENDER, PID, sealed, json.length, p);
        final long after = System.currentTimeMillis();

        final Map<String, ?> kept = prefs().getAll();
        assertEquals(Collections.singleton(PID), kept.keySet());
        // Who sent it, when it came, and the preview as it came: sealed, which only this device's key opens.
        final String[] parts = ((String) kept.get(PID)).split("\\|", 3);
        assertEquals(3, parts.length);
        assertEquals(SENDER, parts[0]);
        final long came = Long.parseLong(parts[1]);
        assertTrue(came >= before && came <= after);
        assertEquals(sealed, parts[2]);
        assertTrue(new String(PushPreviewCrypto.open(keyOf(SENDER), parts[2]), StandardCharsets.UTF_8).contains(WORDS));
        final byte[] sealedBytes = Base64.getUrlDecoder().decode(parts[2]);
        assertFalse(new String(sealedBytes, StandardCharsets.ISO_8859_1).contains(WORDS));
        // Not a word of it, nor of its name, in any other value of the files of the push.
        for (final String file : new String[]{PushRows.PREFS, PushPreviewStore.PREFS_MASTER, PushPreviewSeen.PREFS_SEEN})
        {
            for (final Object v : context.getSharedPreferences(file, Context.MODE_PRIVATE).getAll().values())
            {
                final String clear = String.valueOf(v).replace(sealed, "");
                for (final String word : new String[]{"Meet", "gate", "mosque", "sailor"})
                {
                    assertFalse(file + ": " + clear, clear.contains(word));
                }
            }
        }
    }

    @Test
    public void a_preview_of_anything_but_a_text_to_a_person_does_not_wait()
    {
        final long ts = System.currentTimeMillis() / 1000L - 30L;
        final PushPreviewPayload call = PushPreviewPayload.call("sailor", ts);
        PushRows.keep(context, SENDER, PID, PushPreviewCrypto.seal(keyOf(SENDER), call.toJson()),
                      call.toJson().length, call);
        final PushPreviewPayload nothing = PushPreviewPayload.text("   ", HASH, "sailor", ts);
        PushRows.keep(context, SENDER, PID, PushPreviewCrypto.seal(keyOf(SENDER), nothing.toJson()),
                      nothing.toJson().length, nothing);
        final PushPreviewPayload old = PushPreviewPayload.text(WORDS, HASH, "sailor",
                                                               ts - PushRows.STALE_MS / 1000L - 60L);
        PushRows.keep(context, SENDER, PID, PushPreviewCrypto.seal(keyOf(SENDER), old.toJson()),
                      old.toJson().length, old);
        assertTrue(prefs().getAll().isEmpty());
    }

    @Test
    public void at_most_128_wait_and_the_one_that_came_first_goes_first()
    {
        final SharedPreferences prefs = prefs();
        for (int i = 0; i < PushRows.MAX_KEPT + 2; i++)
        {
            PushRows.keep(prefs, String.format("%032x", i), SENDER, 1_000L + i, "sealed" + i);
        }
        final Map<String, ?> kept = prefs.getAll();
        assertEquals(PushRows.MAX_KEPT, kept.size());
        assertFalse(kept.containsKey(String.format("%032x", 0)));
        assertFalse(kept.containsKey(String.format("%032x", 1)));
        assertTrue(kept.containsKey(String.format("%032x", PushRows.MAX_KEPT + 1)));
        // The same preview again (the relay's) takes its own place, and nothing else goes.
        PushRows.keep(prefs, String.format("%032x", 5), SENDER, 9_000L, "sealed5");
        assertEquals(PushRows.MAX_KEPT, prefs.getAll().size());
        assertTrue(prefs.getAll().containsKey(String.format("%032x", 2)));
    }

    @Test
    public void a_contact_deleted_takes_the_previews_of_theirs_that_wait()
    {
        final SharedPreferences prefs = prefs();
        PushRows.keep(prefs, PID, SENDER, 1_000L, "one");
        PushRows.keep(prefs, "1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e", OTHER, 2_000L, "two");
        PushPreviewStore.forgetFriend(context, SENDER);
        assertEquals(Collections.singleton("1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e1e"), prefs.getAll().keySet());
    }

    @Test
    public void a_wiped_profile_takes_every_preview_that_waits()
    {
        PushRows.keep(prefs(), PID, SENDER, 1_000L, "one");
        PushPreviewStore.wipeAll(context);
        assertTrue(prefs().getAll().isEmpty());
    }

    // ---- into the chat ----

    @Test
    public void the_profile_takes_each_preview_into_its_chat_as_it_opens_and_drops_one_its_key_does_not_open()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final long came = System.currentTimeMillis() - 60_000L;
        final long ts = came / 1000L - 20L;
        final PushPreviewPayload p = PushPreviewPayload.text(WORDS, HASH, "sailor", ts);
        final byte[] json = p.toJson();
        PushRows.keep(prefs(), PID, SENDER, came, PushPreviewCrypto.seal(keyOf(SENDER), json));
        // Sealed with a key this device never gave the sender.
        PushRows.keep(prefs(), "2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d2d", SENDER, came,
                      PushPreviewCrypto.seal(PushPreviewCrypto.randomBytes(32), json));

        PushRows.importKept(context);

        final List<Message> rows = db.messages.all();
        assertEquals(1, rows.size());
        final Message row = rows.get(0);
        assertEquals(SENDER, row.tox_friendpubkey);
        assertEquals(0, row.direction);
        assertEquals(WORDS, row.text);
        assertEquals(HASH, row.msg_idv3_hash);
        assertEquals(PushRows.WHOLE, row.push_row);
        assertEquals(ts * 1000L, row.sent_timestamp);
        assertEquals(came, row.rcvd_timestamp);
        assertTrue(row.is_new);
        assertFalse(row.read);
        assertTrue("none waits after", prefs().getAll().isEmpty());

        // Opening the profile again puts nothing more.
        PushRows.importKept(context);
        assertEquals(1, db.messages.all().size());
    }

    @Test
    public void a_preview_whose_words_may_have_been_cut_makes_a_cut_row()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final StringBuilder long140 = new StringBuilder();
        while (long140.length() < 200)
        {
            long140.append("peace ");
        }
        final long came = System.currentTimeMillis();
        final PushPreviewPayload p = PushPreviewPayload.text(long140.toString(), HASH, "sailor", came / 1000L);
        assertEquals(PushRows.Outcome.ROW, PushRows.put(SENDER, PID, p, p.toJson().length, came));
        assertEquals(PushRows.CUT, db.messages.all().get(0).push_row);
        assertEquals(PushRows.CHARACTERS, db.messages.all().get(0).text.length());
    }

    // ---- the keys taken ----

    @Test
    public void the_keys_taken_are_digests_that_go_after_49_hours()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final long t0 = 1_798_761_630_000L;
        final String words = PushRows.wordKey(SENDER, WORDS);
        PushRows.mark(words, t0);
        PushRows.mark(PushRows.hashKey(SENDER, HASH), t0 + PushRows.MARK_MS);
        assertTrue(PushRows.marked(words, t0 + PushRows.MARK_MS - 1L));
        assertFalse(PushRows.marked(words, t0 + PushRows.MARK_MS));
        // Taken again, it counts from then.
        PushRows.mark(words, t0 + 10L);
        assertTrue(PushRows.marked(words, t0 + PushRows.MARK_MS + 9L));
        for (final TRIFADatabaseGlobalsNew g : db.globals.all())
        {
            assertTrue(g.key, g.key.matches(PushRows.MARK_PREFIX + "[0-9a-f]{64}"));
            assertTrue(g.value, g.value.matches("[0-9]{16}"));
        }
        // Another g_opts row that is no key of these stays.
        HelperGeneric.set_g_opts("kqprz", "0");
        PushRows.pruneMarks(t0 + PushRows.MARK_MS + 10L);
        assertFalse(PushRows.marked(words, t0 + PushRows.MARK_MS + 10L));
        assertTrue(PushRows.marked(PushRows.hashKey(SENDER, HASH), t0 + PushRows.MARK_MS + 10L));
        assertEquals("0", HelperGeneric.get_g_opts("kqprz"));
        assertEquals(2, db.globals.all().size());
    }

    // ---- its menu ----

    @Test
    public void the_menu_of_a_row_from_a_push_has_copy_only()
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.hasText = true;
        facts.isText = true;
        facts.hasLink = true;
        facts.canReply = true;
        facts.canPin = true;
        facts.canTranslate = true;
        facts.pushRow = true;
        assertEquals(Collections.singletonList(AirMessageMenu.Item.COPY_TEXT), AirMessageMenu.items(facts));
        facts.pushRow = false;
        assertTrue(AirMessageMenu.items(facts).contains(AirMessageMenu.Item.REPLY));
    }

    // ---- no backup, no transfer ----

    @Test
    public void nothing_of_it_goes_into_a_backup_or_a_transfer_of_the_device() throws Exception
    {
        final String rules = read(MAIN + "res/xml/data_extraction_rules.xml").replaceAll("\\s+", "");
        for (final String section : new String[]{"cloud-backup", "device-transfer"})
        {
            final int start = rules.indexOf("<" + section + ">");
            final int end = rules.indexOf("</" + section + ">");
            assertTrue(section, start >= 0 && end > start);
            assertTrue(section, rules.substring(start, end).contains("<excludedomain=\"sharedpref\"/>"));
        }
        final String manifest = read(MAIN + "AndroidManifest.xml");
        assertTrue(manifest.contains("android:allowBackup=\"false\""));
        assertTrue(manifest.contains("android:fullBackupContent=\"false\""));
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""));
    }

    // ---- helpers ----

    private SharedPreferences prefs()
    {
        return context.getSharedPreferences(PushRows.PREFS, Context.MODE_PRIVATE);
    }

    private byte[] keyOf(final String sender)
    {
        return PushPreviewCrypto.friendKey(PushPreviewStore.existingMasterKey(context),
                                           PushPreviewCrypto.unhex(sender, PushPreviewCrypto.PUBLIC_KEY_BYTES));
    }

    private static String read(final String path) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("no " + path);
    }
}

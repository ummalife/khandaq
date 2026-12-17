package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md): Khandaq Community explains itself on Android. The cases of
 * tools/community-hint/community_hint_vectors.json (when the card and the section stand, what the QA hook names, the
 * marks of a restore), the mark of Got it kept with the profile under its key, the key in the backup
 * (communityHint.lines of tools/profile-backup), and where the card, the section and the hook hang in the code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CommunityHintTest
{
    private static final String HINT_VECTORS = "../../../tools/community-hint/community_hint_vectors.json";
    private static final String JAVA = "com/zoffcc/applications/trifa/";
    /** A Tox ID of the tests: a public key of 64 digits, the nospam and the checksum. */
    private static final String OWN_ID = "5F5A8619F6759771D68BF8DDB53C0A9799CD863A723AABA9C7B877E371EB4036" + "0BADF00D"
                                         + "B16A";
    private String keptId;
    private String keptQa;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        keptId = TRIFAGlobals.global_my_toxid;
        keptQa = KhandaqCommunity.qaChatId;
        TRIFAGlobals.global_my_toxid = OWN_ID;
        CommunityAutoJoin.qaForgetMarks();
    }

    @After
    public void tearDown()
    {
        CommunityAutoJoin.qaForgetMarks();
        TRIFAGlobals.global_my_toxid = keptId;
        KhandaqCommunity.qaChatId = keptQa;
        TrifaToxService.orma = null;
    }

    @Test
    public void theCardAndTheSectionStandAsTheVectorsSay() throws IOException
    {
        final JsonObject vectors = hintVectors();
        assertEquals(KhandaqCommunity.CHAT_ID, vectors.get("community").getAsString());
        final JsonArray cases = vectors.getAsJsonArray("shows");
        assertEquals(15, cases.size());
        int cards = 0;
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final String id = c.get("id").isJsonNull() ? null : c.get("id").getAsString();
            final String qa = c.get("qa").isJsonNull() ? null : c.get("qa").getAsString();
            final boolean explains = "group".equals(c.get("kind").getAsString())
                                     && KhandaqCommunity.explainsItself(id, qa);
            final boolean member = c.get("member").getAsBoolean();
            final boolean seen = c.get("seen").getAsBoolean();
            assertEquals(name, c.get("card").getAsBoolean(), KhandaqCommunity.showsCard(explains, member, seen));
            assertEquals(name, c.get("section").getAsBoolean(), KhandaqCommunity.showsSection(explains, member));
            cards += KhandaqCommunity.showsCard(explains, member, seen) ? 1 : 0;
        }
        assertEquals(4, cards);
        assertFalse(KhandaqCommunity.explainsItself(null, null));
    }

    @Test
    public void theQaHookNamesAsTheVectorsSay() throws IOException
    {
        final JsonArray cases = hintVectors().getAsJsonArray("qa");
        assertEquals(12, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String value = c.get("value").isJsonNull() ? null : c.get("value").getAsString();
            final String names = c.get("names").isJsonNull() ? null : c.get("names").getAsString();
            assertEquals(c.get("case").getAsString(), names,
                         KhandaqCommunity.qaCommunity(c.get("debug").getAsBoolean(), value));
        }
        // Digits of another script are no hexadecimal digits.
        assertNull(KhandaqCommunity.qaCommunity(true, "١" + KhandaqCommunity.CHAT_ID.substring(1)));
    }

    /** The hook names a group for the card and the section only: its name, pin, files and marks are any group's. */
    @Test
    public void theQaGroupIsTheCommunityForTheCardAndTheSectionAlone()
    {
        final String qa = "5A1D0E3C9B7F4A2E8C6D1B0F3E5A7C9D2B4F6A8C0E1D3B5F7A9C2E4D6B8F0A1C";
        KhandaqCommunity.qaChatId = qa;
        assertTrue(KhandaqCommunity.explainsItself(qa.toLowerCase(java.util.Locale.ROOT)));
        assertTrue(KhandaqCommunity.explainsItself(KhandaqCommunity.CHAT_ID));
        assertFalse(KhandaqCommunity.isCommunity(qa));
        assertEquals("QA Community", KhandaqCommunity.displayName(qa, "QA Community"));
        assertFalse(KhandaqCommunity.pinned(qa, false));
        assertTrue(KhandaqCommunity.fileComesByItself(qa, true));
        KhandaqCommunity.qaChatId = null;
        assertFalse(KhandaqCommunity.explainsItself(qa));
    }

    /** Got it is kept with the profile, under its own key, and only ever becomes true. */
    @Test
    public void gotItIsKeptWithTheProfile()
    {
        assertFalse(CommunityAutoJoin.hintSeen());
        assertTrue(CommunityAutoJoin.dismissHint());
        assertTrue(CommunityAutoJoin.hintSeen());
        final String key = KhandaqCommunity.markKey(KhandaqCommunity.MARK_HINT_SEEN, OWN_ID);
        assertEquals("community.hintSeen:5F5A8619", key);
        assertEquals("true", HelperGeneric.get_g_opts(key));
        // Another profile has none of it.
        TRIFAGlobals.global_my_toxid = "0" + OWN_ID.substring(1);
        assertFalse(CommunityAutoJoin.hintSeen());
        TRIFAGlobals.global_my_toxid = OWN_ID;
        assertTrue(CommunityAutoJoin.hintSeen());
        // Without a Tox ID nothing is read or written.
        TRIFAGlobals.global_my_toxid = null;
        assertFalse(CommunityAutoJoin.hintSeen());
        assertFalse(CommunityAutoJoin.dismissHint());
        TRIFAGlobals.global_my_toxid = OWN_ID;
        // The QA tool forgets it, and the card shows again.
        CommunityAutoJoin.qaForgetMarks();
        assertFalse(CommunityAutoJoin.hintSeen());
        assertNull(HelperGeneric.get_g_opts(key));
    }

    /** The "restore" cases: a backup with communityHintSeen sets the mark beside the two of every restored profile. */
    @Test
    public void aRestoreSetsTheMarkTheBackupCarries() throws IOException
    {
        final JsonArray cases = hintVectors().getAsJsonArray("restore");
        final JsonObject withIt = cases.get(1).getAsJsonObject();
        assertTrue(withIt.get("backupHintSeen").getAsBoolean());
        assertEquals(Arrays.asList("autoJoinDone", "hintSeen", "soundRestored"),
                     sorted(withIt.getAsJsonObject("marks").keySet()));
        final JsonObject me = ProfileRestoreTest.vectors().getAsJsonObject("people").getAsJsonObject("me");
        final String own = me.get("public").getAsString();
        for (final boolean carried : new boolean[]{false, true})
        {
            TrifaToxService.orma = new InMemoryOrma();
            final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
            restore.identity(ProfileRestoreTest.hex(me.get("save").getAsString()));
            if (carried)
            {
                restore.communityHintSeen();
            }
            restore.communityMarks();
            final JsonObject marks = cases.get(carried ? 1 : 0).getAsJsonObject().getAsJsonObject("marks");
            for (final String mark : new String[]{"autoJoinDone", "soundRestored", "hintSeen"})
            {
                final String key = KhandaqCommunity.markKey(
                        "autoJoinDone".equals(mark) ? KhandaqCommunity.MARK_AUTO_JOIN_DONE
                                                    : "soundRestored".equals(mark) ? KhandaqCommunity.MARK_SOUND_RESTORED
                                                                                   : KhandaqCommunity.MARK_HINT_SEEN,
                        own);
                assertEquals(mark + (carried ? " with it" : " without it"), marks.has(mark),
                             "true".equals(HelperGeneric.get_g_opts(key)));
            }
        }
    }

    /** communityHint.lines of the backup's vectors: only the JSON value true is kept, the line read either way. */
    @Test
    public void theMarkInTheBackupReadsAsTheReferenceReadsIt() throws IOException
    {
        final JsonArray lines = ProfileRestoreTest.vectors().getAsJsonObject("communityHint").getAsJsonArray("lines");
        assertEquals(7, lines.size());
        int kept = 0;
        for (final JsonElement element : lines)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            assertEquals(name, reads.has("communityHintSeen"), BackupContent.checkCommunityHintSeen(line));
            assertEquals(name, reads.getAsJsonArray("blocked").size(), BackupContent.checkProfile(line).size());
            assertEquals(name, reads.has("autoDeleteDefault") ? reads.get("autoDeleteDefault").getAsLong() : 0L,
                         BackupContent.checkAutoDeleteDefault(line));
            kept += reads.has("communityHintSeen") ? 1 : 0;
        }
        assertEquals("both ways taken", 2, kept);
    }

    /** Where the card, the section and the hook hang: read from the sources. */
    @Test
    public void theCardTheSectionAndTheHookAreWhereTheyBelong() throws IOException
    {
        final String panel = bare(method(code("main", "AirGroupPanel.java"), "void show(final Snapshot s)"));
        assertTrue("the header binds the card at each refresh, by whether we are in the group",
                   panel.contains(bare("AirCommunityCard.bind(root, s.groupId, !s.left);")));
        final String dossier = bare(code("main", "AirGroupDossierActivity.java"));
        assertTrue(dossier.contains(bare("KhandaqCommunity.showsSection(KhandaqCommunity.explainsItself(groupId), !s.left)")));
        assertTrue(dossier.contains(bare("getString(R.string.air_community_hint_info,")));
        final String card = bare(code("main", "AirCommunityCard.java"));
        assertTrue(card.contains(bare("KhandaqCommunity.showsCard(true, member, CommunityAutoJoin.hintSeen())")));
        assertTrue(card.contains(bare("CommunityAutoJoin.dismissHint();")));
        // A release build never names a QA Community: only the debug installer sets it.
        for (final String file : new String[]{"KhandaqCommunity.java", "CommunityAutoJoin.java", "AirCommunityCard.java",
                                              "AirGroupPanel.java", "AirGroupDossierActivity.java"})
        {
            final String text = bare(code("main", file));
            assertFalse(file, text.contains("qaChatId=") && !file.equals("KhandaqCommunity.java"));
        }
        assertEquals(1, count(bare(code("main", "KhandaqCommunity.java")), "qaChatId="));
        assertTrue(bare(code("debug", "QaCommunityHook.java")).contains(bare("KhandaqCommunity.qaChatId = named;")));
        assertTrue(bare(code("debug", "AirDemoWorldInstaller.java")).contains(bare("QaCommunityHook.installIfAsked(context);")));
    }

    /**
     * Right to left (Arabic, Persian, Urdu and the others): the card knows only start and end, so it mirrors with the
     * app, Got it at its end; the card and the section name the Community isolated, so the name stays whole among
     * words written the other way.
     */
    @Test
    public void theCardMirrorsFromRightToLeft() throws IOException
    {
        final String layout = resource("layout/air_community_card.xml");
        for (final String side : new String[]{"Left", "Right", "\"left\"", "\"right\""})
        {
            assertFalse("the card says " + side, layout.contains(side));
        }
        assertTrue(layout.contains("android:paddingStart") && layout.contains("android:paddingEnd"));
        assertEquals("the title and the words from the start", 2, count(layout, "android:textAlignment=\"viewStart\""));
        // Redesign v2 (C06): the base card of the request card, its inset and the body's size of its words.
        assertTrue(layout.contains("android:background=\"@drawable/air_bg_card\""));
        assertTrue(layout.contains("android:padding=\"@dimen/kq_space_16\""));
        final String words = layout.substring(layout.indexOf("@+id/air_community_card_words"));
        assertTrue(words.substring(0, words.indexOf("/>")).contains("@style/TextAppearance.KQ.Body"));
        final String gotIt = layout.substring(layout.indexOf("@+id/air_community_card_got_it"));
        assertTrue("Got it at the end", gotIt.substring(0, gotIt.indexOf("/>")).contains("android:layout_gravity=\"end\""));
        final String isolated = bare("NameRules.isolate(KhandaqCommunity.DISPLAY_NAME)");
        assertTrue(bare(code("main", "AirCommunityCard.java")).contains(bare("getString(R.string.air_community_hint_card,") + isolated));
        assertTrue(bare(code("main", "AirGroupDossierActivity.java")).contains(bare("getString(R.string.air_community_hint_info,") + isolated));
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + 1))
        {
            n++;
        }
        return n;
    }

    private static List<String> sorted(final java.util.Set<String> keys)
    {
        return new java.util.ArrayList<>(new TreeSet<>(keys));
    }

    private static JsonObject hintVectors() throws IOException
    {
        final File file = new File(HINT_VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String code(final String set, final String name) throws IOException
    {
        for (final String root : new String[]{"src/" + set + "/java/", "app/src/" + set + "/java/"})
        {
            final File file = new File(root + JAVA + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String resource(final String name) throws IOException
    {
        for (final String root : new String[]{"src/main/res/", "app/src/main/res/"})
        {
            final File file = new File(root + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    /** The body of the method that starts with {@code head}, to its closing brace. */
    private static String method(final String code, final String head)
    {
        final int start = code.indexOf(head);
        assertTrue(head, start >= 0);
        int depth = 0;
        for (int i = code.indexOf('{', start); i < code.length(); i++)
        {
            if (code.charAt(i) == '{')
            {
                depth++;
            }
            else if (code.charAt(i) == '}' && --depth == 0)
            {
                return code.substring(start, i + 1);
            }
        }
        throw new AssertionError(head);
    }
}

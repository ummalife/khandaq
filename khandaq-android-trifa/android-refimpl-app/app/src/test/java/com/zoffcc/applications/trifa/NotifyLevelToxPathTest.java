package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05, A1; docs/DESIGN-spaces.md 9.2): what Tox brings is told by its kind and by who it came from as the
 * level says. At No text the notification and the band say "New file" for a file, a voice message, a video or a photo
 * and "New reaction" for a reaction, as a push preview of the same says. A group's reaction hands over who reacted as
 * the member, whose name leads its words at Normal only, as a member's message does; at No sender name nothing says
 * who reacted.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class NotifyLevelToxPathTest
{
    private static final String AMINA = key("A1");
    private static final String BILAL = key("B2");
    private static final String FILE_ID = key("C3");
    private static final String GROUP_FILE = key("D4");
    private static final String ANCHOR = key("E5");
    private static final String TEXT_ID = key("F6");
    private static final String REACTED = "Reacted \uD83D\uDC4D to \"salam\"";

    private InMemoryOrma db;
    private Context context;
    private int level;
    private String group;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        level = MainActivity.PREF__notification_level;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6C);
        NamesIncomingBypassTest.Tox.reset(79L, chatId);
        NamesIncomingBypassTest.Tox.member(3L, BILAL, "Bilal");
        group = HelperGroup.tox_group_by_groupnum__wrapper(79L);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);
        final FriendList amina = new FriendList();
        amina.tox_public_key_string = AMINA;
        amina.name = "Amina";
        db.insertIntoFriendList(amina);
    }

    @After
    public void tearDown()
    {
        MainActivity.PREF__notification_level = level;
        TrifaToxService.orma = null;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void at_no_text_a_file_says_new_file_a_reaction_new_reaction_and_the_rest_new_message()
    {
        assertEquals("New file", noText(voice()));
        assertEquals("New file", noText(PushPreviewSeen.forGroupFile(GROUP_FILE)));
        // A row of a media album says what the row is.
        assertEquals("New file", noText(PushPreviewSeen.withAlbumMark(voice(), "a1")));
        assertEquals("New reaction", noText(reaction()));
        assertEquals("New message", noText(text()));
        assertEquals("New message", noText(null));
        // Anything else keeps the words of the place that asks: the band its own.
        assertEquals(R.string.air_band_new_message,
                     HelperMsgNotification.no_text_words(text(), R.string.air_band_new_message));
    }

    @Test
    public void the_band_at_no_text_says_the_kind_of_what_came_under_the_contact_or_the_group()
    {
        MainActivity.PREF__notification_level = NotifyLevel.NO_TEXT;
        final AirBand.Content file = AirBand.forMessage(context, AMINA, "Amina", "\uD83C\uDFA4 Voice message", null,
                                                        voice());
        assertEquals("Amina", file.title);
        assertEquals("New file", file.body);
        final AirBand.Content groupFile = AirBand.forMessage(context, group, "Family", "\uD83D\uDCCE notes.pdf", BILAL,
                                                             PushPreviewSeen.forGroupFile(GROUP_FILE));
        assertEquals("Family", groupFile.title);
        assertEquals("New file", groupFile.body);
        assertEquals("New reaction", AirBand.forMessage(context, AMINA, "Amina", REACTED, null, reaction()).body);
        assertEquals("New reaction", AirBand.forMessage(context, group, "Family", REACTED, BILAL, reaction()).body);
        // A text, as before.
        assertEquals("New message", AirBand.forMessage(context, AMINA, "Amina", "salam", null, text()).body);
    }

    @Test
    public void who_reacted_in_a_group_leads_the_words_at_normal_only()
    {
        final String words = HelperMsgNotification.trim_message_preview(context, REACTED);
        MainActivity.PREF__notification_level = NotifyLevel.NO_SENDER;
        final AirBand.Content nameless = AirBand.forMessage(context, group, "Family", REACTED, BILAL, reaction());
        assertEquals("Khandaq", nameless.title);
        assertEquals(words, nameless.body);
        MainActivity.PREF__notification_level = NotifyLevel.NORMAL;
        final AirBand.Content named = AirBand.forMessage(context, group, "Family", REACTED, BILAL, reaction());
        assertEquals("Family", named.title);
        assertEquals("\u2068Bilal\u2069: " + words, named.body);
        // The notification names the member it is handed so, at Normal only (NotifyLevelWiringTest).
        assertEquals("\u2068Bilal\u2069: " + words, HelperMsgNotification.with_group_member(
                context, HelperGroup.tox_group_peer_get_name__wrapper(group, BILAL), words));
    }

    @Test
    public void a_groups_reaction_hands_over_who_reacted_as_the_member_and_its_words_without_a_name()
    {
        final String told = body(java("HelperMessageReaction.java"), "private static void notifyGroupReaction(");
        assertFalse(told.contains("NameRules.isolate("));
        // In the notification of the place where the message it reacts to stands (GRP-16, rule 61).
        assertTrue(told.contains("HelperMsgNotification.change_msg_notification(NOTIFICATION_EDIT_ACTION_ADD.value,"
                                 + " ForumTopicPlace.chatIdOfRow(gm), groupname, body, 0L, senderPubkey,"
                                 + " PushPreviewSeen.forReaction(anchorHex, emoji));"));
    }

    @Test
    public void the_notification_at_no_text_says_what_its_event_is()
    {
        final String shown = body(java("HelperMsgNotification.java"),
                                  "static void show_msg_notification(final String nf_title, final String nf_text,"
                                  + " final String nf_key, final long sent_at_ms, @Nullable final String"
                                  + " group_peer_key, @Nullable final PushPreviewSeen.Event event)");
        assertTrue(shown.contains("no_text_words(event, R.string.MainActivity_notification_new_message2)"));
        assertTrue(shown.contains("band_content = AirBand.forMessage(context_s, nf_key, nf_title, nf_text,"
                                  + " group_peer_key, event);"));
    }

    /** What the notification says at No text, in the app's words. */
    private String noText(final PushPreviewSeen.Event event)
    {
        return context.getString(
                HelperMsgNotification.no_text_words(event, R.string.MainActivity_notification_new_message2));
    }

    private static PushPreviewSeen.Event voice()
    {
        return PushPreviewSeen.forFile(AMINA, FILE_ID, PushPreviewPayload.KIND_VOICE, "voice.ogg");
    }

    private static PushPreviewSeen.Event reaction()
    {
        return PushPreviewSeen.forReaction(ANCHOR, "\uD83D\uDC4D");
    }

    private static PushPreviewSeen.Event text()
    {
        return PushPreviewSeen.forText(AMINA, TEXT_ID, "salam", "salam");
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }
}

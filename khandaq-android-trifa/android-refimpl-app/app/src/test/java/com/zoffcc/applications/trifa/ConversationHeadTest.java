package com.zoffcc.applications.trifa;

import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;

import java.io.File;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 chat and onlineChat, C06 group): the head of a conversation as the kit draws it: a bar of
 * 64 with a photo of 40, the name 10 after it, the line under the name at 12 in ink-2; the online word of a person in
 * live with the presence dot on their photo (docs/DESIGN-online-badge.md section 3), said once by TalkBack; who is
 * online in a group in live. The conversation screens need an activity, so their wiring is read from the sources and
 * the layouts, as PresenceInTitleTest does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ConversationHeadTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CHAT = RES + "layout/activity_message_list.xml";
    private static final String GROUP = RES + "layout/activity_group_message_list.xml";

    @Test
    public void the_head_is_64_high_with_a_photo_of_40_and_the_line_at_12_in_ink_2()
    {
        assertTrue(PresenceInTitleTest.read(RES + "values/air_dimens.xml")
                                      .contains("<dimen name=\"air_header_tile\">@dimen/kq_size_tile_header</dimen>"));
        assertEquals(40f, BubbleTokens.dimension("air_header_tile"), 0f);
        assertEquals(64f, BubbleTokens.dimension("kq_size_bar_android"), 0f);
        for (final String[] head : new String[][]{{CHAT, "ml_header_profile_tap", "air_chat_tile", "ml_presence_status"},
                                                  {GROUP, "ml_header_group_info_tap", "air_group_tile",
                                                   "air_group_counts"}})
        {
            final Element root = PresenceInTitleTest.xml(head[0]).getDocumentElement();
            final Element toolbar = PresenceInTitleTest.byId(root, "toolbar");
            assertNotNull(head[0], toolbar);
            assertEquals(head[0], "@dimen/kq_size_bar_android", toolbar.getAttribute("android:minHeight"));
            final Element row = (Element) toolbar.getElementsByTagName("LinearLayout").item(0);
            assertEquals(head[0], "@dimen/kq_size_bar_android", row.getAttribute("android:minHeight"));
            assertFalse(head[0], PresenceInTitleTest.read(head[0]).contains("?attr/actionBarSize"));

            final Element tap = PresenceInTitleTest.byId(root, head[1]);
            final Element tile = PresenceInTitleTest.byId(tap, head[2]);
            assertEquals(head[0], "@dimen/air_header_tile", tile.getAttribute("android:layout_width"));
            assertEquals(head[0], "@dimen/air_header_tile", tile.getAttribute("android:layout_height"));
            final Element line = PresenceInTitleTest.byId(tap, head[3]);
            assertEquals(head[0], "@style/TextAppearance.KQ.Time", line.getAttribute("android:textAppearance"));
            assertEquals(head[0], "?attr/kqInk2", line.getAttribute("android:textColor"));
            assertEquals(head[0], "no", line.getAttribute("android:importantForAccessibility"));
            // The name and its line, 10 after the photo.
            final Element words = (Element) line.getParentNode();
            assertEquals(head[0], "@dimen/kq_space_10", words.getAttribute("android:layout_marginStart"));
        }
        assertEquals(12f, BubbleTokens.dimension("kq_text_time"), 0f);
    }

    @Test
    public void a_person_online_has_the_dot_on_the_photo_and_the_word_in_live_said_once()
    {
        final String panel = PresenceInTitleTest.read(JAVA + "AirChatPanel.java");
        final String header = PresenceInTitleTest.between(panel, "private void bindHeader(",
                                                          "private static String photoKey(");
        // The dot while the person is online, typing too, on the ground of the bar; the word "online" alone in live.
        // On a person's bars the bar's ground and online (task 56, AirBarsChatTest: AirBars.presence).
        final String dot = ChatPinsTest.bare(header);
        // KHANDAQ (PRS-02): one whose presence shows approximately has no dot, typing or not.
        assertTrue(dot.contains("AirBars.presence(tile,activity,kind==AirConversationModel.PresenceLine.Kind.ONLINE"
                                + "||(kind==AirConversationModel.PresenceLine.Kind.TYPING&&!s.reach.approximate),"
                                + "presenceBound);"));
        assertTrue(dot.contains("presence.setTextColor(kind==AirConversationModel.PresenceLine.Kind.ONLINE"
                                + "?AirBars.colour(activity,AirBars.LIVE,R.color.kq_live)"
                                + ":AirBars.colour(activity,AirBars.INK_2,R.color.kq_ink_2));"));
        // The kind is the line's: none for notes to yourself, a removed contact, or our own node not online.
        final String line = PresenceInTitleTest.between(panel, "private AirConversationModel.PresenceLine presenceLine(",
                                                        "private String presenceText(");
        assertTrue(line.contains("if (saved || !s.exists || !AirConversationModel.nodeOnline(own))"));
        // Before the first read there is no dot.
        assertTrue(ChatPinsTest.bare(PresenceInTitleTest.between(panel, "private void bindHeaderOnly(",
                                                                 "private void bindHeader("))
                               .contains("AirBars.presence(tile,activity,false,false);"));
        // A group's head has no dot (docs/DESIGN-online-badge.md section 3: not on a group).
        assertFalse(PresenceInTitleTest.read(JAVA + "AirGroupPanel.java").contains("setPresence("));

        // TalkBack: the words are in the title (PresenceInTitleTest); the photo and its dot say nothing.
        final AirTileView tile = new AirTileView(
                BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f));
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, tile.getImportantForAccessibility());
        tile.setPresence(true, 0xFFFFFFFF, false);
        assertTrue(tile.presenceShown());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, tile.getImportantForAccessibility());
        assertTrue(tile.getContentDescription() == null || tile.getContentDescription().length() == 0);

        // The auto-delete timer leaves the bottom end corner to the dot (docs/AUTO-DELETE.md section 9, rule 3).
        final Element timer = PresenceInTitleTest.byId(PresenceInTitleTest.xml(CHAT).getDocumentElement(),
                                                       "air_chat_autodelete");
        assertEquals("top|end", timer.getAttribute("android:layout_gravity"));
    }

    @Test
    public void who_is_online_in_a_group_is_live_and_nothing_else()
    {
        final int live = BubbleTokens.color("kq_live", false);
        // The kinds of AirGroupModel.Reach.header(), with the words headerText gives them in English and Arabic.
        assertEquals(AirGroupModel.Reach.Header.MEMBERS_ONLINE,
                     new AirGroupModel.Reach(false, 9, 4, false, true).header());
        assertEquals(AirGroupModel.Reach.Header.ONLINE, new AirGroupModel.Reach(true, 153, 52, false, true).header());
        assertLive(AirGroupPanel.liveCounts(AirGroupModel.Reach.Header.MEMBERS_ONLINE, "9 members",
                                            "9 members, 4 online", live), "4 online", live);
        final String arabicMembers = "\u0669 \u0623\u0639\u0636\u0627\u0621";
        final String arabicOnline = "\u0664 \u0645\u062a\u0635\u0644\u0648\u0646";
        assertLive(AirGroupPanel.liveCounts(AirGroupModel.Reach.Header.MEMBERS_ONLINE, arabicMembers,
                                            arabicMembers + "\u060c " + arabicOnline, live), arabicOnline, live);
        assertLive(AirGroupPanel.liveCounts(AirGroupModel.Reach.Header.ONLINE, "153 members", "52 online", live),
                   "52 online", live);

        final Object[][] none = {
                {AirGroupModel.Reach.Header.MEMBERS_ONLY_YOU, "9 members, only you online"},
                {AirGroupModel.Reach.Header.MEMBERS_OFFLINE, "9 members, not connected to the group"},
                {AirGroupModel.Reach.Header.ONLY_YOU, "only you online"},
                {AirGroupModel.Reach.Header.OFFLINE, "not connected to the group"}};
        for (final Object[] one : none)
        {
            final String words = (String) one[1];
            final CharSequence shown = AirGroupPanel.liveCounts((AirGroupModel.Reach.Header) one[0], "9 members",
                                                                words, live);
            assertEquals(words, shown.toString());
            assertFalse(words, shown instanceof Spanned);
        }
        // The shown line takes it while our node is online and the group is not left; the dossier keeps plain words.
        final String show = ChatPinsTest.bare(PresenceInTitleTest.between(
                PresenceInTitleTest.read(JAVA + "AirGroupPanel.java"), "void show(final Snapshot s)",
                "static String headerText("));
        assertTrue(show.contains("setText(counts,s.left||!nodeOnline?header:liveCounts(s.reach.header(),"
                                 + "membersText(activity,s.reach),header,"
                                 + "AirBars.colour(activity,AirBars.LIVE,R.color.kq_live)));"));
    }

    @Test
    public void in_every_language_the_live_part_begins_at_the_count()
    {
        final Pattern format = Pattern.compile("name=\"air_group_header_format\"[^>]*>(.*?)</string>");
        final File[] folders = new File(RES).listFiles((dir, name) -> name.startsWith("values"));
        assertNotNull(folders);
        int languages = 0;
        for (final File folder : folders)
        {
            final File[] files = folder.listFiles((dir, name) -> name.startsWith("strings") && name.endsWith(".xml"));
            if (files == null)
            {
                continue;
            }
            for (final File file : files)
            {
                final Matcher m = format.matcher(PresenceInTitleTest.read(file.getPath()));
                if (!m.find())
                {
                    continue;
                }
                languages++;
                final String words = String.format(Locale.ROOT, m.group(1), "MEMBERS", 4);
                final int start = AirGroupPanel.liveStart(AirGroupModel.Reach.Header.MEMBERS_ONLINE, "MEMBERS", words);
                assertTrue(folder.getName() + ": " + words, start > 0);
                assertTrue(folder.getName() + ": " + words, words.substring(start).contains("4"));
                assertFalse(folder.getName() + ": " + words, words.substring(0, start).contains("4"));
            }
        }
        assertTrue(String.valueOf(languages), languages >= 20);
        // A language whose words put the count first has nothing live rather than the wrong part.
        assertEquals(-1, AirGroupPanel.liveStart(AirGroupModel.Reach.Header.MEMBERS_ONLINE, "9 members",
                                                 "4 online of 9 members"));
        assertEquals(0, AirGroupPanel.liveStart(AirGroupModel.Reach.Header.ONLINE, "153 members", "52 online"));
        assertEquals(-1, AirGroupPanel.liveStart(AirGroupModel.Reach.Header.MEMBERS_ONLY_YOU, "9 members",
                                                 "9 members, only you online"));
    }

    /**
     * The group's photo on the tile of its head (docs/GROUP-PHOTO.md rules 11 and 34): read with the rest of the group
     * off the main thread, loaded only when the picture changed, Khandaq Community keeping its logo; a change of the
     * photo here reads the open group again, and the closed screen is told of none.
     */
    @Test
    public void the_group_head_shows_the_groups_photo_read_off_the_main_thread()
    {
        final String panel = PresenceInTitleTest.read(JAVA + "AirGroupPanel.java");
        final String read = ChatPinsTest.bare(ChatPinsTest.body(panel, "static Snapshot read(final String groupId)"));
        assertTrue(read.contains("snapshot.photo=photoOf(groupId);returnsnapshot;"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private static ChatBubbleUiHelper.AvatarMeta photoOf("))
                               .contains("returnGroupPhotos.photo(groupId);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "void show(final Snapshot s)"))
                               .contains("bindTile(s.groupId,s.title,s.photo);"));

        final String tile = ChatPinsTest.bare(ChatPinsTest.body(panel, "private void bindTile("));
        ChatPinsTest.assertInOrder(tile,
                                   "tile.bind(AirTileView.Kind.GROUP,title,AirModel.Tone.index(groupId));",
                                   "if(community){tile.showCommunityLogo();}",
                                   "if(community){return;}",
                                   "finalStringkey=GroupPhotos.photoKey(groupId,photo);",
                                   "if(TextUtils.equals(tilePhotoKey,key)){return;}",
                                   "tilePhotoKey=key;",
                                   "ChatBubbleUiHelper.show_member_photo(tile,key==null?null:photo);");
        assertFalse(tile.contains("GroupPhotos.photo("));

        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "void start()"))
                               .contains("GroupPhotos.addListener(photoListener);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "void stop()"))
                               .contains("GroupPhotos.removeListener(photoListener);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(panel, "private void onGroupPhotoChanged("))
                               .contains("open.equalsIgnoreCase(groupId)&&!activity.isFinishing()){"
                                         + "activity.set_peer_count_header();}"));
        final String activity = PresenceInTitleTest.read(JAVA + "GroupMessageListActivity.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(activity, "protected void onDestroy()"))
                               .contains("if(airPanel!=null){airPanel.stop();}super.onDestroy();"));
    }

    private static void assertLive(final CharSequence shown, final String part, final int live)
    {
        assertTrue(shown.toString(), shown instanceof Spanned);
        final Spanned spanned = (Spanned) shown;
        final ForegroundColorSpan[] spans = spanned.getSpans(0, spanned.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals(live, spans[0].getForegroundColor());
        assertEquals(part, spanned.subSequence(spanned.getSpanStart(spans[0]), spanned.getSpanEnd(spans[0])).toString());
        assertEquals(spanned.length(), spanned.getSpanEnd(spans[0]));
    }
}

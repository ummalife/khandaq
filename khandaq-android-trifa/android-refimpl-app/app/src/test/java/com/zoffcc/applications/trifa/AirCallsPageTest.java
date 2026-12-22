package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C07; the owner's decision of 16.12.2026): the Calls tab (AirCallsPage), the kit's
 * {@code calls}: its lines (the days over their boxes, a call whose person the chat list does not show left out), the
 * box's corners, the large text, the glyphs, and what the page is and is not (a tab page; no call button on a row, New
 * call in its bar through the contact picker; no write).
 */
public class AirCallsPageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final TimeZone ZONE = TimeZone.getTimeZone("Europe/Istanbul");
    /** 17.12.2026 12:00 in Istanbul (UTC+3). */
    private static final long NOON = 1797498000000L;
    private static final long HOUR = 3_600_000L;

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static AirCallHistory.Entry call(final long id, final String key, final long whenMs,
                                             final AirCallHistory.Outcome outcome,
                                             final AirCallHistory.Direction direction)
    {
        return new AirCallHistory.Entry(id, key, whenMs, outcome, direction,
                                        (outcome == AirCallHistory.Outcome.ANSWERED) ? "4:12" : null, "words");
    }

    private static AirModel.Entry chat(final String key)
    {
        final String id = AirRepository.FRIEND_PREFIX + key;
        return new AirModel.Entry(id, AirModel.EntryKind.DIRECT, "Person " + key, AirModel.Reach.DIRECT, "",
                                  AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0, false, null,
                                  AirModel.Tone.index(id));
    }

    @Test
    public void the_days_stand_over_their_boxes_and_a_person_the_list_does_not_show_is_left_out()
    {
        final Map<String, AirModel.Entry> chats = new HashMap<>();
        chats.put(AirCallsPage.chatId(call(0, "A", 0, AirCallHistory.Outcome.MISSED, AirCallHistory.Direction.IN)),
                  chat("A"));
        chats.put(AirRepository.FRIEND_PREFIX + "B", chat("B"));
        final List<AirCallHistory.Entry> entries = Arrays.asList(
                call(5, "A", NOON + HOUR, AirCallHistory.Outcome.MISSED, AirCallHistory.Direction.IN),
                call(4, "GONE", NOON, AirCallHistory.Outcome.ANSWERED, AirCallHistory.Direction.OUT),
                call(3, "B", NOON - HOUR, AirCallHistory.Outcome.ANSWERED, AirCallHistory.Direction.IN),
                // The day before, after midnight in Istanbul's zone; then one alone on its day.
                call(2, "B", NOON - 20 * HOUR, AirCallHistory.Outcome.NO_ANSWER, AirCallHistory.Direction.OUT),
                call(1, "GONE", NOON - 21 * HOUR, AirCallHistory.Outcome.MISSED, AirCallHistory.Direction.IN));
        final List<AirCallsPage.Item> items = AirCallsPage.items(entries, chats, ZONE);

        assertEquals(5, items.size());
        // Today: its day first, nothing above it, then the two calls of people the list shows.
        assertTrue(items.get(0).isDay());
        assertTrue(items.get(0).firstDay);
        assertEquals(NOON + HOUR, items.get(0).dayMs);
        assertEquals(5L, items.get(1).call.rowId);
        assertSame(chats.get("f:A"), items.get(1).chat);
        assertTrue(items.get(1).first);
        assertFalse(items.get(1).last);
        assertEquals(3L, items.get(2).call.rowId);
        assertFalse(items.get(2).first);
        assertTrue(items.get(2).last);
        // Yesterday: a day with 12 above it, its one call both the first and the last of its box.
        assertTrue(items.get(3).isDay());
        assertFalse(items.get(3).firstDay);
        assertEquals(2L, items.get(4).call.rowId);
        assertTrue(items.get(4).first);
        assertTrue(items.get(4).last);
        assertEquals("f:B", AirCallsPage.chatId(items.get(4).call));

        // Nobody the list shows, or nothing: no line, and the page says "No calls yet".
        assertTrue(AirCallsPage.items(entries, Collections.<String, AirModel.Entry>emptyMap(), ZONE).isEmpty());
        assertTrue(AirCallsPage.items(Collections.<AirCallHistory.Entry>emptyList(), chats, ZONE).isEmpty());
        assertTrue(AirCallsPage.items(null, chats, ZONE).isEmpty());
        assertEquals(R.string.air_calls_empty, AirCallHistory.emptyWords());
    }

    @Test
    public void only_the_box_corners_are_rounded()
    {
        // Alone in its box: its own edges. The first: its top, the bottom past its edge; the last the other way.
        assertArrayEquals(new int[]{0, 100}, AirCallsPage.boxEdges(true, true, 100, 16));
        assertArrayEquals(new int[]{0, 116}, AirCallsPage.boxEdges(true, false, 100, 16));
        assertArrayEquals(new int[]{-16, 100}, AirCallsPage.boxEdges(false, true, 100, 16));
        assertArrayEquals(new int[]{-16, 116}, AirCallsPage.boxEdges(false, false, 100, 16));
    }

    @Test
    public void large_text_puts_the_time_under_the_words_as_the_kit_zoom()
    {
        assertFalse(AirCallsPage.timeUnderName(1f));
        assertFalse(AirCallsPage.timeUnderName(0.85f));
        assertTrue(AirCallsPage.timeUnderName(1.15f));
        assertTrue(AirCallsPage.timeUnderName(2f));
    }

    @Test
    public void the_glyph_says_the_side_and_a_missed_call()
    {
        assertEquals(R.drawable.kq_ic_phone_missed, AirCallsPage.glyphOf(
                call(1, "A", NOON, AirCallHistory.Outcome.MISSED, AirCallHistory.Direction.IN)));
        assertEquals(R.drawable.kq_ic_phone_incoming, AirCallsPage.glyphOf(
                call(1, "A", NOON, AirCallHistory.Outcome.ANSWERED, AirCallHistory.Direction.IN)));
        assertEquals(R.drawable.kq_ic_phone_outgoing, AirCallsPage.glyphOf(
                call(1, "A", NOON, AirCallHistory.Outcome.NO_ANSWER, AirCallHistory.Direction.OUT)));
        assertEquals(R.drawable.kq_ic_phone, AirCallsPage.glyphOf(
                call(1, "A", NOON, AirCallHistory.Outcome.ANSWERED, AirCallHistory.Direction.UNKNOWN)));
    }

    @Test
    public void the_page_is_the_calls_tab_and_has_no_call_button_on_a_row() throws IOException
    {
        assertTrue(AirTabs.create(AirTabs.Tab.CALLS) instanceof AirCallsPage);
        assertTrue(AirTabs.create(AirTabs.Tab.CALLS) instanceof AirTabPage);
        final String tabs = read(JAVA + "AirTabs.java");
        assertTrue(tabs.contains("case CALLS:\n                return new AirCallsPage();"));

        final String page = read(RES + "layout/air_calls_page.xml");
        final String row = read(RES + "layout/air_calls_row.xml");
        // The kit's Android bar: 64, its title a heading in the bar's type; the page's ground, the boxes on surface.
        assertTrue(page.contains("android:minHeight=\"@dimen/kq_size_bar_android\""));
        assertTrue(page.contains("android:accessibilityHeading=\"true\""));
        assertTrue(page.contains("android:text=\"@string/air_settings_calls\""));
        assertTrue(page.contains("@style/TextAppearance.KQ.Air.BarTitle"));
        assertTrue(page.contains("android:background=\"?attr/kqBg\""));
        // QA 18.12.2026: the kit's empty state, the list's air_empty, titled No calls yet, New call its action.
        assertTrue(page.contains("layout=\"@layout/air_empty\""));
        final String calls = read(JAVA + "AirCallsPage.java");
        assertTrue(calls.contains("((TextView) empty.findViewById(R.id.air_empty_title)).setText(R.string.air_calls_empty);"));
        assertTrue(calls.contains("emptyAction.setText(R.string.air_call_new);"));
        assertTrue(calls.contains("emptyAction.setOnClickListener(v -> pickPersonToCall());"));
        assertTrue(calls.contains("setImageResource(R.drawable.kq_ic_phone);"));
        assertTrue(read(RES + "drawable/air_bg_calls_row.xml").contains("?attr/kqSurface"));
        assertTrue(read(RES + "layout/air_calls_day.xml").contains("android:accessibilityHeading=\"true\""));
        assertFalse(row.contains("ImageButton"));
        assertFalse(row.contains("kq_ic_plus"));
        assertFalse(row.contains("Button "));
        // The bar's one button is New call (the next test).
        assertEquals(page.indexOf("<ImageButton"), page.lastIndexOf("<ImageButton"));
        // One node for TalkBack per row: its parts are hidden, the row says "name, words, length, time".
        assertTrue(row.contains("android:importantForAccessibility=\"noHideDescendants\""));
        final String java = read(JAVA + "AirCallsPage.java");
        assertTrue(ChatPinsTest.bare(java).contains("itemView.setContentDescription(AirCallHistory.spoken(chat.title,"
                                                    + "meta,metaLength,clock,SpokenJoin.of(context)));"));
        assertTrue(java.contains("AirUi.markAsButton(view);"));
        // A tap on a row opens the conversation, nothing else: no call is started from a row.
        assertTrue(java.contains("FriendListHolder.show_messagelist_acticvity_for_friend(v.getContext(), key);"));
        assertFalse(java.contains("CallingActivity"));
        assertFalse(java.contains("HelperCall.call"));
        // Read only: no write, no new storage.
        assertFalse(java.contains(".insert"));
        assertFalse(java.contains(".update"));
        assertFalse(java.contains(".delete"));
        assertFalse(java.contains("SharedPreferences"));
        // Names, photos and dots from the chat list's snapshot, never read in a row's binding.
        assertTrue(java.contains("AirRepository.snapshot()"));
        assertTrue(java.contains("AirAdapter.bindTile(tile, chat, photos);"));
        final int binding = java.indexOf("void bind(final Item item, final Map<String");
        assertTrue(binding > 0);
        assertFalse(java.substring(binding).contains("orma"));
        // Nothing runs while hidden; Reselect goes to the top.
        assertTrue(java.contains("public void onTabHidden()\n    {\n        // A read still under way is dropped"));
        assertTrue(java.contains("list.smoothScrollToPosition(0);"));
    }

    /**
     * The kit's "+" of the Calls bar: New call, the existing contact picker with the people offline too, then the
     * conversation with the one chosen places the call as its own button does, once, never to Saved Messages, never
     * again on a rebuild or a restore; nothing is called before a person is chosen.
     */
    @Test
    public void new_call_picks_a_person_then_calls_from_their_conversation() throws IOException
    {
        final String page = read(RES + "layout/air_calls_page.xml");
        assertTrue(page.contains("android:id=\"@+id/air_calls_new\"\n"
                                 + "            style=\"@style/Widget.KQ.Air.IconButton\"\n"
                                 + "            android:contentDescription=\"@string/air_call_new\"\n"
                                 + "            android:src=\"@drawable/kq_ic_plus\" />"));
        // At the end of the bar, after the title, in every direction.
        assertTrue(page.indexOf("air_calls_new") > page.indexOf("air_calls_title"));
        assertTrue(page.contains("android:layout_width=\"0dp\"\n            android:layout_height=\"wrap_content\"\n"
                                 + "            android:layout_weight=\"1\""));

        final String java = read(JAVA + "AirCallsPage.java");
        assertTrue(java.contains("TooltipCompat.setTooltipText(newCall, newCall.getContentDescription());"));
        assertTrue(java.contains("final Intent intent = new Intent(requireContext(), FriendSelectSingleActivity.class);\n"
                                 + "        intent.putExtra(\"offline\", 1);\n        pickPerson.launch(intent);"));
        assertTrue(java.contains("MessageListActivity.call_friend_from_chat(context, key);"));

        final String key = "0123456789ABCDEF0123456789ABCDEF0123456789abcdef0123456789abcdef";
        assertEquals(key, AirCallsPage.pickedPersonKey("0:" + key));
        assertNull(AirCallsPage.pickedPersonKey("1:" + key));
        assertNull(AirCallsPage.pickedPersonKey("0:" + key.substring(2)));
        assertNull(AirCallsPage.pickedPersonKey("0:" + key.substring(1) + "g"));
        assertNull(AirCallsPage.pickedPersonKey(key));
        assertNull(AirCallsPage.pickedPersonKey(null));

        final String chat = read(JAVA + "MessageListActivity.java");
        assertTrue(chat.contains("intent.putExtra(EXTRA_START_CALL, true);"));
        assertTrue(chat.contains("startCallWhenShown = (savedInstanceState == null) && intent.getBooleanExtra(EXTRA_START_CALL, false);\n"
                                 + "        intent.removeExtra(EXTRA_START_CALL);"));
        final int asked = chat.indexOf("private void startCallIfAsked()");
        assertTrue(asked > 0);
        final String start = chat.substring(asked, chat.indexOf("\n    }\n", asked));
        assertTrue(start.contains("startCallWhenShown = false;"));
        assertTrue(start.contains("FavoritesChatHelper.isFavoritesChat(friend_pubkey)"));
        assertTrue(start.contains("start_audio_call_to_friend(null);"));
        assertTrue(chat.contains("schedule_delayed_message_refresh();\n        startCallIfAsked();"));

        // The words in every language of the calls.
        final java.io.File[] folders = new java.io.File(RES).listFiles();
        assertNotNull(folders);
        int languages = 0;
        for (final java.io.File folder : folders)
        {
            final java.io.File strings = new java.io.File(folder, "strings_air_calls.xml");
            if (strings.isFile())
            {
                languages++;
                assertTrue(folder.getName(), read(strings.getPath()).contains("<string name=\"air_call_new\">"));
            }
        }
        assertEquals(37, languages);
    }

    /**
     * W6: the kit writes the length after the words behind a middle dot ("Incoming call", the dot, "0:42"). The row
     * takes the app's separator (AirForward.DOT, the gallery's and a file entry's) before the length, its spaces the
     * gap, and TalkBack hears the length alone.
     */
    @Test
    public void the_length_stands_after_the_app_separator() throws IOException
    {
        assertNull(AirCallsPage.lengthShown(null));
        assertEquals(AirForward.DOT + "0:42", AirCallsPage.lengthShown("0:42"));
        assertEquals("\u00b7", AirForward.DOT.trim());
        final String java = read(JAVA + "AirCallsPage.java");
        assertTrue(java.contains("length.setText(lengthShown(metaLength));"));
        assertTrue(java.contains("itemView.setContentDescription(AirCallHistory.spoken(chat.title, meta, metaLength,"));
        final String row = read(RES + "layout/air_calls_row.xml");
        final int at = row.indexOf("android:id=\"@+id/air_calls_row_length\"");
        assertTrue(at > 0);
        assertFalse("the separator's spaces are the gap", row.substring(at, row.indexOf("/>", at)).contains("layout_marginStart"));
    }

    @Test
    public void the_rows_take_the_kit_type() throws IOException
    {
        final String name = "TextAppearance.KQ.Air.BodyMedium";
        final String day = "TextAppearance.KQ.Air.LabelMedium";
        final String row = read(RES + "layout/air_calls_row.xml");
        assertTrue(row.contains("@style/" + name));
        assertTrue(row.contains("@style/TextAppearance.KQ.Caption"));
        assertTrue(row.contains("@dimen/kq_size_tile_phone"));
        assertTrue(read(RES + "layout/air_calls_day.xml").contains("@style/" + day));
        for (final String folder : new String[]{"values", "values-ar"})
        {
            final String type = read(RES + folder + "/air_type.xml");
            assertTrue(folder, type.contains("<style name=\"" + name + "\" parent=\"TextAppearance.KQ.Body\">"));
            assertTrue(folder, type.contains("<style name=\"" + day + "\" parent=\"TextAppearance.KQ.Label\">"));
        }
        assertTrue(read(RES + "values-ar/air_type.xml").contains("@font/ibm_plex_sans_arabic_medium"));
    }

    /**
     * KHANDAQ (main, 19.12.2026, the RTL audit; design/system/icons/catalog.json; iOS AirKitRedesignTests): right to
     * left the glyphs mirror as Material mirrors them: the direction of a call (this page), the speaker (the call, the
     * Sounds row) and log out (My profile) besides the kit's arrows and chevrons; the handset, play and pause, the
     * clock, the checks, the camera and the microphone stand.
     */
    @Test
    public void the_glyphs_of_a_direction_mirror_as_material_mirrors_them() throws IOException
    {
        for (final String name : new String[]{"kq_ic_phone_incoming", "kq_ic_phone_outgoing", "kq_ic_phone_missed",
                                              "kq_ic_volume", "kq_ic_volume_2", "kq_ic_volume_x", "air_call_ic_speaker",
                                              "kq_ic_log_out", "kq_ic_chevron_left", "kq_ic_reply"})
        {
            assertTrue(name, read(RES + "drawable/" + name + ".xml").contains("android:autoMirrored=\"true\""));
        }
        for (final String name : new String[]{"kq_ic_phone", "kq_ic_play", "kq_ic_pause", "kq_ic_clock", "kq_ic_check",
                                              "kq_ic_camera", "kq_ic_mic"})
        {
            assertFalse(name, read(RES + "drawable/" + name + ".xml").contains("autoMirrored=\"true\""));
        }
        // This page draws the direction of a call with them.
        final String page = read(JAVA + "AirCallsPage.java");
        assertTrue(page.contains("return R.drawable.kq_ic_phone_incoming;"));
        assertTrue(page.contains("return R.drawable.kq_ic_phone_outgoing;"));
    }
}

package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 queue): the In transit tray as the kit draws it: 12 from the edges at radius 16 on
 * transit-tray; a heading that is one 48 toggle in the colour of transit (the clock, the count, the reason, a chevron
 * up to open); entries with the time in transit, the text 15 in ink and a pencil of 48 whose glyph stands 12 from the
 * tray's edge, only where the entry can be edited; no clock on a row. At large text the reason goes under the count
 * and an entry puts its time and pencil above its text. What the tray does (the snapshot, the stagger, Cancel, the
 * spoken words) is unchanged and tested where it was. Read from the layouts and the sources, as the other audit tests.
 */
public class TrayLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CHAT = RES + "layout/activity_message_list.xml";
    private static final String ITEM = RES + "layout/air_tray_item.xml";
    private static final String STACKED = RES + "layout/air_tray_item_stacked.xml";

    @Test
    public void the_tray_stands_12_from_the_edges_at_radius_16_and_its_heading_is_one_48_toggle()
    {
        final Element root = PresenceInTitleTest.xml(CHAT).getDocumentElement();
        final Element tray = PresenceInTitleTest.byId(root, "air_tray");
        assertEquals("@dimen/kq_space_12", tray.getAttribute("android:layout_marginStart"));
        assertEquals("@dimen/kq_space_12", tray.getAttribute("android:layout_marginEnd"));
        assertEquals("@dimen/kq_space_12", tray.getAttribute("android:layout_marginBottom"));
        assertEquals("@drawable/air_bg_tray", tray.getAttribute("android:background"));
        assertEquals("@dimen/kq_space_2", tray.getAttribute("android:paddingTop"));
        assertEquals("@dimen/kq_space_2", tray.getAttribute("android:paddingBottom"));
        assertEquals("", tray.getAttribute("android:paddingStart"));
        final String ground = PresenceInTitleTest.read(RES + "drawable/air_bg_tray.xml");
        assertTrue(ground.contains("?attr/kqTransitTray"));
        assertTrue(ground.contains("@dimen/kq_radius_card_phone"));
        assertEquals(16f, BubbleTokens.dimension("kq_radius_card_phone"), 0f);

        final Element head = PresenceInTitleTest.byId(tray, "air_tray_head");
        assertEquals("@dimen/kq_size_target_android", head.getAttribute("android:minHeight"));
        assertEquals("@dimen/kq_space_12", head.getAttribute("android:paddingStart"));
        assertEquals("@dimen/kq_space_12", head.getAttribute("android:paddingEnd"));
        assertEquals("@dimen/kq_space_6", head.getAttribute("android:paddingTop"));
        assertEquals("@dimen/kq_space_6", head.getAttribute("android:paddingBottom"));
        assertEquals("@drawable/air_bg_row", head.getAttribute("android:background"));
        final Element clock = PresenceInTitleTest.byId(head, "air_tray_clock");
        assertEquals("@drawable/kq_ic_clock_3", clock.getAttribute("android:src"));
        assertEquals("@dimen/kq_size_icon_small", clock.getAttribute("android:layout_width"));
        final Element words = PresenceInTitleTest.byId(head, "air_tray_words");
        final Element count = PresenceInTitleTest.byId(words, "air_tray_title");
        assertEquals("@style/TextAppearance.KQ.Tray.Title", count.getAttribute("android:textAppearance"));
        final Element reason = PresenceInTitleTest.byId(words, "air_tray_detail");
        assertEquals("@style/TextAppearance.KQ.Caption", reason.getAttribute("android:textAppearance"));
        for (final Element transit : new Element[]{count, reason})
        {
            assertEquals("?attr/kqTransit", transit.getAttribute("android:textColor"));
            assertEquals("no", transit.getAttribute("android:importantForAccessibility"));
        }
        for (final Element glyph : new Element[]{clock, PresenceInTitleTest.byId(head, "air_tray_chevron")})
        {
            assertEquals("?attr/kqTransit", glyph.getAttribute("app:tint"));
        }
    }

    @Test
    public void the_heading_says_the_reason_folded_too_and_the_chevron_points_up_to_open()
    {
        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        final String apply = ChatPinsTest.bare(ChatPinsTest.body(panel, "private void applyTrayExpanded("));
        assertTrue(apply.contains("finalStringreason=trayExpanded?trayReasonOpen:trayReasonFolded;"));
        // The keyboard rule stays: the reason steps aside while the keyboard is up.
        assertTrue(apply.contains("finalbooleanreasonShown=!keyboardUp&&!reason.isEmpty();"));
        assertTrue(apply.contains("finalfloatrotation=trayExpanded?0f:180f;"));
        assertTrue(apply.contains("setDescription(trayHead,reasonShown?title+SpokenJoin.of(activity).sentences+reason"
                                  + ":title);"));
        // The clock stands in both states.
        assertFalse(panel.contains("trayClock"));
        // Folded the one sentence; open, the wake line too when the person has a push.
        final String reason = ChatPinsTest.bare(ChatPinsTest.body(panel, "private String trayReason("));
        assertTrue(reason.contains("open&&s.hasPush?R.string.air_tray_wait_push_format:R.string.air_tray_wait_format"));
    }

    @Test
    public void an_entry_has_its_time_in_transit_its_text_in_ink_and_a_pencil_only_where_it_can_be_edited()
    {
        for (final String layout : new String[]{ITEM, STACKED})
        {
            final Element row = PresenceInTitleTest.xml(layout).getDocumentElement();
            assertEquals(layout, "@drawable/air_bg_row", row.getAttribute("android:background"));
            assertEquals(layout, "@dimen/kq_space_12", row.getAttribute("android:paddingStart"));
            assertEquals(layout, "@dimen/kq_space_12", row.getAttribute("android:paddingEnd"));
            assertNull(layout, PresenceInTitleTest.byId(row, "air_tray_item_mark"));
            final Element time = PresenceInTitleTest.byId(row, "air_tray_item_time");
            assertEquals(layout, "@style/TextAppearance.KQ.Caption", time.getAttribute("android:textAppearance"));
            assertEquals(layout, "?attr/kqTransit", time.getAttribute("android:textColor"));
            assertEquals(layout, "@dimen/kq_size_time_column_phone", time.getAttribute("android:layout_width"));
            final Element text = PresenceInTitleTest.byId(row, "air_tray_item_text");
            assertEquals(layout, "@style/TextAppearance.KQ.Air.LabelRegular",
                         text.getAttribute("android:textAppearance"));
            assertEquals(layout, "?attr/kqInk", text.getAttribute("android:textColor"));
            assertEquals(layout, "2", text.getAttribute("android:maxLines"));
            assertNotNull(layout, PresenceInTitleTest.byId(row, "air_tray_item_picture"));

            final Element edit = PresenceInTitleTest.byId(row, "air_tray_item_edit");
            assertEquals(layout, "@dimen/kq_size_target_android", edit.getAttribute("android:layout_width"));
            assertEquals(layout, "@dimen/kq_size_target_android", edit.getAttribute("android:layout_height"));
            assertEquals(layout, "@string/air_tray_edit", edit.getAttribute("android:contentDescription"));
            assertEquals(layout, "@drawable/kq_ic_pencil", edit.getAttribute("android:src"));
            assertEquals(layout, "?attr/kqTransit", edit.getAttribute("app:tint"));
            assertEquals(layout, "gone", edit.getAttribute("android:visibility"));
            assertEquals(layout, "@dimen/air_tray_edit_outset", edit.getAttribute("android:layout_marginEnd"));
            assertEquals(layout, "@dimen/air_tray_edit_lead", edit.getAttribute("android:paddingStart"));
            assertEquals(layout, "@dimen/kq_space_12", edit.getAttribute("android:paddingEnd"));
        }
        // The pencil takes the row's end padding: its glyph of 16 stands 12 from the tray's edge in a target of 48.
        assertEquals(-BubbleTokens.dimension("kq_space_12"), BubbleTokens.dimension("air_tray_edit_outset"), 0f);
        assertEquals(BubbleTokens.dimension("kq_size_icon_small"),
                     BubbleTokens.dimension("kq_size_target_android") - BubbleTokens.dimension("air_tray_edit_lead")
                     - BubbleTokens.dimension("kq_space_12"), 0f);

        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        final String bind = ChatPinsTest.bare(ChatPinsTest.body(panel, "private void bindTrayRow("));
        assertTrue(bind.contains("row.findViewById(R.id.air_tray_item_edit).setVisibility(item.editable?View.VISIBLE:"
                                 + "View.GONE);"));
        assertFalse(bind.contains("setMarkIcon"));
        // The status of the entry is still said.
        assertTrue(bind.contains("AirTranscript.statusWord(activity,AirConversationModel.EntryStatus.TRANSIT)"));
        final String row = ChatPinsTest.bare(ChatPinsTest.body(panel, "private View newTrayRow("));
        assertTrue(row.contains("if(current!=null&&current.editable&&!trayDeparting){editTrayItem(current);}"));
        // The row's tap still offers Edit and Cancel.
        assertTrue(row.contains("row.setOnClickListener(v->showTrayActions(id));"));
    }

    @Test
    public void at_large_text_the_reason_goes_under_the_count_and_an_entry_takes_two_lines()
    {
        assertEquals(1.3f, AirChatPanel.TRAY_STACK_FONT_SCALE, 0f);
        final Element row = PresenceInTitleTest.xml(STACKED).getDocumentElement();
        assertEquals("vertical", row.getAttribute("android:orientation"));
        final Element top = (Element) row.getElementsByTagName("LinearLayout").item(0);
        assertNotNull(PresenceInTitleTest.byId(top, "air_tray_item_time"));
        assertNotNull(PresenceInTitleTest.byId(top, "air_tray_item_edit"));
        assertNull(PresenceInTitleTest.byId(top, "air_tray_item_text"));
        assertEquals("@dimen/kq_size_target_android", top.getAttribute("android:minHeight"));

        final String panel = ChatPinsTest.read(JAVA + "AirChatPanel.java");
        final String stacked = ChatPinsTest.bare(ChatPinsTest.body(panel, "if (trayStacked())"));
        assertTrue(stacked.contains("words.setOrientation(LinearLayout.VERTICAL);"));
        assertTrue(stacked.contains("trayItems.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);"));
        assertTrue(panel.contains("inflate(trayStacked() ? R.layout.air_tray_item_stacked"));
        assertTrue(PresenceInTitleTest.read(RES + "drawable/air_tray_rule.xml").contains("@dimen/kq_stroke_hairline"));
    }
}

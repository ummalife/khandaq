package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (owner, 28.11.2026): the conversation, with one person and in a group, without the time column and
 * without the "sender not verified" line. KHANDAQ (01.12.2026, #102): a message is a bubble (AirBubbleLayout) in a row
 * that stands it at its side (AirBubbleRow; their geometry: AirBubbleLayoutTest, AirBubbleRowTest), and its meta
 * (edited, the time, our mark) is at the end edge of its bottom, placed by AirEntryMetaLayout (AirEntryMetaLayoutTest).
 * The layouts and the wiring are read from the resources and the sources, as the other audit tests do: the app's views
 * cannot be inflated in a JVM test here.
 */
public class AirTranscriptCompactTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String META_LAYOUT = "com.zoffcc.applications.trifa.AirEntryMetaLayout";
    private static final String ENTRY_TEXT = "com.zoffcc.applications.trifa.AirEntryTextView";
    private static final String BUBBLE = "com.zoffcc.applications.trifa.AirBubbleLayout";
    private static final String ROW = "com.zoffcc.applications.trifa.AirBubbleRow";
    private static final String[] FILE_LAYOUTS = {"message_list_ft_incoming.xml", "message_list_ft_incoming_compact.xml",
                                                  "message_list_ft_outgoing.xml", "message_list_ft_outgoing_compact.xml",
                                                  "message_group_list_ft_incoming.xml",
                                                  "message_group_list_ft_incoming_compact.xml"};
    private static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    // ---- no time column ----

    @Test
    public void no_entry_has_a_time_column_or_a_mark_column()
    {
        for (final String name : rows())
        {
            final String source = read(RES + "layout/" + name);
            assertFalse(name, source.contains("kq_size_time_column_phone"));
            final Document layout = xml(RES + "layout/" + name);
            final Element container = byId(layout, "@+id/layout_message_container");
            // The row is the tile's column, when a group has one, and the content: no time before, no mark after.
            for (final Element child : children(container))
            {
                final String id = child.getAttribute("android:id");
                assertFalse(name + ": " + id, "@+id/date_time".equals(id) || "@+id/m_icon".equals(id));
            }
            // The time and the mark are the meta of the content, in the layout that places it.
            final Element time = byId(layout, "@+id/date_time");
            final Element mark = byId(layout, "@+id/m_icon");
            assertEquals(name, META_LAYOUT, ((Element) time.getParentNode()).getTagName());
            assertEquals(name, META_LAYOUT, ((Element) mark.getParentNode()).getTagName());
            assertEquals(name, "wrap_content", time.getAttribute("android:layout_width"));
            // The caption type and tabular figures, as the column had them, in the meta colour of its bubble.
            assertEquals(name, "@style/TextAppearance.KQ.Caption", time.getAttribute("android:textAppearance"));
            assertEquals(name, "?attr/kqBubbleOtherMeta", time.getAttribute("android:textColor"));
            assertEquals(name, "tnum", time.getAttribute("android:fontFeatureSettings"));
            // A mark is gone until our own entry has one: no column waits for it.
            assertEquals(name, "gone", mark.getAttribute("android:visibility"));
            assertEquals(name, "@dimen/kq_size_mark", mark.getAttribute("android:layout_width"));
        }
    }

    @Test
    public void every_row_is_a_bubble_at_its_side_and_the_bubble_holds_what_the_contract_puts_in_it()
    {
        for (final String name : rows())
        {
            final Document layout = xml(RES + "layout/" + name);
            final Element container = byId(layout, "@+id/layout_message_container");
            assertEquals(name, ROW, container.getTagName());
            // The row and the bubble place their own: no padding, no background, no weight.
            assertEquals(name, "", container.getAttribute("android:paddingStart"));
            assertEquals(name, "", container.getAttribute("android:background"));
            final Element bubble = only(layout, BUBBLE);
            assertEquals(name, "wrap_content", bubble.getAttribute("android:layout_width"));
            assertEquals(name, "", bubble.getAttribute("android:padding"));
            assertEquals(name, "", bubble.getAttribute("android:background"));
            // The name first, then the quote; the frame of the meta after them; the reactions are no part of it.
            final String source = read(RES + "layout/" + name);
            final int from = source.indexOf("<" + BUBBLE);
            final int to = source.indexOf("</" + BUBBLE);
            final String inside = source.substring(from, to);
            final int author = inside.indexOf(name.equals("air_entry_text.xml") ? "@+id/air_entry_author"
                                                                                : "@+id/air_file_author");
            assertTrue(name, author > 0);
            assertTrue(name, author < inside.indexOf("@layout/chat_message_reply_quote"));
            assertTrue(name, inside.indexOf("@layout/chat_message_reply_quote") < inside.indexOf("<" + META_LAYOUT));
            assertFalse(name, inside.contains("@layout/chat_reactions_row"));
            assertTrue(name, source.indexOf("@layout/chat_reactions_row") > to);
        }
        // A text has a note and a forwarded line between them, in this order.
        final String entry = read(RES + "layout/air_entry_text.xml");
        assertTrue(entry.indexOf("@+id/air_entry_author") < entry.indexOf("@+id/air_entry_note"));
        assertTrue(entry.indexOf("@+id/air_entry_note") < entry.indexOf("@+id/air_entry_forward"));
        assertTrue(entry.indexOf("@+id/air_entry_forward") < entry.indexOf("@layout/chat_message_reply_quote"));
        // Its name takes two lines at most, as a file's does.
        assertEquals("2", byId(xml(RES + "layout/air_entry_text.xml"), "@+id/air_entry_author")
                .getAttribute("android:maxLines"));
        assertEquals("2", byId(xml(RES + "layout/" + FILE_LAYOUTS[4]), "@+id/air_file_author")
                .getAttribute("android:maxLines"));
        assertEquals(2, AirTranscript.AUTHOR_MAX_LINES);
    }

    @Test
    public void the_text_and_its_meta_share_one_layout_and_edited_joins_the_meta()
    {
        final Document entry = xml(RES + "layout/air_entry_text.xml");
        final Element frame = byId(entry, "@+id/air_entry_frame");
        assertEquals(META_LAYOUT, frame.getTagName());
        assertEquals("wrap_content", frame.getAttribute("android:layout_width"));
        final List<Element> kids = children(frame);
        assertEquals(5, kids.size());
        assertEquals("@+id/m_text", kids.get(0).getAttribute("android:id"));
        assertEquals("@+id/air_entry_edited", kids.get(1).getAttribute("android:id"));
        assertEquals("@+id/date_time", kids.get(2).getAttribute("android:id"));
        assertEquals("@+id/m_icon", kids.get(3).getAttribute("android:id"));
        // Read more and Retry are inside the bubble, under the text; the meta may share their line.
        assertEquals("@+id/air_entry_meta", kids.get(4).getAttribute("android:id"));
        final List<Element> meta = children(kids.get(4));
        assertEquals(2, meta.size());
        assertEquals("@+id/air_entry_more", meta.get(0).getAttribute("android:id"));
        assertEquals("@+id/air_entry_retry", meta.get(1).getAttribute("android:id"));
        // 8 between the two and none after the last, so the meta may come 8 after it.
        assertEquals("middle", kids.get(4).getAttribute("android:showDividers"));
        assertEquals("@drawable/air_gap_8", kids.get(4).getAttribute("android:divider"));
        assertEquals("", meta.get(0).getAttribute("android:layout_marginEnd"));
        // The frame is the bottom of the bubble.
        final Element block = (Element) frame.getParentNode();
        assertEquals("@+id/text_block_group", block.getAttribute("android:id"));
        assertEquals(BUBBLE, block.getTagName());
        final List<Element> blockKids = children(block);
        assertEquals(frame, blockKids.get(blockKids.size() - 1));
        // The edited word in the caption type and the meta colour, beside the time.
        final Element edited = kids.get(1);
        assertEquals("@style/TextAppearance.KQ.Caption", edited.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqBubbleOtherMeta", edited.getAttribute("android:textColor"));
        assertEquals("gone", edited.getAttribute("android:visibility"));

        // The bubble and its reactions are as wide as they need, one under the other.
        final Element body = byId(entry, "@+id/air_entry_body");
        assertEquals("", body.getAttribute("android:layout_marginStart"));
        assertEquals("", body.getAttribute("android:layout_marginEnd"));
        assertEquals("wrap_content", body.getAttribute("android:layout_width"));
        assertEquals("vertical", body.getAttribute("android:orientation"));
        final List<Element> bodyKids = children(body);
        assertEquals(2, bodyKids.size());
        assertEquals(block, bodyKids.get(0));
        assertEquals("@layout/chat_reactions_row", bodyKids.get(1).getAttribute("layout"));
    }

    @Test
    public void a_paragraph_aligns_by_its_own_direction()
    {
        // So a right-to-left paragraph in a left-to-right screen ends at the trailing edge and its meta goes under it.
        // The view gives a paragraph of figures without a letter the left-to-right direction in every screen
        // (AirTextDirection; its geometry: AirEntryMetaLayoutTest).
        final Element text = byId(xml(RES + "layout/air_entry_text.xml"), "@+id/m_text");
        assertEquals("textStart", text.getAttribute("android:textAlignment"));
        assertEquals(ENTRY_TEXT, text.getTagName());
        for (final String name : FILE_LAYOUTS)
        {
            final Element caption = byId(xml(RES + "layout/" + name), "@+id/ft_caption_text");
            assertEquals(name, "textStart", caption.getAttribute("android:textAlignment"));
            assertEquals(name, ENTRY_TEXT, caption.getTagName());
        }
    }

    @Test
    public void a_file_entry_has_its_content_and_meta_in_one_layout_and_a_caption_takes_the_meta()
    {
        for (final String name : FILE_LAYOUTS)
        {
            final Document layout = xml(RES + "layout/" + name);
            final Element frame = byId(layout, "@+id/air_file_frame");
            assertEquals(name, META_LAYOUT, frame.getTagName());
            final List<Element> kids = children(frame);
            assertEquals(name, 5, kids.size());
            assertEquals(name, "@+id/ft_preview_container", kids.get(0).getAttribute("android:id"));
            // KHANDAQ (task 24): "edited" before the time, for an edited caption (CaptionEditTest).
            assertEquals(name, "@+id/air_entry_edited", kids.get(1).getAttribute("android:id"));
            assertEquals(name, "@+id/date_time", kids.get(2).getAttribute("android:id"));
            assertEquals(name, "@+id/m_icon", kids.get(3).getAttribute("android:id"));
            // The length of a video, over its picture on the plate of the meta.
            final Element length = kids.get(4);
            assertEquals(name, "@id/air_media_length", length.getAttribute("android:id"));
            assertEquals(name, "@drawable/air_bg_media_plate", length.getAttribute("android:background"));
            assertEquals(name, "?attr/kqFixedWhite", length.getAttribute("android:textColor"));
            assertEquals(name, "gone", length.getAttribute("android:visibility"));
            // The kit's filled play before the time, 4 from it, in fixed white; the plate reads left to right.
            assertEquals(name, "@drawable/air_media_length_play", length.getAttribute("android:drawableStart"));
            assertEquals(name, "@dimen/kq_space_4", length.getAttribute("android:drawablePadding"));
            assertEquals(name, "?attr/kqFixedWhite", length.getAttribute("android:drawableTint"));
            assertEquals(name, "ltr", length.getAttribute("android:layoutDirection"));
            // The caption is the last view of the content, the line the meta may follow. KHANDAQ (GRP-37,
            // docs/LARGE-FILES.md section 11.4, Not sent): in a file of ours, the mark of a caption that did not go
            // with its file under it, gone until it shows, whose line the meta follows then.
            final List<Element> content = children(kids.get(0));
            final boolean ours = name.startsWith("message_list_ft_outgoing");
            assertEquals(name, "@+id/ft_caption_text",
                         content.get(content.size() - (ours ? 2 : 1)).getAttribute("android:id"));
            if (ours)
            {
                final Element notSent = content.get(content.size() - 1);
                assertEquals(name, "TextView", notSent.getTagName());
                assertEquals(name, "@+id/air_caption_not_sent", notSent.getAttribute("android:id"));
                assertEquals(name, "gone", notSent.getAttribute("android:visibility"));
                assertEquals(name, "@string/air_delivery_failed", notSent.getAttribute("android:text"));
                assertEquals(name, "@drawable/air_caption_not_sent_mark",
                             notSent.getAttribute("android:drawableStart"));
                assertEquals(name, "?attr/kqDanger", notSent.getAttribute("android:drawableTint"));
                assertEquals(name, "?attr/kqDanger", notSent.getAttribute("android:textColor"));
                assertEquals(name, "textStart", notSent.getAttribute("android:textAlignment"));
                // TalkBack says it with the words of the caption, in the sentence of the entry.
                assertEquals(name, "no", notSent.getAttribute("android:importantForAccessibility"));
            }
            // The reactions stay under the content.
            assertTrue(name, read(RES + "layout/" + name).indexOf("air_file_frame")
                             < read(RES + "layout/" + name).indexOf("@layout/chat_reactions_row"));
        }
        // The glyph is as tall as the time beside it, and grows with the text.
        final String glyph = read(RES + "drawable/air_media_length_play.xml");
        assertTrue(glyph.contains("android:width=\"@dimen/kq_text_time\""));
        assertTrue(glyph.contains("android:height=\"@dimen/kq_text_time\""));
        assertTrue(glyph.contains("android:drawable=\"@drawable/kq_ic_play_filled\""));
        // The mark of a caption that did not go is the mark of a message that did not go, as tall as the time too.
        final String notSent = read(RES + "drawable/air_caption_not_sent_mark.xml");
        assertTrue(notSent.contains("android:width=\"@dimen/kq_text_time\""));
        assertTrue(notSent.contains("android:height=\"@dimen/kq_text_time\""));
        assertTrue(notSent.contains("android:drawable=\"@drawable/kq_ic_alert\""));
        final String file = bare(code(JAVA + "AirFileEntry.java"));
        assertTrue(file.contains(bare("v.frame.setTailText(v.caption);")));
        // Redesign v2: a file with nothing else names its size line for the meta to end.
        assertTrue(file.contains(bare("v.frame.setMetaAnchor(!pictured && !visible(v.player) && !visible(v.caption)"
                                      + " && visible(v.row) ? v.size : null);")));
        // Its words go on through setAnchorWords, which lays the meta out again when they change (0.2.115 pass).
        assertTrue(file.contains(bare("AirEntryMetaLayout.setAnchorWords(v.size, e.total > 0")));
        assertFalse(file.contains(bare("v.size.setText(")));
        assertTrue(file.contains(bare("frame = root.findViewById(R.id.air_file_frame);")));
        // A picture with neither a caption nor a state under it has the meta over it, on the plate of the media.
        assertTrue(file.contains(bare("final boolean pictured = album || visible(v.preview);")));
        assertTrue(file.contains(bare("final boolean over = pictured && !visible(v.caption) && !visible(v.row);")));
        assertTrue(file.contains(bare("v.frame.setPlace(over ? AirEntryMetaLayout.Place.OVER"
                                      + " : AirEntryMetaLayout.Place.BY_BODY, false);")));
        assertTrue(file.contains(bare("v.frame.setPlateColor(over ? AirUi.color(context, R.color.kq_media_shade)"
                                      + " : Color.TRANSPARENT);")));
        assertTrue(file.contains(bare("v.time.setTextColor(AirUi.color(context, over ? R.color.kq_fixed_white"
                                      + " : fill.meta));")));
        assertTrue(file.contains(bare("AirTranscript.setMarkIconOverPicture(v.mark, status);")));
        assertFalse(file.contains("timeColumnWidth"));
        assertFalse(file.contains("firstLine("));
    }

    @Test
    public void the_day_and_the_unread_mark_are_the_kits_words_and_the_floating_day_keeps_the_service_plate()
    {
        // KHANDAQ (redesign v2, C03 chat): the kit's day, 12 medium in ink-2 with no plate; the unread mark the same.
        for (final String name : rows())
        {
            final Document layout = xml(RES + "layout/" + name);
            final Element row = byId(layout, "@+id/message_text_date");
            assertEquals(name, "center_horizontal", row.getAttribute("android:gravity"));
            assertEquals(name, "@dimen/kq_space_8", row.getAttribute("android:paddingTop"));
            final Element day = byId(layout, "@+id/message_text_date_string");
            words(name, day);
            assertEquals(name, "?attr/kqInk2", day.getAttribute("android:textColor"));
            assertEquals(name, "wrap_content", day.getAttribute("android:layout_width"));
            // TalkBack still goes from day to day.
            assertEquals(name, "true", day.getAttribute("android:accessibilityHeading"));
        }
        final Element unread = xml(RES + "layout/air_unread_mark.xml").getDocumentElement();
        words("air_unread_mark.xml", unread);
        assertEquals("?attr/kqInk2", unread.getAttribute("android:textColor"));
        for (final String name : new String[]{"message_list_layout.xml", "group_message_list_layout.xml"})
        {
            final Element floating = byId(xml(RES + "layout/" + name), "@+id/scroll_date_header");
            plate(name, floating);
            assertEquals(name, "@style/TextAppearance.KQ.Air.TimeMedium",
                         floating.getAttribute("android:textAppearance"));
        }
        final String helper = code(JAVA + "ChatDateSeparatorHelper.java");
        final String theme = bare(body(helper, "static void applyTheme("));
        assertTrue(theme.contains(bare("R.color.kq_ink_2")));
        assertTrue(theme.contains(bare("R.drawable.air_bg_service_plate")));
        final String day = bare(body(helper, "static void applyDayTheme("));
        assertTrue(day.contains(bare("R.color.kq_ink_2")));
        assertTrue(day.contains(bare("label.setBackground(null);")));
        assertTrue(bare(body(helper, "static void bindInlineDateHeader(")).contains(bare("applyDayTheme(dateLabel);")));
        assertTrue(bare(code(JAVA + "AirFileEntry.java")).contains(
                bare("ChatDateSeparatorHelper.applyDayTheme(v.dayLabel);")));
        // The role: the time size at the medium weight, in both faces.
        for (final String values : new String[]{"values", "values-ar"})
        {
            final String type = read(RES + values + "/air_type.xml");
            final int at = type.indexOf(
                    "<style name=\"TextAppearance.KQ.Air.TimeMedium\" parent=\"TextAppearance.KQ.Time\">");
            assertTrue(values, at >= 0);
            assertTrue(values, type.substring(at, type.indexOf("</style>", at)).contains("_medium</item>"));
        }
        // The plate: the service colour, the radius of a bubble.
        final String plate = read(RES + "drawable/air_bg_service_plate.xml");
        assertTrue(plate.contains("?attr/kqServicePlate"));
        assertTrue(plate.contains("@dimen/kq_radius_bubble"));
        // Nothing stands at the old 16 margin any more, nor after a time column.
        assertFalse(read(RES + "values/air_dimens.xml").contains("air_entry_text_start"));
        assertFalse(bare(body(code(JAVA + "AirTranscript.java"), "private static void bindTime(")).contains(
                "timeColumnWidth"));
    }

    /** The kit's words of a day: no plate, 4 over them and 2 under them (the row and the run give the rest). */
    private static void words(final String name, final Element words)
    {
        assertEquals(name, "", words.getAttribute("android:background"));
        assertEquals(name, "", words.getAttribute("android:paddingStart"));
        assertEquals(name, "", words.getAttribute("android:paddingEnd"));
        assertEquals(name, "@dimen/kq_space_4", words.getAttribute("android:paddingTop"));
        assertEquals(name, "@dimen/kq_space_2", words.getAttribute("android:paddingBottom"));
        assertEquals(name, "@style/TextAppearance.KQ.Air.TimeMedium", words.getAttribute("android:textAppearance"));
        assertEquals(name, "center", words.getAttribute("android:gravity"));
    }

    /** Words on the service plate: 10 at their sides, 4 over and under them. */
    private static void plate(final String name, final Element words)
    {
        assertEquals(name, "@drawable/air_bg_service_plate", words.getAttribute("android:background"));
        assertEquals(name, "@dimen/kq_space_10", words.getAttribute("android:paddingStart"));
        assertEquals(name, "@dimen/kq_space_10", words.getAttribute("android:paddingEnd"));
        assertEquals(name, "@dimen/kq_space_4", words.getAttribute("android:paddingTop"));
        assertEquals(name, "@dimen/kq_space_4", words.getAttribute("android:paddingBottom"));
    }

    @Test
    public void the_in_transit_tray_keeps_its_time_column()
    {
        // Out of scope of the change: the tray above the field keeps its own layout.
        assertTrue(read(RES + "layout/air_tray_item.xml").contains("@dimen/kq_size_time_column_phone"));
        assertTrue(read(JAVA + "AirChatPanel.java").contains("AirTranscript.timeColumnWidth(time)"));
        assertEquals("38dp", dimen(RES + "values/kq_dimens.xml", "kq_size_time_column_phone"));
    }

    @Test
    public void a_mark_without_a_status_is_gone_not_kept_as_a_column()
    {
        final String show = bare(body(code(JAVA + "AirTranscript.java"), "private static void showMark("));
        assertTrue(show.contains(bare("mark.setVisibility(View.GONE); return;")));
        assertFalse(show.contains("View.INVISIBLE"));
        final String stand = bare(body(code(JAVA + "AirFileEntry.java"), "private static void stand("));
        assertTrue(stand.contains(bare("if (status == AirConversationModel.EntryStatus.NONE) {"
                                       + " v.mark.setVisibility(View.GONE); }")));
    }

    @Test
    public void the_edited_word_is_in_the_meta_and_still_spoken()
    {
        final String transcript = code(JAVA + "AirTranscript.java");
        final String state = bare(body(transcript, "private static void bindState("));
        assertTrue(state.contains(bare("views.meta.setVisibility(failed || showsMore(views) ? View.VISIBLE : View.GONE);")));
        final String group = bare(body(transcript, "static void bindGroupText("));
        assertTrue(group.contains(bare("views.meta.setVisibility(showsMore(views) ? View.VISIBLE : View.GONE);")));
        assertTrue(bare(body(transcript, "static void bindText(")).contains(
                bare("views.edited.setVisibility(m.edited ? View.VISIBLE : View.GONE);")));
        // A call row is a body that is not a text; a group entry is always a text.
        assertTrue(bare(body(transcript, "static void bindText(")).contains(bare("views.frame.setTextBody(!callNote);")));
        assertTrue(group.contains(bare("views.frame.setTextBody(true);")));
        // What is spoken stays: author, time, quote, text, edited, status.
        assertTrue(bare(body(transcript, "static String spoken(")).contains(
                bare("append(sentence, context.getString(R.string.message_edited_marker), join);")));
    }

    // ---- no "sender not verified" ----

    @Test
    public void a_synced_unsigned_group_row_has_no_unverified_line_and_the_members_own_tile()
    {
        final GroupMessage row = new GroupMessage();
        row.direction = 0;
        row.was_synced = true;
        row.tox_group_peer_pubkey = "DFE8032B0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF012379E5";
        row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        // The row is still what the audit calls unverified, and still never notifies (the rule is kept)...
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_mark_unverified_sender(false, row, false));
        // ...but it is drawn as the member's other entries: their tile, their name, a tap that opens them.
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_show_plain_author_tile(row, true));
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));

        // No line for it in the entry, and no field to carry one.
        assertFalse(read(RES + "layout/air_entry_text.xml").contains("air_entry_unverified"));
        try
        {
            AirTranscript.GroupEntry.class.getDeclaredField("senderUnverified");
            fail("GroupEntry still carries senderUnverified");
        }
        catch (NoSuchFieldException expected)
        {
            // gone
        }
        final String transcript = code(JAVA + "AirTranscript.java");
        assertFalse(transcript.contains("group_msg_sender_unverified"));
        assertFalse(transcript.contains("unverified"));
        // Nor in what TalkBack says for it: the sentence of a group entry names the private note and a mention only.
        final String state = bare(body(transcript, "private static void bindGroupState("));
        assertTrue(state.contains(bare("append(spokenText, entry.privateNote, SpokenJoin.of(context));")));
        assertTrue(state.contains(bare("append(spokenText, context.getString(R.string.air_group_mentions_you), "
                                       + "SpokenJoin.of(context));")));
    }

    @Test
    public void the_strings_stay_in_every_language()
    {
        // Other code (the old bubble's marker) and KQ-03 still use them; removing them would churn four languages.
        for (final String folder : LANGUAGES)
        {
            final String strings = read(RES + folder + "/strings.xml");
            assertTrue(folder, strings.contains("<string name=\"group_msg_sender_unverified\">"));
            assertTrue(folder, read(RES + folder + "/strings_air.xml").contains(
                    "<string name=\"air_group_author_unconfirmed\">"));
        }
        // KQ-03 keeps its plain tile; since GRP-29 its line says whom it claims and who relayed it, "Author not
        // confirmed" with neither (GroupRelayedRowLineTest).
        final String entry = bare(body(code(JAVA + "GroupMessageListHolder_text_incoming_not_read.java"),
                                       "private void bindEntry("));
        assertTrue(entry.contains(bare("entry.author = relayed.line;")));
        assertTrue(bare(code(JAVA + "GroupRelayedRowLine.java")).contains(
                bare("context.getString(R.string.air_group_author_unconfirmed),")));
    }

    // ---- helpers ----

    /** The layouts of the rows of both conversations. */
    private static List<String> rows()
    {
        final List<String> layouts = new ArrayList<>();
        layouts.add("air_entry_text.xml");
        for (final String file : FILE_LAYOUTS)
        {
            layouts.add(file);
        }
        return layouts;
    }

    private static Element only(final Document layout, final String tag)
    {
        final NodeList nodes = layout.getElementsByTagName(tag);
        assertEquals(tag, 1, nodes.getLength());
        return (Element) nodes.item(0);
    }

    private static List<Element> children(final Element parent)
    {
        final List<Element> found = new ArrayList<>();
        final NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE)
            {
                found.add((Element) nodes.item(i));
            }
        }
        return found;
    }

    private static Element byId(final Document layout, final String id)
    {
        final NodeList nodes = layout.getElementsByTagName("*");
        Element found = null;
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final Element element = (Element) nodes.item(i);
            if (id.equals(element.getAttribute("android:id")))
            {
                assertTrue("one view " + id, found == null);
                found = element;
            }
        }
        assertNotNull(id, found);
        return found;
    }

    private static String dimen(final String file, final String name)
    {
        final NodeList nodes = xml(file).getElementsByTagName("dimen");
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final Element dimen = (Element) nodes.item(i);
            if (name.equals(dimen.getAttribute("name")))
            {
                return dimen.getTextContent().trim();
            }
        }
        throw new AssertionError(name + " not found in " + file);
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(name));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError(head + " has no end");
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static Document xml(final String name)
    {
        try
        {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(name));
        }
        catch (Exception e)
        {
            throw new AssertionError("cannot read " + name, e);
        }
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(file(name).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (IOException e)
        {
            throw new AssertionError(name, e);
        }
    }

    private static File file(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return f;
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}

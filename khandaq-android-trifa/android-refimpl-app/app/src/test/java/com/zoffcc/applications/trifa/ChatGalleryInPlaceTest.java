package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Khandaq Testers 9617, inbox #233; docs/CHAT-GALLERY.md version 2, section 6 items 1 and 5; iOS
 * dsg/ios-gallery-fix): the viewer opened from the gallery pages through every photo and video that is here, in the
 * gallery's order, an album's item numbered among the album's items that are here; a tap on an item not here does what
 * its entry offers where it stands, and only Show in chat goes to the message.
 */
public class ChatGalleryInPlaceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** An item of the test: its name, whether it is a page, and its album (null alone). */
    private static final class It
    {
        final String name;
        final boolean here;
        final Object album;

        It(final String name, final boolean here, final Object album)
        {
            this.name = name;
            this.here = here;
            this.album = album;
        }
    }

    private static ChatGallery.Section<It> day(final int day, final It... items)
    {
        final ChatGallery.Section<It> section = new ChatGallery.Section<>(day, AirConversationModel.DayKind.SAME_YEAR,
                                                                          0L);
        section.items.addAll(Arrays.asList(items));
        return section;
    }

    @Test
    public void the_viewer_pages_through_the_photos_and_videos_here_in_the_gallery_s_order()
    {
        final Object album = new Object();
        final Object other = new Object();
        final It a = new It("a", true, null);
        final It b1 = new It("b1", true, album);
        final It b2 = new It("b2", false, album);
        final It b3 = new It("b3", true, album);
        final It c = new It("c", true, null);
        final It d = new It("d", false, null);
        final It e = new It("e", true, other);
        final It f = new It("f", true, null);
        final List<ChatGallery.Section<It>> sections = new ArrayList<>();
        // The newest day first, as the gallery shows them.
        sections.add(day(20261219, a, b1, b2, b3, c));
        sections.add(day(20261218, d, e, f));

        final List<ChatGallery.Page<It>> pages = ChatGallery.viewerPages(sections, it -> it.here, it -> it.album);

        final StringBuilder order = new StringBuilder();
        for (final ChatGallery.Page<It> page : pages)
        {
            order.append(page.item.name).append(':').append(page.place).append('/').append(page.count).append(' ');
        }
        // An item not here is no page; an album's items say their place among those here ("1 of 2", "2 of 2"), an
        // album of one item here "1 of 1", an item alone none.
        assertEquals("a:0/0 b1:1/2 b3:2/2 c:0/0 e:1/1 f:0/0 ", order.toString());
        assertTrue(ChatGallery.viewerPages(new ArrayList<ChatGallery.Section<It>>(), it -> true, it -> null).isEmpty());
    }

    @Test
    public void a_tap_on_an_item_not_here_does_what_its_entry_offers()
    {
        assertNull(ChatGallery.inPlace(ChatGallery.State.HERE));
        assertSame(ChatGallery.InPlace.DOWNLOAD, ChatGallery.inPlace(ChatGallery.State.WAITING));
        assertSame(ChatGallery.InPlace.DOWNLOAD, ChatGallery.inPlace(ChatGallery.State.STOPPED));
        assertSame(ChatGallery.InPlace.SHOW, ChatGallery.inPlace(ChatGallery.State.UNSHOWN));
        assertSame(ChatGallery.InPlace.WAIT, ChatGallery.inPlace(ChatGallery.State.COMING));
        assertSame(ChatGallery.InPlace.WAIT, ChatGallery.inPlace(ChatGallery.State.PREPARING));
    }

    /** The screen: what a tap does, the download and its words, the item coming at once, and the viewer's pages. */
    @Test
    public void the_gallery_downloads_where_it_stands_and_pages_its_viewer()
    {
        final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatMediaGalleryActivity.java"));
        final String tap = ChatPinsTest.body(screen, "privatevoidtap(finalChatGalleryRead.Itemitem)");
        assertTrue(tap, tap.contains("caseVIEW:view(item);break;"));
        assertTrue(tap.contains("finalChatGallery.InPlaceaction=ChatGallery.inPlace(item.state);"));
        assertTrue("only a circle goes to its message", tap.contains("if(action==null){toMessage(item);}"
                                                                     + "else{inPlace(action,item);}"));
        assertFalse("the album alone no more", tap.contains("MediaAlbumViewer.open("));
        final String view = ChatPinsTest.body(screen, "privatevoidview(finalChatGalleryRead.Itemitem)");
        assertTrue(view, view.contains("shown.tabs.get(ChatGallery.Tab.MEDIA.ordinal())"));
        assertTrue(view.contains("ChatGallery.viewerPages(media,ChatMediaGalleryActivity::viewable,each->each.album)"));
        assertTrue(view.contains("MediaAlbumViewer.pages(this,rows,places,captions,at);"));
        final String download = ChatPinsTest.body(screen, "privatevoiddownload(finalChatGalleryRead.Itemitem)");
        assertTrue(download, download.indexOf("noRoomWords(item)") < download.indexOf("onRetry()"));
        assertTrue("a member's file only while its sender is online",
                   download.indexOf("HelperGroup.is_group_message_sender_online(g)")
                   < download.indexOf("ChatTransferProgressHelper.groupCallbacks(this,g,false).onRetry();"));
        assertTrue(download.contains("sayOver(senderOfflineWords(this,g));"));
        // KHANDAQ (GRP-29, rule 5): those words are the note of its entry, by "its sender" for a row of the history
        // whose author nobody confirmed (GroupRelayedHistoryTest).
        assertTrue(ChatPinsTest.body(screen, "staticStringsenderOfflineWords(finalContextcontext,finalGroupMessageg)")
                               .contains("LargeFileRules.StoppedNote.SENDER_OFFLINE"));
        assertTrue(download.contains("HelperFiletransfer.accept_incoming_filetransfer_by_person(m)"));
        assertTrue(download.contains("ChatTransferProgressHelper.directCallbacks(this,list,m,false).onRetry();"));
        assertTrue(download.contains("sayOver(getString(R.string.air_file_waits_connection));"));
        assertTrue(download.contains("comingNow.put(item.id,item.coming());draw();pace.changed();"));
        assertTrue(ChatPinsTest.body(screen, "privateStringnoRoomWords(finalChatGalleryRead.Itemitem)")
                               .contains("getString(R.string.air_file_no_space_format)"));
        // The coming copies stand until the next read, which draws what it found.
        final String take = ChatPinsTest.body(screen, "privatevoidtake(@NullablefinalChatGalleryRead.Resultresult)");
        assertTrue(take.contains("||!comingNow.isEmpty();progressOf.clear();comingNow.clear();"));
    }

    /**
     * The words said in place for a member who is offline, in Russian without a gendered pronoun in brackets (main,
     * 19.12.2026: the pronoun with its bracketed ending read badly as a toast): the sender, named once, then the word
     * for the sender.
     */
    @Test
    public void the_russian_words_of_a_sender_offline_name_no_gender()
    {
        final String ru = ChatPinsTest.read("src/main/res/values-ru/strings_air_files.xml");
        final int at = ru.indexOf("<string name=\"air_file_stopped_sender_offline_format\">");
        assertTrue(at >= 0);
        final String line = ru.substring(at, ru.indexOf("</string>", at));
        assertTrue(line, line.endsWith(">%1$s не в сети. Скачайте снова, когда отправитель вернётся в сеть."));
        assertFalse(line.contains("(а)"));
    }
}

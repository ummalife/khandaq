package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/MESSAGE-MENU.md version 3; W1): Save to phone in the menu of a photo or a video that is here, right
 * after Save to Saved Messages, now that the bubble of a picture carries no Save of its own; asked first as the Save
 * of a file is, then into the gallery as Save all puts the items of an album (MediaAlbumActions.saveOne). The cases
 * are the vectors' (MessageMenuVectorsTest); this pins the wiring.
 */
public class SaveToPhoneMenuTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_picture_here_offers_it_after_save_to_saved_messages_an_album_never()
    {
        final AirMessageMenu.Facts facts = new AirMessageMenu.Facts();
        facts.canReply = true;
        facts.canPin = true;
        facts.fileHere = true;
        facts.pictureHere = true;
        final List<AirMessageMenu.Item> items = AirMessageMenu.items(facts);
        assertEquals(items.indexOf(AirMessageMenu.Item.SAVE_TO_SAVED) + 1,
                     items.indexOf(AirMessageMenu.Item.SAVE_TO_PHONE));
        facts.album = true;
        facts.albumHere = true;
        assertFalse(AirMessageMenu.items(facts).contains(AirMessageMenu.Item.SAVE_TO_PHONE));
        facts.album = false;
        facts.pictureHere = false;
        assertFalse(AirMessageMenu.items(facts).contains(AirMessageMenu.Item.SAVE_TO_PHONE));
        assertTrue(AirMessagePopup.isPicture("image/jpeg"));
        assertTrue(AirMessagePopup.isPicture("video/mp4"));
        assertFalse(AirMessagePopup.isPicture("audio/mpeg"));
        assertFalse(AirMessagePopup.isPicture("application/pdf"));
        assertFalse(AirMessagePopup.isPicture(null));
    }

    @Test
    public void the_menu_asks_then_saves_and_the_bubble_of_a_picture_has_no_save()
    {
        final String popup = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirMessagePopup.java"));
        // KHANDAQ (MED-29): as its entry draws it, a name that gives no type by its first bytes (PictureHead).
        assertTrue(popup.contains("held.facts.pictureHere=held.facts.fileHere"
                                  + "&&isPicture(PictureHead.drawnType(context,m));"));
        assertTrue(popup.contains("held.facts.pictureHere=held.facts.fileHere&&(PictureHead.isGroupPicture("
                                  + "context,m)||HelperFiletransfer.isGroupVideoMessage(context,m));"));
        assertTrue(popup.contains("caseSAVE_TO_PHONE:caseDOWNLOAD_ALL:caseSAVE_ALL:returnR.drawable.ic_msg_action_save;"));
        assertTrue(popup.contains("caseSAVE_TO_PHONE:returnR.string.air_file_save;"));
        assertTrue(popup.contains("AirFileEntry.askExport(anchor,()->MediaAlbumActions.saveOne(activity,message));"));
        final String entry = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFileEntry.java"));
        assertTrue(entry.contains("if(e.voiceNote||e.picture){return;}"));
    }
}

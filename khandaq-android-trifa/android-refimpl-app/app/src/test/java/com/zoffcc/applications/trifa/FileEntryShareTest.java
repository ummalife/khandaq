package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-06, 16.12.2026, seen by hand with the desktop): Share of a finished file of theirs. It stood only
 * while a copy was in the app's export folder, and Save keeps its copy in Downloads, whose place no row keeps: after
 * Save no file of a person showed Share, and a group's file never had it. It hands over the file itself now, the
 * copy Save made when the row knows one, else the one in the app's store (ChatFileShare decrypts a copy for it), as
 * iOS shares a file from its preview and the viewers here from their More button.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileEntryShareTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String STORED = "/vfs/files/K/adp34-tone.mp3";
    private static final String EXPORTED = "/storage/emulated/0/Android/data/x/files/vfs_export/K/adp34-tone.mp3";

    @Test
    public void share_stands_whenever_the_row_knows_the_file()
    {
        assertTrue(AirFileEntry.canShare(null, STORED));
        assertTrue(AirFileEntry.canShare(EXPORTED, null));
        assertTrue(AirFileEntry.canShare(EXPORTED, STORED));
        assertFalse(AirFileEntry.canShare(null, null));
        assertFalse(AirFileEntry.canShare("", ""));
    }

    @Test
    public void share_hands_over_the_saved_copy_else_the_file_in_the_store()
    {
        final ChatFileShare.Source saved = AirFileEntry.shareSource(EXPORTED, STORED, "adp34-tone.mp3");
        assertEquals(EXPORTED, saved.path);
        assertEquals("adp34-tone.mp3", saved.name);
        assertFalse(saved.storageFramework);
        assertNull(saved.mimeType);

        final ChatFileShare.Source stored = AirFileEntry.shareSource(null, STORED, "adp34-tone.mp3");
        assertEquals(STORED, stored.path);
        assertEquals("adp34-tone.mp3", stored.name);
        assertFalse(stored.storageFramework);
        assertEquals(STORED, AirFileEntry.shareSource("", STORED, null).path);
    }

    @Test
    public void share_goes_to_the_system_sheet_from_the_entrys_activity()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        assertEquals("{finalActivityactivity=AirSheet.activityOf(anchor.getContext());if(activity!=null)"
                     + "{ChatFileShare.start(activity,source,ChatFileShare.Action.SHARE,null,null);}}",
                     bare(body(entry, "static void share(final View anchor, final ChatFileShare.Source source)")));
        // The entry offers it as the holder says (offerCopy).
        final String offer = bare(body(entry, "private static void offerCopy(final View itemRoot, final Entry e,"));
        assertTrue(offer.contains("if(copy.canShare()){e.share=copy::share;}"));
    }

    @Test
    public void a_persons_file_shares_its_saved_copy_or_its_file_in_the_store()
    {
        final String holder = read(JAVA + "MessageListHolder_file_incoming_state_cancel.java");
        final String copy = bare(body(holder, "private AirFileEntry.CopyActions copyActions(final Message message2,"));
        assertTrue(copy.contains("publicbooleancanShare(){returnAirFileEntry.canShare(exported,"
                                 + "message2.filename_fullpath);}"));
        // KHANDAQ (ANR, 16.12.2026): drawn from a guess of its facts, Share waits for them (FileRowFacts.whenKnown).
        assertTrue(copy.contains("publicvoidshare(finalViewanchor){FileRowFacts.whenKnown(message2,drawn,()->{"
                                 + "AirFileEntry.share(anchor,AirFileEntry.shareSource("
                                 + "exported,message2.filename_fullpath,"
                                 + "FavoritesChatHelper.directForwardName(message2)));});}"));
    }

    @Test
    public void a_groups_file_shares_its_file_in_the_store()
    {
        final String holder = read(JAVA + "GroupMessageListHolder_file_incoming_state_cancel.java");
        final String copy = bare(body(holder, "AirFileEntry.setCopyActions(itemView, new AirFileEntry.CopyActions()"));
        assertTrue(copy.contains("publicvoidsave(finalViewanchor){ask_export(anchor,copy_m);}"));
        assertTrue(copy.contains("publicbooleancanShare(){returnAirFileEntry.canShare(null,"
                                 + "copy_m.filename_fullpath);}"));
        assertTrue(copy.contains("publicvoidshare(finalViewanchor){AirFileEntry.share(anchor,"
                                 + "AirFileEntry.shareSource(null,copy_m.filename_fullpath,"
                                 + "FavoritesChatHelper.groupForwardName(copy_m)));}"));
    }
}

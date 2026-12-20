package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #176, 21.12.2026, docs/CHAT-GALLERY.md section 3): a photo sent as a file stands in Photos and
 * videos, as a photo sent as a photo does, whoever sent it and however; Files holds only what the log draws as a
 * file. Each case is a row as this app keeps it (MainActivity.android_tox_callback_file_recv_cb_method for a
 * person's file, HelperGroup for a member's, MessageListActivity for ours) read the way ChatGalleryRead reads it:
 * before its bytes by the letters of the name it came with (docs/LARGE-FILES.md section 11.1), once they are here by
 * the type of that name, as its entry is drawn. The kind of its transfer and how it was sent play no part.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatGalleryPhotoFilesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP = "ed95b45fecdca40dd22945e2188ab6c6411fb91279ad3720da7b2b6968f6cea8";
    private static final long SIZE = 812345L;

    /** The names a photo sent with File comes under, by the client that sent it. */
    private static final String[] PHOTOS_SENT_AS_FILES = {
            // iOS: a picture without a name of its own (ChatInputViewManager.normalizedImageFileName).
            "Photo_20261218_141502.jpg",
            // iOS: a photo from the Files app under its own name, in capitals.
            "IMG_2041.JPG",
            // The desktop: a file of Windows or macOS, spaces and dots in its name.
            "Photo 2026-12-18 14.15.02.jpg",
            // The desktop: a screenshot of Windows named in Russian.
            "Снимок экрана 2026-12-18 141502.png",
            // Android: a photo of the camera picked with File.
            "IMG_20261216_093000.jpg",
            // A photo saved from Telegram and sent on.
            "photo_2026-12-04_14-27-03.jpg",
            // A photo sent as media: the same tab.
            "photo_5f2a9c1d.jpg",
    };

    @Test
    public void a_persons_photo_sent_as_a_file_is_in_photos_and_videos_before_and_after_its_bytes()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        for (final String name : PHOTOS_SENT_AS_FILES)
        {
            final Message m = theirs(name);
            assertEquals("before its bytes: " + name, ChatGallery.Kind.PHOTO, before(m));
            // Its bytes here, kept under its name in the folder of the person.
            m.filename_fullpath = "/vfs/files/" + KEY + "/" + name;
            assertEquals("its bytes here: " + name, ChatGallery.Kind.PHOTO, here(context, m));
            // Kept under another name, its own being taken here: the name it came with still decides.
            m.filename_fullpath = "/vfs/files/" + KEY + "/kept_3f9a0c";
            assertEquals("kept under another name: " + name, ChatGallery.Kind.PHOTO, here(context, m));
        }
    }

    @Test
    public void our_photo_sent_with_file_is_in_photos_and_videos()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        // Picked with File where it lies (the system's picker): the row keeps the picker's address and the name.
        final Message picked = ours("IMG_20261216_093000.jpg");
        picked.storage_frame_work = true;
        picked.filename_fullpath = "content://com.android.providers.media.documents/document/image%3A1000000022";
        assertEquals(ChatGallery.Kind.PHOTO, here(context, picked));
        // Its copy for sending, under its own name.
        final Message copied = ours("Photo_20261218_141502.jpg");
        copied.filename_fullpath = "/data/user/0/com.khandaq.messenger/files/out/Photo_20261218_141502.jpg";
        assertEquals(ChatGallery.Kind.PHOTO, here(context, copied));
    }

    @Test
    public void a_members_photo_sent_as_a_file_is_in_photos_and_videos_before_and_after_its_bytes()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        for (final String name : PHOTOS_SENT_AS_FILES)
        {
            // In one message of the group (HelperGroup, a file of one message).
            final GroupMessage small = new GroupMessage();
            small.direction = 0;
            small.group_identifier = GROUP;
            small.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            small.file_name = name;
            small.file_name_came = name;
            small.text = name + "\n" + SIZE + " bytes";
            small.path_name = "/vfs/files/" + GROUP + "/";
            small.filename_fullpath = small.path_name + small.file_name;
            assertEquals("a member's, before its bytes: " + name, ChatGallery.Kind.PHOTO, before(small));
            assertEquals("a member's, its bytes here: " + name, ChatGallery.Kind.PHOTO, here(context, small));
            // In parts (NgcGroupFileTransfer): its text is its name, kept under a cleaned one.
            final GroupMessage parts = new GroupMessage();
            parts.direction = 0;
            parts.group_identifier = GROUP;
            parts.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            parts.text = HelperFiletransfer.buildOutgoingFileMessageText(context, name, SIZE);
            parts.file_name = HelperFiletransfer.cleaned_incoming_name(name);
            parts.file_name_came = name;
            parts.filename_fullpath = "/vfs/files/" + GROUP + "/" + parts.file_name;
            assertEquals("a member's in parts, before: " + name, ChatGallery.Kind.PHOTO, before(parts));
            assertEquals("a member's in parts, here: " + name, ChatGallery.Kind.PHOTO, here(context, parts));
        }
    }

    @Test
    public void files_holds_what_the_log_draws_as_a_file()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Message document = theirs("contract.pdf");
        assertEquals(ChatGallery.Kind.FILE, before(document));
        document.filename_fullpath = "/vfs/files/" + KEY + "/contract.pdf";
        assertEquals(ChatGallery.Kind.FILE, here(context, document));
        // A picture whose name has no extension is a file before its bytes (section 11.1) and here, where the log
        // reads the type of its name.
        final Message unnamed = theirs("noname");
        assertEquals(ChatGallery.Kind.FILE, before(unnamed));
        unnamed.filename_fullpath = "/vfs/files/" + KEY + "/noname";
        assertEquals(ChatGallery.Kind.FILE, here(context, unnamed));
        // A TIFF is a file before its bytes, by the names of section 11.1.
        assertEquals(ChatGallery.Kind.FILE, before(theirs("scan.tiff")));
    }

    /** ChatGalleryRead reads every row so: the name before its bytes, the type of the name once they are here. */
    @Test
    public void the_gallery_reads_its_rows_as_these_cases_do()
    {
        final String read = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatGalleryRead.java"));
        assertTrue(read.contains("finalStringfileName=AirFileEntry.directFileName(m);"));
        assertTrue(read.contains("if(isHere||b.ours){finalStringmime=HelperFiletransfer.guess_message_file_mime_type("
                                 + "context,m);picture=pictureOf(mime);"));
        assertTrue(read.contains("else{picture=AirFileEntry.beforeBytes(fileName);}b.kind=ChatGallery.kindOf("
                                 + "circle!=null,voiceNote,picture);"));
        assertTrue(read.contains("finalStringfileName=!TextUtils.isEmpty(g.file_name)?g.file_name:ChatMediaHelper"
                                 + ".fileDisplayName(g.text,null,g.filename_fullpath);"));
        assertTrue(read.contains("picture=HelperFiletransfer.isGroupVideoMessage(context,g)?LargeFileRules.TheirFileKind"
                                 + ".VIDEO:HelperFiletransfer.isGroupImageMessage(context,g)?LargeFileRules"
                                 + ".TheirFileKind.PHOTO:null;"));
        // The tab is the kind's alone: nothing of the transfer or of how it was sent.
        assertTrue(read.contains("byTab.get(item.kind.tab.ordinal())"));
    }

    private static Message theirs(final String name)
    {
        final Message m = new Message();
        m.direction = 0;
        m.tox_friendpubkey = KEY;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        // As the offer of its sender left it: the name it came with, then its size.
        m.text = name + "\n" + SIZE + " bytes";
        m.filename_fullpath = null;
        return m;
    }

    private static Message ours(final String name)
    {
        final Message m = new Message();
        m.direction = 1;
        m.tox_friendpubkey = KEY;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.text = HelperFiletransfer.buildOutgoingFileMessageText(ApplicationProvider.getApplicationContext(), name,
                                                                 SIZE);
        return m;
    }

    /** A person's file before its bytes, as ChatGalleryRead.directItem reads it. */
    private static ChatGallery.Kind before(final Message m)
    {
        return ChatGallery.kindOf(false, HelperFiletransfer.isVoiceMessage(m),
                                  AirFileEntry.beforeBytes(AirFileEntry.directFileName(m)));
    }

    /** A person's file that is here, or ours, as ChatGalleryRead.directItem reads it. */
    private static ChatGallery.Kind here(final Context context, final Message m)
    {
        return ChatGallery.kindOf(false, HelperFiletransfer.isVoiceMessage(m),
                                  ChatGalleryRead.pictureOf(HelperFiletransfer.guess_message_file_mime_type(context, m)));
    }

    /** A member's file before its bytes, as ChatGalleryRead.groupItem reads it. */
    private static ChatGallery.Kind before(final GroupMessage g)
    {
        final String fileName = (g.file_name != null && !g.file_name.isEmpty())
                                ? g.file_name : ChatMediaHelper.fileDisplayName(g.text, null, g.filename_fullpath);
        return ChatGallery.kindOf(false, HelperFiletransfer.isGroupVoiceMessage(g), AirFileEntry.beforeBytes(fileName));
    }

    /** A member's file that is here, as ChatGalleryRead.groupItem reads it. */
    private static ChatGallery.Kind here(final Context context, final GroupMessage g)
    {
        final LargeFileRules.TheirFileKind picture =
                HelperFiletransfer.isGroupVideoMessage(context, g) ? LargeFileRules.TheirFileKind.VIDEO
                : HelperFiletransfer.isGroupImageMessage(context, g) ? LargeFileRules.TheirFileKind.PHOTO : null;
        return ChatGallery.kindOf(false, HelperFiletransfer.isGroupVoiceMessage(g), picture);
    }
}

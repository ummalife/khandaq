package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #176, 21.12.2026, docs/CHAT-GALLERY.md section 3): a photo sent as a file stands in Photos and
 * videos, as a photo sent as a photo does, whoever sent it and however; Files holds only what the log draws as a
 * file. Each case is a row as this app keeps it (MainActivity.android_tox_callback_file_recv_cb_method for a
 * person's file, HelperGroup for a member's, MessageListActivity for ours) read the way ChatGalleryRead reads it:
 * before its bytes by the letters of the name it came with (docs/LARGE-FILES.md section 11.1), once they are here by
 * the type of that name, as its entry is drawn, and a name that gives no type by its first bytes (KHANDAQ, MED-29,
 * 27.12.2026: PictureHead). The kind of its transfer and how it was sent play no part.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatGalleryPhotoFilesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP = "ed95b45fecdca40dd22945e2188ab6c6411fb91279ad3720da7b2b6968f6cea8";
    private static final long SIZE = 812345L;
    /** The first bytes of a JPEG (tools/media-metadata, its kinds), and words that are no picture. */
    private static final byte[] PICTURE = MediaMetadataVectorsTest.hex("ffd8ffe000104a464946000101000001");
    private static final byte[] WORDS = "a list of what to buy, and no picture".getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @After
    public void forgetTheHeads()
    {
        PictureHead.forget();
    }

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
        // A file whose name has no extension is a file before its bytes (section 11.1), and here until its first
        // bytes are read and say a picture (below); these are not there to be read.
        final Message unnamed = theirs("noname");
        assertEquals(ChatGallery.Kind.FILE, before(unnamed));
        unnamed.filename_fullpath = "/vfs/files/" + KEY + "/noname";
        assertEquals(ChatGallery.Kind.FILE, here(context, unnamed));
        // A TIFF is a file before its bytes, by the names of section 11.1.
        assertEquals(ChatGallery.Kind.FILE, before(theirs("scan.tiff")));
    }

    /**
     * KHANDAQ (MED-29, 27.12.2026): a picture named without a known extension is a file before its bytes, and
     * once they are here a photo by its first bytes, read on the gallery's worker as ChatGalleryRead reads it; of
     * the bytes of no picture it stays in Files. As iOS
     * (testAPictureWithoutAKnownExtensionGoesToTheGridOnceItsBytesAreHere).
     */
    @Test
    public void a_picture_named_without_a_known_extension_is_in_photos_and_videos_once_its_bytes_are_here()
            throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        for (final String name : new String[]{"Photo_20261204_101112", "photo.kqx"})
        {
            final Message person = theirs(name);
            assertEquals("before its bytes: " + name, ChatGallery.Kind.FILE, before(person));
            person.filename_fullpath = kept(name, PICTURE).getAbsolutePath();
            assertEquals("a picture's bytes: " + name, ChatGallery.Kind.PHOTO,
                         onWorker(() -> here(context, person)));
            final Message words = theirs(name);
            words.filename_fullpath = kept(name, WORDS).getAbsolutePath();
            assertEquals("other bytes: " + name, ChatGallery.Kind.FILE, onWorker(() -> here(context, words)));

            final GroupMessage member = member(name, kept(name, PICTURE));
            assertEquals("a member's, before its bytes: " + name, ChatGallery.Kind.FILE, before(member));
            assertEquals("a member's, a picture's bytes: " + name, ChatGallery.Kind.PHOTO,
                         onWorker(() -> here(context, member)));
            final GroupMessage memberWords = member(name, kept(name, WORDS));
            assertEquals("a member's, other bytes: " + name, ChatGallery.Kind.FILE,
                         onWorker(() -> here(context, memberWords)));
        }
    }

    /**
     * ChatGalleryRead reads every row so: the name before its bytes, once they are here the type of the name, and a
     * name that gives none by its first bytes (PictureHead).
     */
    @Test
    public void the_gallery_reads_its_rows_as_these_cases_do()
    {
        final String read = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatGalleryRead.java"));
        assertTrue(read.contains("finalStringfileName=AirFileEntry.directFileName(m);"));
        assertTrue(read.contains("if(isHere||b.ours){finalStringmime=PictureHead.drawnType(context,m);"
                                 + "picture=pictureOf(mime);"));
        assertTrue(read.contains("else{picture=AirFileEntry.beforeBytes(fileName);}b.kind=ChatGallery.kindOf("
                                 + "circle!=null,voiceNote,picture);"));
        assertTrue(read.contains("finalStringfileName=!TextUtils.isEmpty(g.file_name)?g.file_name:ChatMediaHelper"
                                 + ".fileDisplayName(g.text,null,g.filename_fullpath);"));
        assertTrue(read.contains("picture=HelperFiletransfer.isGroupVideoMessage(context,g)?LargeFileRules.TheirFileKind"
                                 + ".VIDEO:PictureHead.isGroupPicture(context,g)?LargeFileRules"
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
                                  ChatGalleryRead.pictureOf(PictureHead.drawnType(context, m)));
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
                : PictureHead.isGroupPicture(context, g) ? LargeFileRules.TheirFileKind.PHOTO : null;
        return ChatGallery.kindOf(false, HelperFiletransfer.isGroupVoiceMessage(g), picture);
    }

    /** A member's file of one message whose bytes are {@code file}, as HelperGroup keeps it. */
    private static GroupMessage member(final String name, final File file)
    {
        final GroupMessage g = new GroupMessage();
        g.direction = 0;
        g.group_identifier = GROUP;
        g.msg_id_hash = "0f1e2d3c4b5a6978" + Integer.toHexString(file.getParentFile().getName().hashCode());
        g.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        g.file_name = name;
        g.file_name_came = name;
        g.text = name + "\n" + file.length() + " bytes";
        g.path_name = file.getParent() + "/";
        g.filename_fullpath = file.getAbsolutePath();
        g.filesize = file.length();
        return g;
    }

    /** {@code bytes} kept under {@code name}, in a folder of their own. */
    private File kept(final String name, final byte[] bytes) throws IOException
    {
        final File file = new File(folder.newFolder(), name);
        Files.write(file.toPath(), bytes);
        return file;
    }

    /** What {@code work} gives on a thread of its own, as the gallery reads its rows on a worker. */
    private static <T> T onWorker(final Callable<T> work) throws Exception
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Exception> threw = new AtomicReference<>();
        final Thread worker = new Thread(() -> {
            try
            {
                got.set(work.call());
            }
            catch (Exception e)
            {
                threw.set(e);
            }
        });
        worker.start();
        worker.join(10_000L);
        if (threw.get() != null)
        {
            throw threw.get();
        }
        return got.get();
    }
}

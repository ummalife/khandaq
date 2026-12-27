package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-39, A-42, WCAG 1.1.1, 2.4.2; docs/DESIGN-history-new-members.md rule 31): the photo viewer
 * for TalkBack. Its window is named "Photo", and the video viewer's "Video", where TalkBack said the app's name as
 * either opened. Its picture says what it is, after the top bar, where TalkBack passed it over: "Photo". A picture a
 * new member got as a preview says the words of rule 31 after it, as its tile in the chat's gallery says them, and
 * shows them over the album's caption, on its plate, as iOS shows them over its caption; on a plate of their own where
 * the page has no caption. The photo viewer, which every picture of a group opens in, said and showed them nowhere.
 * The viewers are not built in a JVM test here: their names and the order are read from the manifest and the layout,
 * the wiring from the sources, the words from res/values (GroupRelayedHistoryTest.AppStrings); a preview is asked of a
 * group's row in InMemoryOrma.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaViewerSpokenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PHOTO_VIEWER = JAVA + "ImageviewerActivity_SD.java";
    private static final String VIDEO_VIEWER = JAVA + "MediaViewerActivity.java";
    private static final String ALBUM_VIEWER = JAVA + "MediaAlbumViewer.java";
    private static final String MANIFEST = "src/main/AndroidManifest.xml";
    private static final String PHOTO_LAYOUT = "src/main/res/layout/activity_imageviewer.xml";
    private static final String GROUP = "5a3f0c7e9b1d2468ace0135792468ace0135792468ace0135792468ace013579";
    private static final String HASH = "C0FFEE0123456789ABCDEF0123456789";

    private Context context;
    private OrmaDatabase before;
    private InMemoryOrma orma;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        before = TrifaToxService.orma;
        orma = new InMemoryOrma();
        TrifaToxService.orma = orma;
        NewMemberHistoryStore.prefs(context).edit().clear().commit();
    }

    @After
    public void tearDown()
    {
        NewMemberHistoryStore.prefs(context).edit().clear().commit();
        TrifaToxService.orma = before;
    }

    @Test
    public void each_viewer_window_is_named_by_what_it_shows()
    {
        assertEquals("@string/media_label_photo", label("com.zoffcc.applications.trifa.ImageviewerActivity_SD"));
        assertEquals("@string/media_label_video", label("com.zoffcc.applications.trifa.MediaViewerActivity"));
    }

    @Test
    public void the_picture_says_photo_and_a_preview_says_so_after_it()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(context);
        assertEquals("Photo", ImageviewerActivity_SD.photoWords(words, false));
        assertEquals("Photo, Preview only: the picture was sent before you joined.",
                     ImageviewerActivity_SD.photoWords(words, true));
    }

    @Test
    public void the_picture_comes_after_the_top_bar()
    {
        final Document layout = xml(PHOTO_LAYOUT);
        assertNotNull("the top bar", byId(layout, "@+id/media_overlay_bar"));
        final Element picture = byId(layout, "@+id/big_image");
        assertNotNull("the picture", picture);
        assertEquals("@id/media_overlay_bar", picture.getAttribute("android:accessibilityTraversalAfter"));
    }

    @Test
    public void the_viewer_names_its_picture_before_it_loads()
    {
        final String create = body(bare(read(PHOTO_VIEWER)), "protectedvoidonCreate(BundlesavedInstanceState)");
        assertInOrder(create, "finalPhotoViewphotoView=(PhotoView)findViewById(R.id.big_image);",
                      "finalbooleanpreview=ChatMediaHelper.isGroupPreview(this,getIntent());",
                      "photoView.setContentDescription(photoWords(this,preview));", "GlideApp.");
        // Nothing is said by an announcement as it opens: the words would go under the field of the chat behind it.
        assertFalse(create, create.contains("AirComposerNotice.say("));
    }

    @Test
    public void a_preview_shows_the_words_over_the_caption_as_on_ios()
    {
        final String words = "Preview only: the picture was sent before you joined.";
        assertEquals(words, MediaAlbumViewer.overCaption(words, null));
        assertEquals(words, MediaAlbumViewer.overCaption(words, ""));
        assertEquals(words + "\nBring water", MediaAlbumViewer.overCaption(words, "Bring water"));
    }

    @Test
    public void the_words_go_over_the_caption_of_the_page_or_on_a_plate_of_their_own()
    {
        final String create = body(bare(read(PHOTO_VIEWER)), "protectedvoidonCreate(BundlesavedInstanceState)");
        // The page's caption, if its album has one, is up before them: they go over it.
        assertInOrder(create, "MediaAlbumViewer.attach(", "finalbooleanpreview=",
                      "if(preview){MediaAlbumViewer.showOverCaption(this,"
                      + "getString(R.string.air_history_preview_only));}");
        final String over = body(bare(read(ALBUM_VIEWER)),
                                 "staticvoidshowOverCaption(finalActivityactivity,finalStringwords)");
        assertInOrder(over, "finalTextViewcaption=activity.findViewById(R.id.media_album_caption);",
                      "if(caption!=null){caption.setText(overCaption(words,caption.getText()));return;}",
                      "showCaption(activity,words);");
    }

    @Test
    public void a_preview_is_a_picture_of_a_group_marked_for_a_new_member()
    {
        final GroupMessage picture = new GroupMessage();
        picture.group_identifier = GROUP;
        picture.msg_id_hash = HASH;
        final long id = orma.insertIntoGroupMessage(picture);

        // A viewer told no message, as a group's own photo opens.
        assertFalse(ChatMediaHelper.isGroupPreview(context, new Intent()));
        assertFalse("not marked", ChatMediaHelper.isGroupPreview(context, opened(id, true)));

        NewMemberHistoryStore.markPreview(NewMemberHistoryStore.prefs(context), GROUP, HASH, true);
        assertTrue("marked", ChatMediaHelper.isGroupPreview(context, opened(id, true)));
        // The same id in a person's chat is another message; a row that is not there is no preview.
        assertFalse("a person's", ChatMediaHelper.isGroupPreview(context, opened(id, false)));
        assertFalse("no row", ChatMediaHelper.isGroupPreview(context, opened(id + 1, true)));

        // No database yet: no preview, and no failure.
        TrifaToxService.orma = null;
        assertFalse("no database", ChatMediaHelper.isGroupPreview(context, opened(id, true)));
    }

    @Test
    public void the_video_viewer_asks_the_same()
    {
        final String say = body(bare(read(VIDEO_VIEWER)), "privatevoidsayIfPreview()");
        assertTrue(say, say.startsWith("{if(!ChatMediaHelper.isGroupPreview(this,getIntent())){return;}"));
        assertFalse(say, say.contains("selectFromGroupMessage"));
    }

    /** A viewer's intent as its opener fills it for the message {@code id} (ChatMediaHelper.putMessage). */
    private static Intent opened(final long id, final boolean group)
    {
        final Intent intent = new Intent();
        ChatMediaHelper.putMessage(intent, id, group);
        return intent;
    }

    /** The label of the activity {@code name} in the manifest, empty when it has none. */
    private static String label(final String name)
    {
        final NodeList activities = xml(MANIFEST).getElementsByTagName("activity");
        for (int i = 0; i < activities.getLength(); i++)
        {
            final Element activity = (Element) activities.item(i);
            if (name.equals(activity.getAttribute("android:name")))
            {
                return activity.getAttribute("android:label");
            }
        }
        throw new AssertionError("no activity " + name);
    }

    private static Element byId(final Document document, final String id)
    {
        final NodeList all = document.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element each = (Element) all.item(i);
            if (id.equals(each.getAttribute("android:id")))
            {
                return each;
            }
        }
        return null;
    }

    private static Document xml(final String path)
    {
        try
        {
            final File file = new File(path).isFile() ? new File(path) : new File("app/" + path);
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return factory.newDocumentBuilder().parse(file);
        }
        catch (Exception e)
        {
            throw new AssertionError(path, e);
        }
    }
}

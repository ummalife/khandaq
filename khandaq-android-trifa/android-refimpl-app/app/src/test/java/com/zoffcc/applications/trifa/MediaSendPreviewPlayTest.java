package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.view.Window;
import android.view.WindowManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 35a, 22.12.2026): on the send screen of photos and videos, a touch on a video's frame or on its Play
 * plays the video in the player of a chat's videos (MediaViewerActivity, opened as ChatMediaHelper.openVideoViewer
 * opens it for a message), with no message behind it. Play is a button TalkBack reads "Play video" in the app's
 * language, a target of 64 dp; the frame is the same touch for the eye only. The screen stays under the player as it
 * was left. What a touch opens is run here; the page, which needs the app's resources this JVM run has not, is read
 * from its layout and its source, as the other tests of the screen do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class MediaSendPreviewPlayTest
{
    private static final String AUTHORITY = "org.khandaq.test.preview";
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Activity screen;

    @Before
    public void setUp()
    {
        // A gallery's provider: it says which item is a video.
        Robolectric.setupContentProvider(ComposerMediaPasteTest.MediaProvider.class, AUTHORITY);
        screen = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @Test
    public void a_picked_video_plays_in_the_chat_player_with_no_message_behind_it()
    {
        final Uri video = Uri.parse("content://" + AUTHORITY + "/video/7.mp4");
        MediaSendPreviewActivity.playVideo(screen, video);

        final Intent started = shadowOf(screen).getNextStartedActivity();
        assertNotNull("a player was opened", started);
        assertEquals(MediaViewerActivity.class.getName(), started.getComponent().getClassName());
        assertEquals(ChatMediaHelper.MODE_VIDEO, started.getStringExtra(ChatMediaHelper.EXTRA_MODE));
        assertEquals(video.toString(), started.getStringExtra(ChatMediaHelper.EXTRA_VFS_PATH));
        // Read as a chat's file of the storage framework, with its type for the player.
        assertEquals("1", started.getStringExtra(ChatMediaHelper.EXTRA_STORAGE_FRAMEWORK));
        assertEquals("video/mp4", started.getStringExtra(ChatMediaHelper.EXTRA_MIME_TYPE));
        assertNull(started.getStringExtra(ChatMediaHelper.EXTRA_EXPORT_PATH));
        // No message: no sender, no date, and nothing a message's viewer offers (its Save asks for an id of 0 or more).
        assertEquals(-1L, started.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, 0L));
        assertEquals("", started.getStringExtra(ChatMediaHelper.EXTRA_SENDER_NAME));
        assertEquals(0L, started.getLongExtra(ChatMediaHelper.EXTRA_TIMESTAMP, -1L));
        // The screen under it is left as it is: it neither ends nor sends.
        assertFalse(screen.isFinishing());
        assertNull(shadowOf(screen).getNextStartedActivity());
    }

    @Test
    public void a_file_of_the_app_goes_to_the_player_by_its_path() throws Exception
    {
        final File clip = new File(screen.getCacheDir(), "clip.mp4");
        Files.write(clip.toPath(), new byte[]{0, 0, 0, 24, 'f', 't', 'y', 'p'});
        final Uri file = Uri.fromFile(clip);

        MediaSendPreviewActivity.playVideo(screen, file);
        final Intent started = shadowOf(screen).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(MediaViewerActivity.class.getName(), started.getComponent().getClassName());
        assertEquals(file.getPath(), started.getStringExtra(ChatMediaHelper.EXTRA_VFS_PATH));
        assertNull(started.getStringExtra(ChatMediaHelper.EXTRA_STORAGE_FRAMEWORK));
    }

    @Test
    public void the_frame_and_play_of_a_video_page_play_its_own_video()
    {
        final String source = read(JAVA + "MediaSendPreviewActivity.java");
        final String bind = bare(body(source, "public void onBindViewHolder(@NonNull Holder holder, int position)"));
        // Bound on every video page with that page's item; a photo's page keeps them gone, so nothing plays there.
        assertInOrder(bind, "if(isVideo){", "bindVideoFrame(context,uri,holder.videoFrame);",
                      "finalView.OnClickListenerplay=v->context.play(uri);",
                      "holder.videoFrame.setOnClickListener(play);", "holder.videoIcon.setOnClickListener(play);",
                      "}else{", "holder.photoView.setVisibility(View.VISIBLE);");
        assertTrue(bind.contains("holder.videoFrame.setVisibility(View.GONE);"
                                 + "holder.videoIcon.setVisibility(View.GONE);"));
        // Play is said as a button.
        final String page = bare(body(source.substring(source.indexOf("final ImageView videoIcon;")),
                                      "Holder(final View itemView)"));
        assertTrue(page.contains("videoIcon=itemView.findViewById(R.id.media_preview_video_icon);"
                                 + "AirUi.markAsButton(videoIcon);"));
        // The chat's player, opened as for a message, and nothing that ends or remakes this screen on the way.
        final String play = bare(body(source, "static void playVideo(final Context context, final Uri uri)"));
        assertTrue(play.contains("ChatMediaHelper.openVideoViewer(context,content?uri.toString():uri.getPath(),-1L,"
                                 + "false,content,null,mimeType,\"\",0L);"));
        assertFalse(play.contains("finish("));
        assertFalse(play.contains("recreate("));
        assertFalse(play.contains("ForResult("));
        // A touch reads the keyboard as it is, from the insets of the window, before the player opens.
        assertEquals("{finalWindowInsetsCompatinsets=ViewCompat.getRootWindowInsets(getWindow().getDecorView());"
                     + "finalbooleankeyboardUp=(insets!=null)&&insets.isVisible(WindowInsetsCompat.Type.ime());"
                     + "softInputStateBeforePlayer="
                     + "keyboardForPlayer(getWindow(),keyboardUp,softInputStateBeforePlayer);"
                     + "playVideo(this,uri);}", bare(body(source, "void play(final Uri uri)")));
    }

    private static int state(final Window window)
    {
        return window.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE;
    }

    /**
     * KHANDAQ (task 35a): the keyboard after the player as it was before it, put away or up. The window asks for it
     * always hidden or always shown when it has the focus back, and then has its own state again, no longer marked as
     * a window gone forward into; how it makes room for the keyboard is left as it was.
     */
    @Test
    public void the_keyboard_comes_back_from_the_player_as_it_went()
    {
        final Window window = screen.getWindow();
        final WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                   | WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION;
        window.setAttributes(attributes);

        // Put away before Play.
        int before = MediaSendPreviewActivity.keyboardForPlayer(window, false, MediaSendPreviewActivity.NO_PLAYER);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, state(window));
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                     window.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
        // A second touch before the screen has the focus back: the state to give back is still the window's own.
        before = MediaSendPreviewActivity.keyboardForPlayer(window, true, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE, state(window));
        MediaSendPreviewActivity.keyboardBack(window, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE, window.getAttributes().softInputMode);

        // Up before Play, in a window that keeps the keyboard hidden of its own: that state comes back.
        attributes.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                                   | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        window.setAttributes(attributes);
        before = MediaSendPreviewActivity.keyboardForPlayer(window, true, MediaSendPreviewActivity.NO_PLAYER);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE, state(window));
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
                     window.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
        MediaSendPreviewActivity.keyboardBack(window, before);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                     | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN, window.getAttributes().softInputMode);
    }

    /**
     * KHANDAQ (task 35a): the screen itself. A touch asks for the player with the keyboard as it is; when the screen
     * has the focus back the window still asks for it so, as the input method takes the focus after that call; and only
     * then has its own state again, once.
     */
    @Test
    public void the_screen_gives_its_own_state_back_after_the_focus_comes_back()
    {
        final MediaSendPreviewActivity send = Robolectric.buildActivity(MediaSendPreviewActivity.class).get();
        final Window window = send.getWindow();
        final WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_IS_FORWARD_NAVIGATION;
        window.setAttributes(attributes);

        send.play(Uri.parse("content://" + AUTHORITY + "/video/7.mp4"));
        final Intent started = shadowOf(send).getNextStartedActivity();
        assertNotNull("a player was opened", started);
        assertEquals(MediaViewerActivity.class.getName(), started.getComponent().getClassName());
        // No keyboard on a screen not laid out: put away.
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, state(window));

        send.onWindowFocusChanged(false);
        shadowOf(send.getMainLooper()).idle();
        assertEquals("the player has the focus: the state waits for the return",
                     WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, state(window));
        send.onWindowFocusChanged(true);
        assertEquals("asked of the input method as the focus comes back",
                     WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, state(window));
        shadowOf(send.getMainLooper()).idle();
        assertEquals(0, window.getAttributes().softInputMode);

        // A focus that comes and goes later changes nothing.
        attributes.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        window.setAttributes(attributes);
        send.onWindowFocusChanged(false);
        send.onWindowFocusChanged(true);
        shadowOf(send.getMainLooper()).idle();
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE, window.getAttributes().softInputMode);
    }

    private static Element byId(final Document document, final String id)
    {
        final NodeList all = document.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element element = (Element) all.item(i);
            if (("@+id/" + id).equals(element.getAttribute("android:id")))
            {
                return element;
            }
        }
        throw new AssertionError(id + " not found");
    }

    private static Document xml(final String path) throws Exception
    {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                                     .parse(new ByteArrayInputStream(read(path).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void play_is_a_named_target_of_64_dp_and_the_frame_is_not_said_apart() throws Exception
    {
        final Document page = xml(RES + "layout/item_media_send_preview_page.xml");
        final Element play = byId(page, "media_preview_video_icon");
        assertEquals("@string/media_send_play_video", play.getAttribute("android:contentDescription"));
        assertEquals("true", play.getAttribute("android:clickable"));
        assertEquals("true", play.getAttribute("android:focusable"));
        assertFalse(play.hasAttribute("android:importantForAccessibility"));
        assertEquals("@dimen/kq_space_64", play.getAttribute("android:layout_width"));
        assertEquals("@dimen/kq_space_64", play.getAttribute("android:layout_height"));
        final String dimens = read(RES + "values/kq_dimens.xml");
        assertTrue(dimens.contains("<dimen name=\"kq_space_64\">64dp</dimen>"));
        assertTrue("not under the 48 dp of a target",
                   dimens.contains("<dimen name=\"kq_size_target_android\">48dp</dimen>"));
        assertEquals("no", byId(page, "media_preview_video_frame").getAttribute("android:importantForAccessibility"));
    }

    private static String string(final String locale, final String name) throws Exception
    {
        final NodeList all = xml(RES + locale + "/strings.xml").getElementsByTagName("string");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element element = (Element) all.item(i);
            if (name.equals(element.getAttribute("name")))
            {
                return element.getTextContent();
            }
        }
        return null;
    }

    @Test
    public void play_video_is_said_in_the_language_of_the_app() throws Exception
    {
        assertEquals("Play video", string("values", "media_send_play_video"));
        assertEquals("Воспроизвести видео", string("values-ru", "media_send_play_video"));
        for (final String locale : new String[]{"values-ar", "values-zh-rCN", "values-tr", "values-de", "values-uz"})
        {
            final String words = string(locale, "media_send_play_video");
            assertNotNull(locale, words);
            assertFalse(locale, words.trim().isEmpty() || "Play video".equals(words));
        }
    }
}

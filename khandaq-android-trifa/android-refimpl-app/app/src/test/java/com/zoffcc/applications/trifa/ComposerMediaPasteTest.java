package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.core.view.ContentInfoCompat;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (0.2.60): a photo or a video pasted into a chat's field goes to the send preview; text stays the field's.
 * The payloads are built here as the field receives them (ContentInfoCompat), never through the clipboard.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ComposerMediaPasteTest
{
    private static final String AUTHORITY = "org.khandaq.test.media";
    private static final Uri PHOTO = Uri.parse("content://" + AUTHORITY + "/photo/1");
    private static final Uri VIDEO = Uri.parse("content://" + AUTHORITY + "/video/2");
    private static final Uri DOCUMENT = Uri.parse("content://" + AUTHORITY + "/document/3");
    private static final Uri SVG = Uri.parse("content://" + AUTHORITY + "/svg/drawing.svg");
    private static final Uri SVG_TOO = Uri.parse("content://" + AUTHORITY + "/svg/map.svgz");
    /** A file its provider gives no type: an SVG by its name alone. */
    private static final Uri NAMED = Uri.parse("content://" + AUTHORITY + "/named/Plan.SVG");
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private final Context context = ApplicationProvider.getApplicationContext();
    private final List<List<Uri>> sent = new ArrayList<>();
    /** The files the chat was asked about (ComposerMediaPaste.Sink.ask), and what asks about the next after each. */
    private final List<Uri> asked = new ArrayList<>();
    private final List<Runnable> nexts = new ArrayList<>();

    /** A provider that says what its files are, as a file manager's or a gallery's does. */
    public static final class MediaProvider extends ContentProvider
    {
        @Override
        public boolean onCreate()
        {
            return true;
        }

        @Override
        public String getType(final Uri uri)
        {
            final String path = uri.getPath() == null ? "" : uri.getPath();
            if (path.startsWith("/photo/"))
            {
                return "image/jpeg";
            }
            if (path.startsWith("/video/"))
            {
                return "video/mp4";
            }
            if (path.startsWith("/svg/"))
            {
                return "image/svg+xml";
            }
            if (path.startsWith("/named/"))
            {
                return null;
            }
            return "application/pdf";
        }

        @Override
        public Cursor query(final Uri uri, final String[] projection, final String selection,
                            final String[] selectionArgs, final String sortOrder)
        {
            final String path = uri.getPath() == null ? "" : uri.getPath();
            if (!path.startsWith("/named/") || projection == null)
            {
                return null;
            }
            // Its name, and no type.
            final MatrixCursor row = new MatrixCursor(projection);
            final Object[] values = new Object[projection.length];
            for (int i = 0; i < projection.length; i++)
            {
                values[i] = OpenableColumns.DISPLAY_NAME.equals(projection[i]) ? uri.getLastPathSegment() : null;
            }
            row.addRow(values);
            return row;
        }

        @Override
        public Uri insert(final Uri uri, final ContentValues values)
        {
            return null;
        }

        @Override
        public int delete(final Uri uri, final String selection, final String[] selectionArgs)
        {
            return 0;
        }

        @Override
        public int update(final Uri uri, final ContentValues values, final String selection,
                          final String[] selectionArgs)
        {
            return 0;
        }
    }

    private ContentInfoCompat.Builder payload(final int source, final String[] mimeTypes, final ClipData.Item... items)
    {
        final ClipData clip = new ClipData(new ClipDescription("pasted", mimeTypes), items[0]);
        for (int i = 1; i < items.length; i++)
        {
            clip.addItem(items[i]);
        }
        return new ContentInfoCompat.Builder(clip, source);
    }

    private ContentInfoCompat received(final ContentInfoCompat payload)
    {
        return new ComposerMediaPaste.Listener(sent::add).onReceiveContent(new EditText(context), payload);
    }

    /** As a chat receives a paste: photos and videos to the preview, and a file pasted asked about. */
    private ContentInfoCompat receivedAsking(final ContentInfoCompat payload)
    {
        final ComposerMediaPaste.Sink chat = new ComposerMediaPaste.Sink()
        {
            @Override
            public void send(@NonNull final List<Uri> uris)
            {
                sent.add(uris);
            }

            public void ask(@NonNull final Uri file, @NonNull final Runnable next)
            {
                asked.add(file);
                nexts.add(next);
            }
        };
        return new ComposerMediaPaste.Listener(chat).onReceiveContent(new EditText(context), payload);
    }

    @Test
    public void a_pasted_photo_goes_to_the_preview_and_nothing_is_left_for_the_field()
    {
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD, new String[]{"image/png"},
                                                  new ClipData.Item(PHOTO)).build();
        assertNull(received(payload));
        assertEquals(Collections.singletonList(Collections.singletonList(PHOTO)), sent);
    }

    @Test
    public void text_is_pasted_by_the_field_as_before_as_plain_text()
    {
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                  new String[]{ClipDescription.MIMETYPE_TEXT_PLAIN},
                                                  new ClipData.Item("as-salamu alaykum")).build();
        final ContentInfoCompat rest = received(payload);
        assertSame(payload.getClip(), rest.getClip());
        assertEquals(ContentInfoCompat.SOURCE_CLIPBOARD, rest.getSource());
        assertEquals(ContentInfoCompat.FLAG_CONVERT_TO_PLAIN_TEXT, rest.getFlags());
        assertTrue(sent.isEmpty());
    }

    /** KHANDAQ (inbox #31, 28.11): bold, sizes and fonts of a copied page stay out of the field. */
    @Test
    public void the_look_of_a_copied_page_stays_out_of_the_field()
    {
        final EditText field = new EditText(context);
        ComposerMediaPaste.attach(field, sent::add);
        final SpannableString copied = new SpannableString("bold and big");
        copied.setSpan(new StyleSpan(Typeface.BOLD), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        copied.setSpan(new RelativeSizeSpan(2f), 9, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        final ContentInfoCompat paste = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                new String[]{ClipDescription.MIMETYPE_TEXT_PLAIN},
                                                new ClipData.Item(copied)).build();
        assertNull(ViewCompat.performReceiveContent(field, paste));
        assertEquals("bold and big", field.getText().toString());
        assertEquals(0, field.getText().getSpans(0, field.length(), MetricAffectingSpan.class).length);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void a_keyboards_image_and_a_video_go_together_and_the_text_beside_them_stays()
    {
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_INPUT_METHOD,
                                                  new String[]{"text/plain", "image/gif", "video/mp4"},
                                                  new ClipData.Item("caption"), new ClipData.Item(PHOTO),
                                                  new ClipData.Item(VIDEO)).build();
        final ContentInfoCompat rest = received(payload);
        assertEquals(Collections.singletonList(Arrays.asList(PHOTO, VIDEO)), sent);
        assertEquals(1, rest.getClip().getItemCount());
        assertEquals("caption", String.valueOf(rest.getClip().getItemAt(0).getText()));
        assertEquals(ContentInfoCompat.SOURCE_INPUT_METHOD, rest.getSource());
    }

    @Test
    public void a_file_of_a_clip_that_does_not_say_what_it_holds_is_taken_only_when_it_is_a_photo_or_a_video()
    {
        Robolectric.setupContentProvider(MediaProvider.class, AUTHORITY);
        // A file manager's clip: its uris, with no image or video type said.
        final ContentInfoCompat photo = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                new String[]{ClipDescription.MIMETYPE_TEXT_URILIST},
                                                new ClipData.Item(PHOTO)).build();
        assertNull(received(photo));
        assertEquals(Collections.singletonList(Collections.singletonList(PHOTO)), sent);

        final ContentInfoCompat document = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                   new String[]{ClipDescription.MIMETYPE_TEXT_URILIST},
                                                   new ClipData.Item(DOCUMENT)).build();
        assertSame("not a photo: the field pastes it as before", document.getClip(), received(document).getClip());
        assertEquals(1, sent.size());
    }

    /**
     * KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG pasted goes as a file, asked about as a document picked
     * with File, never through the send preview of photos, which draws no picture of it.
     */
    @Test
    public void a_pasted_svg_of_a_clip_that_says_it_holds_images_is_asked_about_and_not_sent_to_the_preview()
    {
        Robolectric.setupContentProvider(MediaProvider.class, AUTHORITY);
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD, new String[]{"image/svg+xml"},
                                                  new ClipData.Item(SVG)).build();
        assertNull("nothing is left for the field", receivedAsking(payload));
        assertTrue("nothing goes to the preview", sent.isEmpty());
        assertEquals(Collections.singletonList(SVG), asked);
    }

    @Test
    public void a_pasted_svg_of_a_clip_that_does_not_say_what_it_holds_is_asked_about_and_not_pasted_as_text()
    {
        Robolectric.setupContentProvider(MediaProvider.class, AUTHORITY);
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                  new String[]{ClipDescription.MIMETYPE_TEXT_URILIST},
                                                  new ClipData.Item(NAMED)).build();
        assertNull("the field pastes no text of it", receivedAsking(payload));
        assertTrue(sent.isEmpty());
        assertEquals(Collections.singletonList(NAMED), asked);
    }

    @Test
    public void a_photo_pasted_with_an_svg_goes_to_the_preview_and_the_svg_is_asked_about()
    {
        Robolectric.setupContentProvider(MediaProvider.class, AUTHORITY);
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD,
                                                  new String[]{"image/jpeg", "image/svg+xml"},
                                                  new ClipData.Item(PHOTO), new ClipData.Item(SVG)).build();
        assertNull(receivedAsking(payload));
        assertEquals(Collections.singletonList(Collections.singletonList(PHOTO)), sent);
        assertEquals(Collections.singletonList(SVG), asked);
    }

    @Test
    public void two_svgs_pasted_together_are_asked_about_one_by_one()
    {
        Robolectric.setupContentProvider(MediaProvider.class, AUTHORITY);
        final ContentInfoCompat payload = payload(ContentInfoCompat.SOURCE_CLIPBOARD, new String[]{"image/svg+xml"},
                                                  new ClipData.Item(SVG), new ClipData.Item(SVG_TOO)).build();
        assertNull(receivedAsking(payload));
        assertEquals("the second waits until the question of the first is closed", Collections.singletonList(SVG),
                     asked);
        nexts.get(0).run();
        assertEquals(Arrays.asList(SVG, SVG_TOO), asked);
        // A question closed twice asks about the next one once; after the last nothing is asked.
        nexts.get(0).run();
        nexts.get(1).run();
        assertEquals(Arrays.asList(SVG, SVG_TOO), asked);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void the_field_offers_keyboards_images_and_videos_and_hands_what_it_receives_to_the_preview()
    {
        final EditText field = new EditText(context);
        ComposerMediaPaste.attach(field, sent::add);
        assertArrayEquals(new String[]{"image/*", "video/*"}, ViewCompat.getOnReceiveContentMimeTypes(field));

        final ContentInfoCompat gif = payload(ContentInfoCompat.SOURCE_INPUT_METHOD, new String[]{"image/gif"},
                                              new ClipData.Item(PHOTO)).build();
        assertNull(ViewCompat.performReceiveContent(field, gif));
        assertEquals(Collections.singletonList(Collections.singletonList(PHOTO)), sent);
    }

    /**
     * Both chats send the photos and videos pasted into their field through the preview, and ask about an SVG pasted
     * as about a document picked with File (AirFileSendQuestion), the next once the question is closed.
     */
    @Test
    public void both_chats_send_what_is_pasted_into_their_field_through_the_preview()
    {
        final String chat = bare(read(JAVA + "MessageListActivity.java"));
        assertTrue(chat.contains("ChatReplyPreviewController.bind(this,ml_new_message);"
                                 + "ComposerMediaPaste.attach(ml_new_message,newComposerMediaPaste.Sink(){"
                                 + "@Overridepublicvoidsend(finalList<Uri>uris){sendPickedMediaToPreview(uris);}"
                                 + "@Overridepublicvoidask(finalUrifile,finalRunnablenext){askPastedFile(file,next);}"
                                 + "});"));
        assertAskedAsAFile(chat, "AirFileSendQuestion.askThen(this,file,null,()->{prepareFriendMediaSendContext();",
                           "add_attachment(this,data,data,-1,true);");
        final String group = bare(read(JAVA + "GroupMessageListActivity.java"));
        assertTrue(group.contains("ChatReplyPreviewController.bind(this,ml_new_group_message);"
                                  + "ComposerMediaPaste.attach(ml_new_group_message,newComposerMediaPaste.Sink(){"
                                  + "@Overridepublicvoidsend(finalList<Uri>uris){sendPickedMediaToGroup(uris);}"
                                  + "@Overridepublicvoidask(finalUrifile,finalRunnablenext){askPastedFile(file,next);}"
                                  + "});"));
        assertAskedAsAFile(group, "AirFileSendQuestion.askThen(this,file,group_id,()->{prepareGroupMediaSendContext();",
                           "add_attachment_ngc(this,data,data,group_id,true);");
    }

    /** The question of an SVG pasted: its Send sends it byte for byte, and the next is asked once it is closed. */
    private static void assertAskedAsAFile(final String chat, final String question, final String send)
    {
        final int method = chat.indexOf("privatevoidaskPastedFile(finalUrifile,finalRunnablenext){");
        final int ask = chat.indexOf(question, method);
        final int asFile = chat.indexOf("OutgoingMedia.sendingAsFiles(java.util.Collections.singleton(file),()->{"
                                        + send + "});", ask);
        final int next = chat.indexOf("},next);", asFile);
        assertTrue(chat.substring(Math.max(method, 0), Math.min(chat.length(), Math.max(method, 0) + 900)),
                   method > 0 && ask > method && asFile > ask && next > asFile);
    }

    private static String bare(final String source)
    {
        return source.replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}

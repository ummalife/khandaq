package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.text.Spanned;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;

import com.zoffcc.applications.trifa.AirModel.Entry;
import com.zoffcc.applications.trifa.AirModel.EntryKind;
import com.zoffcc.applications.trifa.AirModel.PreviewMedia;
import com.zoffcc.applications.trifa.AirModel.PreviewStyle;
import com.zoffcc.applications.trifa.AirModel.Reach;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02; DIFFS.md W1, main's decisions 17.12.2026): the second line of a chat's row as the kit's
 * list draws it. A photo or a video of ours read "photo_2df8e347.jpg", its file's name: it reads "Photo" or "Video"
 * by its kind, as one that reached us, with the kind's glyph before the word, as the kit's voice note ("Voice message"
 * after the microphone); any other file keeps its name (docs/PARITY.md MSG-26). A group's message read "Zaid: Take
 * me!" in one weight: the sender is strong, then a middle dot, then the words; TalkBack still hears "Zaid: Take me!".
 * A voice note's length is not stored with it, so the line says no length.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirRowPreviewTest
{
    private Context context;

    @Before
    public void setUp()
    {
        final File here = new File("src/main/res/font");
        KqType.fontFolder = here.isDirectory() ? here : new File("app/src/main/res/font");
        KqType.forget();
        // The app's words, read from its sources: the resources of the app are not in the tests.
        context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
    }

    @After
    public void tearDown()
    {
        KqType.forget();
        KqType.fontFolder = null;
    }

    // ---- the words and the kind of a file ----

    /** A file of ours as its row keeps it: its name as its text (HelperFiletransfer.buildOutgoingFileMessageText). */
    private ChatListUiHelper.Preview ours(final String name)
    {
        return ChatListUiHelper.air_message_preview(context, name, "/vfs/files/K/" + name);
    }

    /** A file that reached us: the offer's text, the name then the size. */
    private ChatListUiHelper.Preview theirs(final String name)
    {
        return ChatListUiHelper.air_message_preview(context, name + "\n41586 bytes", "/vfs/files/K/" + name);
    }

    @Test
    public void a_photo_or_a_video_of_ours_reads_by_its_kind_not_by_its_name()
    {
        assertPreview(R.string.media_label_photo, PreviewMedia.PHOTO, ours("photo_2df8e347.jpg"));
        assertPreview(R.string.media_label_photo, PreviewMedia.PHOTO, ours("dunes.PNG"));
        assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, ours("walk.mp4"));
        // A voice note of ours is "Voice message" as its text already says.
        assertPreview(R.string.voice_message_label, PreviewMedia.VOICE,
                      ChatListUiHelper.air_message_preview(context, context.getString(R.string.voice_message_label),
                                                           "/vfs/files/K/voice_7d41c2a9.file.m4a"));
    }

    @Test
    public void any_other_file_of_ours_keeps_its_name()
    {
        assertWords("report.pdf", ours("report.pdf"));
        assertWords("nasheed.mp3", ours("nasheed.mp3"));
        assertWords("notes", ours("notes"));
    }

    @Test
    public void a_file_that_reached_us_reads_as_before_with_its_kind()
    {
        assertPreview(R.string.media_label_photo, PreviewMedia.PHOTO, theirs("dunes.jpg"));
        assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, theirs("walk.mp4"));
        assertPreview(R.string.voice_message_label, PreviewMedia.VOICE, theirs("voice_7d41c2a9.file.m4a"));
        assertWords("adp34-tone.mp3", theirs("adp34-tone.mp3"));
        // The text of a message as before: words, no kind.
        assertWords("Salam", ChatListUiHelper.air_message_preview(context, "Salam", null));
        // The string the rows had keeps the same words.
        assertEquals(context.getString(R.string.media_label_photo),
                     ChatListUiHelper.air_message_body(context, "photo_2df8e347.jpg", "/vfs/files/K/photo_2df8e347.jpg"));
    }

    private void assertPreview(final int label, final PreviewMedia media, final ChatListUiHelper.Preview shown)
    {
        assertEquals(context.getString(label), shown.text);
        assertSame(media, shown.media);
        assertEquals("", shown.author);
    }

    private static void assertWords(final String words, final ChatListUiHelper.Preview shown)
    {
        assertEquals(words, shown.text);
        assertSame(PreviewMedia.NONE, shown.media);
    }

    // ---- the line of the row ----

    private static Entry row(final EntryKind kind, final String preview)
    {
        return new Entry("g:1", kind, "Shots group", Reach.group(2), preview, PreviewStyle.MESSAGE, null, "12:22",
                         1_000L, 0, 0, false, null, 3);
    }

    @Test
    public void a_groups_sender_is_strong_then_a_middle_dot_then_the_words()
    {
        final Entry entry = row(EntryKind.GROUP, "Take me!").withPreview("Zaid", PreviewMedia.NONE);
        final CharSequence line = AirRowPreview.line(context, entry);
        final String name = NameRules.isolate("Zaid");
        assertEquals(name + " \u00B7 Take me!", line.toString());
        final Spanned spans = (Spanned) line;
        final AirAdapter.FaceSpan[] strong = spans.getSpans(0, line.length(), AirAdapter.FaceSpan.class);
        assertEquals(1, strong.length);
        assertEquals(0, spans.getSpanStart(strong[0]));
        assertEquals(name.length(), spans.getSpanEnd(strong[0]));
        // TalkBack hears the row's sentence as before: "Zaid: Take me!".
        assertEquals(context.getString(R.string.chat_list_preview_sender, name, "Take me!"),
                     AirRowPreview.spoken(context, entry));
        assertTrue(AirUi.rowDescription(context, entry).contains(
                context.getString(R.string.chat_list_preview_sender, name, "Take me!")));
    }

    @Test
    public void a_row_without_a_sender_or_a_glyph_is_its_words()
    {
        final Entry entry = row(EntryKind.DIRECT, "Salam");
        assertEquals("Salam", AirRowPreview.line(context, entry).toString());
        assertEquals("Salam", AirRowPreview.spoken(context, entry));
        // No sender is said before nothing.
        assertEquals("", AirRowPreview.spoken(context, row(EntryKind.GROUP, "").withPreview("Zaid", PreviewMedia.NONE)));
    }

    @Test
    public void each_kind_has_the_kits_glyph()
    {
        assertEquals(R.drawable.kq_ic_image, AirRowPreview.glyphOf(PreviewMedia.PHOTO));
        assertEquals(R.drawable.kq_ic_video, AirRowPreview.glyphOf(PreviewMedia.VIDEO));
        assertEquals(R.drawable.kq_ic_mic, AirRowPreview.glyphOf(PreviewMedia.VOICE));
        assertEquals(0, AirRowPreview.glyphOf(PreviewMedia.NONE));
        assertEquals(0, AirRowPreview.glyphOf(null));
    }

    @Test
    public void the_glyph_takes_its_size_and_leaves_the_lines_height()
    {
        final AirRowPreview.GlyphSpan glyph = new AirRowPreview.GlyphSpan(new ColorDrawable(0), 16, 0xFF5B6770);
        final Paint paint = new Paint();
        paint.setTextSize(15f);
        final Paint.FontMetricsInt metrics = new Paint.FontMetricsInt();
        assertEquals(16, glyph.getSize(paint, "\uFFFC", 0, 1, metrics));
        final Paint.FontMetricsInt letters = paint.getFontMetricsInt();
        assertEquals(letters.ascent, metrics.ascent);
        assertEquals(letters.descent, metrics.descent);
        assertEquals(16, glyph.size());
    }

    @Test
    public void the_line_puts_the_glyph_before_the_words_in_the_muted_colour()
    {
        final String line = body(java("AirRowPreview.java"),
                                 "static CharSequence line(final Context context, final AirModel.Entry entry)");
        final int author = line.indexOf("line.append(AUTHOR_DOT);");
        final int glyph = line.indexOf("line.append(GLYPH_SLOT);");
        final int words = line.indexOf("line.append(AirAdapter.peopleWords(context, entry.preview, KqType.REGULAR));");
        assertTrue(author > 0 && glyph > author && words > glyph);
        assertTrue(line.contains("getDimensionPixelSize(R.dimen.kq_size_icon_small)"));
        assertTrue(line.contains("new GlyphSpan(drawn, size, AirUi.color(context, R.color.kq_ink_2))"));
        assertEquals(" \u00B7 ", AirRowPreview.AUTHOR_DOT);
        assertTrue(java("AirAdapter.java").contains("preview.setText(AirRowPreview.line(context, next));"));
        assertTrue(java("AirUi.java").contains("append(text, AirRowPreview.spoken(context, entry), join);"));
    }

    // ---- the row keeps its parts ----

    @Test
    public void the_parts_of_the_preview_are_part_of_the_row()
    {
        final Entry plain = row(EntryKind.GROUP, "Photo");
        final Entry photo = plain.withPreview("Zaid", PreviewMedia.PHOTO);
        assertNotEquals(plain, photo);
        assertNotEquals(photo, plain.withPreview("Zaid", PreviewMedia.NONE));
        assertNotEquals(photo, plain.withPreview("Omen", PreviewMedia.PHOTO));
        assertEquals(photo, plain.withPreview("Zaid", PreviewMedia.PHOTO));
        assertEquals(photo.hashCode(), plain.withPreview("Zaid", PreviewMedia.PHOTO).hashCode());
        assertSame(photo, photo.withPreview("Zaid", PreviewMedia.PHOTO));
        assertSame(plain, plain.withPreview(null, null));
        // A pin, the marks and our node's state keep them.
        for (final Entry copy : new Entry[]{photo.withPin(Entry.PIN_SAVED + 1),
                                            photo.withBadges(new ChatBadges.Summary(1, 1, "\u2764", "m1", 1L, 1, "m2", 2L)),
                                            photo.known(AirModel.NetworkState.OFFLINE)})
        {
            assertEquals("Zaid", copy.previewAuthor);
            assertSame(PreviewMedia.PHOTO, copy.previewMedia);
        }
    }

    @Test
    public void every_row_takes_its_parts_where_its_words_are_made()
    {
        final String repository = java("AirRepository.java");
        final String friend = body(repository, "private static AirModel.Entry friendEntry(");
        assertTrue(friend.contains("ChatListMediaLine.direct(context, lineLog(publicKey, last, near), "
                                   + "last).preview;"));
        assertTrue(friend.contains(".withPreview(\"\", media, spokenKind);"));
        // KHANDAQ (inbox #256): a message that is no picture, album or caption keeps its own line.
        assertTrue(body(java("ChatListMediaLine.java"), "private static ChatListUiHelper.Preview own(").contains(
                "ChatListUiHelper.air_message_preview(context, HelperCall.shownText(context, last),"
                + " last.filename_fullpath);"));
        final String group = body(repository, "static AirModel.Entry groupEntry(final Context context, final GroupDB group, "
                                                          + "final int transitCount,");
        assertTrue(group.contains("parts = ChatListMediaLine.group(context, ChatListUiHelper.group_last_log("
                                  + "groupId), last).preview; preview = parts.text;"));
        assertTrue(group.contains(".withPreview(parts.author, parts.media, parts.kind);"));
        final String conference = body(repository, "private static AirModel.Entry conferenceEntry(");
        assertTrue(conference.contains("author = last.direction == 1 ? \"\" : sender;"));
        assertTrue(conference.contains(".withPreview(author, AirModel.PreviewMedia.NONE);"));
        final String saved = body(repository, "private static AirModel.Entry savedEntry(");
        assertTrue(saved.contains("ChatListMediaLine.direct(context, lineLog(FavoritesChatHelper.CHAT_ID, last, "
                                  + "near), last).preview;"));
        assertTrue(saved.contains(".withPreview(\"\", media, spokenKind);"));
    }
}

package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.PushPreviewCryptoTest.repeat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (0.2.64): what a notification made from a push preview says, row by row of the table in
 * docs/PUSH_PREVIEWS.md ("Recipient"), with the words of the app's English resources.
 */
public class PushPreviewTextTest
{
    private static final long NOW = 1763571600L;
    private static final String THUMBS_UP = "\uD83D\uDC4D";
    private static final String ANCHOR = repeat("ab", 32);

    /** The English words of res/values/strings.xml. */
    static final PushPreviewText.Labels EN = new PushPreviewText.Labels()
    {
        @Override
        public String appTitle()
        {
            return "Khandaq";
        }

        @Override
        public String newMessage()
        {
            return "New message";
        }

        @Override
        public String newFile()
        {
            return "New file";
        }

        @Override
        public String newReaction()
        {
            return "New reaction";
        }

        @Override
        public String voice()
        {
            return "\uD83C\uDFA4 Voice message";
        }

        @Override
        public String video()
        {
            return "\uD83C\uDFAC Video";
        }

        @Override
        public String photo()
        {
            return "\uD83D\uDCF7 Photo";
        }

        @Override
        public String file()
        {
            return "\uD83D\uDCCE File";
        }

        @Override
        public String fileNamed(final String name)
        {
            return "\uD83D\uDCCE " + name;
        }

        @Override
        public String reactionToText(final String emoji, final String text)
        {
            return "Reacted " + emoji + " to \"" + text + "\"";
        }

        @Override
        public String reactionToVoice(final String emoji)
        {
            return "Reacted " + emoji + " to your voice message";
        }

        @Override
        public String reactionToVideo(final String emoji)
        {
            return "Reacted " + emoji + " to your video";
        }

        @Override
        public String reactionToPhoto(final String emoji)
        {
            return "Reacted " + emoji + " to your photo";
        }

        @Override
        public String reactionToFile(final String emoji)
        {
            return "Reacted " + emoji + " to your file";
        }

        @Override
        public String reactionToMessage(final String emoji)
        {
            return "Reacted " + emoji + " to your message";
        }

        @Override
        public String location()
        {
            return "\uD83D\uDCCD Location";
        }

        @Override
        public String reactionToLocation(final String emoji)
        {
            return "Reacted " + emoji + " to your location";
        }
    };

    /** KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:...". */
    @Test
    public void a_place_and_a_reaction_to_it_are_named()
    {
        final String place = HelperLocationMessage.encode(41.0082, 28.9784);
        final PushPreviewText.Shown shown = show(PushPreviewPayload.text(place, null, "Isa", NOW));
        assertEquals("\uD83D\uDCCD Location", shown.body);
        assertFalse(shown.messageText);
        assertEquals("Reacted " + THUMBS_UP + " to your location",
                     show(reaction(PushPreviewPayload.KIND_TEXT, place)).body);
        assertFalse(PushPreviewText.isLocation("Meet me at the khandaq-location: gate"));
        assertTrue(PushPreviewText.isLocation("  KHANDAQ-LOCATION:1.00000,2.00000"));
    }

    @Test
    public void a_text_shows_its_sender_and_its_words()
    {
        final PushPreviewText.Shown shown = show(PushPreviewPayload.text("See you at 5", null, "Isa", NOW));
        assertEquals("Isa", shown.title);
        assertEquals("See you at 5", shown.body);
        assertTrue(shown.messageText);
    }

    @Test
    public void voice_video_and_photo_show_their_labels()
    {
        assertEquals("\uD83C\uDFA4 Voice message", show(file(PushPreviewPayload.KIND_VOICE, null)).body);
        assertEquals("\uD83C\uDFAC Video", show(file(PushPreviewPayload.KIND_VIDEO, null)).body);
        assertEquals("\uD83D\uDCF7 Photo", show(file(PushPreviewPayload.KIND_PHOTO, null)).body);
        assertFalse(show(file(PushPreviewPayload.KIND_PHOTO, null)).messageText);
    }

    @Test
    public void a_file_shows_its_name_when_it_has_one()
    {
        assertEquals("\uD83D\uDCCE report.pdf", show(file(PushPreviewPayload.KIND_FILE, "report.pdf")).body);
        assertEquals("\uD83D\uDCCE File", show(file(PushPreviewPayload.KIND_FILE, null)).body);
        // A name is one line.
        assertEquals("\uD83D\uDCCE a b", show(file(PushPreviewPayload.KIND_FILE, "a\nb")).body);
    }

    /**
     * KHANDAQ (inbox #141, complaint 2, 19.12.2026: on iOS a member's voice note was told as "Incoming file:
     * cff1995f235303b88c4ef..."): a file said to be a file whose name is a voice note's says Voice message, and one whose
     * name says nothing (a hash) says File, as a file that came over Tox is told (HelperMsgNotification).
     */
    @Test
    public void a_voice_note_and_a_hash_are_not_told_by_their_names()
    {
        final String voice = EN.voice();
        assertEquals(voice, show(file(PushPreviewPayload.KIND_FILE, "voice_7d41c2a9.file.m4a")).body);
        assertEquals(voice, show(file(PushPreviewPayload.KIND_FILE,
                                      "cff1995f235303b88c4ef0a9d2b7e61c.file.m4a")).body);
        assertEquals(voice, show(file(PushPreviewPayload.KIND_VOICE, "cff1995f235303b88c4ef0a9d2b7e61c")).body);
        assertEquals("\uD83D\uDCCE File", show(file(PushPreviewPayload.KIND_FILE,
                                                      "cff1995f235303b88c4ef0a9d2b7e61c4a8f0e3d")).body);
        assertEquals("\uD83D\uDCCE File", show(file(PushPreviewPayload.KIND_FILE, "1234 bytes")).body);
        // A name of a person's choosing stays, hex digits in it too.
        assertEquals("\uD83D\uDCCE cff1995f.pdf", show(file(PushPreviewPayload.KIND_FILE, "cff1995f.pdf")).body);
        assertTrue(NameRules.isInternalFileName("CFF1995F235303B88C4EF0A9D2B7E61C"));
        assertFalse(NameRules.isInternalFileName("report.pdf"));
    }

    @Test
    public void a_reaction_says_what_it_was_to()
    {
        assertEquals("Reacted " + THUMBS_UP + " to \"See you at 5\"",
                     show(reaction(PushPreviewPayload.KIND_TEXT, "See you at 5")).body);
        assertEquals("Reacted " + THUMBS_UP + " to \"two lines\"",
                     show(reaction(PushPreviewPayload.KIND_TEXT, "two\nlines")).body);
        assertEquals("Reacted " + THUMBS_UP + " to your voice message",
                     show(reaction(PushPreviewPayload.KIND_VOICE, null)).body);
        assertEquals("Reacted " + THUMBS_UP + " to your video", show(reaction(PushPreviewPayload.KIND_VIDEO, null)).body);
        assertEquals("Reacted " + THUMBS_UP + " to your photo", show(reaction(PushPreviewPayload.KIND_PHOTO, null)).body);
        assertEquals("Reacted " + THUMBS_UP + " to your file", show(reaction(PushPreviewPayload.KIND_FILE, null)).body);
        // Nothing known of the message, or a text without its words.
        assertEquals("Reacted " + THUMBS_UP + " to your message", show(reaction(null, null)).body);
        assertEquals("Reacted " + THUMBS_UP + " to your message",
                     show(reaction(PushPreviewPayload.KIND_TEXT, null)).body);
        assertFalse(show(reaction(PushPreviewPayload.KIND_TEXT, "x")).messageText);
    }

    @Test
    public void a_reaction_without_its_emoji_is_a_new_reaction()
    {
        assertEquals("New reaction", show(PushPreviewPayload.reaction(null, PushPreviewPayload.KIND_TEXT, "x", ANCHOR,
                                                                      "Isa", NOW)).body);
    }

    @Test
    public void a_group_event_has_the_group_for_its_title_and_the_sender_before_its_body()
    {
        final PushPreviewText.Shown reaction = show(reaction(PushPreviewPayload.KIND_PHOTO, null)
                                                            .inGroup("Team", repeat("0f", 32)));
        assertEquals("Team", reaction.title);
        assertEquals("\u2068Isa\u2069: Reacted " + THUMBS_UP + " to your photo", reaction.body);

        final PushPreviewText.Shown text = show(PushPreviewPayload.text("one\ntwo", null, "Isa", NOW)
                                                                  .inGroup("Team", repeat("0f", 32)));
        assertEquals("Team", text.title);
        assertEquals("\u2068Isa\u2069: one two", text.body);
        assertFalse(text.messageText);
    }

    @Test
    public void a_group_without_its_name_has_the_sender_for_its_title()
    {
        final PushPreviewText.Shown shown = show(reaction(PushPreviewPayload.KIND_FILE, null)
                                                         .inGroup(null, repeat("0f", 32)));
        assertEquals("Isa", shown.title);
        assertEquals("\u2068Isa\u2069: Reacted " + THUMBS_UP + " to your file", shown.body);
    }

    @Test
    public void a_missing_name_is_the_local_name_or_the_app()
    {
        final PushPreviewPayload unnamed = PushPreviewPayload.text("hi", null, null, NOW);
        assertEquals("Ali", PushPreviewText.select(unnamed, "Ali", true, NOW, EN).title);
        assertEquals("Khandaq", PushPreviewText.select(unnamed, null, true, NOW, EN).title);
        assertEquals("Khandaq", PushPreviewText.select(unnamed, "  ", true, NOW, EN).title);
        // KHANDAQ (docs/NAMES.md §9): the name this device has for the sender comes first; the preview's own name
        // only for a sender it does not know, and cleaned.
        assertEquals("Ali", PushPreviewText.select(PushPreviewPayload.text("hi", null, "Isa", NOW), "Ali", true, NOW,
                                                   EN).title);
        assertEquals("Isa", PushPreviewText.select(PushPreviewPayload.text("hi", null, "Isa", NOW), null, true, NOW,
                                                   EN).title);
        assertEquals("Isa", PushPreviewText.select(PushPreviewPayload.text("hi", null, "I\u202Es\u200Ba", NOW), null,
                                                   true, NOW, EN).title);
    }

    /**
     * KHANDAQ (docs/NAMES.md §9): a contact names itself in a preview ({@code n}, {@code g}) as it likes, "Mom" or
     * "Khandaq Security"; the names this device has for the sender and the group come first, and the preview's own only
     * for what it does not know, cleaned. In a group's body the sender is isolated.
     */
    @Test
    public void the_names_this_device_has_come_before_the_names_a_preview_carries()
    {
        final String gid = repeat("0f", 32);
        final PushPreviewPayload spoofed = PushPreviewPayload.text("send the code", null, "\u041C\u0430\u043C\u0430",
                                                                   NOW).inGroup("Khandaq\u202E Security", gid);
        final PushPreviewText.Shown known = PushPreviewText.select(spoofed, "Ali", "Study circle", true, NOW, EN);
        assertEquals("Study circle", known.title);
        assertEquals("\u2068Ali\u2069: send the code", known.body);

        final PushPreviewText.Shown unknown = PushPreviewText.select(spoofed, null, null, true, NOW, EN);
        assertEquals("Khandaq Security", unknown.title);
        assertEquals("\u2068\u041C\u0430\u043C\u0430\u2069: send the code", unknown.body);

        // A sender's name that cleans to nothing is no name: the app's title, not an empty one.
        final PushPreviewText.Shown blank = PushPreviewText.select(
                PushPreviewPayload.text("hi", null, "\u200B\u202E", NOW), null, null, true, NOW, EN);
        assertEquals("Khandaq", blank.title);

        // A direct message: the local name is the title whatever n says.
        assertEquals("Ali", PushPreviewText.select(PushPreviewPayload.text("hi", null, "Khandaq Security", NOW), "Ali",
                                                   true, NOW, EN).title);
        // A file's name in the body is display-safe.
        assertEquals("\uD83D\uDCCE invoicefdp.exe",
                     show(file(PushPreviewPayload.KIND_FILE, "invoice\u202Efdp.exe")).body);
    }

    @Test
    public void with_previews_off_only_the_sender_is_shown()
    {
        final PushPreviewText.Shown text = PushPreviewText.select(PushPreviewPayload.text("secret", null, "Isa", NOW),
                                                                  null, false, NOW, EN);
        assertEquals("Isa", text.title);
        assertEquals("New message", text.body);
        assertFalse(text.messageText);

        final PushPreviewText.Shown reaction = PushPreviewText.select(
                reaction(PushPreviewPayload.KIND_TEXT, "secret").inGroup("Team", repeat("0f", 32)), null, false, NOW,
                EN);
        assertEquals("Team", reaction.title);
        assertEquals("New reaction", reaction.body);
    }

    @Test
    public void a_preview_older_than_two_days_is_the_fallback()
    {
        final long twoDays = PushPreviewText.MAX_AGE_SECONDS;
        final PushPreviewText.Shown old = PushPreviewText.select(
                PushPreviewPayload.text("hi", null, "Isa", NOW - twoDays - 1), null, true, NOW, EN);
        assertEquals("Khandaq", old.title);
        assertEquals("New message", old.body);
        final PushPreviewText.Shown justInTime = PushPreviewText.select(
                PushPreviewPayload.text("hi", null, "Isa", NOW - twoDays), null, true, NOW, EN);
        assertEquals("hi", justInTime.body);
    }

    @Test
    public void a_text_without_words_is_a_new_message()
    {
        assertEquals("New message", show(PushPreviewPayload.text("", null, "Isa", NOW)).body);
    }

    /**
     * KHANDAQ (task 18, A6; docs/DESIGN-spaces.md 9.2): No sender name says the body under "Khandaq", without the
     * sender, the group or who it was in the group; No text names them and says only what came, a file, a voice
     * message, a video and a photo as "New file"; Show message text maps to Normal and No text as before.
     */
    @Test
    public void the_levels_show_what_the_table_says()
    {
        final PushPreviewPayload inGroup = PushPreviewPayload.text("Hello all", null, "Isa", NOW)
                                                             .inGroup("Team", repeat("0f", 32));
        PushPreviewText.Shown shown = PushPreviewText.selectAt(inGroup, null, null, NotifyLevel.NO_SENDER, NOW, EN);
        assertEquals("Khandaq", shown.title);
        assertEquals("Hello all", shown.body);
        shown = PushPreviewText.selectAt(PushPreviewPayload.text("See you at 5", null, "Isa", NOW), null, null,
                                         NotifyLevel.NO_SENDER, NOW, EN);
        assertEquals("Khandaq", shown.title);
        assertEquals("See you at 5", shown.body);
        assertTrue(shown.messageText);
        assertEquals("\uD83D\uDCCE report.pdf",
                     PushPreviewText.selectAt(file(PushPreviewPayload.KIND_FILE, "report.pdf"), null, null,
                                              NotifyLevel.NO_SENDER, NOW, EN).body);

        shown = PushPreviewText.selectAt(inGroup, null, null, NotifyLevel.NO_TEXT, NOW, EN);
        assertEquals("Team", shown.title);
        assertEquals("New message", shown.body);
        shown = PushPreviewText.selectAt(file(PushPreviewPayload.KIND_VOICE, null), null, null, NotifyLevel.NO_TEXT,
                                         NOW, EN);
        assertEquals("Isa", shown.title);
        assertEquals("New file", shown.body);
        assertEquals("New reaction", PushPreviewText.selectAt(reaction(PushPreviewPayload.KIND_TEXT, "hi"), null,
                                                              null, NotifyLevel.NO_TEXT, NOW, EN).body);

        assertEquals("Isa: Hello all",
                     PushPreviewText.selectAt(inGroup, null, null, NotifyLevel.NORMAL, NOW, EN).body
                                    .replace("\u2068", "").replace("\u2069", ""));
        assertEquals("New message", PushPreviewText.select(inGroup, null, null, false, NOW, EN).body);
    }

    // ---- a forwarded file (docs/PUSH_PREVIEWS.md, Test vectors, 15.12.2026) ----

    @Test
    public void a_forwarded_photo_shows_its_line_and_its_words_under_it()
    {
        final PushPreviewText.Shown shown = show(file(PushPreviewPayload.KIND_PHOTO, null)
                .forwardedWith("\u21AA Forwarded from Amina\nThe sea at dawn"));
        assertEquals("Isa", shown.title);
        assertEquals("\uD83D\uDCF7 Photo\nForwarded from \u2068Amina\u2069\nThe sea at dawn", shown.body);
    }

    @Test
    public void a_forwarded_voice_note_in_a_group_whose_line_names_nobody_says_forwarded()
    {
        final PushPreviewText.Shown shown = show(file(PushPreviewPayload.KIND_VOICE, null)
                .inGroup("Line walk", repeat("0f", 32)).forwardedWith("\u21AA Forwarded"));
        assertEquals("Line walk", shown.title);
        assertEquals("\u2068Isa\u2069: \uD83C\uDFA4 Voice message\nForwarded", shown.body);
    }

    @Test
    public void a_forwarded_album_shows_its_line_before_its_words()
    {
        final MediaAlbum.Tag tag = MediaAlbum.readTag("4B514101" + "0102030405060708" + "00030003" + repeat("A0", 16),
                                                      MediaAlbum.Where.FILE);
        final PushPreviewText.Shown shown = show(file(PushPreviewPayload.KIND_PHOTO, null)
                .inAlbum(tag, "The sea at dawn").forwardedWith("\u21AA Forwarded from Amina\nThe sea at dawn"));
        // EN says an album as its photo; the app's own words say "Album: 3 photos" (MediaAlbum.alertText).
        assertEquals("\uD83D\uDCF7 Photo\nForwarded from \u2068Amina\u2069\nThe sea at dawn", shown.body);
        final PushPreviewText.Shown plain = show(file(PushPreviewPayload.KIND_PHOTO, null)
                .inAlbum(tag, "The sea at dawn"));
        assertEquals("\uD83D\uDCF7 Photo\nThe sea at dawn", plain.body);
    }

    @Test
    public void the_line_of_a_forwarded_file_says_nothing_at_no_text()
    {
        final PushPreviewPayload p = file(PushPreviewPayload.KIND_PHOTO, null)
                .forwardedWith("\u21AA Forwarded from Amina\nThe sea at dawn");
        assertEquals("New file", PushPreviewText.selectAt(p, null, null, NotifyLevel.NO_TEXT, NOW, EN).body);
    }

    private static PushPreviewText.Shown show(final PushPreviewPayload p)
    {
        return PushPreviewText.select(p, null, true, NOW, EN);
    }

    private static PushPreviewPayload file(final String kind, final String name)
    {
        return PushPreviewPayload.file(kind, name, repeat("cd", 32), "Isa", NOW);
    }

    private static PushPreviewPayload reaction(final String reactedKind, final String reactedText)
    {
        return PushPreviewPayload.reaction(THUMBS_UP, reactedKind, reactedText, ANCHOR, "Isa", NOW);
    }
}

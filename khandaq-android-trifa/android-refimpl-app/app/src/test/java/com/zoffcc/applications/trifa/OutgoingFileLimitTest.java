package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14): a video of 300 to 500 MB picked to send got "no reaction": the sound of a send played, nothing
 * came into the chat, and a grey line under the field said "File is too large." for six seconds, without the size or
 * the limit. A file over the limit is now refused before the sound, on a sheet that names it, its size and the limit,
 * on every way a file is picked; the limit in the words is worked out from the cap.
 */
public class OutgoingFileLimitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final long MIB = 1024L * 1024L;
    private static final long GIB = 1024L * MIB;

    @Test
    public void a_person_and_a_group_take_up_to_2_gib()
    {
        // docs/LARGE-FILES.md section 2: one cap of 2 GiB; a group file over 200 MiB goes as v2 (MED-16, 0.2.112).
        assertEquals(2L * GIB, TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES);
        assertEquals(LargeFileRules.CAP_BYTES, TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES);
        assertEquals(TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES, OutgoingFileLimit.capBytes(false));
        assertEquals(TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES, TRIFAGlobals.MAX_ALLOWED_INCOMING_FILESIZE_BYTES);
        assertEquals(2L * GIB, OutgoingFileLimit.capBytes(true));
        assertEquals(LargeFileRules.CAP_BYTES, OutgoingFileLimit.capBytes(true));
        // Up to the v1 cap it still goes as v1, which every member takes.
        assertEquals(200L * MIB, LargeFileRules.V1_GROUP_CAP_BYTES);
    }

    @Test
    public void a_file_over_the_cap_is_too_large_and_one_of_unknown_size_is_left_to_the_send()
    {
        for (final boolean group : new boolean[]{false, true})
        {
            final long cap = OutgoingFileLimit.capBytes(group);
            assertFalse(OutgoingFileLimit.tooLarge(cap, group));
            assertTrue(OutgoingFileLimit.tooLarge(cap + 1L, group));
            // The videos of the report: 300 and 500 MB, too large for a group until v2 sending (MED-16).
            assertFalse(OutgoingFileLimit.tooLarge(300L * 1_000_000L, group));
            assertFalse(OutgoingFileLimit.tooLarge(500L * 1_000_000L, group));
            assertFalse(OutgoingFileLimit.tooLarge(0L, group));
            assertFalse(OutgoingFileLimit.tooLarge(-1L, group));
        }
    }

    @Test
    public void the_limit_in_the_words_follows_the_cap()
    {
        assertEquals(200_000_000L, OutgoingFileLimit.shownBytes(200L * MIB));
        assertEquals(2_000_000_000L, OutgoingFileLimit.shownBytes(2L * GIB));
        assertEquals(4_000_000_000L, OutgoingFileLimit.shownBytes(4L * GIB));
        assertEquals(1_536_000_000L, OutgoingFileLimit.shownBytes(1536L * MIB));
        assertEquals(12_345L, OutgoingFileLimit.shownBytes(12_345L));
        // Never more than the cap: what the words allow goes.
        for (final long cap : new long[]{200L * MIB, 1536L * MIB, 2L * GIB, 12_345L})
        {
            assertTrue(OutgoingFileLimit.shownBytes(cap) <= cap);
        }
        // The hint of a group says the same limit as its refusal.
        assertEquals(OutgoingFileLimit.shownBytes(OutgoingFileLimit.capBytes(true)), AirByteSize.GROUP_LIMIT_BYTES);
        assertEquals(2_000_000_000L, AirByteSize.GROUP_LIMIT_BYTES);
    }

    @Test
    public void the_refusal_names_the_file_its_size_and_the_limit_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "The file wasn\\'t sent", "\u2068video.mp4\u2069 (412.3 MB) is too large: a file can be up to 200 MB."},
                {"values-ru", "Файл не отправлен", "\u2068video.mp4\u2069 (412.3 MB) слишком большой: можно отправить файл до 200 MB."},
                {"values-ar", "لم يُرسَل الملف", "\u2068video.mp4\u2069 (412.3 MB) كبير جدًا: يمكن إرسال ملف حتى 200 MB."},
                {"values-zh-rCN", "文件未发送", "\u2068video.mp4\u2069（412.3 MB）太大：可发送的文件最大为 200 MB。"},
        };
        for (final String[] language : expected)
        {
            final String files = read(RES + language[0] + "/strings_air_files.xml");
            assertEquals(language[0], language[1], string(files, "air_file_not_sent_title", language[0]));
            assertEquals(language[0], language[2],
                         OutgoingFileLimit.refusal(string(files, "air_file_too_large_format", language[0]), "video.mp4",
                                                   "412.3 MB", "200 MB"));
        }
        // A name with a percent sign is an argument, never a format.
        assertEquals("\u2068100% done.mov\u2069 (1 GB) is too large: a file can be up to 200 MB.",
                     OutgoingFileLimit.refusal("%1$s (%2$s) is too large: a file can be up to %3$s.", "100% done.mov",
                                               "1 GB", "200 MB"));
    }

    @Test
    public void their_limit_and_no_room_for_a_copy_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "Not enough space: \u2068video.mp4\u2069 needs 2.25 GB, 1.10 GB free.",
                 "Their Khandaq takes files up to 200 MB."},
                {"values-ru", "Не хватает места: \u2068video.mp4\u2069 нужно 2.25 GB, свободно 1.10 GB.",
                 "Их Khandaq принимает файлы до 200 MB."},
                {"values-ar", "لا توجد مساحة كافية: يحتاج \u2068video.mp4\u2069 إلى 2.25 GB، والمتاح 1.10 GB.",
                 "يقبل Khandaq لديهم ملفات حتى 200 MB."},
                {"values-zh-rCN", "空间不足：\u2068video.mp4\u2069 需要 2.25 GB，可用 1.10 GB。",
                 "对方的 Khandaq 只接收最大 200 MB 的文件。"},
        };
        for (final String[] language : expected)
        {
            final String files = read(RES + language[0] + "/strings_air_files.xml");
            assertEquals(language[0], language[1],
                         OutgoingFileLimit.noSpaceWords(string(files, "air_file_no_space_format", language[0]),
                                                        "video.mp4", "2.25 GB", "1.10 GB"));
            assertEquals(language[0], language[2],
                         String.format(Locale.ROOT, string(files, "air_file_their_limit_format", language[0]),
                                       "200 MB"));
        }
        // The limit in their words is the one of an earlier Android, worked out from it.
        assertEquals(200_000_000L, OutgoingFileLimit.shownBytes(OutgoingFileLimit.EARLIER_ANDROID_REFUSES_FROM));
    }

    @Test
    public void a_cancel_at_the_offer_of_a_file_an_earlier_android_does_not_take_is_their_limit()
    {
        final long offered = 1_795_000_000_000L;
        final long from = 200L * MIB;
        assertTrue(OutgoingFileLimit.cancelledByTheirLimit(from, false, 0L, offered, offered + 400L));
        assertTrue(OutgoingFileLimit.cancelledByTheirLimit(2L * GIB, false, 0L, offered, offered + 10_000L));
        // An earlier Android took it, so the person said no.
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from - 1L, false, 0L, offered, offered + 400L));
        // Accepted, a byte gone, or too late for the app: the person's own cancel.
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from, true, 0L, offered, offered + 400L));
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from, false, 1L, offered, offered + 400L));
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from, false, 0L, offered, offered + 10_001L));
        // No offer known in this run.
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from, false, 0L, 0L, offered));
        assertFalse(OutgoingFileLimit.cancelledByTheirLimit(from, false, 0L, offered, offered - 1L));

        // Said in their chat by the cancel of our transfer, after a cancel that only means they lost it.
        final String cancel = body(read(JAVA + "HelperFiletransfer.java"),
                                   "static void cancel_filetransfer(long friend_number, long file_number)");
        final int lost = cancel.indexOf("if (outgoing_kill_means_lost_transfer(f))");
        assertTrue(cancel, lost > 0 && cancel.indexOf("say_if_cancelled_by_their_limit(f);", lost) > lost);

        // An offer of exactly the cap comes: the check is > now, as the sender's.
        final String offer = body(read(JAVA + "MainActivity.java"),
                                  "static void android_tox_callback_file_recv_cb_method(");
        assertTrue(offer, offer.contains("if (file_size > MAX_ALLOWED_INCOMING_FILESIZE_BYTES)"));
        assertFalse(offer, offer.contains("file_size >= MAX_ALLOWED_INCOMING_FILESIZE_BYTES"));
    }

    @Test
    public void a_copy_needs_its_size_and_a_margin_free_and_is_refused_before_it_is_claimed() throws Exception
    {
        // 300 MB needs 400 MB; 2 GiB needs 5 % more.
        assertTrue(OutgoingFileLimit.noSpace(300_000_000L, 399_999_999L));
        assertFalse(OutgoingFileLimit.noSpace(300_000_000L, 400_000_000L));
        assertTrue(OutgoingFileLimit.noSpace(2L * GIB, 2_254_857_829L));
        assertFalse(OutgoingFileLimit.noSpace(2L * GIB, 2_254_857_830L));
        // A size or a free space not known is left to the copy.
        assertFalse(OutgoingFileLimit.noSpace(0L, 0L));
        assertFalse(OutgoingFileLimit.noSpace(300_000_000L, -1L));

        // A folder not made yet is measured where it will be.
        final File dir = Files.createTempDirectory("kq-free").toFile();
        try
        {
            assertTrue(OutgoingFileLimit.freeBytes(new File(dir, "outgoing/one").getAbsolutePath()) > 0L);
            assertEquals(-1L, OutgoingFileLimit.freeBytes(null));
        }
        finally
        {
            assertTrue(dir.delete());
        }

        final String person = body(read(JAVA + "MessageListActivity.java"), "private static long prepare_outgoing_file(");
        final int personRoom = person.indexOf(
                "OutgoingFileLimit.tellIfNoSpace(c, filename, file_size, SD_CARD_FILES_OUTGOING_WRAPPER_DIR, false)");
        assertTrue(person, personRoom > 0 && person.indexOf("claim_outgoing_copy(", personRoom) > personRoom);
        final String group = read(JAVA + "GroupMessageListActivity.java");
        final int groupRoom = group.indexOf("OutgoingFileLimit.tellIfNoSpace(c, filename, file_size_hint, ");
        assertTrue(groupRoom > 0 && group.indexOf("claim_outgoing_copy(", groupRoom) > groupRoom);
    }

    @Test
    public void the_sound_of_a_send_plays_only_for_the_files_that_fit()
    {
        final String helper = read(JAVA + "MediaSendPreviewHelper.java");

        final String confirmed = body(helper, "static void sendConfirmedMedia(");
        final int filter = confirmed.indexOf("OutgoingFileLimit.keepFitting(context, uris, TARGET_GROUP.equals(target));");
        final int sound = confirmed.indexOf("KhandaqSounds.messageSent();");
        assertTrue(confirmed, filter > 0 && sound > filter);
        assertTrue(confirmed, confirmed.contains("new ArrayList<>(sendable)"));
        assertTrue(confirmed, confirmed.contains("dispatchAttachments(context, sendable, target"));

        final String dispatch = body(helper, "public static void dispatchAttachments(final Context context, final List<Uri> uris, final String target,");
        final int dFilter = dispatch.indexOf("OutgoingFileLimit.keepFitting(context, uris, TARGET_GROUP.equals(target));");
        final int dEmpty = dispatch.indexOf("if (sendable.isEmpty())");
        final int dSound = dispatch.indexOf("KhandaqSounds.messageSent();");
        assertTrue(dispatch, dFilter > 0 && dEmpty > dFilter && dSound > dEmpty);
        assertFalse(dispatch, dispatch.contains("uris.get(index)"));
    }

    @Test
    public void every_way_a_file_is_picked_refuses_with_the_sheet_not_the_grey_line()
    {
        // A document is refused before it is asked about.
        final String question = read(JAVA + "AirFileSendQuestion.java");
        final int refused = question.indexOf("OutgoingFileLimit.tellOne(activity, name, size, group);");
        assertTrue(question, refused > 0 && question.indexOf("AirQuestion.ask(") > refused);

        // A single file shared from another app is refused on the share screen, before it is attached.
        final String share = read(JAVA + "ShareActivity.java");
        final int shareRefused = share.indexOf("OutgoingFileLimit.tooLarge(size, group)");
        assertTrue(share, shareRefused > 0 && share.indexOf("add_attachment(this, intent_fixup", shareRefused) > shareRefused);

        // The checks of the send itself say it the same way.
        assertTrue(read(JAVA + "MessageListActivity.java").contains("OutgoingFileLimit.tellOne(c, filename, file_size, false);"));
        // KHANDAQ (task 14): Saved Messages checks the size it resolved (FavoritesChatHelper.checkSize).
        assertTrue(read(JAVA + "FavoritesChatHelper.java").contains(
                "OutgoingFileLimit.tellOne(context, filename, size, false);"));
        final String group = read(JAVA + "GroupMessageListActivity.java");
        assertTrue(group.contains("OutgoingFileLimit.tellOne(c, filename, file_size_hint, true);"));
        // A file whose provider gave no size is found over the cap by its copy, which reads it to its end.
        assertTrue(group.contains("OutgoingFileLimit.tellOne(c, filename, ended.tooLargeBytes, true);"));
        for (final String name : new String[]{"MessageListActivity.java", "FavoritesChatHelper.java",
                                              "GroupMessageListActivity.java"})
        {
            final String source = read(JAVA + name);
            assertFalse(name, source.contains("R.string.chat_file_too_large"));
            assertFalse(name, source.contains("R.string.group_file_too_large"));
        }

        // The sheet: "The file was not sent", the refusals, OK.
        final String limit = read(JAVA + "OutgoingFileLimit.java");
        assertTrue(limit.contains("AirSheet.tell(host, host.getString(R.string.air_file_not_sent_title), words)"));
    }

    /**
     * Found by hand on an emulator: a video of 300 MB whose provider still gave the size of a half-written file
     * (144 MB) passed the check of Send, and then nothing said why it did not go. The copy for a person stopped at the
     * cap and said only "The file was not sent", and a copy that found no place said nothing at all.
     */
    @Test
    public void a_file_to_a_person_found_over_the_cap_by_its_copy_says_its_size_and_no_place_is_said()
    {
        final String chat = read(JAVA + "MessageListActivity.java");
        final String copy = body(chat, "private static void copy_prepared_outgoing_file(");
        final int counted = copy.indexOf("GroupOutgoingCopy.CountingInput in = GroupOutgoingCopy.CountingInput.of(");
        assertTrue(copy, counted > 0);
        assertTrue(copy, copy.indexOf("open_outgoing_copy_source(filepath, filename)", counted) > counted);
        assertTrue(copy, copy.contains("tooLarge = in.sizeToEnd(job);"));
        final String end = body(chat, "private static void end_prepared_outgoing_file(");
        final int refused = end.indexOf("OutgoingFileLimit.tellOne(app, filename, tooLargeBytes, false);");
        assertTrue(end, refused > 0 && end.indexOf("R.string.air_file_prepare_failed") > refused);

        final String prepare = body(chat, "private static long prepare_outgoing_file(");
        final int noPlace = prepare.indexOf("if (copy == null)");
        assertTrue(prepare, noPlace > 0);
        final String said = "AirComposerNotice.say(c.getString(R.string.air_file_prepare_failed), true);";
        assertTrue(prepare, prepare.indexOf(said) < noPlace && prepare.indexOf(said, noPlace) > noPlace);
    }

    /**
     * Found by hand on an emulator too: a file whose provider gave no size yet (a row of the media store without its
     * size) was called empty, "Cannot send an empty file.", whatever its size. Its copy counts it now: over the cap it
     * says its real size, and only a file whose stream ends at once is empty.
     */
    @Test
    public void a_file_to_a_person_without_a_size_is_counted_by_its_copy_not_called_empty()
    {
        final String chat = read(JAVA + "MessageListActivity.java");
        final String add = body(chat, "static long add_outgoing_file(Context c, long friendnum, String filepath, "
                                      + "String filename, Uri uri, long file_size_manual, boolean real_file_path, "
                                      + "boolean update_message_view, boolean use_file_size_manual, "
                                      + "final boolean startTransferImmediately)");
        final int unknown = add.indexOf("if ((file_size < 1L) && (uri != null))");
        assertTrue(add, unknown > 0);
        final int counted = add.indexOf("return prepare_outgoing_file(c, friendnum, filepath, filename, 0L,", unknown);
        assertTrue(add, counted > unknown);
        // KHANDAQ (MED-14): an empty one is refused on the sheet by its name.
        assertTrue(add, add.indexOf("OutgoingFileLimit.tellEmpty(c, filename, false);") > counted);

        final String copy = body(chat, "private static void copy_prepared_outgoing_file(");
        assertTrue(copy, copy.contains("empty = in.ended && (in.count == 0L);"));
        final String end = body(chat, "private static void end_prepared_outgoing_file(");
        final int refused = end.indexOf("OutgoingFileLimit.tellOne(app, filename, tooLargeBytes, false);");
        final int empty = end.indexOf("OutgoingFileLimit.tellEmpty(app, filename, false);");
        assertTrue(end, refused > 0 && empty > refused && end.indexOf("R.string.air_file_prepare_failed") > empty);
    }

    /**
     * KHANDAQ (MED-14, docs/LARGE-FILES.md sections 2 and 7): a file of 0 bytes is named in words of its own, the
     * desktop's, never as too large, in the four languages; a percent sign in its name stays a name.
     */
    @Test
    public void an_empty_file_is_named_in_words_of_its_own_in_all_four_languages()
    {
        final String[][] expected = {
                {"values", "\u2068notes.txt\u2069 is empty: there is nothing to send."},
                {"values-ru", "Файл \u2068notes.txt\u2069 пустой: отправлять нечего."},
                {"values-ar", "الملف \u2068notes.txt\u2069 فارغ: لا يوجد ما يُرسل."},
                {"values-zh-rCN", "\u2068notes.txt\u2069 是空文件，没有可发送的内容。"},
        };
        for (final String[] language : expected)
        {
            final String files = read(RES + language[0] + "/strings_air_files.xml");
            final String format = string(files, "air_file_empty_format", language[0]);
            assertEquals(language[0], language[1], OutgoingFileLimit.emptyWords(format, "notes.txt"));
        }
        assertEquals("\u2068100% done.txt\u2069 is empty: there is nothing to send.",
                     OutgoingFileLimit.emptyWords("%1$s is empty: there is nothing to send.", "100% done.txt"));
    }

    /**
     * KHANDAQ (MED-14): an empty file is refused on the sheet by its name, to a person and in a group. A group said
     * "Could not prepare file for sending." once its copy ended, and a person "Cannot send an empty file.": the copy
     * of a group file now tells a stream that ended before its first byte from one it could not read, and the files
     * after it in the same Send go as before.
     */
    @Test
    public void an_empty_file_is_refused_on_the_sheet_to_a_person_and_in_a_group()
    {
        final String copy = body(read(JAVA + "GroupOutgoingCopy.java"),
                                 "final long expectedBytes, final OutgoingFilePreparation.Finish finish)");
        assertTrue(copy, copy.contains("empty = in.ended && (in.count == 0L);"));

        final String group = body(read(JAVA + "GroupMessageListActivity.java"),
                                  "static GroupOutgoingFileHandle add_outgoing_file(Context c, String groupid, "
                                  + "String filepath, String filename, Uri uri, long file_size_manual, "
                                  + "boolean real_file_path, boolean update_message_view, "
                                  + "boolean use_file_size_manual, final boolean startTransferImmediately,");
        final int tooLarge = group.indexOf("OutgoingFileLimit.tellOne(c, filename, ended.tooLargeBytes, true);");
        final int empty = group.indexOf("OutgoingFileLimit.tellEmpty(c, filename, true);");
        assertTrue(group, tooLarge > 0 && empty > tooLarge);
        assertTrue(group, group.indexOf("R.string.group_file_prepare_failed", empty) > empty);

        final String limit = read(JAVA + "OutgoingFileLimit.java");
        final String tell = body(limit, "static void tellEmpty(final Context context, final String name, "
                                        + "final boolean group)");
        assertTrue(tell, tell.contains("emptyWords(context.getString(R.string.air_file_empty_format), name)"));
        assertTrue(tell, tell.contains("tell(context, one, group);"));

        for (final String name : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java",
                                              "FavoritesChatHelper.java", "ShareActivity.java"})
        {
            assertFalse(name, read(JAVA + name).contains("R.string.chat_file_empty"));
        }
    }

    /**
     * KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): a forward knows the size of its file, a file here: an empty one
     * is left out before anything of it goes, and said for the chat by its name, as one over the limit is; the files
     * after it go.
     */
    @Test
    public void an_empty_file_forwarded_is_refused_for_its_chat_by_its_name()
    {
        final String fitting = body(read(JAVA + "AirForwardSend.java"),
                                    "private List<Uri> fitting(final Piece piece, final boolean group, "
                                    + "final List<String> refusals)");
        final int empty = fitting.indexOf("if (file.isFile() && (size == 0L))");
        final int words = fitting.indexOf("final String format = app.getString(R.string.air_file_empty_format);",
                                          empty);
        final int said = fitting.indexOf("addOnce(refusals, OutgoingFileLimit.emptyWords(format, "
                                         + "piece.names.get(index)));", words);
        final int large = fitting.indexOf("if (OutgoingFileLimit.tooLarge(size, group))");
        assertTrue(fitting, empty > 0 && words > empty && said > words && large > said);
        assertTrue(fitting, fitting.indexOf("continue;", said) < large);
        assertTrue(fitting, fitting.indexOf("uris.add(Uri.fromFile(file));") > large);
    }

    /** The body of the method that starts with {@code signature}. */
    private static String body(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String string(final String strings, final String name, final String language)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue(language + " has no " + name, found.find());
        return found.group(1);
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
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}

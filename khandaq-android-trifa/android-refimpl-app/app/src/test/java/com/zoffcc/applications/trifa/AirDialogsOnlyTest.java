package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Decision X-8 (design/DESIGN.md, "The buttons of a dialog or a sheet"): every AlertDialog a person can reach is shown
 * by AirUi.showDialog, which gives its buttons the design's words in normal case, the verb in ink or in the danger
 * colour and the focus on Cancel before what cannot be taken back. A dialog shown straight with show() keeps the
 * theme's capitals and its teal. The few still shown that way are on screens no one can open; each is named below with
 * why. A dialog over a media screen is built on a context in the app's theme (AirUi.appThemed), its surface and
 * its inks of that one theme (design/DESIGN.md).
 * The cross of a file on its way cancels as the file entry's Cancel does, and Decline declines, with no question, as on
 * iOS and the desktop: a file declined or cancelled can be asked for again (docs/LARGE-FILES.md 10).
 */
public class AirDialogsOnlyTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final Pattern BUILT = Pattern.compile(
            "new ScreenshotGuard\\.(Platform)?DialogBuilder\\(|AlertDialog\\.Builder\\(|MaterialAlertDialogBuilder\\(");
    /** Shown the design's way: AirUi itself, or a screen's own helper that calls it (checked below). */
    private static final Pattern BY_AIR = Pattern.compile(
            "AirUi\\.showDialog\\(|(?<![\\w.])showDialog\\(|(?<![\\w.])show\\((dialog|new ScreenshotGuard)");
    /** Built inside the call that shows it, on the same line. */
    private static final Pattern IN_CALL = Pattern.compile("AirUi\\.showDialog\\(|(?<![\\w.])show(Dialog)?\\(");
    private static final Pattern STRAIGHT = Pattern.compile("\\.show\\(\\)");
    private static final Pattern TOAST = Pattern.compile("Toast\\.makeText\\(.*?\\)\\.show\\(\\)", Pattern.DOTALL);
    private static final Pattern KEYWORD = Pattern.compile("if|for|while|switch|catch|synchronized|return|new|else");
    private static final Pattern MEMBER = Pattern.compile(
            "^ {4}(?: {4})?(?:@\\w+\\s+)?(?:(?:public|private|protected|static|final|synchronized)\\s+)*"
            + "[\\w<>\\[\\].]+\\s+(\\w+)\\s*\\(");
    /** The dialogs shown straight on screens no one reaches: file.member, or the whole file, and why. */
    private static final Map<String, String> UNREACHABLE = new LinkedHashMap<>();

    static
    {
        final String headers = "started only from SettingsActivity's headers (res/xml/pref_headers.xml), and nothing "
                               + "starts SettingsActivity: Settings shows its GeneralPreferenceFragment only";
        UNREACHABLE.put("MaintenanceActivity.*", headers);
        UNREACHABLE.put("ExportActivity.*", "started only from MaintenanceActivity: " + headers);
        UNREACHABLE.put("IOBrowser.*", "started only from MaintenanceActivity: " + headers);
        UNREACHABLE.put("PasswordBackupHelper.promptPassphraseForRestore", "called only from MaintenanceActivity");
        UNREACHABLE.put("FriendListFragment.showMyQrFromEmptyState",
                        "the empty state of the contacts list, a tab switchMainTab never shows");
        UNREACHABLE.put("FriendListHolder.onClick",
                        "the row's bell, gone since the row is Telegram's (ChatListUiHelper.prepare_telegram_row)");
        UNREACHABLE.put("FriendListHolder.show_confirm_addrelay_dialog",
                        "Add as Tox proxy, shown only with MainActivity.INSANE_TRACE_LOGGING, a final false");
        for (final String holder : new String[]{"GroupMessageListHolder_file_incoming_state_cancel",
                                                "GroupMessageListHolder_text_outgoing_read"})
        {
            for (final String link : new String[]{"showDialog_url", "showDialog_email", "showDialog_tox"})
            {
                UNREACHABLE.put(holder + "." + link, "private, and nothing calls it");
            }
        }
        for (final String info : new String[]{"show_select_message_info", "show_select_group_message_info",
                                              "show_select_conference_message_info"})
        {
            UNREACHABLE.put("HelperMessage." + info,
                            "Message Info, shown only with ToolbarActionMode.MESSAGE_INFO, which needs "
                            + "MainActivity.INSANE_TRACE_LOGGING, a final false");
        }
        UNREACHABLE.put("MainActivity.onResume", "the push tip on top_imageview3, a view nothing ever sets");
        UNREACHABLE.put("MainActivity.sendEmailWithAttachment",
                        "called only by CrashActivity, which runs in a new process after the crash killed the old "
                        + "one: MainActivity.main_activity_s is null there and the call never gets in");
        UNREACHABLE.put("ProfileContentFragment.bindProfileViews",
                        "Log out and the photo's remove, in profile_legacy_block, gone and never shown");
        UNREACHABLE.put("SettingsActivity.onCreate",
                        "the custom bootstrap nodes, in Settings' Debugging section, which only a debug build has");
    }

    @Test
    public void every_dialog_a_person_can_reach_is_shown_by_air_ui() throws IOException
    {
        final List<String> straight = new ArrayList<>();
        final List<String> excused = new ArrayList<>();
        final File[] files = folder().listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File file : files)
        {
            final String name = file.getName().replace(".java", "");
            if (name.equals("ScreenshotGuard"))
            {
                continue;
            }
            final String source = read(file);
            final Matcher built = BUILT.matcher(source);
            while (built.find())
            {
                // Built inside the call that shows it: show(new ScreenshotGuard.DialogBuilder(...)...create()).
                final int lineStart = source.lastIndexOf('\n', built.start()) + 1;
                if (IN_CALL.matcher(source.substring(lineStart, built.start())).find())
                {
                    continue;
                }
                final String after = TOAST.matcher(window(source, built.start())).replaceAll("");
                final Matcher air = BY_AIR.matcher(after);
                final Matcher show = STRAIGHT.matcher(after);
                final boolean byAir = air.find();
                final boolean shown = show.find();
                if (byAir && (!shown || air.start() < show.start()))
                {
                    continue;
                }
                final String where = name + "." + member(source, built.start());
                final int line = lineOf(source, built.start());
                if (UNREACHABLE.containsKey(where) || UNREACHABLE.containsKey(name + ".*"))
                {
                    excused.add(where);
                }
                else
                {
                    straight.add(name + ".java:" + line + " (" + where + ")");
                }
            }
        }
        assertEquals("shown straight with show(), not by AirUi.showDialog", new ArrayList<String>(), straight);
        // Each name above still stands for a dialog: one gone or moved is taken off the list, not left to excuse
        // others.
        for (final String key : UNREACHABLE.keySet())
        {
            final boolean used = key.endsWith(".*") ? excused.stream().anyMatch(e -> e.startsWith(
                    key.substring(0, key.length() - 1))) : excused.contains(key);
            assertTrue("no straight dialog is left at " + key, used);
        }
    }

    @Test
    public void the_helpers_counted_as_air_ui_call_it() throws IOException
    {
        assertTrue(bare(method("AirChatPanel.java", "private void showDialog(final AlertDialog dialog"))
                           .contains("AirUi.showDialog(activity,dialog,destructive);"));
        assertTrue(bare(method("SettingsActivity.java", "private void show(final AlertDialog dialog)"))
                           .contains("AirUi.showDialog(activity,dialog,false);"));
    }

    @Test
    public void the_cross_of_a_file_cancels_as_the_entry_does_with_no_question() throws IOException
    {
        final Map<String, Boolean> crosses = new LinkedHashMap<>();
        crosses.put("MessageListHolder_file_incoming_state_resume", false);
        crosses.put("MessageListHolder_file_incoming_state_pause_has_accepted", false);
        crosses.put("MessageListHolder_file_incoming_state_pause_not_yet_accepted", false);
        crosses.put("MessageListHolder_file_outgoing_state_pause_has_accepted", true);
        crosses.put("MessageListHolder_file_outgoing_state_pause_not_yet_accepted", true);
        crosses.put("MessageListHolder_file_outgoing_state_pause_not_yet_started", true);
        crosses.put("MessageListHolder_file_outgoing_state_resume", true);
        for (final Map.Entry<String, Boolean> holder : crosses.entrySet())
        {
            final String code = bare(read(new File(folder(), holder.getKey() + ".java")));
            assertTrue(holder.getKey(), code.contains("button_cancel.setOnClickListener(v->ChatTransferProgressHelper"
                                                      + ".directCallbacks(context,itemView,message," + holder.getValue()
                                                      + ").onCancel());"));
            assertFalse(holder.getKey() + ": TRIfA's touch took the cross before the design's click",
                        code.contains("button_cancel.setOnTouchListener("));
        }
        // No holder of the log takes the touch of the cross before the click.
        final File[] holders = folder().listFiles((dir, name) -> name.matches("(Group)?MessageListHolder_.*\\.java"));
        assertTrue(holders != null && holders.length > 10);
        for (final File file : holders)
        {
            assertFalse(file.getName(), read(file).contains("button_cancel.setOnTouchListener("));
        }
        // The design's Cancel itself goes straight to the transfer.
        final String cancel = bare(method("ChatTransferProgressHelper.java", "static Callbacks directCallbacks("));
        assertTrue(cancel.contains("HelperFiletransfer.cancel_outgoing_filetransfer(message);"));
        assertTrue(cancel.contains("HelperFiletransfer.cancel_incoming_filetransfer(message);"));
        assertFalse(cancel.contains("Dialog"));
    }

    @Test
    public void declining_a_file_of_a_person_asks_nothing_as_on_ios_and_the_desktop() throws IOException
    {
        final String entry = read(new File(folder(), "AirFileEntry.java"));
        assertFalse("the question of a Decline", entry.contains("askDecline"));
        assertFalse(entry.contains("air_file_decline_title"));
        final String direct = bare(entry.substring(entry.indexOf("e.decline = view -> {"),
                                                   entry.indexOf("e.decline = view -> {") + 600));
        assertTrue(direct, direct.startsWith("e.decline=view->{if(actions!=null){actions.decline(view);}else{"
                                             + "calls.onCancel();}};"));
        // A group's file declined so already (AirFileEntry, the group's entry).
        assertTrue(bare(entry).contains("e.decline=view->calls.onCancel();"));
        final String waiting = bare(method("MessageListHolder_file_incoming_state_pause_not_yet_accepted.java",
                                           "public void decline(final View anchor)"));
        assertTrue(waiting, waiting.contains(
                "ChatTransferProgressHelper.directCallbacks(context,itemView,message,false).onCancel();"));
    }

    /**
     * A dialog or a menu over a media screen (an activity of KhandaqMediaTheme, dark in both themes) is drawn in the
     * app's theme: built on AirUi.appThemed, which takes the app's theme and the palette in force on the side the
     * screen draws. The menu of Edit in the media preview was AppCompat's dark menu of the media theme.
     * Built on the media screen itself it was AppCompat's dark dialog, and AirUi's inks of the app drew dark on dark
     * (Add text of Draw and write on the emulator, 12.12.2026).
     */
    @Test
    public void a_dialog_over_a_media_screen_is_in_the_apps_theme() throws IOException
    {
        final String manifest = read(new File(folder(), "../../../../../AndroidManifest.xml"));
        final Matcher activity = Pattern.compile(
                "<activity\\b[^>]*?android:name=\"com\\.zoffcc\\.applications\\.trifa\\.(\\w+)\"[^>]*>")
                                        .matcher(manifest);
        final List<String> media = new ArrayList<>();
        while (activity.find())
        {
            if (activity.group().contains("@style/KhandaqMediaTheme"))
            {
                media.add(activity.group(1));
            }
        }
        assertTrue("the media screens: " + media, media.contains("PhotoMarkupActivity") && media.size() >= 3);
        int built = 0;
        for (final String name : media)
        {
            final File file = new File(folder(), name + ".java");
            if (!file.isFile())
            {
                continue;
            }
            final String source = read(file);
            final Matcher builder = Pattern.compile(
                    BUILT.pattern() + "|new (androidx\\.appcompat\\.widget\\.)?PopupMenu\\(").matcher(source);
            while (builder.find())
            {
                final String arguments = source.substring(builder.end(), source.indexOf(')', builder.end()));
                final String argument = arguments.split(",")[0].trim();
                assertTrue(name + ":" + lineOf(source, builder.start()) + " builds a dialog or a menu on " + argument,
                           bare(source).contains("Context" + argument + "=AirUi.appThemed("));
                built++;
            }
        }
        assertTrue("Add text of Draw and write and the menu of Edit", built >= 2);
        final String edit = bare(method("MediaSendPreviewActivity.java",
                                        "private void showEditMenu(final View anchor, final int position)"));
        assertTrue(edit, edit.contains(
                "finalContextthemed=AirUi.appThemed(this);finalPopupMenumenu=newPopupMenu(themed,anchor);"));
        final String markup = bare(method("PhotoMarkupActivity.java", "private void askForText()"));
        assertTrue(markup, markup.contains("finalContextthemed=AirUi.appThemed(this);"));
        assertTrue(markup, markup.contains("newEditText(themed)") && markup.contains("FrameLayout(themed)"));
        assertTrue(markup, markup.contains("AirUi.showDialog(themed,dialog,false);"));
        final String themed = bare(method("AirUi.java", "static Context appThemed(final Context base)"));
        assertTrue(themed,
                   themed.contains("newKqPalette.Themed(base,R.style.AppTheme,night,KqPalette.customOf(base))"));
        assertTrue(themed, themed.contains("applyStyle(KqPalette.overlayInForce(night),true)"));
        assertTrue(themed, themed.contains("night=KqPalette.isNight(base.getResources().getConfiguration())"));
    }

    /** The text from a dialog's builder to where it is likely shown: the next 90 lines. */
    private static String window(final String source, final int at)
    {
        int end = at;
        for (int i = 0; i < 90 && end >= 0; i++)
        {
            end = source.indexOf('\n', end + 1);
        }
        return source.substring(at, end < 0 ? source.length() : end);
    }

    /** The member of the class (a method, or one of a nested class) the offset is in. */
    private static String member(final String source, final int at)
    {
        final String[] lines = source.substring(0, at).split("\n", -1);
        for (int i = lines.length - 1; i >= 0; i--)
        {
            final Matcher m = MEMBER.matcher(lines[i]);
            if (m.find() && !KEYWORD.matcher(m.group(1)).matches() && !lines[i].trim().endsWith(";")
                && !lines[i].contains(" new ") && !lines[i].trim().startsWith("return"))
            {
                return m.group(1);
            }
        }
        return "?";
    }

    private static int lineOf(final String source, final int at)
    {
        int line = 1;
        for (int i = 0; i < at; i++)
        {
            if (source.charAt(i) == '\n')
            {
                line++;
            }
        }
        return line;
    }

    private static String method(final String file, final String signature) throws IOException
    {
        final String source = read(new File(folder(), file));
        final int start = source.indexOf(signature);
        assertTrue(file + ": " + signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        final int nested = source.indexOf("\n        }\n", start);
        assertTrue(file + ": the end of " + signature, end > start || nested > start);
        return source.substring(start, end > start ? end : nested);
    }

    private static String bare(final String code)
    {
        return code.replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
    }

    private static File folder()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA);
            if (f.isDirectory())
            {
                return f;
            }
        }
        throw new AssertionError("the app's code is not at " + JAVA);
    }

    private static String read(final File file) throws IOException
    {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}

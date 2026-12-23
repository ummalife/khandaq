package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.inComment;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.lineOf;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.memberName;
import static com.zoffcc.applications.trifa.AirDialogEscapeWiringTest.memberStart;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 6): the app says a change by the element that shows it (section 4);
 * View.announceForAccessibility, deprecated in API 36, stays only where no element shows the words. Every call of it in
 * the app's code is in {@link #KEPT}, by its file and its method, with how many the method has: a new one fails here,
 * and one taken away is taken off the list. A call of a helper that announces (AirChatPanel.announce, AirChatSpeech,
 * ToastGate.say) is no call of its own.
 */
public class SpokenAnnounceTest
{
    private static final String MAIN = "src/main/java/";
    private static final String TRIFA = "com/zoffcc/applications/trifa/";
    private static final Pattern ANNOUNCE = Pattern.compile("(?<![\\w$])announceForAccessibility\\s*\\(");
    /**
     * Every call kept, by file (its path under the package of the app, else under src/main/java) and method. What each
     * does under a lock: LockHoldsWordsSitesTest.
     */
    static final Map<String, Integer> KEPT = new TreeMap<>();

    static
    {
        // No element shows the words: a copy, which the app names in its own language.
        KEPT.put("AirAppearanceExchange.copy", 1);
        KEPT.put("AirErrorDetails.copy", 1);
        KEPT.put("AirGroupDossierActivity.copy", 1);
        KEPT.put("AirIdReadyActivity.copyId", 1);
        KEPT.put("AirNetworkActivity.putOnClipboard", 1);
        KEPT.put("AirQrFullScreen.copy", 1);
        KEPT.put("GroupMemberActions.copyToClipboard", 1);
        KEPT.put("GroupPeerInfoActivity.copyKey", 1);
        KEPT.put("ProfileContentFragment.copyToClipboard", 1);
        // ... and the chat's words, videos asked for, the next voice note; what a screen says by itself, through the
        // lock's gate (docs/DESIGN-spaces.md 7.1): "Saved", the tray of messages not sent going, the first message
        // not read (ProfileContentFragment.announce, AirChatPanel.announce, AirUnreadMark.openAt).
        KEPT.put("ToastGate.say", 1);
        KEPT.put("AirChatSpeech.notSent", 1);
        KEPT.put("AirChatSpeech.tellNow", 1);
        KEPT.put("TheirVideosAskedFor.drawn", 1);
        KEPT.put("PlayNextChain.announce", 1);
        // A live region would say more than the words.
        KEPT.put("AirStepKit.setBusy", 1);
        KEPT.put("LinkCardActivity.onAction", 1);
        KEPT.put("AirNewContactActivity.refreshVerdict", 1);
        KEPT.put("AirNewContactActivity.followVerdict", 1);
        // ... a line that opens a code for support, a button; and the composer's, which a screen reader does not reach.
        KEPT.put("AirUi.sayOnLine", 1);
        // The change of the pill goes out from an element around it (SpokenSpeedTest).
        KEPT.put("me/jagar/chatvoiceplayerlibrary/VoicePlayerView.onClick", 1);
        KEPT.put("me/jagar/chatvoiceplayerlibrary/vVoicePlayerView.onClick", 1);
        // A title that does not change.
        KEPT.put("PinActivity.endWait", 1);
        // The element goes before it is read: the call's screen closes about half a second after "Call ended" shows.
        KEPT.put("CallingActivity.show_call_ended", 1);
    }

    @Test
    public void only_the_calls_of_the_list_announce()
    {
        final Map<String, Integer> found = new TreeMap<>();
        final List<String> at = new ArrayList<>();
        for (final File file : sources())
        {
            final String source = text(file);
            final String name = nameOf(file);
            final Matcher call = ANNOUNCE.matcher(source);
            while (call.find())
            {
                if (inComment(source, call.start()) || declares(source, call.start()))
                {
                    continue;
                }
                final String where = name + "." + memberName(source, memberStart(source, call.start()));
                found.merge(where, 1, Integer::sum);
                at.add(where + " (" + file.getName() + ":" + lineOf(source, call.start()) + ")");
            }
        }
        assertEquals("a change is said by the element that shows it (docs/SPOKEN.md section 4), and an announcement"
                     + " only where none shows the words, on the list of section 6 and of KEPT: " + at, KEPT, found);
    }

    @Test
    public void no_announcement_is_made_by_hand()
    {
        final List<String> made = new ArrayList<>();
        for (final File file : sources())
        {
            final String source = text(file);
            final Matcher type = Pattern.compile("TYPE_ANNOUNCEMENT").matcher(source);
            while (type.find())
            {
                if (!inComment(source, type.start()))
                {
                    made.add(file.getName() + ":" + lineOf(source, type.start()));
                }
            }
        }
        assertEquals("an event of an announcement is an announcement (docs/SPOKEN.md section 4)",
                     new ArrayList<String>(), made);
    }

    @Test
    public void every_call_kept_is_in_the_contract()
    {
        final String contract = ChatPinsTest.read("../../../docs/SPOKEN.md");
        final int from = contract.indexOf("## 6. Where the announcement stays");
        final int to = contract.indexOf("## 7.");
        assertTrue(from > 0 && to > from);
        final String kept = contract.substring(from, to);
        for (final String where : KEPT.keySet())
        {
            final String file = where.substring(where.lastIndexOf('/') + 1, where.indexOf('.'));
            assertTrue(where + " is named in section 6", kept.contains("`" + file));
        }
    }

    /** Whether the name at the offset is a declaration (an override of a view), not a call. */
    private static boolean declares(final String source, final int at)
    {
        final int lineStart = source.lastIndexOf('\n', at) + 1;
        final String before = source.substring(lineStart, at);
        return before.matches("\\s*(?:@\\w+\\s+)?(?:public|protected|private)?\\s*(?:final\\s+)?void\\s+");
    }

    private static List<File> sources()
    {
        File root = new File(MAIN);
        if (!root.isDirectory())
        {
            root = new File("app/" + MAIN);
        }
        final List<File> files = new ArrayList<>();
        collect(root, files);
        assertTrue("the app's sources", files.size() > 500);
        return files;
    }

    private static void collect(final File folder, final List<File> files)
    {
        final File[] in = folder.listFiles();
        if (in == null)
        {
            return;
        }
        for (final File file : in)
        {
            if (file.isDirectory())
            {
                collect(file, files);
            }
            else if (file.getName().endsWith(".java") || file.getName().endsWith(".kt"))
            {
                files.add(file);
            }
        }
    }

    /** The file's path under the package of the app, else under src/main/java, without its extension. */
    private static String nameOf(final File file)
    {
        final String path = file.getPath().replace('\\', '/');
        final String under = path.substring(path.indexOf(MAIN) + MAIN.length());
        final String name = under.startsWith(TRIFA) ? under.substring(TRIFA.length()) : under;
        return name.substring(0, name.lastIndexOf('.'));
    }

    private static String text(final File file)
    {
        try
        {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        catch (final IOException e)
        {
            throw new AssertionError(file.getPath(), e);
        }
    }
}

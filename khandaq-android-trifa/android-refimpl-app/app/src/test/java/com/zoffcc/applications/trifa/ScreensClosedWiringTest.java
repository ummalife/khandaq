package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The screens the unit tests build are closed (26.12.2026, APP-13 level 1). A test builds a Robolectric screen
 * (Robolectric.buildActivity or setupActivity) through the Screens rule, or straight into an ActivityController field
 * of its class that an @After method closes or destroys. The classes of FROZEN still build theirs as before: in the
 * measure of 26.12.2026 they kept nothing in the heap, or (OnOldAndroid) their tests run in a JVM of their own. The
 * list only shrinks: a class of it that builds no screen of its own any more, or closes what it builds, leaves it, and
 * it is never longer than it was then. A call in a comment or a string is no call, so a check of sources that names
 * these calls builds nothing.
 * <p>
 * Why: a screen left open kept its RecyclerView in the GapWorker of the test's thread, and with it its whole test, in
 * the one JVM of the unit tests (Screens).
 */
public class ScreensClosedWiringTest
{
    private static final String TESTS = "src/test/java/";
    private static final String TRIFA = "com/zoffcc/applications/trifa/";
    /** The rule builds the screens it closes. */
    private static final String RULE = TRIFA + "Screens.java";
    private static final int FROZEN_AT_MOST = 67;
    private static final List<String> FROZEN = Arrays.asList(
            "com/luseen/autolinklibrary/EmojiTextViewLinksInkTest.java",
            TRIFA + "AirChatSpeechTest.java",
            TRIFA + "AirContactsRowMenuTest.java",
            TRIFA + "AirFieldHoldTest.java",
            TRIFA + "AirGroupCallScreenTest.java",
            TRIFA + "AirKitBarTest.java",
            TRIFA + "AirLockSettingsTest.java",
            TRIFA + "AirMenuBlurTest.java",
            TRIFA + "AirMessageLinksTest.java",
            TRIFA + "AirMessagePopupLayersTest.java",
            TRIFA + "AirQueryFieldTest.java",
            TRIFA + "AirReactionFacesTest.java",
            TRIFA + "AirSheetEscapeTest.java",
            TRIFA + "AirSheetFrameTest.java",
            TRIFA + "AirYouScreenTest.java",
            TRIFA + "AppNumberingRepeatTest.java",
            TRIFA + "AutoDeleteOpenTest.java",
            TRIFA + "CallStateSpeechTest.java",
            TRIFA + "CancelFirstTest.java",
            TRIFA + "ChatGalleryReturnTest.java",
            TRIFA + "ChatSearchBackTest.java",
            TRIFA + "ChatSearchFieldTest.java",
            TRIFA + "CirclePreviewTapTest.java",
            TRIFA + "CircleWiringTest.java",
            TRIFA + "ClosesWithScreenTest.java",
            TRIFA + "EditSaveOffMainTest.java",
            TRIFA + "EnterPressesWhatHasTheFocusTest.java",
            TRIFA + "ForumTopicFeedRemakeTest.java",
            TRIFA + "ForumTopicNotifyTest.java",
            TRIFA + "GroupModerationSheetTest.java",
            TRIFA + "GroupTextCostTest.java",
            TRIFA + "IdentityRulesTest.java",
            TRIFA + "LaunchThemeTest.java",
            TRIFA + "LinkRouterTest.java",
            TRIFA + "LockAwayCountTest.java",
            TRIFA + "LockCallAwayTest.java",
            TRIFA + "LockHoldsWordsTest.java",
            TRIFA + "MainStartCoverWindowTest.java",
            TRIFA + "MediaPreviewMovesTest.java",
            TRIFA + "MediaSendPreviewPlayTest.java",
            TRIFA + "MediaSwipeDismissLayoutTest.java",
            TRIFA + "MediaViewerSaveTest.java",
            TRIFA + "MentionAtMembersTest.java",
            TRIFA + "OneQuestionAVisitTest.java",
            TRIFA + "OneStartTest.java",
            TRIFA + "PinnedLineLookTest.java",
            TRIFA + "PlayAvailabilityTest.java",
            TRIFA + "PlayNextChainTest.java",
            TRIFA + "QuickReactionGestureTest.java",
            TRIFA + "ReplyDraftKeepsTargetTest.java",
            TRIFA + "ScreenshotGuardDialogsTest.java",
            TRIFA + "ScreenshotGuardTest.java",
            TRIFA + "SelectServiceLineTest.java",
            TRIFA + "SelectTakesTheFieldTest.java",
            TRIFA + "SharedSourcesTest.java",
            TRIFA + "SpokenOnceLockTest.java",
            TRIFA + "SpokenOnceTest.java",
            TRIFA + "SpokenSpeedTest.java",
            TRIFA + "StartByItselfTest.java",
            TRIFA + "StartOffMainTest.java",
            TRIFA + "TextFormatOnWordsTest.java",
            TRIFA + "ThemeGridTest.java",
            TRIFA + "ToastGateTest.java",
            TRIFA + "UpdateDotTest.java",
            TRIFA + "ViewerTopKitTest.java",
            TRIFA + "VoiceFocusTest.java",
            // Abstract: its tests are those of its subclasses, each class in a JVM of its own (testOldAndroid).
            "org/khandaq/messenger/oldandroid/OnOldAndroid.java");

    private static final Pattern BUILD = Pattern.compile(
            "Robolectric\\s*\\.\\s*(?:buildActivity|setupActivity)\\s*\\(");
    /** A screen built straight into a name: the name. */
    private static final Pattern INTO = Pattern.compile(
            "(?:[;{})]|\\belse)\\s*(?:this\\s*\\.\\s*)?(\\w+)\\s*=\\s*(?:org\\s*\\.\\s*robolectric\\s*\\.\\s*)?"
            + "Robolectric\\s*\\.\\s*(?:buildActivity|setupActivity)\\s*\\(");
    private static final Pattern CONTROLLER = Pattern.compile("\\bActivityController\\s*<[^;{}()]*>\\s+(\\w+)\\s*[;=]");
    private static final Pattern AFTER = Pattern.compile("@(?:org\\s*\\.\\s*junit\\s*\\.\\s*)?After\\b");
    private static final String[] BY_NAME = {"importstaticorg.robolectric.Robolectric.buildActivity;",
                                             "importstaticorg.robolectric.Robolectric.setupActivity;",
                                             "importstaticorg.robolectric.Robolectric.*;"};
    private static final String LEFT_OPEN =
            "builds a screen with Robolectric and closes it neither through Screens nor in an @After";
    private static final String OFF_THE_LIST =
            "on the frozen list, but builds no screen of its own or closes what it builds: off the list";
    /** Made-up sources for the checks of the check: a screen left open, and one kept in a field closed after. */
    private static final String OPEN =
            "class Open { @Test public void t() { Robolectric.buildActivity(A.class).setup(); } }";
    private static final String KEPT = "class Kept { private ActivityController<A> screen;\n"
                                       + "@Before public void up() {"
                                       + " screen = Robolectric.buildActivity(A.class).setup(); }\n"
                                       + "@Test public void t() { screen.get(); }\n"
                                       + "@After public void down() { if (screen != null) {"
                                       + " screen.pause().stop().destroy(); } } }";

    @Test
    public void every_screen_a_test_builds_is_closed_after_it_or_its_class_is_on_the_frozen_list()
    {
        assertEquals("", String.join("\n", problems(sources(), FROZEN, FROZEN_AT_MOST)));
    }

    @Test
    public void a_screen_left_open_is_found_and_one_through_the_rule_or_closed_in_an_after_is_not()
    {
        assertEquals(List.of("a/Open.java: " + LEFT_OPEN), check("a/Open.java", OPEN));
        assertEquals(List.of(), check("a/Ruled.java", "class Ruled { @Rule public final Screens screens ="
                                                      + " new Screens(); @Test public void t() {"
                                                      + " screens.build(A.class).setup(); } }"));
        assertEquals(List.of(), check("a/Kept.java", KEPT));
        assertEquals(List.of(), check("a/Closed.java", KEPT.replace("screen.pause().stop().destroy();",
                                                                    "this.screen.close();")));
        assertEquals(List.of(), check(RULE, OPEN));
    }

    @Test
    public void only_an_after_that_closes_the_field_the_screen_went_into_closes_it()
    {
        final String other = KEPT.replace("screen.pause().stop().destroy();", "db.close();");
        assertEquals(List.of("a/Other.java: " + LEFT_OPEN), check("a/Other.java", other));
        final String once = KEPT.replace("@After", "@AfterClass");
        assertEquals(List.of("a/Once.java: " + LEFT_OPEN), check("a/Once.java", once));
        final String two = KEPT.replace("@Test public void t() {",
                                        "@Test public void t() { Robolectric.buildActivity(B.class).setup();");
        assertEquals(List.of("a/Two.java: " + LEFT_OPEN), check("a/Two.java", two));
        final String local = KEPT.replace("@Before public void up() { screen =",
                                          "@Before public void up() { final ActivityController<A> screen =");
        assertEquals(List.of("a/Local.java: " + LEFT_OPEN), check("a/Local.java", local));
        final String inner = KEPT.replace("private ActivityController<A> screen;",
                                          "static class Inner { ActivityController<A> screen; }");
        assertEquals(List.of("a/Inner.java: " + LEFT_OPEN), check("a/Inner.java", inner));
    }

    @Test
    public void a_call_in_words_is_no_call_one_over_lines_is_one_and_so_is_setup_activity()
    {
        assertEquals(List.of(), check("a/Words.java", "class Words { // Robolectric.buildActivity(A.class)\n"
                                                      + "/* Robolectric.setupActivity(A.class) */ String s ="
                                                      + " \"Robolectric.buildActivity(\"; }"));
        assertEquals(List.of("a/Lines.java: " + LEFT_OPEN),
                     check("a/Lines.java", OPEN.replace("Robolectric.buildActivity(",
                                                        "Robolectric\n    .buildActivity (")));
        assertEquals(List.of("a/Setup.java: " + LEFT_OPEN),
                     check("a/Setup.java", "class Setup { void t() { Robolectric.setupActivity(A.class); } }"));
        assertEquals(List.of("a/Named.java: imports a builder of Robolectric's screens by its name"),
                     check("a/Named.java", "import static org.robolectric.Robolectric.buildActivity;\n"
                                           + "class Named { void t() { buildActivity(A.class).setup(); } }"));
    }

    @Test
    public void the_frozen_list_only_shrinks()
    {
        final Map<String, String> sources = new TreeMap<>();
        sources.put("a/Open.java", OPEN);
        sources.put("a/Kept.java", KEPT);
        sources.put("a/Clean.java", "class Clean { }");
        assertEquals(List.of(), problems(sources, List.of("a/Open.java"), 1));
        assertEquals(List.of("a/Clean.java: " + OFF_THE_LIST, "a/Kept.java: " + OFF_THE_LIST),
                     problems(sources, List.of("a/Open.java", "a/Kept.java", "a/Clean.java"), 3));
        assertEquals(List.of("a/Gone.java: on the frozen list, but not found"),
                     problems(sources, List.of("a/Open.java", "a/Gone.java"), 2));
        assertEquals(List.of("a/Open.java: twice on the frozen list"),
                     problems(sources, List.of("a/Open.java", "a/Open.java"), 2));
        assertEquals(List.of("a/Gone.java: on the frozen list, but not found",
                             "the frozen list has 2 classes: it only shrinks, 1 at most"),
                     problems(sources, List.of("a/Open.java", "a/Gone.java"), 1));
    }

    private static List<String> check(final String path, final String source)
    {
        return problems(Map.of(path, source), List.of(), 0);
    }

    /** What is wrong with the screens of the sources (by their paths under src/test/java): nothing when all is well. */
    static List<String> problems(final Map<String, String> sources, final List<String> frozen, final int atMost)
    {
        final List<String> found = new ArrayList<>();
        for (final Map.Entry<String, String> source : new TreeMap<>(sources).entrySet())
        {
            final String path = source.getKey();
            final String code = ToastGateSitesTest.codeOnly(source.getValue());
            final String bare = code.replaceAll("\\s+", "");
            for (final String byName : BY_NAME)
            {
                if (bare.contains(byName))
                {
                    found.add(path + ": imports a builder of Robolectric's screens by its name");
                }
            }
            final boolean open = leavesOpen(code);
            if (frozen.contains(path))
            {
                if (!open)
                {
                    found.add(path + ": " + OFF_THE_LIST);
                }
            }
            else if (open && !path.equals(RULE))
            {
                found.add(path + ": " + LEFT_OPEN);
            }
        }
        final Set<String> listed = new HashSet<>();
        for (final String path : frozen)
        {
            if (!listed.add(path))
            {
                found.add(path + ": twice on the frozen list");
            }
            else if (!sources.containsKey(path))
            {
                found.add(path + ": on the frozen list, but not found");
            }
        }
        if (frozen.size() > atMost)
        {
            found.add("the frozen list has " + frozen.size() + " classes: it only shrinks, " + atMost + " at most");
        }
        return found;
    }

    /**
     * Whether the code (without its comments and strings) builds a Robolectric screen it leaves open: one that does
     * not go straight into an ActivityController field of the class that an @After method closes or destroys.
     */
    private static boolean leavesOpen(final String code)
    {
        int built = 0;
        for (final Matcher m = BUILD.matcher(code); m.find(); )
        {
            built++;
        }
        if (built == 0)
        {
            return false;
        }
        final Set<String> fields = new HashSet<>();
        for (final Matcher m = CONTROLLER.matcher(code); m.find(); )
        {
            if (depth(code, m.start()) == 1)
            {
                fields.add(m.group(1));
            }
        }
        final String after = afterBodies(code);
        int closed = 0;
        for (final Matcher m = INTO.matcher(code); m.find(); )
        {
            final String field = m.group(1);
            if (fields.contains(field) && Pattern.compile("(?<![\\w.])(?:this\\.)?" + Pattern.quote(field)
                                                          + "(?:\\.\\w+\\(\\))*\\.(?:close|destroy)\\(\\)")
                                                 .matcher(after).find())
            {
                closed++;
            }
        }
        return closed < built;
    }

    /** The bodies of the @After methods of the code, without white space. */
    private static String afterBodies(final String code)
    {
        final StringBuilder bodies = new StringBuilder();
        for (final Matcher m = AFTER.matcher(code); m.find(); )
        {
            final int start = code.indexOf('{', m.end());
            if (start < 0)
            {
                break;
            }
            int depth = 0;
            int end = start;
            do
            {
                final char c = code.charAt(end++);
                depth += (c == '{') ? 1 : (c == '}') ? -1 : 0;
            }
            while ((depth > 0) && (end < code.length()));
            bodies.append(code, start, end).append(';');
        }
        return bodies.toString().replaceAll("\\s+", "");
    }

    private static int depth(final String code, final int at)
    {
        int depth = 0;
        for (int i = 0; i < at; i++)
        {
            final char c = code.charAt(i);
            depth += (c == '{') ? 1 : (c == '}') ? -1 : 0;
        }
        return depth;
    }

    /** Every Java and Kotlin source of the unit tests, by its path under src/test/java. */
    private static Map<String, String> sources()
    {
        final Path root = file(TESTS).toPath();
        final Map<String, String> found = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(root))
        {
            for (final Path p : (Iterable<Path>) walk::iterator)
            {
                final String name = p.getFileName().toString();
                if (name.endsWith(".java") || name.endsWith(".kt"))
                {
                    found.put(root.relativize(p).toString().replace(File.separatorChar, '/'),
                              new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                }
            }
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
        assertTrue("the test sources were not found", found.containsKey(RULE) && (found.size() > 500));
        return found;
    }

    /** A path of the app's module, from the module or from the project, as Gradle or an IDE runs the test. */
    private static File file(final String path)
    {
        for (final String base : new String[]{"", "app/"})
        {
            final File f = new File(base + path);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError("not found: " + path);
    }
}

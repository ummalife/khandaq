package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): the interface size on Android is the font scale every
 * activity is made in. The scale makes each role of the vectors ("type" role_px, with the cap of twice the default
 * unless the system draws it larger) and the rows of the list (row_px_android, at the Android lines of the redesign
 * v2); every activity of the app takes it; message text and its uses stay at the system's own scale; before a profile
 * opens it is M.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KqInterfaceSizeTest
{
    private static final String ROOT = "../../../";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The bases of the platform and of the libraries an activity of the app may stand on. */
    private static final String[] ACTIVITY_BASES = {"Activity", "AppCompatActivity", "FragmentActivity", "ListActivity",
                                                    "PreferenceActivity", "SetPatternActivity",
                                                    "ConfirmPatternActivity", "UCropActivity"};

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
    }

    private static JsonObject type() throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(
                new File(ROOT + "tools/appearance/theme_vectors.json").toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject().getAsJsonObject("type");
    }

    @Test
    public void the_scale_of_an_activity_makes_each_role_and_row_of_the_vectors() throws Exception
    {
        final JsonObject type = type();
        int roles = 0;
        for (final JsonElement element : type.getAsJsonArray("role_px"))
        {
            final JsonObject role = element.getAsJsonObject();
            final float scale = KqInterfaceSize.fontScale(role.get("system").getAsFloat(), role.get("factor").getAsFloat());
            assertEquals(role.toString(), role.get("px").getAsFloat(), role.get("default").getAsFloat() * scale, 0.01f);
            roles++;
        }
        assertTrue(roles > 0);
        int rows = 0;
        for (final JsonElement element : type.getAsJsonArray("row_px_android"))
        {
            final JsonObject row = element.getAsJsonObject();
            final float scale = KqInterfaceSize.fontScale(row.get("system").getAsFloat(), row.get("factor").getAsFloat());
            final KqTypeScale.Spacing spacing =
                    KqTypeScale.Spacing.valueOf(row.get("spacing").getAsString().toUpperCase(Locale.ROOT));
            // AirAdapter.rowDp reads the scale of the activity and asks for the row at M of it.
            assertEquals(row.toString(), row.get("px").getAsFloat(),
                         KqTypeScale.rowPx(row.get("height").getAsFloat(), KqTypeScale.ROW_LINES, 1f, scale, spacing),
                         0.01f);
            rows++;
        }
        assertTrue(rows > 0);
        assertEquals("Android's largest system scale at 150 %: twice", 2f, KqInterfaceSize.fontScale(2f, 1.5f), 0f);
        assertEquals(0.85f * 1.3f, KqInterfaceSize.fontScale(1.3f, 0.85f), 1e-6f);
    }

    @Test
    public void an_activity_is_made_in_the_profiles_interface_size_and_at_m_before_one_opens()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final float system = base.getResources().getConfiguration().fontScale;
        assertSame("before a profile opens: as the system draws it", base, KqInterfaceSize.attach(base));
        ProfileAppearance.open(new ProfileAppearanceTest.Row(null), null, false);
        assertSame("at M nothing changes", base, KqInterfaceSize.attach(base));
        assertTrue(ProfileAppearance.chooseInterfaceSize(1.25f));
        assertEquals(KqInterfaceSize.fontScale(system, 1.25f),
                     KqInterfaceSize.attach(base).getResources().getConfiguration().fontScale, 1e-6f);
        ProfileAppearance.close();
        assertSame("after Log out", base, KqInterfaceSize.attach(base));
    }

    @Test
    public void an_activity_overrides_the_font_scale_alone()
    {
        // A copy of the whole configuration would hold the orientation and the width of the moment the activity was
        // made, for an activity that takes a rotation itself.
        final android.content.res.Configuration expected = new android.content.res.Configuration();
        expected.fontScale = 1.25f;
        assertEquals(expected, KqInterfaceSize.override(1.25f));
        assertEquals(android.content.res.Configuration.ORIENTATION_UNDEFINED, KqInterfaceSize.override(2f).orientation);
        assertEquals(android.content.res.Configuration.SCREEN_WIDTH_DP_UNDEFINED,
                     KqInterfaceSize.override(2f).screenWidthDp);
    }

    @Test
    public void message_text_is_at_the_systems_scale_whatever_the_interface_size()
    {
        // The system's metrics at a density of 2 and a text scale of 1.25; the app's window at a density of 3.
        final android.util.DisplayMetrics system = new android.util.DisplayMetrics();
        system.density = 2f;
        system.scaledDensity = 2.5f;
        assertEquals(16f * 1.25f * 3f, KqInterfaceSize.spPx(16f, system, 3f), 1e-3f);
        assertEquals(12.5f * 1.25f, KqInterfaceSize.spPx(12.5f, system, 1f), 1e-3f);

        // At M the system's scale is the activity's own, as the conversation drew it before (the tests' resources).
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1.3f);
        assertEquals(1.3f, KqInterfaceSize.systemScale(context.getResources()), 0f);
        ProfileAppearance.open(new ProfileAppearanceTest.Row(null), null, false);
        assertEquals(1.3f, KqInterfaceSize.systemScale(context.getResources()), 0f);
        ProfileAppearance.chooseInterfaceSize(1.5f);
        assertEquals("another size: the system's configuration, not the activity's",
                     android.content.res.Resources.getSystem().getConfiguration().fontScale,
                     KqInterfaceSize.systemScale(context.getResources()), 0f);
    }

    @Test
    public void every_activity_of_the_app_is_made_in_the_interface_size() throws Exception
    {
        final Map<String, String> bases = new HashMap<>();
        final Map<String, Boolean> attaches = new HashMap<>();
        final Pattern declaration =
                Pattern.compile("(?m)^(?:public |final |abstract )*class (\\w+) extends (?:[\\w.]+\\.)?(\\w+)");
        final File[] files = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        for (final File file : files)
        {
            final String source = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            final Matcher matcher = declaration.matcher(source);
            if (matcher.find())
            {
                bases.put(matcher.group(1), matcher.group(2));
                attaches.put(matcher.group(1),
                             // On the second space's context too (task 18, A8: Spaces.wrap).
                             source.contains("super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));"));
            }
        }
        int activities = 0;
        for (final String name : bases.keySet())
        {
            // Up the classes of the app to a base of the platform or a library: one of them attaches the size. A class
            // may extend one of the same name in another package, so the walk stops where it was before.
            boolean made = false;
            final java.util.Set<String> seen = new java.util.HashSet<>();
            for (String at = name; at != null && bases.containsKey(at) && seen.add(at); at = bases.get(at))
            {
                made |= Boolean.TRUE.equals(attaches.get(at));
                if (java.util.Arrays.asList(ACTIVITY_BASES).contains(bases.get(at)))
                {
                    activities++;
                    assertTrue(name + " is made in the interface size", made);
                    break;
                }
            }
        }
        assertTrue("found " + activities, activities >= 60);
        assertTrue(Boolean.TRUE.equals(attaches.get("KqActivity")));
        assertEquals("KqActivity", bases.get("MainActivity"));
        assertEquals("KqActivity", bases.get("AirScreenActivity"));
    }

    @Test
    public void message_text_and_the_conversations_layout_stay_at_the_systems_scale() throws Exception
    {
        final String transcript = read(JAVA + "AirTranscript.java");
        assertTrue(transcript.contains(
                "textMetrics(KqInterfaceSize.systemPx(res, size), KqInterfaceSize.systemPx(res, line),"));
        assertTrue(transcript.contains("tileSlot(model != null, endsRun, KqInterfaceSize.systemScale(tile.getResources()));"));
        assertTrue(transcript.contains(
                "author.setMaxLines(KqInterfaceSize.systemScale(author.getResources()) >= TILE_COLUMN_FONT_SCALE"));
        final String row = read(JAVA + "AirBubbleRow.java");
        assertTrue(row.contains("KqInterfaceSize.systemPx(res, R.dimen.kq_text_body)"));
        assertTrue(row.contains("AirBubbleWidth.widest(column, margin, beside, measure, KqInterfaceSize.systemScale(res));"));
        // A profile that opens under an activity made at M makes it again in its size.
        final String store = read(JAVA + "ProfileStore.java");
        assertTrue(store.contains("final boolean resized = !KqInterfaceSize.inForce(activity);"));
        assertTrue(store.contains("activity.recreate();"));
    }

    private static String read(final String path) throws Exception
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}

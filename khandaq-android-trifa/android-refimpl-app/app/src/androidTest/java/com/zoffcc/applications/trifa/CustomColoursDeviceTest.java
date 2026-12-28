package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): on a device with Android 11
 * or later, a person's own colours reach every role of a screen: the attributes of its theme, what its code asks, and
 * what a layout and a drawable made in it draw from them, by day, by night and on black. A dialog over the screen takes
 * them; a card of an authored theme keeps its own; the lock and an authored theme get no table. The appearance is a
 * profile's kept in memory: no profile is made and nothing goes out. Each screen of the person's colours leaves a
 * picture in the app's files/custom-colours.
 */
@RunWith(AndroidJUnit4.class)
public class CustomColoursDeviceTest
{
    private static final String TAG = "KQA11Y";
    /** Your colours over Sand: the accent, our bubble and the ground of each side chosen, the rest derived. */
    private static final String CUSTOM = "{\"format\":\"khandaq-appearance\",\"mode\":\"%s\",\"black\":%s,"
                                         + "\"theme\":\"custom\",\"custom\":{\"base\":\"sand\","
                                         + "\"light\":{\"accent\":\"#7a3b5c\",\"bubble-own\":\"#f3d9e5\","
                                         + "\"ground\":\"#f6efe9\"},"
                                         + "\"dark\":{\"accent\":\"#e0a3c0\",\"bubble-own\":\"#4a2238\","
                                         + "\"ground\":\"#1c1418\"}}}";
    private static final String AUTHORED = "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"theme\":\"ink\"}";

    private Instrumentation instrumentation;
    private Context context;
    @Nullable
    private String stored;
    private int nightMode;

    @Before
    public void setUp()
    {
        assumeTrue("the loaders came with Android 11", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R);
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        nightMode = AppCompatDelegate.getDefaultNightMode();
    }

    @After
    public void asBefore()
    {
        if (instrumentation == null)
        {
            return;
        }
        instrumentation.runOnMainSync(() -> AppCompatDelegate.setDefaultNightMode(nightMode));
        ProfileAppearance.close();
    }

    /** Opens an appearance kept in memory and puts its mode in force, as a profile that opens does. */
    private void open(@NonNull final String json)
    {
        stored = json;
        final String choice = ProfileAppearance.open(new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                return stored;
            }

            @Override
            public void write(@NonNull final String written)
            {
                stored = written;
            }
        }, null, false);
        instrumentation.runOnMainSync(() -> ProfileAppearance.apply(choice));
    }

    private void openCustom(@NonNull final String mode, final boolean black)
    {
        open(String.format(CUSTOM, mode, black));
        assertNotNull(ProfileAppearance.customInForce(false));
        assertNotNull(ProfileAppearance.customInForce(true));
    }

    private static String hex(final int colour)
    {
        return String.format("#%08X", colour);
    }

    /** The colour a theme gives an attribute. */
    private static int themed(@NonNull final Context in, final int attribute)
    {
        final TypedValue value = new TypedValue();
        assertTrue(in.getTheme().resolveAttribute(attribute, value, true));
        return value.data;
    }

    private static int indexOf(@NonNull final String role)
    {
        for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
        {
            if (KqPaletteTokens.ROLES[index].equals(role))
            {
                return index;
            }
        }
        throw new AssertionError(role);
    }

    /** Every role of a screen is the palette's: in its theme, in its code, in a layout and a drawable made in it. */
    private static void everyRoleIs(@NonNull final String side, @NonNull final Activity screen,
                                    @NonNull final int[] palette)
    {
        for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
        {
            final String role = side + " " + KqPaletteTokens.ROLES[index];
            assertEquals(role + " in the theme", hex(palette[index]),
                         hex(themed(screen, KqPaletteTokens.ATTRS[index])));
            assertEquals(role + " in the code", hex(palette[index]),
                         hex(AirUi.color(screen, KqPaletteTokens.COLORS[index])));
        }
        // A row of a layout (a member of a group: the name in ink, the presence in ink-3) and a card's drawable (the
        // surface), each drawn from the theme.
        final View row = LayoutInflater.from(screen).inflate(R.layout.group_info_member_row, null);
        assertEquals(side + " a layout's ink", hex(palette[indexOf("ink")]),
                     hex(((TextView) row.findViewById(R.id.group_member_name)).getCurrentTextColor()));
        assertEquals(side + " a layout's ink-3", hex(palette[indexOf("ink-3")]),
                     hex(((TextView) row.findViewById(R.id.group_member_status)).getCurrentTextColor()));
        final Drawable card = screen.getDrawable(R.drawable.air_bg_page_card);
        assertTrue(side + " a card's drawable", card instanceof GradientDrawable);
        final ColorStateList fill = ((GradientDrawable) card).getColor();
        assertNotNull(fill);
        assertEquals(side + " a drawable's surface", hex(palette[indexOf("surface")]), hex(fill.getDefaultColor()));
    }

    /** A screen of Settings in the appearance open, in front and drawn. */
    private ActivityScenario<AirSoundSetActivity> screen()
    {
        final ActivityScenario<AirSoundSetActivity> scenario = ActivityScenario.launch(AirSoundSetActivity.class);
        instrumentation.waitForIdleSync();
        SystemClock.sleep(500);
        return scenario;
    }

    @Test
    public void every_role_by_day_is_the_persons()
    {
        openCustom(AppearanceDocument.MODE_LIGHT, false);
        try (ActivityScenario<AirSoundSetActivity> screen = screen())
        {
            shot("day");
            screen.onActivity(activity -> everyRoleIs("by day", activity, ProfileAppearance.customInForce(false)));
        }
    }

    @Test
    public void every_role_by_night_and_on_black_is_the_persons()
    {
        openCustom(AppearanceDocument.MODE_DARK, false);
        try (ActivityScenario<AirSoundSetActivity> screen = screen())
        {
            shot("night");
            screen.onActivity(activity -> everyRoleIs("by night", activity, ProfileAppearance.customInForce(true)));
        }
        ProfileAppearance.close();
        openCustom(AppearanceDocument.MODE_DARK, true);
        try (ActivityScenario<AirSoundSetActivity> screen = screen())
        {
            shot("black");
            screen.onActivity(activity -> everyRoleIs("on black", activity, ProfileAppearance.customInForce(true)));
        }
    }

    @Test
    public void a_dialog_takes_the_persons_colours_and_a_card_keeps_its_theme()
    {
        openCustom(AppearanceDocument.MODE_LIGHT, false);
        try (ActivityScenario<AirSoundSetActivity> screen = screen())
        {
            screen.onActivity(activity -> {
                final int[] palette = ProfileAppearance.customInForce(false);
                final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity).setMessage("-").create();
                for (final String role : new String[]{"accent", "raised", "ink", "ink-2", "line"})
                {
                    assertEquals("a dialog's " + role, hex(palette[indexOf(role)]),
                                 hex(themed(dialog.getContext(), KqPaletteTokens.ATTRS[indexOf(role)])));
                }
                // A card of Appearance (AirThemeCards) draws its theme in the overlay of that theme over the screen.
                final int ink = KqPalette.overlay("ink", AppearanceDocument.VARIANT_LIGHT);
                final Context card = new ContextThemeWrapper(activity, ink);
                final Context authored = new ContextThemeWrapper(context.getApplicationContext(), ink);
                for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
                {
                    final int attribute = KqPaletteTokens.ATTRS[index];
                    assertEquals("a card's " + KqPaletteTokens.ROLES[index], hex(themed(authored, attribute)),
                                 hex(themed(card, attribute)));
                }
            });
        }
    }

    @Test
    public void the_lock_and_an_authored_theme_get_no_table()
    {
        openCustom(AppearanceDocument.MODE_LIGHT, false);
        final Intent lock = new Intent(context, PinActivity.class).putExtra(PinActivity.EXTRA_MODE,
                                                                             PinActivity.MODE_SET);
        try (ActivityScenario<PinActivity> pin = ActivityScenario.launchActivityForResult(lock))
        {
            instrumentation.waitForIdleSync();
            pin.onActivity(activity -> noTable("the lock", activity, KqPalette.overlayDefault(
                    KqPalette.isNight(activity.getResources().getConfiguration()))));
        }
        ProfileAppearance.close();
        open(AUTHORED);
        try (ActivityScenario<AirSoundSetActivity> screen = screen())
        {
            screen.onActivity(activity -> noTable("Ink", activity,
                                                  KqPalette.overlay("ink", AppearanceDocument.VARIANT_LIGHT)));
        }
    }

    /** A screen with no table of a person's colours: its theme is its overlay's, and kq_custom_ the app's own. */
    private void noTable(@NonNull final String what, @NonNull final Activity screen, final int overlay)
    {
        final Context authored = new ContextThemeWrapper(context.getApplicationContext(), overlay);
        for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
        {
            final String role = what + " " + KqPaletteTokens.ROLES[index];
            assertEquals(role, hex(themed(authored, KqPaletteTokens.ATTRS[index])),
                         hex(themed(screen, KqPaletteTokens.ATTRS[index])));
            assertEquals(role + ": no table", hex(screen.getColor(KqPaletteTokens.COLORS[index])),
                         hex(screen.getColor(KqPaletteTokens.CUSTOM_COLORS[index])));
        }
    }

    /** A picture of the screen, kept in files/custom-colours. */
    private void shot(@NonNull final String name)
    {
        SystemClock.sleep(300);
        final Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot();
        if (bitmap == null)
        {
            Log.i(TAG, "shot " + name + ": no picture");
            return;
        }
        final File dir = new File(context.getFilesDir(), "custom-colours");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png")))
        {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        catch (Exception e)
        {
            Log.i(TAG, "shot " + name + ": " + e.getClass().getSimpleName());
        }
    }
}

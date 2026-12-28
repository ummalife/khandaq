package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): on a device with Android 11
 * or later, a person's own colours reach every role of a screen: the attributes of its theme, what its code asks, and
 * what a layout and a drawable made in it draw from them, by day, by night and on black. A dialog over the screen takes
 * them; a card of an authored theme keeps its own; the lock and an authored theme get no table. A context drawn on a
 * side of its own takes them too: the dialog over a media screen, the tile of a call and the preview of Your
 * colours. The appearance is a profile's kept in memory: no profile is made and nothing goes out. Each screen of
 * the person's colours leaves a picture in the app's files/custom-colours.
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

    /**
     * Every role of a screen, or of a context drawn on a side of its own, is the palette's: in its theme, in its code,
     * in a layout and a drawable made in it.
     */
    private static void everyRoleIs(@NonNull final String side, @NonNull final Context screen,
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

    /**
     * A dialog over a media screen and the tile of a call are drawn on the dark side whatever the app's mode,
     * and take the person's dark colours on every role, the app being in its light mode here. The dialog made over
     * that context reads them too, and stays on that side once made (AppCompat keeps it in its activity's night mode).
     */
    @Test
    public void a_dialog_over_a_media_screen_and_the_tile_of_a_call_take_the_persons_dark_colours() throws Exception
    {
        openCustom(AppearanceDocument.MODE_LIGHT, false);
        final Intent open = new Intent(context, MediaSendPreviewActivity.class).putParcelableArrayListExtra(
                MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(Collections.singletonList(photo())));
        try (ActivityScenario<MediaSendPreviewActivity> media = ActivityScenario.launchActivityForResult(open))
        {
            instrumentation.waitForIdleSync();
            SystemClock.sleep(500);
            final int[] night = ProfileAppearance.customInForce(true);
            final AtomicReference<AlertDialog> shown = new AtomicReference<>();
            media.onActivity(activity -> {
                assertTrue("a media screen is drawn dark",
                           KqPalette.isNight(activity.getResources().getConfiguration()));
                final Context themed = AirUi.appThemed(activity);
                everyRoleIs("a dialog over a media screen", themed, night);
                final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(themed).setTitle("-").setMessage("-")
                                                                                   .create();
                dialog.show();
                shown.set(dialog);
            });
            instrumentation.waitForIdleSync();
            shot("media-dialog");
            media.onActivity(activity -> {
                final AlertDialog dialog = shown.get();
                try
                {
                    final Context made = dialog.getContext();
                    assertTrue("the dialog stays dark", KqPalette.isNight(made.getResources().getConfiguration()));
                    for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
                    {
                        assertEquals("the dialog's " + KqPaletteTokens.ROLES[index], hex(night[index]),
                                     hex(themed(made, KqPaletteTokens.ATTRS[index])));
                    }
                }
                finally
                {
                    dialog.dismiss();
                }
                everyRoleIs("the tile of a call", AirCallStageController.darkContext(activity), night);
                // Over a light context too: the tile is drawn by night whatever its base.
                everyRoleIs("the tile of a call over a light context", AirCallStageController.darkContext(context),
                            night);
            });
        }
    }

    /**
     * The preview of Your colours draws the palette edited on every role, on the side edited: the light one
     * as the screen opens in the light mode, then the dark one once Dark is chosen.
     */
    @Test
    public void the_preview_of_your_colours_draws_them_on_every_role_of_each_side()
    {
        openCustom(AppearanceDocument.MODE_LIGHT, false);
        try (ActivityScenario<AirColoursActivity> screen = ActivityScenario.launch(AirColoursActivity.class))
        {
            instrumentation.waitForIdleSync();
            SystemClock.sleep(500);
            shot("preview-light");
            screen.onActivity(activity -> {
                everyRoleIs("the preview by day", preview(activity), AirColours.open(false).editedPalette());
                final View dark = shownWithText(activity.getWindow().getDecorView(),
                                                activity.getString(R.string.air_theme_dark));
                assertNotNull("Dark", dark);
                assertTrue(dark.performClick());
            });
            instrumentation.waitForIdleSync();
            SystemClock.sleep(300);
            shot("preview-dark");
            screen.onActivity(activity -> {
                final AirColours edited = AirColours.open(false);
                edited.editDark(true);
                everyRoleIs("the preview by night", preview(activity), edited.editedPalette());
                // The preview's table is its own: the screen keeps the person's colours in force, those of the day.
                everyRoleIs("the screen under the preview", activity, ProfileAppearance.customInForce(false));
            });
        }
    }

    /** The context of the preview of Your colours on the screen. */
    @NonNull
    private static Context preview(@NonNull final Activity screen)
    {
        final View preview = firstOf(screen.getWindow().getDecorView(), AirTextPreview.class);
        assertNotNull("the preview", preview);
        return preview.getContext();
    }

    @Nullable
    private static View firstOf(@NonNull final View view, @NonNull final Class<? extends View> kind)
    {
        if (kind.isInstance(view))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = firstOf(group.getChildAt(i), kind);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** The first view shown that can be tapped with these words. */
    @Nullable
    private static View shownWithText(@NonNull final View view, @NonNull final String words)
    {
        if (view instanceof TextView && view.isShown() && view.isClickable()
            && words.contentEquals(((TextView) view).getText()))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = shownWithText(group.getChildAt(i), words);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** A photo for a media screen, written into the app's cache. */
    @NonNull
    private Uri photo() throws Exception
    {
        final File file = new File(context.getCacheDir(), "custom-colours-photo.jpg");
        final Bitmap bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
        new Canvas(bitmap).drawColor(Color.rgb(46, 125, 50));
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        bitmap.recycle();
        return Uri.fromFile(file);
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

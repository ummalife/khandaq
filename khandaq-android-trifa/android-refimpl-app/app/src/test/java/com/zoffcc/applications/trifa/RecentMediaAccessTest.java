package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.os.Build;

import androidx.preference.PreferenceManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (19.12.2026): the tile "Show recent photos" at the start of the attach sheet's row of recent media asks for
 * the phone's photos when tapped, never before: READ_EXTERNAL_STORAGE on Android 8 to 12, READ_MEDIA_IMAGES and
 * READ_MEDIA_VIDEO from 13, and from 14 also the photos the person chose, which count as access. Allowed, the row fills
 * at once; refused, the tile stays; refused for good, the tile opens the app's page of the phone's settings.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class RecentMediaAccessTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void each_android_asks_for_its_own_permissions()
    {
        assertArrayEquals(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                          RecentMediaAccess.readPermissions(Build.VERSION_CODES.O));
        assertArrayEquals(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                          RecentMediaAccess.readPermissions(Build.VERSION_CODES.S_V2));
        assertArrayEquals(new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO},
                          RecentMediaAccess.readPermissions(Build.VERSION_CODES.TIRAMISU));
        assertArrayEquals(new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                                       Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED},
                          RecentMediaAccess.readPermissions(Build.VERSION_CODES.UPSIDE_DOWN_CAKE));
    }

    @Test
    public void a_tap_fills_asks_or_opens_the_settings()
    {
        assertEquals(RecentMediaAccess.Tap.FILL, RecentMediaAccess.tapFor(true, true, false));
        assertEquals("never asked", RecentMediaAccess.Tap.ASK, RecentMediaAccess.tapFor(false, false, false));
        assertEquals("refused once", RecentMediaAccess.Tap.ASK, RecentMediaAccess.tapFor(false, true, true));
        assertEquals("refused for good", RecentMediaAccess.Tap.SETTINGS, RecentMediaAccess.tapFor(false, true, false));
    }

    @Test
    @Config(sdk = 27)
    public void android_8_asks_for_storage_at_the_tap_and_fills_after_allow()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final AtomicInteger filled = new AtomicInteger();
        RecentMediaAccess.tap(activity, filled::incrementAndGet);
        assertEquals(0, filled.get());
        final ShadowActivity.PermissionsRequest asked = Shadows.shadowOf(activity).getLastRequestedPermission();
        assertEquals(RecentMediaAccess.REQUEST_RECENT, asked.requestCode);
        assertArrayEquals(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, asked.requestedPermissions);
        assertTrue(PreferenceManager.getDefaultSharedPreferences(activity)
                                    .getBoolean(RecentMediaAccess.PREF_ASKED, false));
        Shadows.shadowOf(activity.getApplication()).grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
        assertTrue(RecentMediaAccess.onResult(activity, RecentMediaAccess.REQUEST_RECENT));
        assertEquals("the row fills at once", 1, filled.get());
        assertTrue(MediaSendPreviewHelper.hasMediaReadPermission(activity));
    }

    @Test
    @Config(sdk = 30)
    public void android_11_refused_keeps_the_tile()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final AtomicInteger filled = new AtomicInteger();
        RecentMediaAccess.tap(activity, filled::incrementAndGet);
        assertTrue(RecentMediaAccess.onResult(activity, RecentMediaAccess.REQUEST_RECENT));
        assertEquals("refused: nothing fills", 0, filled.get());
        assertFalse(MediaSendPreviewHelper.hasMediaReadPermission(activity));
    }

    @Test
    public void android_14_counts_the_photos_the_person_chose()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertFalse(RecentMediaAccess.readable(activity));
        final AtomicInteger filled = new AtomicInteger();
        RecentMediaAccess.tap(activity, filled::incrementAndGet);
        assertEquals(3, Shadows.shadowOf(activity).getLastRequestedPermission().requestedPermissions.length);
        Shadows.shadowOf(activity.getApplication())
               .grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        RecentMediaAccess.onResult(activity, RecentMediaAccess.REQUEST_RECENT);
        assertEquals("partial access is access", 1, filled.get());
        assertTrue(MediaSendPreviewHelper.hasMediaReadPermission(activity));
    }

    @Test
    public void readable_fills_without_a_question()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Shadows.shadowOf(activity.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES);
        final AtomicInteger filled = new AtomicInteger();
        RecentMediaAccess.tap(activity, filled::incrementAndGet);
        assertEquals(1, filled.get());
        assertNull(Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void the_tile_stands_at_the_start_of_the_row_in_both_chats()
    {
        final String layout = ChatPinsTest.read(RES + "layout/bottomsheet_attach.xml");
        ChatPinsTest.assertInOrder(layout, "android:id=\"@+id/attach_recent_offer\"",
                                   "android:id=\"@+id/attach_recent_allow\"", "android:layout_weight=\"1\"",
                                   "android:text=\"@string/air_attach_show_recent\"", "<Space",
                                   "android:layout_weight=\"2\"", "android:id=\"@+id/attach_media_grid\"");
        final String sheet = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AttachSheet.java"),
                                                                 "static void offerRecent("));
        ChatPinsTest.assertInOrder(sheet, "if(RecentMediaAccess.readable(activity)){", "fillRecent(activity,sheet,content,send);",
                                   "atLeastOneRowTall(offer);",
                                   "finalRunnablereveal=()->{if(sheet.isShowing()&&(offer.getVisibility()==View.VISIBLE)){",
                                   "offer.setVisibility(View.GONE);fillRecent(activity,sheet,content,send);",
                                   "allow.setOnClickListener(v->RecentMediaAccess.tap(activity,reveal));",
                                   "addOnWindowFocusChangeListener(hasFocus->{if(hasFocus&&RecentMediaAccess.readable(activity)){reveal.run();");
        assertTrue(ChatPinsTest.read(JAVA + "MessageListActivity.java")
                               .contains("AttachSheet.offerRecent(this, sheet, content, this::sendPickedMediaToPreview);"));
        assertTrue(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java")
                               .contains("AttachSheet.offerRecent(this, sheet, content, this::sendPickedMediaToGroup);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "KqActivity.java"),
                                                       "public void onRequestPermissionsResult("))
                               .contains("RecentMediaAccess.onResult(this,requestCode);"));
        assertTrue(ChatPinsTest.read("src/main/AndroidManifest.xml")
                               .contains("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"));
        assertTrue(ChatPinsTest.read(RES + "values-ru/strings_air.xml")
                               .contains("<string name=\"air_attach_show_recent\">Показать недавние фото</string>"));
    }
}

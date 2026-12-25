package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.os.Build;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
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
 * KHANDAQ (19.12.2026, from the Huawei window): the phone's storage is asked for when the person saves into it, on
 * Android 8 and 9 only, never at a start. The main screen asked at every start below Android 13, so a new profile met
 * "Allow Khandaq to access photos and media on your device?" right after "Your ID is ready".
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class StoragePermissionTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();

    @Test
    public void only_android_8_and_9_need_it_to_save()
    {
        assertTrue(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.O));
        assertTrue(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.O_MR1));
        assertTrue(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.P));
        assertFalse(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.Q));
        assertFalse(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.R));
        assertFalse(StoragePermission.savingNeedsPermission(Build.VERSION_CODES.TIRAMISU));
    }

    @Test
    @Config(sdk = 27)
    public void android_8_asks_at_the_save_and_saves_after_the_answer()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final AtomicInteger saved = new AtomicInteger();
        StoragePermission.whenSaving(activity, saved::incrementAndGet);
        assertEquals("nothing saved before the answer", 0, saved.get());
        final ShadowActivity.PermissionsRequest asked = Shadows.shadowOf(activity).getLastRequestedPermission();
        assertEquals(StoragePermission.REQUEST_SAVE, asked.requestCode);
        assertArrayEquals(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, asked.requestedPermissions);
        assertFalse("another question's answer is not this one", StoragePermission.onResult(activity, 1));
        assertTrue(StoragePermission.onResult(activity, StoragePermission.REQUEST_SAVE));
        assertEquals("the save runs once the person answered", 1, saved.get());
        StoragePermission.onResult(activity, StoragePermission.REQUEST_SAVE);
        assertEquals("and only once", 1, saved.get());
    }

    @Test
    @Config(sdk = 27)
    public void android_8_with_the_permission_saves_at_once()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        Shadows.shadowOf(activity.getApplication()).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        final AtomicInteger saved = new AtomicInteger();
        StoragePermission.whenSaving(activity, saved::incrementAndGet);
        assertEquals(1, saved.get());
        assertNull(Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    @Config(sdk = 34)
    public void android_10_and_later_save_through_mediastore_and_ask_nothing()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final AtomicInteger saved = new AtomicInteger();
        StoragePermission.whenSaving(activity, saved::incrementAndGet);
        assertEquals(1, saved.get());
        assertNull(Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void nothing_asks_for_storage_at_the_start_and_every_save_goes_through_the_question()
    {
        final String main = ChatPinsTest.read(JAVA + "MainActivity.java");
        assertFalse(main.contains("PermissionsDispatcher"));
        assertFalse(main.contains("@NeedsPermission"));
        assertFalse(main.contains("@RuntimePermissions"));
        assertFalse(main.contains("WRITE_EXTERNAL_STORAGE"));
        assertTrue(main.contains("NotificationPermission.askAtStart(this);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "KqActivity.java"),
                                                       "public void onRequestPermissionsResult("))
                           .contains("StoragePermission.onResult(this,requestCode);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirFileEntry.java"),
                                                       "static void askExport("))
                           .contains("()->StoragePermission.whenSaving(context,export)"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "MediaAlbumActions.java"),
                                                       "private static void save("))
                           .contains("StoragePermission.whenSaving(context,()->saveNow(context,cells));"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "HelperMessage.java"),
                                                       "static void save_selected_messages(Context c)"))
                           .contains("StoragePermission.whenSaving(c,()->save_selected_messages_now(c));"));
    }
}

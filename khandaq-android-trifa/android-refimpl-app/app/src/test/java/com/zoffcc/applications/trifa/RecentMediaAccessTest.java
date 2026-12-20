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
    public void android_14_tells_the_chosen_photos_from_all()
    {
        final int fourteen = Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
        assertTrue("the chosen alone", RecentMediaAccess.partial(fourteen, false, false, true));
        assertFalse("all photos", RecentMediaAccess.partial(fourteen, true, false, true));
        assertFalse("all videos", RecentMediaAccess.partial(fourteen, false, true, true));
        assertFalse("nothing", RecentMediaAccess.partial(fourteen, false, false, false));
        assertFalse("Android 13 asks for all or nothing",
                    RecentMediaAccess.partial(Build.VERSION_CODES.TIRAMISU, false, false, true));
    }

    /**
     * KHANDAQ (QA 20.12.2026): with only the photos the person chose readable, "Select more" asks the same question
     * again, which Android 14 then shows to choose more or let all be read, and the row is read again after any answer.
     */
    @Test
    public void select_more_asks_again_and_reads_the_row_again()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertFalse(RecentMediaAccess.partial(activity));
        Shadows.shadowOf(activity.getApplication())
               .grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        assertTrue(RecentMediaAccess.readable(activity));
        assertTrue("the chosen photos alone", RecentMediaAccess.partial(activity));
        final AtomicInteger read = new AtomicInteger();
        RecentMediaAccess.selectMore(activity, read::incrementAndGet);
        final ShadowActivity.PermissionsRequest asked = Shadows.shadowOf(activity).getLastRequestedPermission();
        assertEquals(RecentMediaAccess.REQUEST_RECENT, asked.requestCode);
        assertArrayEquals(RecentMediaAccess.readPermissions(Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
                          asked.requestedPermissions);
        assertEquals("not before the answer", 0, read.get());
        // Keep the current choice, or another one: still the chosen alone, the row read again with the tile.
        assertTrue(RecentMediaAccess.onResult(activity, RecentMediaAccess.REQUEST_RECENT));
        assertEquals(1, read.get());
        assertTrue(RecentMediaAccess.partial(activity));
        // Allow all: the row read again, without the tile.
        RecentMediaAccess.selectMore(activity, read::incrementAndGet);
        Shadows.shadowOf(activity.getApplication())
               .grantPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO);
        assertTrue(RecentMediaAccess.onResult(activity, RecentMediaAccess.REQUEST_RECENT));
        assertEquals(2, read.get());
        assertFalse(RecentMediaAccess.partial(activity));
        assertTrue(RecentMediaAccess.readable(activity));
    }

    @Test
    @Config(sdk = 30)
    public void below_14_access_is_never_partial()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Shadows.shadowOf(activity.getApplication()).grantPermissions(Manifest.permission.READ_EXTERNAL_STORAGE);
        assertTrue(RecentMediaAccess.readable(activity));
        assertFalse(RecentMediaAccess.partial(activity));
    }

    /**
     * KHANDAQ (QA 20.12.2026): the row starts with "Select more" while only the chosen photos are readable, also when
     * none was chosen (the row was then not shown at all and nothing could be added); the answer reads it again in its
     * place. Elsewhere the row is as before.
     */
    @Test
    public void the_row_starts_with_select_more_while_only_the_chosen_photos_are_readable()
    {
        final String sheet = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AttachSheet.java"));
        final String fill = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AttachSheet.java"),
                                                                "static void fillRecent("));
        ChatPinsTest.assertInOrder(fill, "finalbooleanagain=grid.getLayoutManager()!=null;", "if(!again){",
                                   "oneRowTall(mediaLoading);",
                                   "if(again){showChoice(content,Collections.emptyList());}",
                                   "finalbooleanmore=RecentMediaAccess.partial(activity);",
                                   "if((recentMedia.isEmpty()&&!more)||", "grid.setVisibility(View.GONE);return;",
                                   "if(!again){grid.setLayoutManager(recentRow(activity,grid));}", "if(more){",
                                   "if(sheet.isShowing()){fillRecent(activity,sheet,content,send);}",
                                   "newSelectMore(()->RecentMediaAccess.selectMore(activity,refill));",
                                   "grid.setAdapter(newConcatAdapter(tile,media));", "else{grid.setAdapter(media);}");
        ChatPinsTest.assertInOrder(sheet, "staticfinalclassSelectMoreextendsRecyclerView.Adapter",
                                   "inflate(R.layout.item_media_more,parent,false);AirUi.markAsButton(tile);"
                                   + "tile.setOnClickListener(v->tap.run());",
                                   "publicintgetItemCount(){return1;}");
        final String tile = ChatPinsTest.read(RES + "layout/item_media_more.xml");
        ChatPinsTest.assertInOrder(tile, "android:contentDescription=\"@string/air_attach_select_more\"",
                                   "android:src=\"@drawable/kq_ic_image_plus\"", "app:tint=\"?attr/kqAccent\"",
                                   "android:text=\"@string/air_attach_select_more\"",
                                   "android:textColor=\"?attr/kqAccent\"");
        assertTrue(ChatPinsTest.read(RES + "values/strings_air.xml")
                               .contains("<string name=\"air_attach_select_more\">Select more</string>"));
        assertTrue(ChatPinsTest.read(RES + "values-ru/strings_air.xml")
                               .contains("<string name=\"air_attach_select_more\">Выбрать ещё</string>"));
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

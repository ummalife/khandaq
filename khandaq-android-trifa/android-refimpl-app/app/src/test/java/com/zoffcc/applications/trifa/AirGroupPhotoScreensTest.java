package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 1 to 3, 6, 7, 34 and 35): the screens of a group's photo. The
 * group's settings offer Choose a photo, or Change photo and Remove the photo, to a founder or a moderator only, read
 * off the main thread with the photo: on while the group is connected, else off with why under them (rule 2); the picture comes from the picker of our own photo
 * and its crop, and is set or removed on the worker; what did not go is said under the rows. The dossier's head shows
 * the group's tile at 96, its photo read off the main thread, and a tap on the photo opens it whole in the viewer.
 * Both screens hear GroupPhotos' listener.
 */
public class AirGroupPhotoScreensTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String java(final String file)
    {
        return bare(read(JAVA + file));
    }

    private static String method(final String file, final String signature)
    {
        return bare(body(read(JAVA + file), signature));
    }

    @Test
    public void a_change_that_did_not_go_says_why_in_words_that_exist()
    {
        assertEquals(0, AirGroupPhoto.failure(GroupPhotos.Result.DONE, -1));
        assertEquals(R.string.air_group_photo_too_small, AirGroupPhoto.failure(GroupPhotos.Result.TOO_SMALL, -1));
        assertEquals(R.string.air_group_photo_unusable, AirGroupPhoto.failure(GroupPhotos.Result.UNUSABLE, -1));
        assertEquals(R.string.air_group_setting_not_saved,
                     AirGroupPhoto.failure(GroupPhotos.Result.NOT_CONNECTED, AirGroupModel.ROLE_FOUNDER));
        assertEquals(R.string.air_group_setting_not_saved, AirGroupPhoto.failure(GroupPhotos.Result.FAILED, -1));
        // Not a founder or a moderator any more: what the role we have does, as the dossier says it.
        assertEquals(R.string.air_group_you_user,
                     AirGroupPhoto.failure(GroupPhotos.Result.NOT_ALLOWED, AirGroupModel.ROLE_USER));
        assertEquals(R.string.air_group_you_observer,
                     AirGroupPhoto.failure(GroupPhotos.Result.NOT_ALLOWED, AirGroupModel.ROLE_OBSERVER));
        assertEquals(R.string.air_group_setting_not_saved,
                     AirGroupPhoto.failure(GroupPhotos.Result.NOT_ALLOWED, -1));
    }

    @Test
    public void every_language_has_the_words_of_the_photo()
    {
        final String english = read("src/main/res/values/strings_air_group_photo.xml");
        assertTrue(english.contains("<string name=\"air_group_photo\">Group photo</string>"));
        assertTrue(english.contains("<string name=\"air_group_photo_too_small\">This picture is too small.</string>"));
        assertTrue(english.contains(
                "<string name=\"air_group_photo_unusable\">This picture could not be used.</string>"));
        assertTrue(english.contains("<string name=\"air_group_photo_offline\">The group is not connected. You can change"
                                    + " its photo once it connects.</string>"));
        final List<String> languages = new ArrayList<>();
        final File res = new File(new File("src/main/res").isDirectory() ? "src/main/res" : "app/src/main/res");
        final File[] dirs = res.listFiles();
        assertTrue(dirs != null);
        for (final File dir : dirs)
        {
            // Every language the app has the log line of a photo change in has these too.
            final File strings = new File(dir, "strings.xml");
            if (!dir.getName().startsWith("values-") || !strings.isFile()
                || !read("src/main/res/" + dir.getName() + "/strings.xml").contains("group_sys_peer_changed_photo"))
            {
                continue;
            }
            languages.add(dir.getName());
            final String words = read("src/main/res/" + dir.getName() + "/strings_air_group_photo.xml");
            for (final String name : new String[]{"air_group_photo", "air_group_photo_too_small",
                                                  "air_group_photo_unusable", "air_group_photo_offline"})
            {
                final Matcher m = Pattern.compile("<string name=\"" + name + "\">([^<]+)</string>").matcher(words);
                assertTrue(dir.getName() + " " + name, m.find());
                assertFalse(dir.getName() + " " + name + " is the English one", english.contains(">" + m.group(1) + "<"));
            }
        }
        assertEquals(languages.toString(), 36, languages.size());
    }

    @Test
    public void the_settings_offer_the_photo_to_a_founder_or_a_moderator_on_while_the_group_is_connected()
    {
        // Read with the group, on the worker: the rights from GroupPhotos, the role from toxcore, the photo from the
        // database and the store.
        final String read = method("GroupInfoActivity.java", "private static State read(final String groupId,");
        assertInOrder(read, "s.selfRole=",
                      "finalGroupPhotos.ResultphotoRights=ask(\"photorights\",()->GroupPhotos.get().allowed(groupId));",
                      "s.photoEditable=photoRights==GroupPhotos.Result.DONE;",
                      "s.photoOff=photoRights==GroupPhotos.Result.NOT_CONNECTED&&GroupPhotoRules.isManager(s.selfRole);",
                      // KHANDAQ (redesign v2, W4): read for the group's card too, whoever looks.
                      "s.photo=ask(\"photo\",()->GroupPhotos.photo(groupId));",
                      "returns;");
        final String settings = java("GroupInfoActivity.java");
        assertTrue(settings.contains("&&photoEditable==other.photoEditable&&photoOff==other.photoOff"
                                     + "&&AirGroupPhoto.identity(photo).equals(AirGroupPhoto.identity(other.photo))"));
        assertInOrder(method("GroupInfoActivity.java", "private void build(final State s)"), "buildPhoto(s);",
                      "buildNames(s);");
        // An ordinary member and Khandaq Community: no section (rules 1 and 3).
        final String rows = method("GroupInfoActivity.java", "private void buildPhoto(final State s)");
        assertInOrder(rows, "if(!s.photoEditable&&!s.photoOff){return;}", "finalbooleanon=s.photoEditable;",
                      "R.string.air_you_change_photo", "R.string.air_you_photo_choose",
                      "newAirSettingRow(this,chooseTitle,on)",
                      "if(on){choose.setOnClickListener(v->pickPhoto());}else{offRow(choose,chooseTitle);}",
                      "if(has){", "R.string.air_you_photo_remove", ".danger();",
                      "if(on){remove.setOnClickListener(v->removePhoto());}else{offRow(remove,removeTitle);}",
                      "photoNote=AirScreenKit.note(this,on?\"\":getString(R.string.air_group_photo_offline));",
                      "photoNote.setVisibility(on?View.GONE:View.VISIBLE);",
                      // Redesign v2, C06: no heading over it, as the kit's group settings have none.
                      "AirScreenKit.addSection(column,null,null,");
        // Off: dimmed as the composer's Save, no button to TalkBack.
        assertInOrder(method("GroupInfoActivity.java", "private static void offRow("), "staticRow(row,title,null);",
                      "row.setAlpha(AirChatPanel.DISABLED_ALPHA);");
    }

    @Test
    public void the_picture_is_picked_and_squared_as_our_own_photo_and_set_or_removed_on_the_worker()
    {
        assertInOrder(method("GroupInfoActivity.java", "private void pickPhoto()"), "if(photoBusy){return;}",
                      "AppLockHelper.suppressNextLock();",
                      "photoPick.launch(ProfileContentFragment.avatar_picker_intent());");
        assertInOrder(method("GroupInfoActivity.java", "private void onPhotoPicked(final ActivityResult result)"),
                      "ProfileContentFragment.picked_avatar_is_image(this,picked)",
                      "photoCrop.launch(ProfileContentFragment.avatar_crop_intent(this,picked,Uri.fromFile(crop)));");
        final String cropped = method("GroupInfoActivity.java",
                                      "private void onPhotoCropped(final ActivityResult result)");
        assertInOrder(cropped, "changePhoto(()->{", "BitmapFactory.decodeFile(crop.getAbsolutePath());",
                      "returnGroupPhotos.Result.UNUSABLE;", "returnGroupPhotos.set(id,square);", "square.recycle();",
                      "crop.delete();");
        assertInOrder(method("GroupInfoActivity.java", "private void removePhoto()"), "if(photoBusy){return;}",
                      "changePhoto(()->GroupPhotos.remove(id));");
        final String change = method("GroupInfoActivity.java",
                                     "private void changePhoto(final Query<GroupPhotos.Result> change)");
        assertInOrder(change, "photoBusy=true;", "worker().post(()->{", "outcome=change.get();",
                      "main.post(()->{", "photoBusy=false;", "finalintwords=AirGroupPhoto.failure(result,role);",
                      "if(words==0){refresh(false);}else{sayPhoto(words);}");
        // AvatarCropActivity itself is the one of our own photo.
        assertTrue(java("ProfileContentFragment.java").contains("crop_intent.setClass(context,AvatarCropActivity.class);"));
    }

    @Test
    public void both_screens_hear_a_change_of_the_photo_while_they_are_there()
    {
        final String settings = java("GroupInfoActivity.java");
        assertInOrder(method("GroupInfoActivity.java", "protected void onCreate("), "groupId=id;",
                      "GroupPhotos.addListener(photoChanged);");
        assertTrue(method("GroupInfoActivity.java", "protected void onDestroy()")
                           .contains("GroupPhotos.removeListener(photoChanged);"));
        assertTrue(settings.contains("changedId.equalsIgnoreCase(this.groupId)&&!this.destroyed&&this.open==null)"
                                     + "{refresh(false);}"));
        assertTrue(method("AirGroupDossierActivity.java", "protected void onResume()")
                           .contains("GroupPhotos.addListener(photoChanged);"));
        assertTrue(method("AirGroupDossierActivity.java", "protected void onPause()")
                           .contains("GroupPhotos.removeListener(photoChanged);"));
    }

    @Test
    public void the_dossier_shows_the_tile_at_96_and_a_tap_on_a_photo_opens_it_whole()
    {
        assertInOrder(method("AirGroupDossierActivity.java", "private static State read(final String groupId)"),
                      "state.photo=GroupPhotos.photo(groupId);", "returnstate;");
        assertInOrder(method("AirGroupDossierActivity.java", "private void build(final State s)"),
                      "headTile=newAirTileView(this);", "R.dimen.kq_size_avatar_large",
                      "head.addView(headTile,tileParams);",
                      "name=AirScreenKit.text(");
        final String tile = method("AirGroupDossierActivity.java", "private void showHeadTile(final State s)");
        assertInOrder(tile, "if(headTile==null||shows.equals(headTileShows)){return;}",
                      "AirGroupPhoto.showOnTile(this,headTile,groupId,s.group.title,s.photo);",
                      "headTile.setOnClickListener(v->AirGroupPhoto.open(this,title,photo));",
                      "headTile.setOnClickListener(null);");
        final String shows = AirGroupPhotoScreensTest.method("AirGroupPhoto.java", "static void showOnTile(");
        assertInOrder(shows, "tile.bind(AirTileView.Kind.GROUP,title,AirModel.Tone.index(groupId));",
                      "if(KhandaqCommunity.isCommunity(groupId)){tile.showCommunityLogo();return;}",
                      "ChatBubbleUiHelper.load_peer_photo(activity,shown?photo:null,tile.photoView());");
        // The photo is in the encrypted store: its plain copy for the viewer is made off the main thread.
        final String open = AirGroupPhotoScreensTest.method("AirGroupPhoto.java", "static void open(");
        assertInOrder(open, "newThread(()->{", "ChatMediaHelper.resolveVfsToCachedPath(stored,VIEW_SUFFIX);",
                      "activity.runOnUiThread(()->{", "newIntent(activity,ImageviewerActivity_SD.class);",
                      "ChatMediaHelper.putMediaMeta(intent,title,setAtMs);", "activity.startActivity(intent);");
    }
}

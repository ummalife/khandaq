package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Map;

import static com.zoffcc.applications.trifa.GroupPhotoOnTheCommandLineTest.GROUP;
import static com.zoffcc.applications.trifa.GroupPhotoOnTheCommandLineTest.PHOTO;
import static com.zoffcc.applications.trifa.GroupPhotoOnTheCommandLineTest.photoShown;
import static com.zoffcc.applications.trifa.GroupPhotoOnTheCommandLineTest.row;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's face in its call, on the sender's tile while nobody sends
 * and at the call's end, is the tile of its row in the chat list: its photo over its initials, Khandaq Community's
 * logo, or its initials. While the list has no row for it, its tile is in the tone of that row, by the group's id.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPhotoInItsCallTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private Context context;
    private Map<String, ChatBubbleUiHelper.AvatarMeta> photos;

    @Before
    public void setUp()
    {
        context = GroupPhotoOnTheCommandLineTest.tiles();
        photos = GroupPhotoOnTheCommandLineTest.photos();
    }

    private AirTileView face(final AirModel.Entry group, final String groupId)
    {
        final AirTileView face = new AirTileView(context);
        AirGroupVideoPanel.showGroupFace(face, group, groupId, photos);
        return face;
    }

    @Test
    public void the_group_s_face_shows_its_photo_as_its_row_in_the_list_does()
    {
        final AirTileView face = face(row(GROUP, "Hikmah", PHOTO), GROUP);
        assertEquals(AirTileView.Kind.GROUP, face.kind());
        assertTrue("its photo over its initials", photoShown(face));
    }

    @Test
    public void without_a_photo_its_initials()
    {
        final AirTileView face = face(row(GROUP, "Hikmah", null), GROUP);
        assertEquals(AirTileView.Kind.GROUP, face.kind());
        assertEquals(View.GONE, face.photoView().getVisibility());
        assertEquals(AirModel.Initials.from("Hikmah"), initials(face).getText().toString());
        assertEquals(View.VISIBLE, initials(face).getVisibility());
    }

    @Test
    public void khandaq_community_shows_its_logo()
    {
        final String community = KhandaqCommunity.CHAT_ID;
        photos.put(community + "@c1.jpg", new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/group_photos", "c1.jpg", 1L));
        final AirTileView face = face(row(community, "Khandaq Community", community + "@c1.jpg"), community);
        assertTrue(photoShown(face));
        assertSame("the logo", GroupPhotoOnTheCommandLineTest.logo(), face.photoView().getDrawable());
    }

    @Test
    public void while_the_list_has_no_row_for_it_its_tile_takes_the_tone_of_that_row()
    {
        // The row's tone is the group id's (AirRepository.groupEntry); the face took the tone of "g:" and the id.
        assertNotEquals(AirModel.Tone.index(GROUP), AirModel.Tone.index(AirRepository.GROUP_PREFIX + GROUP));
        final AirTileView face = face(null, GROUP);
        assertEquals(AirTileView.Kind.GROUP, face.kind());
        assertEquals(View.GONE, face.photoView().getVisibility());
        assertEquals(AirUi.toneColor(context, AirModel.Tone.index(GROUP)), initials(face).getCurrentTextColor());
        assertEquals(AirUi.toneColor(context, row(GROUP, "Hikmah", null).tone),
                     initials(face(row(GROUP, "Hikmah", null), GROUP)).getCurrentTextColor());
    }

    @Test
    public void a_face_that_showed_the_photo_has_none_left_loading_into_it_once_the_list_has_no_row()
    {
        final AirTileView shown = face(row(GROUP, "Hikmah", PHOTO), GROUP);
        assertNotNull(GroupPhotoOnTheCommandLineTest.loading(shown));
        AirGroupVideoPanel.showGroupFace(shown, null, GROUP, photos);
        assertEquals(View.GONE, shown.photoView().getVisibility());
        assertNull(GroupPhotoOnTheCommandLineTest.loading(shown));
    }

    @Test
    public void both_faces_of_the_call_are_drawn_so()
    {
        final String bind = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"), "void bind_ngc_faces()"));
        ChatPinsTest.assertInOrder(bind, "finalAirRepository.Datadata=AirRepository.snapshot();",
                                   "finalAirModel.Entrygroup=data.entry(AirRepository.GROUP_PREFIX+group_id);",
                                   "AirGroupVideoPanel.showGroupFace(ngc_video_their_face,group,group_id,data.photos);",
                                   "AirGroupVideoPanel.showGroupFace(endedGroupFace,group,group_id,data.photos);");
    }

    private static TextView initials(final AirTileView tile)
    {
        // AirTileView: the photo, the initials, the glyph.
        return (TextView) tile.getChildAt(1);
    }
}

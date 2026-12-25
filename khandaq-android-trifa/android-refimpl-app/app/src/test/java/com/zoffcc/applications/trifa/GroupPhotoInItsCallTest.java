package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;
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
 * The photo of the header's read goes over it, as the call starts and with each read after: a photo changed or
 * removed while the call goes on shows on both faces at once (Q7).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPhotoInItsCallTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String OTHER = "AB".repeat(32);

    @Rule
    public final Screens screens = new Screens();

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

    @Test
    public void a_photo_changed_during_the_call_shows_on_both_faces_at_once()
    {
        final String open = GroupMessageListActivity.group_id;
        final GroupMessageListActivity chat = screens.build(GroupMessageListActivity.class).get();
        try
        {
            GroupMessageListActivity.group_id = GROUP;
            // Both faces as the call started, from the list's read: the photo a1.jpg.
            chat.ngc_video_their_face = face(row(GROUP, "Hikmah", PHOTO), GROUP);
            chat.ngc_call_ended_group_face = face(row(GROUP, "Hikmah", PHOTO), GROUP);
            final List<AirTileView> faces = List.of(chat.ngc_video_their_face, chat.ngc_call_ended_group_face);
            for (final AirTileView face : faces)
            {
                assertTrue(String.valueOf(GroupPhotoOnTheCommandLineTest.loading(face)), loads(face, "a1.jpg"));
            }

            // Changed: the header's read hands the new photo over.
            final ChatBubbleUiHelper.AvatarMeta changed =
                    new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/group_photos", "b2.jpg", 2L);
            chat.show_ngc_group_photo(GROUP, changed);
            for (final AirTileView face : faces)
            {
                assertTrue(photoShown(face));
                assertTrue(String.valueOf(GroupPhotoOnTheCommandLineTest.loading(face)), loads(face, "b2.jpg"));
            }
            // A read after it with the same photo loads nothing again.
            final Object loading = GroupPhotoOnTheCommandLineTest.loading(chat.ngc_video_their_face);
            chat.show_ngc_group_photo(GROUP.toLowerCase(java.util.Locale.ROOT), changed);
            assertSame(loading, GroupPhotoOnTheCommandLineTest.loading(chat.ngc_video_their_face));

            // Removed: the initials, nothing left loading into either face.
            chat.show_ngc_group_photo(GROUP, null);
            for (final AirTileView face : faces)
            {
                assertEquals(View.GONE, face.photoView().getVisibility());
                assertNull(GroupPhotoOnTheCommandLineTest.loading(face));
                assertEquals(AirModel.Initials.from("Hikmah"), initials(face).getText().toString());
                assertEquals(View.VISIBLE, initials(face).getVisibility());
            }

            // The read of another group changes nothing here.
            chat.show_ngc_group_photo(OTHER, changed);
            for (final AirTileView face : faces)
            {
                assertEquals(View.GONE, face.photoView().getVisibility());
            }
        }
        finally
        {
            GroupMessageListActivity.group_id = open;
        }
    }

    @Test
    public void khandaq_community_keeps_its_logo_through_a_read()
    {
        final String open = GroupMessageListActivity.group_id;
        final GroupMessageListActivity chat = screens.build(GroupMessageListActivity.class).get();
        try
        {
            final String community = KhandaqCommunity.CHAT_ID;
            GroupMessageListActivity.group_id = community;
            photos.put(community + "@c1.jpg", new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/group_photos", "c1.jpg", 1L));
            chat.ngc_video_their_face = face(row(community, "Khandaq Community", community + "@c1.jpg"), community);
            chat.show_ngc_group_photo(community, null);
            assertTrue(photoShown(chat.ngc_video_their_face));
            assertSame("the logo", GroupPhotoOnTheCommandLineTest.logo(), chat.ngc_video_their_face.photoView().getDrawable());
        }
        finally
        {
            GroupMessageListActivity.group_id = open;
        }
    }

    @Test
    public void every_read_of_the_header_hands_its_photo_to_the_faces_and_the_call_s_start_takes_the_last()
    {
        // Each read the header shows (AirGroupPanel.show) gives its photo to the faces, as to its own tile.
        final String show = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirGroupPanel.java"),
                                                                "void show(final Snapshot s)"));
        ChatPinsTest.assertInOrder(show, "bindTile(s.groupId,s.title,s.photo);",
                                   "activity.show_ngc_group_photo(s.groupId,s.photo);");
        // As the call starts, the faces drawn from the list's read take the header's last read over it: the list is
        // not built again while it is not on the screen.
        final String bind = ChatPinsTest.bare(ChatPinsTest.body(
                ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"), "void bind_ngc_faces()"));
        ChatPinsTest.assertInOrder(bind, "AirGroupVideoPanel.showGroupFace(endedGroupFace,group,group_id,data.photos);",
                                   "ngc_group_photo_shown=null;",
                                   "finalAirGroupPanel.Snapshotread=(panel==null)?null:panel.shown();",
                                   "show_ngc_group_photo(read.groupId,read.photo);");
    }

    /** Whether the face's photo loads the picture of {@code file} (Glide names the file of its load). */
    private static boolean loads(final AirTileView face, final String file)
    {
        final String model = "[model=" + new java.io.File("/vfs/group_photos/" + file).getPath() + ",";
        return String.valueOf(GroupPhotoOnTheCommandLineTest.loading(face)).contains(model);
    }

    private static TextView initials(final AirTileView tile)
    {
        // AirTileView: the photo, the initials, the glyph.
        return (TextView) tile.getChildAt(1);
    }
}

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 34 and 39): the row of a group's key on the command line of the chat list.
 * A group we are in has the tile of its row in the list: its photo over its initials, Khandaq Community's logo, or its
 * initials; the row is drawn again when its photo comes, changes or goes. A group we are not in is dashed with the
 * group glyph and shows no photo, not even one this device holds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPhotoOnTheCommandLineTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    static final String GROUP = "5D2F3C8A41B6E09F7C2D4B1A8E6F3C905D2F3C8A41B6E09F7C2D4B1A8E6F3C90";
    static final String PHOTO = GROUP + "@a1.jpg";
    private static final Drawable LOGO = new ColorDrawable(0xFF00A000);
    private static final Drawable GLYPH = new ColorDrawable(0xFF0000A0);
    private Context context;
    private Map<String, ChatBubbleUiHelper.AvatarMeta> photos;

    @Before
    public void setUp()
    {
        context = tiles();
        photos = photos();
    }

    /** The app's sizes and colours, with stand-ins for the logo and the glyph, which the unit tests do not have. */
    static Context tiles()
    {
        return BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f,
                                    id -> id == R.drawable.kq_community_tile ? LOGO
                                          : id == R.drawable.kq_ic_users ? GLYPH : null);
    }

    /** The list's photos: one of the group, by the key of its row's photo, as AirRepository puts it. */
    static Map<String, ChatBubbleUiHelper.AvatarMeta> photos()
    {
        final Map<String, ChatBubbleUiHelper.AvatarMeta> photos = new HashMap<>();
        photos.put(PHOTO, new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/group_photos", "a1.jpg", 1L));
        return photos;
    }

    /** The row of a group in the list, with the key of its photo or none. */
    static AirModel.Entry row(final String groupId, final String title, @Nullable final String photoKey)
    {
        return new AirModel.Entry(AirRepository.GROUP_PREFIX + groupId, AirModel.EntryKind.GROUP, title,
                                  AirModel.Reach.group(0), "", AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0,
                                  false, photoKey, AirModel.Tone.index(groupId));
    }

    static boolean photoShown(final AirTileView tile)
    {
        return tile.photoView().getVisibility() == View.VISIBLE;
    }

    static Drawable logo()
    {
        return LOGO;
    }

    private AirTileView drawn(final AirFragment.GroupKeyRow row)
    {
        final AirTileView tile = new AirTileView(context);
        row.bindTile(tile);
        return tile;
    }

    @Test
    public void a_group_we_are_in_shows_its_photo_as_its_row_in_the_list_does()
    {
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        row.show(GROUP, "Hikmah", "You are in this group", false, true, row(GROUP, "Hikmah", PHOTO), photos);
        final AirTileView tile = drawn(row);
        assertEquals(AirTileView.Kind.GROUP, tile.kind());
        assertTrue("its photo over its initials", photoShown(tile));
    }

    @Test
    public void a_group_we_are_in_without_a_photo_shows_its_initials()
    {
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        row.show(GROUP, "Hikmah", "You are in this group", false, true, row(GROUP, "Hikmah", null), photos);
        final AirTileView tile = drawn(row);
        assertEquals(AirTileView.Kind.GROUP, tile.kind());
        assertEquals(View.GONE, tile.photoView().getVisibility());
        // While the list does not have it yet: its initials too.
        row.show(GROUP, "Hikmah", "You are in this group", false, true, null, photos);
        final AirTileView before = drawn(row);
        assertEquals(AirTileView.Kind.GROUP, before.kind());
        assertEquals(View.GONE, before.photoView().getVisibility());
    }

    @Test
    public void khandaq_community_shows_its_logo_never_a_photo()
    {
        final String community = KhandaqCommunity.CHAT_ID;
        final Map<String, ChatBubbleUiHelper.AvatarMeta> held = photos();
        held.put(community + "@c1.jpg", new ChatBubbleUiHelper.AvatarMeta(true, "/vfs/group_photos", "c1.jpg", 1L));
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        row.show(community, "Khandaq Community", "You are in this group", false, true,
                 row(community, "Khandaq Community", community + "@c1.jpg"), held);
        final AirTileView tile = drawn(row);
        assertTrue(photoShown(tile));
        assertSame("the logo", LOGO, tile.photoView().getDrawable());
        row.show(community, "Khandaq Community", "You are in this group", false, true, null, held);
        assertSame("the logo while the list does not have it", LOGO, drawn(row).photoView().getDrawable());
    }

    @Test
    public void a_group_we_are_not_in_is_dashed_and_shows_no_photo_not_even_one_held_here()
    {
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        // Its row may still stand in the list with a photo (a group we left with its history): rule 39 all the same.
        row.show(GROUP, "Join the group with this key", "3 contacts online can invite you", false, false,
                 row(GROUP, "Hikmah", PHOTO), photos);
        final AirTileView tile = drawn(row);
        assertEquals(AirTileView.Kind.PENDING_GROUP, tile.kind());
        assertEquals(View.GONE, tile.photoView().getVisibility());
    }

    @Test
    public void a_tile_that_showed_the_photo_shows_none_for_another_key()
    {
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        final AirTileView tile = new AirTileView(context);
        row.show(GROUP, "Hikmah", "You are in this group", false, true, row(GROUP, "Hikmah", PHOTO), photos);
        row.bindTile(tile);
        assertTrue(photoShown(tile));
        assertNotNull("the photo loads into the tile", loading(tile));
        final String other = GROUP.replace('5', '6');
        row.show(other, "Join the group with this key", "3 contacts online can invite you", false, false, null,
                 photos);
        row.bindTile(tile);
        assertEquals(AirTileView.Kind.PENDING_GROUP, tile.kind());
        assertEquals(View.GONE, tile.photoView().getVisibility());
        assertNull("the group's photo no longer loads into it", loading(tile));
        row.showPerson(other, "Zaid", "Zaid", "Abu Bakr in the group Hikmah");
        row.bindTile(tile);
        assertEquals(AirTileView.Kind.PERSON, tile.kind());
        assertEquals(View.GONE, tile.photoView().getVisibility());
        // Khandaq Community while the list does not have it: its logo, with no photo of another group coming over it.
        row.show(GROUP, "Hikmah", "You are in this group", false, true, row(GROUP, "Hikmah", PHOTO), photos);
        row.bindTile(tile);
        assertNotNull(loading(tile));
        row.show(KhandaqCommunity.CHAT_ID, "Khandaq Community", "You are in this group", false, true, null, photos);
        row.bindTile(tile);
        assertSame(LOGO, tile.photoView().getDrawable());
        assertNull(loading(tile));
    }

    /** The load of a photo the tile's picture still waits for (Glide keeps it on the view), or null for none. */
    @Nullable
    static Object loading(final AirTileView tile)
    {
        return tile.photoView().getTag(com.bumptech.glide.R.id.glide_custom_view_target_tag);
    }

    @Test
    public void the_row_is_drawn_again_when_the_group_s_photo_comes_changes_or_goes()
    {
        final AirFragment.GroupKeyRow row = new AirFragment.GroupKeyRow(key -> { });
        final List<String> drawn = new ArrayList<>();
        row.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver()
        {
            @Override
            public void onItemRangeChanged(final int positionStart, final int itemCount)
            {
                drawn.add("changed " + positionStart);
            }

            @Override
            public void onItemRangeInserted(final int positionStart, final int itemCount)
            {
                drawn.add("inserted " + positionStart);
            }
        });
        final String note = "You are in this group";
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", null), photos);
        assertEquals(List.of("inserted 0"), drawn);
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", null), photos);
        assertEquals("nothing changed, nothing drawn", 1, drawn.size());
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", PHOTO), photos);
        assertEquals("the photo came", List.of("inserted 0", "changed 0"), drawn);
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", PHOTO), photos);
        assertEquals("the same photo again", 2, drawn.size());
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", GROUP + "@a2.jpg"), photos);
        assertEquals("another photo", 3, drawn.size());
        row.show(GROUP, "Hikmah", note, false, true, row(GROUP, "Hikmah", null), photos);
        assertEquals("the photo went", 4, drawn.size());
    }

    @Test
    public void the_list_gives_the_row_the_group_s_row_and_its_photos()
    {
        final String code = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirFragment.java"));
        final String refresh = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirFragment.java"),
                                                                   "private void refreshGroupKeyRow()"));
        ChatPinsTest.assertInOrder(refresh, "finalbooleanmember=HelperGroup.is_member(key);",
                                   "finalAirModel.Entrygroup=member?groupEntry(key):null;",
                                   "groupKeyRow.show(key,title,AirUi.localDigits(requireContext(),note),failed,member,"
                                   + "group,data.photos);");
        // The list's data comes again on every change, and the row with it while a key stands on the line.
        ChatPinsTest.assertInOrder(code, "publicvoidonAirData(finalAirRepository.Datanext)", "data=next;",
                                   "if(groupKey!=null)", "refreshGroupKeyRow();");
        assertTrue(code.contains("bindTile(holder.tile);"));
    }
}

package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the tile of a group shows its photo wherever the app draws it. Every
 * file that draws a tile as a group's, by naming AirTileView.Kind.GROUP or AirUi.tileKind (which gives it for a group's
 * row), is one of the places below, each with what in it shows the photo. A new place fails here until it shows the
 * photo too and is added. An old conference has no photo in the contract; Khandaq Community has its logo. The preview
 * of the share sheet over a group's link shows none: whoever gets the link is no member yet (rules 39 and 40).
 */
public class GroupTilesShowTheirPhotoTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** Each file that draws a group's tile, and what in it shows the group's photo. */
    private static Map<String, List<String>> places()
    {
        final Map<String, List<String>> places = new LinkedHashMap<>();
        // The rows of the list, of its search (a chat found, a message found) and of the Calls tab.
        places.put("AirAdapter.java", List.of(
                "tile.bind(AirUi.tileKind(entry),entry.title,entry.tone);",
                "finalChatBubbleUiHelper.AvatarMetaphoto=entry.photoKey==null?null:photos.get(entry.photoKey);",
                "ChatBubbleUiHelper.load_peer_photo(tile.getContext(),photo,tile.photoView());"));
        // The picker of a forward, and of a share from another app.
        places.put("AirForwardPicker.java", List.of(
                "tile.bind(AirUi.tileKind(entry),entry.title,entry.tone);",
                "finalChatBubbleUiHelper.AvatarMetaphoto=(entry.photoKey==null)?null:photos.get(entry.photoKey);",
                "ChatBubbleUiHelper.load_peer_photo(tile.getContext(),photo,tile.photoView());"));
        // What gives a row of the list the tile of a group: the two above draw it with its photo.
        places.put("AirUi.java", List.of("caseGROUP:returnAirTileView.Kind.GROUP;"));
        // The in-app band of a message of the group (AirBandView draws the content's photo).
        places.put("AirBand.java", List.of("groupPhoto(groupId),Content.Opens.GROUP,placeKey(groupId,topic),"));
        // The header of the chat.
        places.put("AirGroupPanel.java", List.of("ChatBubbleUiHelper.show_member_photo(tile,key==null?null:photo);"));
        // The head of the dossier and the card of the group's settings.
        places.put("AirGroupPhoto.java",
                   List.of("ChatBubbleUiHelper.load_peer_photo(activity,shown?photo:null,tile.photoView());"));
        // The row of the group's key on the command line of the list.
        places.put("AirFragment.java", List.of("AirAdapter.bindTile(tile,group,photos);"));
        // The group's face in its call.
        places.put("AirGroupVideoPanel.java", List.of("AirAdapter.bindTile(face,group,photos);"));
        // The picker of contacts draws a group with its initials, as nothing asks it for groups (the test below).
        places.put("FriendSelectSingleAdapter.java", List.of("avatar.bind(AirTileView.Kind.GROUP,"));
        // The preview of the share sheet over a group's link (task 46): its initials or Community's logo, never its
        // photo (docs/GROUP-PHOTO.md rules 39 and 40; GroupLinkShareTest holds that nothing there reads a photo).
        places.put("LinkShare.java", List.of("tile.bind(kind,name,tone);", "tile.showCommunityLogo();"));
        return places;
    }

    private static File sources()
    {
        final File here = new File(JAVA);
        return here.isDirectory() ? here : new File("app/" + JAVA);
    }

    private static String code(final String name)
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + name));
    }

    /** The files of the app's code whose code, without comments, holds any of {@code words}. */
    private static List<String> naming(final String... words)
    {
        final File[] files = sources().listFiles((dir, name) -> name.endsWith(".java"));
        assertNotNull(sources().getAbsolutePath(), files);
        final TreeSet<String> found = new TreeSet<>();
        for (final File file : files)
        {
            final String bare = code(file.getName());
            for (final String word : words)
            {
                if (bare.contains(word))
                {
                    found.add(file.getName());
                }
            }
        }
        return new ArrayList<>(found);
    }

    @Test
    public void every_place_that_draws_the_tile_of_a_group_shows_its_photo()
    {
        final List<String> drawers = naming("AirTileView.Kind.GROUP", "AirUi.tileKind(");
        drawers.remove("AirTileView.java");
        final Map<String, List<String>> places = places();
        assertEquals("the places that draw a group's tile", new ArrayList<>(new TreeSet<>(places.keySet())), drawers);
        for (final Map.Entry<String, List<String>> place : places.entrySet())
        {
            final String code = code(place.getKey());
            for (final String shows : place.getValue())
            {
                assertTrue(place.getKey() + ": " + shows, code.contains(shows));
            }
        }
        assertEquals("AirUi.tileKind draws in the list's binder and the picker's alone",
                     Arrays.asList("AirAdapter.java", "AirForwardPicker.java"), naming("AirUi.tileKind("));
        assertTrue(code("AirBandView.java").contains(
                "ChatBubbleUiHelper.load_peer_photo(context,content.photo,tile.photoView());"));
    }

    @Test
    public void nothing_asks_the_picker_of_contacts_for_groups()
    {
        // FriendSelectSingleActivity lists groups only when its intent says "ngc_groups"; nothing puts it. A screen
        // that does is a new place of a group's tile: it shows the group's photo first.
        assertEquals(List.of("FriendSelectSingleActivity.java"), naming("\"ngc_groups\""));
        final String picker = code("FriendSelectSingleActivity.java");
        assertTrue(picker.contains("also_ngc_groups=extras.getInt(\"ngc_groups\",0);"));
    }
}

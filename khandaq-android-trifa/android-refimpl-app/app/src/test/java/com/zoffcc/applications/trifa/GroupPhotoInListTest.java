package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34; QA on the emulator 18.12.2026): a group's photo stands in place of its
 * initials in its row of the chat list, and so in what draws from the list's data (the choice of a chat to forward to),
 * and on the in-app band of a message of the group. Before, only the group's header and dossier showed it: the row had
 * no photo key. A photo that comes or goes here builds the list again.
 */
public class GroupPhotoInListTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String name)
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + name));
    }

    @Test
    public void a_group_s_row_carries_its_photo_by_the_key_that_changes_with_it()
    {
        final String repository = code("AirRepository.java");
        assertTrue(repository.contains("finalAirModel.Entryentry=groupEntry(context,group,count(groupTransit,"
                                       + "group.group_identifier.toLowerCase(Locale.ROOT)),photos);"));
        assertTrue(repository.contains("groupPhotoKey(groupId,photos),AirModel.Tone.index(groupId),"));
        final String key = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirRepository.java"),
                                                               "private static String groupPhotoKey("));
        ChatPinsTest.assertInOrder(key, "photo=GroupPhotos.photo(groupId);",
                                   "finalStringkey=GroupPhotos.photoKey(groupId,photo);", "photos.put(key,photo);",
                                   "returnkey;");
        // The rows of other screens built one by one keep their initials (no map to put the photo in).
        assertTrue(repository.contains("returngroupEntry(context,group,transitCount,null);"));
        // A photo that came or went builds the list again.
        assertTrue(repository.contains("GroupPhotos.addListener(GROUP_PHOTO_CHANGED);"));
        assertTrue(repository.contains("privatestaticfinalGroupPhotos.ListenerGROUP_PHOTO_CHANGED=groupId->"
                                       + "requestRefresh();"));
        // The list draws a row's photo by its key, Khandaq Community its logo (AirAdapter.bindTile).
        final String adapter = code("AirAdapter.java");
        assertTrue(adapter.contains("photo=entry.photoKey==null?null:photos.get(entry.photoKey);"));
    }

    @Test
    public void the_band_of_a_group_s_message_shows_the_group_s_photo()
    {
        final String band = code("AirBand.java");
        assertTrue(band.contains("returnnewContent(ForumTopicNotify.titled(name,ForumTopicNotify.placeTitle(context,"
                                 + "safeKey)),body,AirTileView.Kind.GROUP,name,AirModel.Tone.index(groupId),"
                                 + "groupPhoto(groupId),Content.Opens.GROUP,placeKey(groupId,topic),"
                                 + "R.string.air_band_hint_chat);"));
        assertTrue(band.contains("finalChatBubbleUiHelper.AvatarMetaphoto=GroupPhotos.photo(groupId);"));
    }
}

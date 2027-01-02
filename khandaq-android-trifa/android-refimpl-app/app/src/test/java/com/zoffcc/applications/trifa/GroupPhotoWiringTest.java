package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md): where the app hands a group's photo to GroupPhotos: both packet paths before the
 * mute check (rule 14), the peer join (rule 20); the photo gone with its group, deleted or left with its history
 * deleted, and kept by a group left with its history (rules 4 and 30), and by none of a profile imported over this one;
 * the step of the database; the large icon of a group's notification (rule 36); the line of rule 37; and the backup,
 * which never names the photo (rule 31).
 */
public class GroupPhotoWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String method(final String file, final String signature)
    {
        return bare(body(read(JAVA + file), signature));
    }

    @Test
    public void both_packet_paths_hand_the_photo_on_before_the_mute_check()
    {
        final String ours = "if(GroupPhotos.isOurs(data,length)){GroupPhotos.onPacket(group_number,peer_id,data,length);"
                            + "return;}";
        final String group = method("MainActivity.java",
                                    "static void android_tox_callback_group_custom_packet_cb_method(");
        assertInOrder(group, "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "NewMemberHistorySetting.onPacket(group_number,peer_id,data,length);", ours,
                      "if(is_group_muted_or_kicked_peer(group_number,peer_id))");
        final String member = method("MainActivity.java",
                                     "static void android_tox_callback_group_custom_private_packet_cb_method(");
        assertInOrder(member, "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "if(res==peer_id){return;}", ours, "if(is_group_muted_or_kicked_peer(group_number,peer_id))",
                      "finallonghead");
        assertInOrder(method("MainActivity.java", "static void android_tox_callback_group_peer_join_cb_method("),
                      "if(HelperGroup.is_group_leave_pending(group_number)){return;}",
                      "GroupPhotos.onPeerJoined(group_number,peer_id);");
    }

    @Test
    public void the_photo_goes_with_a_group_deleted_and_stays_with_one_left_with_its_history()
    {
        assertInOrder(method("HelperGroup.java", "static void delete_group(final String group_identifier)"),
                      "orma.deleteFromGroupDB().group_identifierEq(group_identifier.toLowerCase()).execute();",
                      "GroupPhotos.groupGone(group_identifier);");
        // Every delete of a group, Leave and delete the history too, comes to delete_group.
        assertInOrder(method("GroupListHolder.java",
                             "static void delete_group_now(final GroupDB f2, final boolean files_stopped)"),
                      "delete_group_all_messages(f2.group_identifier);", "delete_group(f2.group_identifier);");
        assertInOrder(method("GroupListHolder.java", "static void take_leave_step("),
                      "if(step.leaves){HelperMessageDelete.stopFilesOfLeftGroup(group_identifier);"
                      + "leave_group(group_identifier);}",
                      "if(step.deletes){delete_group_by_id(group_identifier,step.leaves);}");
        assertTrue(method("GroupListHolder.java",
                          "static void delete_group_by_id(final String group_identifier, final boolean files_stopped)")
                           .contains("delete_group_now(row,files_stopped);"));
        // Leave and keep the history: the photo it had stays, as its members seen last (rule 4).
        final String leave = method("GroupListHolder.java", "static void leave_group(final String group_identifier)");
        assertFalse(leave.contains("GroupPhotos"));
        assertFalse(leave.contains("delete_group"));
        // Clear the history is not a delete of the group.
        assertFalse(bare(read(JAVA + "AirGroupDossierActivity.java")).contains("GroupPhotos.groupGone"));
        assertEquals(1, count(bare(read(JAVA + "HelperGroup.java")), "GroupPhotos.groupGone("));
        // A profile imported over this one takes every photo with every group, at the start after it (ImportSwap).
        assertInOrder(bare(read(JAVA + "ImportSwap.java")), "\"GroupDB\",",
                      "ChatBadgeBook.everythingGone();", "GroupPhotos.everythingGone();");
    }

    @Test
    public void the_step_of_the_database_makes_the_table()
    {
        final String main = bare(read(JAVA + "MainActivity.java"));
        assertTrue(main.contains("if(new_version==10257){run_multi_sql(GroupPhotoBook.SCHEMA_SQL);}"));
        // Later steps may follow it (10258 adds EditHistoryBook's table).
        assertTrue("the database has the step of the photo", AppSchemaForTest.version() >= 10257);
    }

    @Test
    public void a_groups_notification_shows_its_photo_and_a_change_says_its_line()
    {
        assertInOrder(method("HelperGeneric.java", "static Bitmap get_friend_notification_large_icon("),
                      "finalBitmapgroupPhoto=GroupPhotos.largeIcon(friend_pubkey,sizePx);",
                      "if(groupPhoto!=null){returngroupPhoto;}", "HelperFriend.friendlist_has_avatar_for_pubkey");
        assertInOrder(method("HelperGroup.java", "static void add_group_photo_line("),
                      "finallongpeer=peer_id>=0?peer_id:MainActivity.tox_group_self_get_peer_id(group_number);",
                      "add_system_message_to_group_chat(group_identifier,group_member_line(",
                      "removed?GroupSystemLine.Kind.PHOTO_REMOVED:GroupSystemLine.Kind.PHOTO_CHANGED");
        assertEquals(R.string.group_sys_peer_changed_photo, GroupSystemLine.Kind.PHOTO_CHANGED.words);
        assertEquals(R.string.group_sys_peer_removed_photo, GroupSystemLine.Kind.PHOTO_REMOVED.words);
        assertTrue(method("GroupPhotos.java", "public void line(").contains(
                "HelperGroup.add_group_photo_line(groupId,groupNumber,peerId,removed);"));
    }

    @Test
    public void the_backup_never_names_the_photo_of_a_group()
    {
        final List<String> backup = Arrays.asList("AndroidBackupSource.java", "AndroidBackupImport.java",
                                                  "BackupContent.java", "BackupExport.java", "BackupV2.java",
                                                  "BackupHelper.java", "BackupSpill.java");
        for (final String file : backup)
        {
            final String source = read(JAVA + file);
            assertFalse(file, source.contains("GroupPhoto"));
            assertFalse(file, source.contains("groupphoto"));
        }
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }
}

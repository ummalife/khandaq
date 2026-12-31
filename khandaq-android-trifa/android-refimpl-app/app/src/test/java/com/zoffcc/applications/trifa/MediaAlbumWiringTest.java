package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner task 4): where the media album is wired into the app (section 8 of DESIGN-media-albums.md), its
 * strings in the four languages, and that an old client gets what it gets today: files of their own and a text.
 */
public class MediaAlbumWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String java(final String name)
    {
        return bare(read(JAVA + name));
    }

    // ---- an old client (2.7) ----

    @Test
    public void an_album_on_the_wire_is_files_of_their_own_and_a_text_with_ids_of_the_usual_length()
    {
        final MediaAlbum.Plan plan = MediaAlbum.plan(Arrays.asList("a.jpg", "a.jpg", "b.mp4"),
                                                     Arrays.asList(false, false, true), "Trip", new Random(11));
        assertNotNull(plan);
        final List<String> ids = new ArrayList<>(plan.itemIds);
        ids.add(plan.captionId);
        for (final String id : ids)
        {
            // A Tox file id, a group file's id and a msgV3 id are 32 bytes each: an old client takes the tag as one.
            assertEquals(ToxVars.TOX_FILE_ID_LENGTH * 2, id.length());
            assertEquals(ToxVars.TOX_HASH_LENGTH * 2, id.length());
            assertEquals(ToxVars.TOX_MSGV3_MSGID_LENGTH * 2, id.length());
            assertNotNull("offered again under the same id", FileResume.reusableFileId(id));
        }
        // Every id differs, and an old client keeps each file under a name of its own.
        assertEquals(4, new TreeSet<>(ids).size());
        assertEquals(3, new TreeSet<>(plan.names).size());

        // What an old client sends (ids of no album) shows here as it did: no album, nothing hidden.
        final List<MediaAlbum.Row> rows = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            rows.add(new MediaAlbum.Row(i, true, "A", MediaAlbumTest.repeat("0" + i, 32), 100 + i, false, -1));
        }
        rows.add(new MediaAlbum.Row(3, false, "A", MediaAlbumTest.repeat("ab", 32), 104, true, -1));
        final MediaAlbum.Assembly assembly = MediaAlbum.assemble(true, 1_000_000L, rows);
        assertTrue(assembly.grids.isEmpty());
        assertTrue(assembly.hidden.isEmpty());
    }

    @Test
    public void the_items_and_the_caption_go_by_the_paths_of_a_file_and_a_text_with_no_packet_of_their_own()
    {
        // Between two people: each item is a file offer under its tagged id, kept for every offer.
        final String direct = java("MessageListActivity.java");
        assertTrue(direct.contains("MediaAlbumSend.writing(album_item,()->add_outgoing_file(c,send_fn,"));
        assertTrue(direct.contains("m.ft_id_anchor_hex=item_id.toUpperCase(java.util.Locale.ROOT);"));
        assertTrue(java("HelperFiletransfer.java").contains(
                "finalStringanchor=FileResume.reusableFileId(m.ft_id_anchor_hex);"));
        // The caption is a text whose msgV3 id is its tag, now and when it is sent again.
        assertTrue(java("HelperGeneric.java").contains("new_msgv3_id(hash_bytes,preset_msgv3_id);"));
        assertTrue(direct.contains("m.msg_idv3_hash=(captionId!=null)?captionId:\"\";"));
        // A caption that waited goes with its tag and wakes nobody; any other waiting text goes as before. KHANDAQ
        // (23.12.2026): by send_waiting_row, with the second of its row.
        final String service = java("TrifaToxService.java");
        assertTrue(service.contains("result=tox_friend_send_message_wrapper(m_unsent.tox_friendpubkey,0,m_unsent.text,"
                                    + "stamp_sec,false,caption_id,m_unsent.id);"));
        assertTrue(service.contains("if(!send_waiting_row(m_unsent,m_unsent.sent_timestamp/1000))"));
        // In a group: each item is a group file under its tagged id, the caption a text after the last.
        assertTrue(java("GroupMessageListActivity.java").contains(
                "finalStringalbum_item_id=MediaAlbumSend.writingItemId();if(album_item_id!=null){"
                + "m.msg_id_hash=ForumTopicRules.fileIdIn(album_item_id,topic).toUpperCase(java.util.Locale.ROOT);}"));
        assertTrue(java("OutgoingAttachmentQueue.java").contains(
                "MediaAlbumSend.writing(MediaAlbumSend.item(album,index),()->GroupMessageListActivity"
                + ".add_attachment_from_uri(appContext,uri,groupId,activityPeer,false,reply));"));
        // No new packet: nothing of the album touches the packet ids.
        for (final String name : new String[]{"MediaAlbum.java", "MediaAlbumSend.java", "MediaAlbumUi.java",
                                              "MediaAlbumActions.java", "MediaAlbumAlerts.java",
                                              "MediaAlbumViewer.java"})
        {
            final String code = java(name);
            assertFalse(name, code.contains("tox_friend_send_lossless_packet"));
            assertFalse(name, code.contains("tox_group_send_custom_packet"));
            assertFalse(name, code.contains("CONTROL_PROXY_MESSAGE_TYPE"));
        }
    }

    // ---- sending ----

    @Test
    public void the_preview_removes_reorders_groups_and_holds_back_a_caption_too_long()
    {
        final String screen = java("MediaSendPreviewActivity.java");
        assertTrue(screen.contains("result.putExtra(MediaSendPreviewHelper.EXTRA_GROUPED,groupSwitch.isChecked());"));
        assertInOrder(screen, "if(!captionAllowed()){return;}",
                      "result.putExtra(MediaSendPreviewHelper.EXTRA_CAPTION,caption);");
        assertTrue(screen.contains("return!sendsAlbum()||MediaAlbum.captionFits(caption);"));
        assertTrue(screen.contains("sendButton.setEnabled(allowed);"));
        assertTrue(screen.contains("newItemTouchHelper(newThumbMover()).attachToRecyclerView(thumbs);"));
        assertTrue(screen.contains("findViewById(R.id.media_preview_remove).setOnClickListener(v->removeAt("
                                   + "pager.getCurrentItem()));"));
        // Removing the last item closes the preview, sending nothing.
        assertInOrder(body(screen, "privatevoidremoveAt(finalintposition)"), "uris.remove(position);",
                      "if(uris.isEmpty()){setResult(Activity.RESULT_CANCELED);finish();return;}");
        assertTrue(screen.contains("getString(R.string.album_and_size,holds,AirByteSize.text(app,bytes))"));

        final String layout = bare(read(RES + "layout/activity_media_send_preview.xml"));
        // Redesign v2 (C05 preview): Group is a check row before the line of what goes; on at the start, as before.
        assertInOrder(layout, "androidx.appcompat.widget.AppCompatCheckBox", "android:id=\"@+id/media_preview_group\"",
                      "android:checked=\"true\"", "android:text=\"@string/album_group\"",
                      "android:id=\"@+id/media_preview_album_line\"",
                      "android:id=\"@+id/media_preview_caption\"", "android:id=\"@+id/media_preview_caption_error\"",
                      "android:text=\"@string/album_caption_too_long\"");
        assertTrue(layout.contains("android:contentDescription=\"@string/album_remove_item\""));

        // The sheet refuses the 21st, the picker stops at 20 (task 14, it was 10).
        final String sheet = java("MediaGridAdapter.java");
        assertTrue(sheet.contains("selected.size()>=MediaAlbum.MAX_COUNT"));
        assertTrue(sheet.contains("R.string.album_too_many"));
        assertTrue(java("MediaSendPreviewHelper.java").contains(
                "returnbuildMediaPickerIntent(context,MediaAlbum.MAX_COUNT);"));
    }

    // ---- showing ----

    @Test
    public void both_chats_draw_the_album_on_its_anchor_and_collapse_its_other_rows()
    {
        for (final String name : new String[]{"MessagelistAdapter.java", "GroupMessagelistAdapter.java"})
        {
            final String code = java(name);
            assertTrue(name, code.contains("MediaAlbumUi.beforeBind(holder.itemView);"));
            assertTrue(name, code.contains("MediaAlbumUi.afterBind(context,album_index,position,holder);"));
            assertTrue(name, code.contains("&&p!=MediaAlbumUi.PAYLOAD_ALBUM)"));
            assertTrue(name, code.contains("newMediaAlbumUi.Index(this,items,"));
            // A text after an album is no caption of its last photo, however the row is bound.
            assertEquals(name, 2, code.split("caption_state\\(context,this\\.messagelistitems,position,holder,"
                                             + "album_index\\);", -1).length - 1);
        }
        // The full bind restores what an album hid before the holder binds the row.
        final String direct = java("MessagelistAdapter.java");
        assertTrue(direct.indexOf("MediaAlbumUi.beforeBind(holder.itemView);")
                   < direct.indexOf("MediaAlbumUi.afterBind(context,album_index,position,holder);"));
        // Read right to left, the grid is mirrored; it is as wide as its bubble has it (#102).
        assertInOrder(java("MediaAlbumUi.java"),
                      "place(width,getLayoutDirection()==View.LAYOUT_DIRECTION_RTL);",
                      "MediaAlbum.drawnFor(count,shapes,width,mirrored,gap[0],gap[1]);");
        // QA 01.12: a video's cell shows its length over itself, at its start, inside it; its picture, cropped to
        // the cell, draws no badge (which lost its start or all of it). Since the bubbles (#102) a video on its own
        // shows its length the same way, and no picture has corners of its own: the bubble cuts it.
        final String ui = java("MediaAlbumUi.java");
        // KHANDAQ (ANR, 17.12.2026): where it was saved to the phone read on the preview's thread (exportPathLater).
        assertTrue(ui.contains("ChatMediaHelper.bindVideoPreviewSavedLater(context,cell.path,cell.id,"
                               + "cell.exportPathLater(),picture,durationMs->{showLength(key,durationMs);"));
        assertTrue(ui.contains("newLayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT,"
                               + "Gravity.TOP|Gravity.START);"));
        assertTrue(ui.contains("finalStringlabel=MediaAlbum.videoLength(durationMs);"));
        final String media = java("ChatMediaHelper.java");
        assertTrue(media.contains("finalRequestOptionsglideOptions=newRequestOptions().centerCrop();"));
        assertTrue(media.contains("composeVideoThumb(frame);"));
        assertTrue(media.contains("durationMs->AirFileEntry.showLength(previewImage,durationMs));"));
        assertFalse(media.contains("RoundedCorners"));
        assertTrue(java("AirFileEntry.java").contains("finalStringlabel=MediaAlbum.videoLength(durationMs);"));
        // TalkBack says the album whole, on the entry it stands on, after the entry said its first photo; KHANDAQ
        // (GRP-38) its caption is drawn by drawCaption, which gives back the words the album says.
        assertInOrder(ui, "finalStringcaption=drawCaption(context,itemView,album);",
                      "finalStringspoken=MediaAlbum.spoken(",
                      "entry.setContentDescription(");
    }

    @Test
    public void the_list_of_chats_the_unread_count_the_quote_and_the_notification_say_album()
    {
        final String list = java("ChatListUiHelper.java");
        assertTrue(list.contains("MediaAlbumUi.listPreview("));
        assertTrue(list.contains("MediaAlbumUi.countedFriendUnread("));
        assertTrue(list.contains("MediaAlbumUi.countedGroupUnread("));
        // KHANDAQ (inbox #256): a person's row and Saved Messages through the line of a picture (ChatListMediaLine).
        assertTrue(java("ChatListMediaLine.java").contains("MediaAlbumUi.listPreview("));
        final String quote = java("ChatReplyPreviewController.java");
        assertTrue(quote.contains("MediaAlbumUi.quoteOf(context,false,message.id);"));
        assertTrue(quote.contains("MediaAlbumUi.quoteOf(context,true,message.id);"));
        final String alerts = java("HelperMsgNotification.java");
        assertInOrder(alerts, "finalMediaAlbumAlerts.Shownalbum=MediaAlbumAlerts.of(context_s,key,group_peer_key,"
                              + "event,shown_text);",
                      "finalStringtext=(album!=null)?album.text:(line!=null)?line.text:shown_text;",
                      "show_msg_notification(notification_title,text,key,sent_at_ms,group_peer_key,"
                      + "(album!=null)?album.event:(line!=null)?line.event:event);");
        assertTrue(alerts.contains("if(already_alerted||(last_key_shown==null)||"));
    }

    /** KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's wake, a person's and a group's, says its line. */
    @Test
    public void the_wake_of_a_forwarded_file_says_its_line()
    {
        final String push = java("PushPreviewSender.java");
        assertTrue(push.contains("payload.forwardedWith(lineOfForwardedFile(anchor,album));"));
        assertTrue(push.contains("payload.forwardedWith(lineOfForwardedFile(g.msg_id_hash,album));"));
        assertTrue(java("AirForwardSend.java").contains("ForwardLine.keepLine(forwardId,line);"));
    }

    @Test
    public void one_wake_per_album_from_item_0()
    {
        final String push = java("PushPreviewSender.java");
        assertTrue(push.contains(".inAlbum(album,MediaAlbumSend.captionOf(album.albumId))"));
        // KHANDAQ (GRP-38): the caption of an album to a group shows without its block of mentions.
        assertTrue(push.contains(".inAlbum(album,previewText(MediaAlbumSend.captionOf(album.albumId)))"));
        assertTrue(push.contains("if((album!=null)&&(album.index!=0)){return;}"));
        assertTrue(java("MessageListActivity.java").contains(
                "if(!MediaAlbumSend.wakes(item_id)){m.sent_push=TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS;}"));
        assertTrue(java("PushPreviewSeen.java").contains("add(list,albumMark(p.albumId));"));
    }

    @Test
    public void the_viewers_page_through_the_album_and_still_close_on_a_drag_down()
    {
        // QA 01.12: over a video the caption stands above the player's bar, not on its time.
        final String lifted = java("MediaAlbumViewer.java");
        // Redesign v2: and above the viewer's bottom bar, whichever stands higher, over the root's own padding.
        assertInOrder(lifted, "root.addView(text,lp);", "finalViewbar=activity.findViewById(R.id.exo_bottom_bar);",
                      "finalViewbottom=activity.findViewById(R.id.media_viewer_bottom_bar);",
                      "each.addOnLayoutChangeListener(", "liftAbove(root,text,bar,bottom)");
        assertTrue(lifted.contains("lift=Math.max(lift,root.getHeight()-root.getPaddingBottom()-(at[1]-base[1]));"));
        for (final String name : new String[]{"ImageviewerActivity_SD.java", "MediaViewerActivity.java"})
        {
            final String code = java(name);
            assertTrue(name, code.contains("publicbooleandispatchTouchEvent(finalMotionEventevent){"
                                           + "MediaAlbumViewer.onTouch(this,event);"
                                           + "returnsuper.dispatchTouchEvent(event);}"));
            assertInOrder(code, "MediaSwipeDismissLayout.attach(this,", "MediaAlbumViewer.attach(this,");
        }
        final String viewer = java("MediaAlbumViewer.java");
        // The swipe that closes is left alone: a page turns on a throw clearly more across than down.
        assertTrue(viewer.contains("(Math.abs(dx)<=Math.abs(dy)*1.5f)"));
        assertFalse(viewer.contains("MediaSwipeDismissLayout.attach("));
        // "2 of 5": each page's place among its album's items that are here (an album's, or the gallery's pages,
        // docs/CHAT-GALLERY.md section 6 item 1); an item alone says none.
        assertTrue(viewer.contains("activity.getString(R.string.album_viewer_count,place[0],place[1])"));
        assertTrue(viewer.contains("places.add(newint[]{i+1,here.size()});"));
    }

    // ---- actions (1.4, section 5) ----

    @Test
    public void the_albums_actions_reply_and_react_on_item_0_and_delete_the_whole_album()
    {
        final String reply = java("HelperReply.java");
        assertTrue(reply.contains("MediaAlbumActions.firstItemOf(false,selected_messages.iterator().next());"));
        assertTrue(reply.contains("MediaAlbumActions.firstItemOf(true,selected_group_messages.iterator().next());"));
        final String popup = java("AirMessagePopup.java");
        assertTrue(popup.contains("HelperMessageReaction.toggleOwnReaction(held.group,held.reactedId(),emoji);"));
        assertTrue(popup.contains("longreactedId(){return(album!=null)?album.firstItemId():id;}"));
        assertTrue(java("MediaAlbumActions.java").contains("return(album==null)?id:album.firstItemId();"));
        assertTrue(popup.contains("MediaAlbumActions.putFacts(context,held.album,facts);"));
        assertTrue(popup.contains("caseDOWNLOAD_ALL:MediaAlbumActions.downloadAll(activity,held.album);"));
        assertTrue(popup.contains("caseSAVE_ALL:MediaAlbumActions.saveAll(activity,held.album);"));
        // KHANDAQ (inbox #122): Forward takes the album whole, as one album with its caption, to the chats chosen.
        assertTrue(java("AirForwardSend.java").contains(
                "finalPickpick=MediaAlbumActions.forwardPick(context,album);if(pick==null){returnSource.filesAway(group);}"));
        assertInOrder(java("ToolbarActionMode.java"), "caseR.id.action_delete:",
                      "MediaAlbumActions.expandSelectionForDelete();");
        // The reactions of all its rows show on the album; a tap on one reacts to item 0.
        final String ui = java("MediaAlbumUi.java");
        assertTrue(ui.contains("MediaAlbum.mergedReactions("));
        assertTrue(ui.contains("finallongfirstItem=album.firstItemId();"));
        assertTrue(ui.contains("emoji->HelperMessageReaction.toggleOwnReaction(album.group,firstItem,emoji)"));
        // One album, one reaction on item 0, and only through HelperMessageReaction (its times, #465).
        for (final String name : new String[]{"MediaAlbum.java", "MediaAlbumUi.java", "MediaAlbumActions.java",
                                              "MediaAlbumAlerts.java", "MediaAlbumViewer.java", "MediaAlbumSend.java",
                                              "AirMessagePopup.java", "AirReactionBar.java"})
        {
            final String code = java(name);
            for (final String around : new String[]{"toggleOwnFriendReaction(", "toggleOwnGroupReaction(",
                                                    "applyActor(", "withGroupReactionTime(", ".reactions("})
            {
                assertFalse(name + " " + around, code.contains(around));
            }
        }
    }

    // ---- strings (1.5) ----

    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};

    private static TreeSet<String> names(final String xml)
    {
        final TreeSet<String> out = new TreeSet<>();
        final Matcher m = Pattern.compile("<(string|plurals) name=\"([a-z_]+)\"").matcher(xml);
        while (m.find())
        {
            out.add(m.group(2));
        }
        return out;
    }

    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.1, 1.2, 1.4): the counter of what is chosen on the attach
     * sheet of both chats and over the strip of the preview; the progress of the whole album over the bottom of its
     * grid, from what its cells show, and heard with it; Send again of the album's menu for the items of ours that
     * failed, each alone, as a tap on its cell.
     */
    @Test
    public void the_counter_the_progress_and_send_again_of_an_album()
    {
        assertTrue(read(RES + "layout/bottomsheet_attach.xml").contains("android:id=\"@+id/attach_selected_count\""));
        // The top bar's "n / N" and "Chosen: n of 20" over the strip: two views, two ids (one id made findViewById
        // give the top one to both, and the line over the strip never showed).
        final String preview = read(RES + "layout/activity_media_send_preview.xml");
        assertInOrder(preview, "android:id=\"@+id/media_preview_counter\"", "android:id=\"@+id/media_preview_chosen\"",
                      "android:id=\"@+id/media_preview_thumbs\"");
        final Matcher ids = Pattern.compile("android:id=\"@\\+id/([a-z_]+)\"").matcher(preview);
        final java.util.Set<String> seen = new java.util.HashSet<>();
        while (ids.find())
        {
            assertTrue("two views with the id " + ids.group(1), seen.add(ids.group(1)));
        }
        final String activity = java("MediaSendPreviewActivity.java");
        assertTrue(activity.contains("counterView=findViewById(R.id.media_preview_counter);"));
        assertTrue(activity.contains("chosenCount=findViewById(R.id.media_preview_chosen);"));
        // KHANDAQ (redesign v2, W2): in the title row of the sheet, for both chats (AttachSheet.showChoice); since
        // 19.12.2026 both fill the row in AttachSheet.fillRecent (RecentMediaAccessTest).
        assertTrue(java("AttachSheet.java").contains("chosen->showChoice(content,chosen)"));
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            assertTrue(chat, java(chat).contains("AttachSheet.offerRecent(this,sheet,content,this::sendPicked"));
        }
        assertInOrder(java("AttachSheet.java"), "content.findViewById(R.id.attach_selected_count);",
                      "MediaSendPreviewHelper.showChosen(count,some?chosen.size():0);");
        assertTrue(java("MediaSendPreviewActivity.java").contains("MediaSendPreviewHelper.showChosen(chosenCount,n);"));
        assertTrue(java("MediaSendPreviewHelper.java").contains(
                "getString(R.string.album_chosen,chosen,MediaAlbum.MAX_COUNT)"));

        final String ui = java("MediaAlbumUi.java");
        assertInOrder(ui, "finalCellshown=cell.bind(", "moves.add(shown.move());",
                      "MediaAlbum.progressOf(ours,album.grid.shape.count,moves);", "protectedvoiddispatchDraw(");
        assertTrue(ui.contains("entry.setContentDescription((progress==null)?spoken:spoken+join.parts+progress);"));
        // A tap on a failed cell and Send again of the menu send it the same way.
        assertInOrder(ui, "voidretry(finalContextcontext)", "callbacks.onRetry();",
                      "if((snapshot!=null)&&(snapshot.phase==ChatTransferProgressHelper.Phase.FAILED))"
                      + "{retry(context);");
        assertTrue(java("AirMessagePopup.java").contains(
                "caseSEND_AGAIN:MediaAlbumActions.sendAgain(activity,held.album);"));
        assertInOrder(java("MediaAlbumActions.java"), "facts.albumFailed|=cell.failedOurs();",
                      "if(!cell.failedOurs()){continue;}", "cell.retry(context);");

        // Photos and videos shared from another app go through the preview of the chat chosen, and from there as
        // one album with its caption; anything else among them goes as before.
        final String share = java("ShareActivity.java");
        assertInOrder(share, "voidhandleSendMultipleImages(", "if(openPreview(imageUris,id,type,place)){return;}",
                      "MediaSendPreviewHelper.dispatchAttachments(this,imageUris,");
        assertInOrder(share, "privatebooleanopenPreview(", "if(!MediaSendPreviewHelper.allPreviewableMedia(this,uris))",
                      "MediaSendPreviewHelper.launchPreviewIfNeeded(this,shared,");
        assertInOrder(share,
                      "if(requestCode==MediaSendPreviewHelper.REQUEST_PREVIEW){onPreviewResult(resultCode,data);",
                      "privatevoidonPreviewResult(", "previewChatId=null;if((id!=null)&&(resultCode==RESULT_OK))",
                      // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): to a group, a long send asks first, and the
                      // share waits for the answer before it opens the group and goes. KHANDAQ (SYS-01): a send left
                      // at the question closes the files held for it (SharedSourcesWiringTest).
                      "MediaSendPreviewHelper.handlePreviewResult(this,data,MediaSendPreviewHelper.TARGET_GROUP,-1,id,"
                      + "false,topicOf(place),()->GroupMessageListActivity.show_messagelist_for_id(this,id,null,place),"
                      + "held::release,this::finishUnlessNewerShare);",
                      "MediaSendPreviewHelper.handlePreviewResult(this,data,MediaSendPreviewHelper.TARGET_FRIEND,");
        assertTrue(java("MediaSendPreviewHelper.java").contains(
                "elseif(friendnum>=0&&(contextinstanceofMessageListActivity||contextinstanceofShareActivity))"));
    }

    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.4): Save of the item a viewer shows puts it into the
     * gallery by the very path of Save all, so a phone before Android 10 takes the same branch with the same rights,
     * and both viewers of a photo or a video offer it.
     */
    @Test
    public void the_viewer_saves_the_item_shown_by_the_path_of_save_all()
    {
        final String actions = java("MediaAlbumActions.java");
        assertTrue(actions.contains("staticvoidsaveAll(finalContextcontext,finalMediaAlbumUi.Albumalbum){"
                                    + "if(album==null){return;}save(context,cells(context,album));}"));
        assertInOrder(actions, "staticvoidsaveOne(finalContextcontext,finalObjectrow){",
                      "save(context,Collections.singletonList(cell));}",
                      "privatestaticvoidsave(finalContextcontext,finalList<MediaAlbumUi.Cell>cells){"
                      + "StoragePermission.whenSaving(context,()->saveNow(context,cells));}",
                      "privatestaticvoidsaveNow(finalContextcontext,finalList<MediaAlbumUi.Cell>cells){",
                      "if(!cell.here){continue;}", "finalStringpath=savedTo(app,cell);");
        // One way into the gallery: the export of Save all, in savedTo only.
        assertEquals(2, actions.split("HelperGeneric.export_vfs_file_to_public_storage\\(", -1).length - 1);
        assertTrue(body(actions, "staticStringsavedTo(").contains(
                "HelperGeneric.export_vfs_file_to_public_storage(context,g.path_name,g.file_name);"));
        assertTrue(java("MediaAlbumViewer.java").contains(
                "returnsavable(row)?()->MediaAlbumActions.saveOne(activity,row):null;"));
        for (final String name : new String[]{"ImageviewerActivity_SD.java", "MediaViewerActivity.java"})
        {
            assertTrue(name, java(name).contains("()->MediaAlbumViewer.saveOf(this));"));
        }
        // One photo or video of no album: every opener of its viewer says the chat of its message, a person's or a
        // group's, and its id; the viewer reads the row by them, never by the path.
        final String media = java("ChatMediaHelper.java");
        final String images = body(media, "publicstaticvoidopenImageViewer(");
        final int intents = images.split("newIntent\\(context,ImageviewerActivity_SD\\.class\\);", -1).length - 1;
        assertEquals(5, intents);
        assertEquals(intents, images.split("putMessage\\(intent,(message\\.id|msg_id),false\\);", -1).length - 1);
        assertTrue(body(media, "privatestaticvoidlaunchGroupImageViewerSd(").contains(
                "putMessage(intent,messageId,true);"));
        assertTrue(body(media, "staticvoidopenVideoViewer(finalContextcontext,finalStringvfsPath,").contains(
                "putMessage(intent,messageId,group);"));
        assertTrue(body(media, "publicstaticvoidopenMessageMedia(").contains(
                "openVideoViewer(context,message.filename_fullpath,message.id,false,"));
        assertTrue(body(media, "publicstaticvoidopenGroupMessageMedia(").contains(
                "openVideoViewer(context,mediaPath,fresh.id,true,"));
        assertTrue(java("MediaAlbumViewer.java").contains(
                "finalObjectrow=(page!=null)?page.rows.get(page.at):rowOf(activity.getIntent());"));
        // KHANDAQ (task 14, 03.12.2026): ours is saved everywhere theirs is, by the same savedTo: Save all and the
        // viewer (above), the Save button of a finished file, a selection in a chat with a person. One of ours is read
        // by its path (OwnFileExport); one gone is counted and said as gone.
        assertTrue(actions.contains("facts.albumSavable|=cell.here;"));
        assertInOrder(body(actions, "staticStringsavedTo(finalContextcontext,finalMediaAlbumUi.Cellcell)"),
                      "if(cell.own){", "if((cell.message!=null)&&cell.message.ft_outgoing_preparing){returnnull;}",
                      "returnOwnFileExport.export(context,cell.path,cell.storageFramework,",
                      "(cell.message!=null)?cell.message.text:null);}", "catch(OwnFileExport.Missinggone){throwgone;}");
        assertInOrder(body(actions, "privatestaticvoidsaveNow(finalContextcontext,finalList<MediaAlbumUi.Cell>cells)"),
                      "catch(OwnFileExport.Missinggone){missing++;}",
                      "display_toast(words(app,said(saved,failed,missing),missing),false,0,"
                      + "ToastGate.Keep.UNTIL_UNLOCK);");
        final String entry = java("AirFileEntry.java");
        assertEquals(2, entry.split("offerCopy\\(itemRoot,e,m\\);", -1).length - 1);
        // KHANDAQ (15.12.2026, MED-06): an audio file that is no voice note is saved and shared as any file; a voice
        // note alone is not (AudioFileIsAFileTest).
        // KHANDAQ (MESSAGE-MENU version 3): a picture's Save is in the menu (Save to phone), not under it.
        assertTrue(body(entry, "privatestaticvoidofferCopy(").startsWith(
                "{if(e.voiceNote||e.picture){return;}if(e.outgoing){e.save=view->askExport(view,()->MediaAlbumActions.saveOne("
                + "view.getContext(),row));return;}"));
        final String chat = java("MessageListActivity.java");
        assertEquals(2, chat.split("if\\(!HelperFiletransfer\\.isVoiceMessage\\(message_\\)\\)\\{"
                                   + "selected_messages_incoming_file\\.add\\(message_\\.id\\);", -1).length - 1);
        assertFalse(chat.contains("message_.direction==0&&!HelperFiletransfer.isVoiceMessage(message_)"));
        final String selection = body(java("MainActivity.java"), "staticclasssave_selected_messages_asynchtask");
        assertInOrder(selection,
                      "finalStringsaved_to=MediaAlbumActions.savedTo(ctx,MediaAlbumUi.Cell.ofDirect(ctx,m));",
                      "else{failed_count++;}", "catch(OwnFileExport.Missinggone){missing_count++;}",
                      "MediaAlbumActions.said(saved_count,failed_count,missing_count);",
                      "AirComposerNotice.say(MediaAlbumActions.words(c,said,missing_count),true);");
        assertFalse(selection.contains("export_vfs_file_to_public_storage"));
        // The photo of ours a holder of an outgoing file opens says its message, as the other openers do.
        assertEquals(2, java("MessageListHolder_file_outgoing_state_resume.java").split(
                "ChatMediaHelper\\.putMessage\\(intent,message\\.id,false\\);", -1).length - 1);
        // What saves is asked for once, at the tap of the More button, so after a throw it is the item shown then; a
        // PDF asks for none.
        final String share = java("ChatFileShare.java");
        assertTrue(share.contains("@NullablefinalViewprogress){bindMoreButton(activity,source,progress,null);}"));
        // Save comes last, said as Save of a file says it (air_file_save, in the four languages already).
        assertInOrder(share, "more.setOnClickListener(anchor->moreMenu(activity,anchor,source,progress,save).show());",
                      "menu.getMenu().add(0,MENU_SHARE,0,R.string.air_file_share);",
                      "menu.getMenu().add(0,MENU_OPEN_ELSEWHERE,1,R.string.media_viewer_open_elsewhere);",
                      "finalRunnablesaving=(save==null)?null:save.get();"
                      + "if(saving!=null){menu.getMenu().add(0,MENU_SAVE,2,R.string.air_file_save);}",
                      "menu.setOnMenuItemClickListener(item->onMoreItem(activity,item.getItemId(),source,progress,"
                      + "saving));");
    }

    /**
     * KHANDAQ (task 14, part 2, 03.12.2026, DESIGN-media-albums.md 4.3): the grid is laid out by the shapes of the
     * pictures of its cells once all of them are known, and again when a cell finds its shape; a photo's shape is read
     * from its file with its EXIF turn, a video's with its first picture, from its header and its rotation.
     */
    @Test
    public void the_grid_takes_the_shapes_of_its_pictures()
    {
        final String ui = java("MediaAlbumUi.java");
        assertInOrder(ui, "int[]cellShapes(){", "shapes[i]=((CellView)getChildAt(i)).shape();",
                      "if(shapes[i]<=0){returnnull;}");
        assertInOrder(ui, "privatevoidplace(finalintwidth,finalbooleanmirrored)", "finalint[]shapes=cellShapes();",
                      "||!java.util.Arrays.equals(shapes,drawnShapes)",
                      "drawn=(count==0)?null:MediaAlbum.drawnFor(count,shapes,width,mirrored,gap[0],gap[1]);");
        assertInOrder(ui, "privatevoidtakeShape(finalStringkey,finalintq)", "shape=q;",
                      "((AlbumGridView)getParent()).shapesChanged();");
        assertInOrder(ui, "voidshapesChanged(){", "requestLayout();");
        assertInOrder(ui, "voidshow(finalAlbumalbum,finalViewitemView)", "MediaAlbum.progressOf(ours,",
                      "shapesChanged();}");
        assertInOrder(ui, "privatevoidshowPicture(finalContextcontext,finalCellcell)", "if(key.equals(shown)){return;}",
                      "shape=0;", "if(cell.video)");
        assertInOrder(ui, "privatevoidclearPicture(finalContextcontext){shape=0;");
        // Redesign v2, C05 album: the length has the kit's filled play, as a video alone, and its plate turns narrow
        // in a cell the full one overflows; that is set in the cell's measure, before its children are measured.
        assertInOrder(ui, "length.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);",
                      "AppCompatResources.getDrawable(context,R.drawable.air_media_length_play)",
                      "length.setCompoundDrawableTintList(", "plateLength(false);",
                      "protectedvoidonMeasure(finalintwidthMeasureSpec,finalintheightMeasureSpec){if(hasLength)",
                      "finalbooleannarrow=lengthIsNarrow(", "if(narrow!=narrowLength){plateLength(narrow);}",
                      "super.onMeasure(widthMeasureSpec,heightMeasureSpec);");
        assertInOrder(ui, "shape=MediaAlbumShapes.known(cell.path);", "showLength(key,durationMs);",
                      "takeShape(key,MediaAlbumShapes.known(cell.path));", "shape=MediaAlbumShapes.known(cell.path);",
                      "MediaAlbumShapes.findPhoto(context,cell.path,q->takeShape(key,q));");
        // Task 18, X1c: the shape is read with the frame and the length, from one read of the file.
        assertInOrder(java("ChatMediaHelper.java"), "finalVideoPreviewpreview=VideoPreview.read(vfsPath,localPath,",
                      "durationMs=preview.durationMs;");
        assertInOrder(java("VideoPreview.java"), "retriever.setDataSource(source);",
                      "MediaAlbumShapes.keepVideoFrom(shapeKey,retriever);",
                      "METADATA_KEY_DURATION",
                      "finalBitmapframe=circle?coverOf(retriever,side,durationMs):pictureOf(retriever,side,durationMs);",
                      "returnnewVideoPreview(frame,durationMs);");
        final String shapes = java("MediaAlbumShapes.java");
        assertInOrder(shapes, "finalint[]size=AirFileEntry.uprightSize(app,path);",
                      "q=(size==null)?0:MediaAlbum.shapeOf(size[0],size[1]);");
        assertInOrder(shapes, "finalbooleanturned=(rotation%180)!=0;",
                      "finalintq=turned?MediaAlbum.shapeOf(height,width):MediaAlbum.shapeOf(width,height);");
        assertInOrder(java("AirFileEntry.java"), "staticint[]uprightSize(",
                      "orientation==ExifInterface.ORIENTATION_ROTATE_90",
                      "returnturned?newint[]{bounds.outHeight,bounds.outWidth}"
                      + ":newint[]{bounds.outWidth,bounds.outHeight};");
    }

    @Test
    public void every_language_has_every_string_of_the_album()
    {
        final TreeSet<String> english = names(read(RES + "values/strings_album.xml"));
        // KHANDAQ (task 14): 19, with the counter and the three words of the progress; 20 with a file of ours gone; 23
        // with the place, Select and Deselect of a cell of the attach sheet's row, for TalkBack (accessibility A-08);
        // 25 with the place, Move earlier and Move later of a thumbnail of the preview's strip in place of the words of
        // a drag (accessibility A-14); 27 with Previous and Next of the viewer (accessibility A-12).
        assertEquals(27, english.size());
        for (final String locale : LOCALES)
        {
            final String xml = read(RES + locale + "/strings_album.xml");
            assertEquals(locale, english, names(xml));
            assertTrue(locale, xml.contains("<item quantity=\"other\">%1$d"));
        }
        final String ru = read(RES + "values-ru/strings_album.xml");
        assertTrue(ru.contains("<string name=\"album_group\">Группировать</string>"));
        assertTrue(ru.contains("<string name=\"album_too_many\">Не больше 20 фото и видео за раз</string>"));
        assertTrue(ru.contains("<string name=\"album_caption_too_long\">Подпись слишком длинная: сократите её</string>"));
        assertTrue(ru.contains("<string name=\"album_words\">Альбом: %1$s</string>"));
        assertTrue(ru.contains("<string name=\"album_viewer_count\">%1$d из %2$d</string>"));
        assertTrue(ru.contains("<string name=\"album_copy_caption\">Копировать подпись</string>"));
        final String en = read(RES + "values/strings_album.xml");
        assertTrue(en.contains("<string name=\"album_too_many\">Up to 20 photos and videos at once</string>"));
        // KHANDAQ (task 14): the words of DESIGN-media-albums.md 1.5 in Arabic and Chinese too.
        assertTrue(read(RES + "values-ar/strings_album.xml").contains(
                "<string name=\"album_too_many\">حتى 20 صورة ومقطع فيديو في المرة الواحدة</string>"));
        assertTrue(read(RES + "values-zh-rCN/strings_album.xml").contains(
                "<string name=\"album_too_many\">一次最多 20 张照片和视频</string>"));
        assertTrue(en.contains("<string name=\"album_caption_too_long\">The caption is too long: shorten it</string>"));
        // KHANDAQ (task 14, DESIGN-media-albums.md 1.5): the counter and the progress in the four languages.
        final String[][] task14 = {
                {"values", "Chosen: %1$d of %2$d", "Sending: %1$d of %2$d, %3$d%%", "Received: %1$d of %2$d",
                 "Not sent: %1$d"},
                {"values-ru", "Выбрано: %1$d из %2$d", "Отправка: %1$d из %2$d, %3$d%%", "Получено: %1$d из %2$d",
                 "Не отправлено: %1$d"},
                {"values-ar", "المحدد: %1$d من %2$d", "جارٍ الإرسال: %1$d من %2$d، %3$d%%", "تم الاستلام: %1$d من %2$d",
                 "لم يُرسل: %1$d"},
                {"values-zh-rCN", "已选：%1$d / %2$d", "正在发送：%1$d / %2$d，%3$d%%", "已接收：%1$d / %2$d", "未发送：%1$d"},
        };
        final String[] task14Names = {"album_chosen", "album_sending", "album_received", "album_not_sent"};
        for (final String[] words : task14)
        {
            final String xml = read(RES + words[0] + "/strings_album.xml");
            for (int i = 0; i < task14Names.length; i++)
            {
                assertTrue(words[0] + " " + task14Names[i],
                           xml.contains("<string name=\"" + task14Names[i] + "\">" + words[i + 1] + "</string>"));
            }
        }
        // Arabic counts in six forms.
        final String ar = read(RES + "values-ar/strings_album.xml");
        for (final String quantity : new String[]{"zero", "one", "two", "few", "many", "other"})
        {
            assertTrue(quantity, ar.contains("<item quantity=\"" + quantity + "\">"));
        }
    }
}

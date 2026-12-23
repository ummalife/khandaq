package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-14, WCAG 2.5.7, 2.1.1, 4.1.2): the preview's strip of thumbnails for TalkBack. Each
 * thumbnail says its kind, a video's length once read, and its place in the order the items go in, and the one on
 * screen is selected; the words of a drag are gone from its name. Its actions Move earlier and Move later move it one
 * place, but past an end, by the code a drag moves it with; every thumbnail then says its new place in the view it
 * has, and the one moved takes TalkBack's focus again there to say it. The places follow items added and removed
 * too. The screen cannot be built in a JVM test here, so its wiring is read from its sources;
 * MediaPreviewSpokenDeviceTest checks the same on a device.
 */
public class MediaStripSpokenTest
{
    private static final String PREVIEW = "src/main/java/com/zoffcc/applications/trifa/MediaSendPreviewActivity.java";
    private static final String RES = "src/main/res/";

    @Test
    public void a_thumbnail_moves_one_place_but_past_an_end()
    {
        assertFalse(MediaSendPreviewActivity.movable(0, -1, 3));
        assertTrue(MediaSendPreviewActivity.movable(0, 1, 3));
        assertTrue(MediaSendPreviewActivity.movable(1, -1, 3));
        assertTrue(MediaSendPreviewActivity.movable(1, 1, 3));
        assertTrue(MediaSendPreviewActivity.movable(2, -1, 3));
        assertFalse(MediaSendPreviewActivity.movable(2, 1, 3));
        // One item moves nowhere; a place out of the strip neither.
        assertFalse(MediaSendPreviewActivity.movable(0, 1, 1));
        assertFalse(MediaSendPreviewActivity.movable(0, -1, 1));
        assertFalse(MediaSendPreviewActivity.movable(3, -1, 3));
        assertFalse(MediaSendPreviewActivity.movable(-1, 1, 3));
    }

    @Test
    public void each_thumbnail_says_its_kind_and_its_place_and_the_one_shown_is_selected()
    {
        final String code = bare(read(PREVIEW));
        final String describe = body(code, "privatevoiddescribe(finalHolderholder,finalintposition,finalStringkind)");
        assertInOrder(describe, "view.setContentDescription(MediaGridAdapter.cellWords(kind,context.getString("
                                + "R.string.album_strip_place,position+1,items.size()),SpokenJoin.of(context)));",
                      "view.setSelected(position==selected);");
        assertInOrder(body(code, "privatevoidshowPlace(finalHolderholder,finalintposition,finalbooleanisVideo)"),
                      "holder.selectedOverlay.setVisibility(position==selected?View.VISIBLE:View.GONE);",
                      "if(isVideo){showLength(holder,position);}",
                      "else{describe(holder,position,context.getString(R.string.media_label_photo));}");
        assertTrue(body(code, "privatevoidshowLength(finalHolderholder,finalintposition)").contains(
                "describe(holder,position,MediaAlbumPlates.spoken(context.getString(R.string.media_label_video),label,"
                + "SpokenJoin.of(context)));"));
        assertFalse("no words of a drag in a name", code.contains("album_move_item"));
    }

    @Test
    public void its_actions_move_it_by_the_code_of_a_drag_and_it_says_its_new_place()
    {
        final String code = bare(read(PREVIEW));
        final String describe = body(code, "privatevoiddescribe(finalHolderholder,finalintposition,finalStringkind)");
        // The actions of the bind before go; each comes back only where the thumbnail can move that way.
        assertInOrder(describe, "ViewCompat.removeAccessibilityAction(view,(Integer)was);",
                      "if(movable(position,-1,items.size())){view.setTag(R.id.media_preview_move_earlier,",
                      "context.getString(R.string.album_move_earlier),(moved,arguments)->move(holder,-1)));}",
                      "if(movable(position,1,items.size())){view.setTag(R.id.media_preview_move_later,",
                      "context.getString(R.string.album_move_later),(moved,arguments)->move(holder,1)));}");
        // A drag's step and an action's move are the same code.
        assertInOrder(body(code, "privatebooleanmoveItem(finalintfrom,finalintto)"),
                      "uris.add(to,uris.remove(from));", "thumbAdapter.notifyItemMoved(from,to);",
                      "previewAdapter.notifyItemMoved(from,to);");
        assertTrue(code.contains("finalinta=from.getBindingAdapterPosition();finalintb=to.getBindingAdapterPosition();"
                                 + "if(!moveItem(a,b)){returnfalse;}"));
        assertInOrder(body(code, "privatebooleanmoveByAction(finalintfrom,finalintto,finalViewthumb)"),
                      "finalintshown=movedIndex(pager.getCurrentItem(),from,to);",
                      "finalbooleanspoken=thumb.createAccessibilityNodeInfo().isAccessibilityFocused();",
                      "if(!moveItem(from,to)){returnfalse;}",
                      "placesChanged();", "pager.setCurrentItem(shown,false);",
                      "if(spoken){thumbs.post(()->sayAgain(thumb));}");
        assertInOrder(body(code, "privatestaticvoidsayAgain(finalViewthumb)"),
                      "thumb.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS,null);",
                      "thumb.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null);");
    }

    @Test
    public void a_place_changed_binds_no_picture_and_keeps_the_views()
    {
        final String code = bare(read(PREVIEW));
        assertTrue(body(code, "privatevoidplacesChanged()").contains(
                "thumbAdapter.notifyItemRangeChanged(0,uris.size(),ThumbnailAdapter.PAYLOAD_PLACE);"));
        // Items added or removed: the places of the others change too.
        assertInOrder(body(code, "privatevoidaddPicked(finalIntentdata)"), "uris.addAll(added);",
                      "thumbAdapter.notifyItemRangeInserted(first,added.size());placesChanged();");
        assertInOrder(body(code, "privatevoidremoveAt(finalintposition)"), "uris.remove(position);",
                      "thumbAdapter.notifyItemRemoved(position);placesChanged();");
        assertInOrder(body(code, "voidsetSelected(finalintposition)"), "notifyItemChanged(prev,PAYLOAD_PLACE);",
                      "notifyItemChanged(selected,PAYLOAD_PLACE);");
        assertInOrder(body(code, "@NonNullfinalList<Object>payloads)"),
                      "if((payloads.contains(PAYLOAD_LENGTH)||payloads.contains(PAYLOAD_PLACE))",
                      "showPlace((Holder)viewHolder,position,MediaSendPreviewHelper.isVideoUri(context,"
                      + "items.get(position)));return;}", "super.onBindViewHolder(viewHolder,position,payloads);");
    }

    @Test
    public void every_language_has_the_words_of_the_strip()
    {
        final List<String> folders = new ArrayList<>();
        final File[] all = new File(new File(RES).isDirectory() ? RES : "app/" + RES).listFiles();
        assertTrue(all != null);
        for (final File folder : all)
        {
            if (folder.getName().startsWith("values") && new File(folder, "strings_album.xml").isFile())
            {
                folders.add(folder.getName());
            }
        }
        assertTrue("the app's 37 languages: " + folders.size(), folders.size() >= 36);
        for (final String folder : folders)
        {
            final String album = read(RES + folder + "/strings_album.xml");
            for (final String key : new String[]{"album_strip_place", "album_move_earlier", "album_move_later"})
            {
                assertTrue(folder + ": " + key, album.contains("<string name=\"" + key + "\">"));
            }
            assertFalse(folder + ": the words of a drag", album.contains("\"album_move_item\""));
            final int at = album.indexOf("<string name=\"album_strip_place\">");
            final String place = album.substring(at, album.indexOf("</string>", at));
            assertTrue(folder + ": the place", place.contains("%1$d") && place.contains("%2$d"));
        }
    }
}

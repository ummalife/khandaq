package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02): a muted chat's row shows the kit's bell off after its preview, while its muted_until says
 * it is muted on the clock of the read (ChatMute); its marks stay as they are (docs/DESIGN-chatlist-badges.md §3, f8);
 * TalkBack says "muted"; the list reads again when the first mute for a time runs out.
 */
public class ChatListMutedRowTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static AirModel.Entry chat()
    {
        final String id = AirRepository.FRIEND_PREFIX + "AB";
        return new AirModel.Entry(id, AirModel.EntryKind.DIRECT, "Person", AirModel.Reach.DIRECT, "words",
                                  AirModel.PreviewStyle.MESSAGE, null, "18:55", 1L, 0, 3, false, null,
                                  AirModel.Tone.index(id));
    }

    @Test
    public void the_row_carries_whether_it_is_muted_and_redraws_when_that_changes()
    {
        final AirModel.Entry plain = chat();
        assertFalse(plain.muted);
        final AirModel.Entry muted = plain.withMuted(true);
        assertTrue(muted.muted);
        assertNotEquals(plain, muted);
        assertSame(muted, muted.withMuted(true));
        assertEquals(plain, muted.withMuted(false));
        // The marks stay: the unread count and the rest of the row as they were.
        assertEquals(plain.flags(), muted.flags());
        assertEquals(3, muted.unreadCount);
        // It survives the other copies of the row.
        assertTrue(muted.withPin(1).muted);
        assertTrue(muted.withPreview("", AirModel.PreviewMedia.NONE).muted);
    }

    @Test
    public void the_list_reads_the_mute_of_each_chat_and_again_when_one_runs_out()
    {
        final String repo = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirRepository.java"));
        assertTrue(repo.contains("finallongmutedUntil=mutedUntil(sources.get(entries.get(i).id));"));
        assertTrue(repo.contains("entries.set(i,entries.get(i).withMuted(ChatMute.isMuted(mutedUntil,nowSec)));"));
        assertTrue(repo.contains("finallongmuteEnds=ChatMute.nextChange(nowSec,mutedUntils);"
                                 + "worker().removeCallbacks(MUTE_ENDED);if(muteEnds>0L)"
                                 + "{worker().postDelayed(MUTE_ENDED,(muteEnds-nowSec)*1000L);}"));
        assertTrue(repo.contains("privatestaticfinalRunnableMUTE_ENDED=AirRepository::requestRefresh;"));
        final String of = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirRepository.java"),
                                                              "private static long mutedUntil("));
        assertTrue(of.contains("returnsource.friend.muted_until;"));
        assertTrue(of.contains("returnsource.group.muted_until;"));
        assertTrue(of.contains("return(source.conference!=null)?source.conference.muted_until:0L;"));
    }

    @Test
    public void the_bell_off_stands_after_the_preview_and_talkback_hears_it()
    {
        final String row = ChatPinsTest.read("src/main/res/layout/air_row.xml");
        final int preview = row.indexOf("@+id/air_row_preview");
        final int bell = row.indexOf("@+id/air_row_muted");
        assertTrue(preview > 0 && bell > preview);
        assertTrue(bell < row.indexOf("@+id/air_row_transit"));
        final String glyph = row.substring(bell, row.indexOf("/>", bell));
        assertTrue(glyph.contains("android:src=\"@drawable/kq_ic_bell_off\""));
        assertTrue(glyph.contains("android:tint=\"?attr/kqInk2\""));
        assertTrue(glyph.contains("android:layout_width=\"@dimen/kq_size_icon_small\""));
        assertTrue(glyph.contains("android:visibility=\"gone\""));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirAdapter.java"))
                               .contains("muted.setVisibility(next.muted?View.VISIBLE:View.GONE);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirUi.java"))
                               .contains("if(entry.muted){append(text,context.getString(R.string.air_row_muted),"
                                         + "join);}"));
        assertTrue(ChatPinsTest.read("src/main/res/values/strings_air.xml")
                               .contains("<string name=\"air_row_muted\">muted</string>"));
    }
}

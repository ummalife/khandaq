package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06 invite): the contact picker (FriendSelectSingleActivity) as the kit's invite: the search
 * field over the rows, the forward picker's search over the names and its words when nothing is found, the rows on
 * the plate of the page with a hairline between them, each the kit's row of a contact (the tile of a row, the name at
 * 500 over its presence, the group glyph at the end of one in the group already). Who can be chosen, the order and
 * the answer stay as they were (GroupInviteMembersWiringTest).
 */
public class FriendPickerLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String ROW = "src/main/res/layout/friend_select_single_single_list_item_view_custom.xml";

    private static FriendSelectSingle row(final String name)
    {
        return new FriendSelectSingle(name, name.toUpperCase());
    }

    private static List<String> names(final List<FriendSelectSingle> rows)
    {
        final List<String> names = new ArrayList<>();
        for (final FriendSelectSingle row : rows)
        {
            names.add(row.getName());
        }
        return names;
    }

    @Test
    public void the_search_is_the_forward_pickers_over_the_names_in_their_order()
    {
        final List<FriendSelectSingle> rows = Arrays.asList(row("Zaid"), row("Amina Safina"), row("Émir"),
                                                            row("Samir"));
        assertEquals(Arrays.asList("Zaid", "Amina Safina", "Émir", "Samir"),
                     names(FriendSelectSingleActivity.matching_rows(rows, "  ")));
        assertEquals(Arrays.asList("Émir", "Samir"), names(FriendSelectSingleActivity.matching_rows(rows, "MIR")));
        assertEquals(Arrays.asList("Émir"), names(FriendSelectSingleActivity.matching_rows(rows, "em")));
        assertEquals(Arrays.asList("Amina Safina"), names(FriendSelectSingleActivity.matching_rows(rows, " safi ")));
        assertTrue(FriendSelectSingleActivity.matching_rows(rows, "xyz").isEmpty());
    }

    @Test
    public void the_page_is_the_search_field_the_words_for_none_and_the_rows_on_their_plate()
    {
        final String list = ChatPinsTest.read(JAVA + "FriendSelectSingleActivity.java");
        final String page = ChatPinsTest.bare(ChatPinsTest.body(list, "private View page("));
        ChatPinsTest.assertInOrder(page,
                                   "finalAirQueryFieldquery=AirQueryField.inflate(this,hint);",
                                   "page.addView(query.root,query_params);",
                                   "none=AirScreenKit.note(this,getString(R.string.air_forward_none));",
                                   "list.setId(android.R.id.list);",
                                   "list.setBackgroundResource(R.drawable.air_bg_plate);",
                                   "list.setDividerHeight(res.getDimensionPixelSize(R.dimen.kq_stroke_hairline));",
                                   "page.addView(list,list_params);");
        assertTrue(page.contains("show_rows();"));
        assertTrue(page.contains("getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);"));

        final String bare = ChatPinsTest.bare(list);
        assertTrue(bare.contains("setContentView(page((also_ngc_groups==1)||(also_favorites==1)"
                                 + "?R.string.air_forward_search:R.string.air_invite_search));"));
        // The page is in place before the adapter, so ListActivity takes its list.
        assertTrue(bare.indexOf("setContentView(page(") < bare.indexOf("this.setListAdapter(adapter);"));
        final String shown = ChatPinsTest.bare(ChatPinsTest.body(list, "private void show_rows()"));
        ChatPinsTest.assertInOrder(shown, "friends_list.clear();",
                                   "friends_list.addAll(matching_rows(rows_arranged,typed));",
                                   "adapter.notifyDataSetChanged();",
                                   "none.setVisibility(friends_list.isEmpty()&&!typed.trim().isEmpty()?View.VISIBLE"
                                   + ":View.GONE);");
        final String members = ChatPinsTest.bare(ChatPinsTest.body(list, "private void show_group_members("));
        ChatPinsTest.assertInOrder(members, "rows_arranged.addAll(arranged);", "show_rows();");
    }

    @Test
    public void a_row_is_the_kits_row_of_a_contact()
    {
        final Element root = PresenceInTitleTest.xml(ROW).getDocumentElement();
        assertEquals("wrap_content", root.getAttribute("android:layout_height"));
        final Element line = PresenceInTitleTest.byId(root, "friend_line_container");
        assertEquals("@dimen/kq_spacing_row_inline", line.getAttribute("android:paddingStart"));
        assertEquals("@dimen/kq_spacing_row_block", line.getAttribute("android:paddingTop"));
        final Element tile = PresenceInTitleTest.byId(root, "f_avatar_icon");
        assertEquals("@dimen/kq_size_tile_row", tile.getAttribute("android:layout_width"));
        assertEquals(44f, BubbleTokens.dimension("kq_size_tile_row"), 0f);
        final Element name = PresenceInTitleTest.byId(root, "textViewName");
        assertEquals("@style/TextAppearance.KQ.Air.BodyMedium", name.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqInk", name.getAttribute("android:textColor"));
        assertEquals("2", name.getAttribute("android:maxLines"));
        final Element status = PresenceInTitleTest.byId(root, "textViewStatus");
        assertEquals("@style/TextAppearance.KQ.Caption", status.getAttribute("android:textAppearance"));
        assertEquals("?attr/kqInk2", status.getAttribute("android:textColor"));
        final Element glyph = PresenceInTitleTest.byId(root, "f_member_glyph");
        assertEquals("@drawable/kq_ic_users", glyph.getAttribute("android:src"));
        assertEquals("?attr/kqInk2", glyph.getAttribute("app:tint"));
        assertEquals("gone", glyph.getAttribute("android:visibility"));
        assertEquals("no", glyph.getAttribute("android:importantForAccessibility"));
        final String xml = ChatPinsTest.read(ROW);
        assertFalse("no hairline of its own, no fixed height", xml.contains("?attr/kqLine") || xml.contains("72dp"));
        assertFalse("start and end, never left and right", xml.contains("Left") || xml.contains("Right"));

        // Only a contact in the group already, the state the row already says in words, shows the glyph.
        final String adapter = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "FriendSelectSingleAdapter.java"));
        assertTrue(adapter.contains("member_glyph.setVisibility((friend_entry.getType()==0)&&friend_entry"
                                    + ".already_member?View.VISIBLE:View.GONE);"));
    }
}

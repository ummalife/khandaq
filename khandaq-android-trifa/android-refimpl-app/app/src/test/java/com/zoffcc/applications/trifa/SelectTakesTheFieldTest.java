package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.PopupMenu;

import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select; main's word of 20.12.2026): Select takes the place of the
 * field with its bar of the messages picked, and gives it back as it was. The selection bar at the top
 * (ToolbarActionMode) tells the chat as it starts and ends, the end Back gives it too: the field goes with its words,
 * the plate of a reply or an edit with it, the keyboard down; it all comes back as it stood, an edit in transit with
 * its Cancel sending, and the keyboard stays down. A reply chosen under Select ends Select, the plate showing with the
 * field. Forward, Copy and Delete leave the bar at the top for the bar of the place.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SelectTakesTheFieldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private SelectChat chat;

    @After
    public void tearDown()
    {
        if ((chat != null) && (chat.mode != null))
        {
            chat.mode.finish();
        }
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages_text_only.clear();
        ChatReplyPreviewController.unbind(null);
    }

    private SelectChat open()
    {
        EmojiManager.install(new GoogleEmojiProvider());
        chat = Robolectric.buildActivity(SelectChat.class).setup().get();
        return chat;
    }

    @Test
    public void select_takes_the_field_and_gives_back_its_words_and_the_plate_of_an_edit_in_transit_as_they_were()
    {
        final SelectChat chat = open();
        final Message edited = new Message();
        edited.id = 51L;
        edited.direction = 1;
        edited.text = "see you at six";
        ChatReplyPreviewController.startEditDirectMessage(chat.words, edited);
        chat.field.setText("see you at seven");
        ChatReplyPreviewController.setEditInTransit(true);
        assertEquals(View.VISIBLE, chat.plate.getVisibility());
        assertEquals(View.VISIBLE, chat.cancelSending.getVisibility());
        final InputMethodManager input = (InputMethodManager) chat.getSystemService(Context.INPUT_METHOD_SERVICE);
        assertTrue(chat.field.requestFocus());
        input.showSoftInput(chat.field, 0);
        assertTrue(shadowOf(input).isSoftInputVisible());

        MainActivity.selected_messages.add(51L);
        MainActivity.selected_messages.add(52L);
        final FakeMode mode = chat.startSelect();
        assertEquals("the field gave its place", View.GONE, chat.composer.getVisibility());
        assertEquals(View.GONE, chat.line.getVisibility());
        assertEquals("the plate waits with the field", View.GONE, chat.plate.getVisibility());
        assertEquals(View.VISIBLE, chat.bar.root.getVisibility());
        assertEquals("Selected: 2", String.valueOf(chat.bar.count.getText()));
        assertFalse("the keyboard went down with the field", shadowOf(input).isSoftInputVisible());
        assertFalse("and the field let its focus go", chat.field.isFocused());
        for (final int item : new int[]{R.id.action_forward, R.id.action_copy, R.id.action_delete})
        {
            assertFalse("on the bar in the place of the field, not at the top", mode.menu.findItem(item).isVisible());
        }

        // Back ends the selection bar at the top first (AppCompat's), and so the field comes back.
        mode.finish();
        assertEquals(View.VISIBLE, chat.composer.getVisibility());
        assertEquals(View.VISIBLE, chat.line.getVisibility());
        assertEquals(View.GONE, chat.bar.root.getVisibility());
        assertEquals("with its words", "see you at seven", String.valueOf(chat.field.getText()));
        assertEquals("the plate of the edit came back", View.VISIBLE, chat.plate.getVisibility());
        assertEquals("with its Cancel sending", View.VISIBLE, chat.cancelSending.getVisibility());
        assertSame(edited, ChatReplyPreviewController.peekEditDirect());
        assertTrue(ChatReplyPreviewController.isEditInTransit());
        // Nothing asks for it: a phone, in touch mode, gives the field no focus back either (a unit test is not in
        // touch mode, and its window hands the focus to the field again as it shows).
        assertFalse("the keyboard does not come up by itself", shadowOf(input).isSoftInputVisible());
        assertTrue("the selection ended with it", MainActivity.selected_messages.isEmpty());
    }

    @Test
    public void a_reply_begun_waits_with_the_field_and_comes_back_with_its_words()
    {
        final SelectChat chat = open();
        final MessageReplyHelper.ReplyMeta reply = new MessageReplyHelper.ReplyMeta();
        reply.localMessageId = 41L;
        reply.senderPubkeyTail = "0A1B2C3D";
        reply.sortTimestampMs = 1764576000123L;
        reply.senderName = "Amina";
        reply.previewText = "see you at five";
        ChatReplyPreviewController.restoreReply(chat.words, reply);
        chat.field.setText("on my way");
        assertEquals(View.VISIBLE, chat.plate.getVisibility());

        MainActivity.selected_messages.add(41L);
        final FakeMode mode = chat.startSelect();
        assertEquals(View.GONE, chat.plate.getVisibility());
        assertEquals(View.GONE, chat.composer.getVisibility());
        assertEquals("Selected: 1", String.valueOf(chat.bar.count.getText()));

        mode.finish();
        assertEquals(View.VISIBLE, chat.plate.getVisibility());
        assertEquals("no Cancel sending under a reply", View.GONE, chat.cancelSending.getVisibility());
        assertSame(reply, ChatReplyPreviewController.peekPending());
        assertEquals("on my way", String.valueOf(chat.field.getText()));
        assertEquals(View.VISIBLE, chat.composer.getVisibility());
    }

    @Test
    public void a_reply_chosen_under_select_ends_it_and_the_plate_shows_with_the_field()
    {
        final SelectChat chat = open();
        chat.field.setText("a draft");
        MainActivity.selected_messages.add(61L);
        MainActivity.selected_messages.add(62L);
        final FakeMode mode = chat.startSelect();
        assertEquals(View.GONE, chat.composer.getVisibility());

        // As Reply of the bar at the top does, and a swipe to reply under Select.
        ChatReplyPreviewController.startReplyToPlainText(chat.words, "the words answered");
        assertTrue("Select ended", mode.finished);
        assertEquals(View.GONE, chat.bar.root.getVisibility());
        assertEquals(View.VISIBLE, chat.composer.getVisibility());
        assertEquals(View.VISIBLE, chat.plate.getVisibility());
        assertNotNull(ChatReplyPreviewController.peekPending());
        assertEquals("a draft", String.valueOf(chat.field.getText()));
    }

    /** The selection bar at the top tells the chat as it starts, changes and ends; a conference keeps its items. */
    @Test
    public void the_selection_bar_at_the_top_tells_the_chat_and_leaves_it_forward_copy_and_delete()
    {
        final String mode = read(JAVA + "ToolbarActionMode.java");
        assertTrue(bare(body(mode, "public ToolbarActionMode(Context context)"))
                           .contains("this.host=AirSelectBar.hostOf(context);"));
        assertInOrder(bare(body(mode, "public boolean onCreateActionMode(ActionMode mode, Menu menu)")),
                      "inflate(R.menu.toolbar_message_activity,menu);", "if(host!=null){host.selectTakesComposer(true);}",
                      "returntrue;");
        final String prepare = bare(body(mode, "public boolean onPrepareActionMode(ActionMode mode, Menu menu)"));
        // After Forward's own rule, which would show it again.
        assertInOrder(prepare, "forwardVisItem.setVisible(", "if(host!=null){hideItem(menu,R.id.action_forward);"
                                                            + "hideItem(menu,R.id.action_copy);"
                                                            + "hideItem(menu,R.id.action_delete);"
                                                            + "host.selectionChanged();}");
        assertInOrder(bare(body(mode, "public void onDestroyActionMode(ActionMode mode)")),
                      "if(host!=null){host.selectTakesComposer(false);}", "clear_selection();");
        assertFalse(read(JAVA + "ConferenceMessageListActivity.java").contains("AirSelectBar"));
    }

    /** Both chats hand the place of their field to AirFieldHold, and their bar's buttons to the items at the top. */
    @Test
    public void both_chats_give_select_the_place_of_their_field_and_count_on_its_bar_only()
    {
        for (final String[] chat : new String[][]{{"MessageListActivity.java", "true,airPanel==null",
                "selected_messages.size()", "ml_new_message"}, {"GroupMessageListActivity.java",
                "airPanel==null,airPanel==null", "selected_group_messages.size()", "ml_new_group_message"}})
        {
            final String screen = read(JAVA + chat[0]);
            assertTrue(chat[0], screen.contains("extends KqActivity implements AirSelectBar.Host"));
            final String created = bare(screen);
            assertInOrder(created, "airPanel=newAir", "fieldHold=newAirFieldHold(findViewById(R.id.emoji_bar),"
                                                      + "findViewById(R.id.air_compose_hint_row),"
                                                      + "findViewById(R.id.chat_search_steps),"
                                                      + "AirSelectBar.in(findViewById(android.R.id.content),"
                                                      + "this::selectBarActs)," + chat[1] + ",newFieldPlace());",
                          "chatSearch=newChatSearchSession<>(");
            assertTrue(chat[0], bare(body(screen, "public void selectTakesComposer(final boolean takes)"))
                    .contains("fieldHold.select(takes);"));
            assertTrue(chat[0], bare(body(screen, "public void selectionChanged()"))
                    .contains("fieldHold.selectionChanged();"));
            final String place = bare(body(screen, "private final class FieldPlace implements AirFieldHold.Chat"));
            assertTrue(chat[0], place.contains("airPanel.searchHoldsTheField(held);"));
            assertTrue(chat[0], place.contains("publicvoidkeyboardDown(){keyboardDownForSelect();}"));
            assertTrue(chat[0], place.contains("publicintpicked(){return" + chat[2] + ";}"));
            assertTrue(chat[0], place.contains("publicvoidendSelect(){end_selection();}"));
            assertTrue(chat[0], place.contains("publicvoidcloseSearch(){closeSearchForTheField();}"));
            final String down = bare(body(screen, "private void keyboardDownForSelect()"));
            assertTrue(chat[0], down.contains("emojiPopup.dismiss();"));
            assertTrue(chat[0], down.contains("AirChatPanel.hideKeyboardFrom(this," + chat[3] + ");"));
            assertTrue(chat[0], bare(body(screen, "private void selectBarActs(final int itemId)"))
                    .contains("ToolbarActionMode.perform(this,itemId,"));
            assertTrue(chat[0], bare(body(screen, "static void end_selection()")).contains("mode.finish();"));
            // The count is the bar's, in the words of the list's Select: the bar at the top has no number of its own.
            assertFalse(chat[0], screen.contains("amode.setTitle("));
            assertFalse(chat[0], screen.contains("searchTookComposer"));
        }
    }

    // ---- a chat screen for the tests, as the two chats lay out the place of their field ----

    /**
     * A chat screen with the plate of a reply or an edit, the field with its line, the steps of a search and Select's
     * bar, made here (the unit tests have no layouts), its field held by AirFieldHold as the two chats hold theirs.
     */
    public static class SelectChat extends Activity implements AirSelectBar.Host
    {
        Context words;
        LinearLayout plate;
        View cancelSending;
        FrameLayout composer;
        EmojiEditText field;
        View line;
        View steps;
        AirSelectBar bar;
        AirFieldHold hold;
        FakeMode mode;

        @Override
        protected void onCreate(@Nullable final Bundle saved)
        {
            super.onCreate(saved);
            words = withWords(this);
            final LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            plate = new LinearLayout(words);
            plate.setId(R.id.chat_reply_preview_bar);
            plate.setTag(R.id.air_reply_style, Boolean.TRUE);
            final TextView header = new TextView(words);
            header.setId(R.id.chat_reply_header);
            final TextView preview = new TextView(words);
            preview.setId(R.id.chat_reply_preview_text);
            cancelSending = new TextView(words);
            cancelSending.setId(R.id.chat_reply_cancel_sending);
            plate.addView(header);
            plate.addView(preview);
            plate.addView(cancelSending);
            composer = new FrameLayout(this);
            composer.setId(R.id.emoji_bar);
            field = new EmojiEditText(this);
            field.setId(R.id.ml_new_message);
            composer.addView(field);
            line = new View(this);
            line.setId(R.id.air_compose_hint_row);
            steps = new View(this);
            steps.setId(R.id.chat_search_steps);
            steps.setVisibility(View.GONE);
            bar = AirFieldHoldTest.bar(this, picked -> "Selected: " + picked, itemId -> {
            });
            column.addView(plate);
            column.addView(composer);
            column.addView(line);
            column.addView(steps);
            column.addView(bar.root);
            setContentView(column);
            ChatReplyPreviewController.bind(this, field);
            hold = new AirFieldHold(composer, line, steps, bar, true, true, new AirFieldHold.Chat()
            {
                @Override
                public void panelHolds(final boolean held)
                {
                }

                @Override
                public void keyboardDown()
                {
                    AirChatPanel.hideKeyboardFrom(SelectChat.this, field);
                }

                @Override
                public int picked()
                {
                    return MainActivity.selected_messages.size();
                }

                @Override
                public void endSelect()
                {
                    if (mode != null)
                    {
                        mode.finish();
                    }
                }

                @Override
                public void closeSearch()
                {
                    hold.search(false);
                }
            });
        }

        @Override
        public void selectTakesComposer(final boolean takes)
        {
            hold.select(takes);
        }

        @Override
        public void selectionChanged()
        {
            hold.selectionChanged();
        }

        /** Select starts as start_selection starts it: the bar at the top made, then prepared on the selection. */
        FakeMode startSelect()
        {
            mode = new FakeMode(this, new ToolbarActionMode(this));
            assertTrue(mode.callback.onCreateActionMode(mode, mode.menu));
            mode.invalidate();
            return mode;
        }
    }

    /** The selection bar at the top as AppCompat runs its callback, its menu made from the XML file. */
    static final class FakeMode extends ActionMode
    {
        final Context context;
        final ActionMode.Callback callback;
        final Menu menu;
        boolean finished;

        FakeMode(final Context context, final ActionMode.Callback callback)
        {
            this.context = context;
            this.callback = callback;
            this.menu = new PopupMenu(context, new View(context)).getMenu();
        }

        @Override
        public void invalidate()
        {
            callback.onPrepareActionMode(this, menu);
        }

        @Override
        public void finish()
        {
            if (!finished)
            {
                finished = true;
                callback.onDestroyActionMode(this);
            }
        }

        @Override
        public Menu getMenu()
        {
            return menu;
        }

        @Override
        public MenuInflater getMenuInflater()
        {
            return new MenuInflater(context)
            {
                @Override
                public void inflate(final int menuRes, final Menu into)
                {
                    assertEquals(R.menu.toolbar_message_activity, menuRes);
                    items(into);
                }
            };
        }

        /** The items of toolbar_message_activity.xml with their ids, shown as the file says. */
        private static void items(final Menu into)
        {
            final Element root = PresenceInTitleTest.xml("src/main/res/menu/toolbar_message_activity.xml")
                                                    .getDocumentElement();
            final NodeList nodes = root.getChildNodes();
            int order = 0;
            for (int i = 0; i < nodes.getLength(); i++)
            {
                if (nodes.item(i).getNodeType() != Node.ELEMENT_NODE)
                {
                    continue;
                }
                final Element item = (Element) nodes.item(i);
                final String name = item.getAttribute("android:id").replace("@+id/", "");
                final int id;
                try
                {
                    id = R.id.class.getField(name).getInt(null);
                }
                catch (final ReflectiveOperationException e)
                {
                    throw new AssertionError(name, e);
                }
                final MenuItem added = into.add(Menu.NONE, id, order++, name);
                added.setVisible(!"false".equals(item.getAttribute("android:visible")));
            }
        }

        @Override
        public void setTitle(final CharSequence title)
        {
        }

        @Override
        public void setTitle(final int resId)
        {
        }

        @Override
        public void setSubtitle(final CharSequence subtitle)
        {
        }

        @Override
        public void setSubtitle(final int resId)
        {
        }

        @Override
        public void setCustomView(final View view)
        {
        }

        @Override
        public CharSequence getTitle()
        {
            return null;
        }

        @Override
        public CharSequence getSubtitle()
        {
            return null;
        }

        @Override
        public View getCustomView()
        {
            return null;
        }
    }

    /**
     * The app's colours, glyphs and words, which the unit tests do not have: grey, a plain ground and the number of
     * the word, for the plate (its colours and its title).
     */
    static Context withWords(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? Color.GRAY : super.getColor(id, theme);
            }

            @Override
            public ColorStateList getColorStateList(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? ColorStateList.valueOf(Color.GRAY) : super.getColorStateList(id, theme);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? new ColorDrawable(Color.GRAY) : super.getDrawable(id, theme);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return ours(id) ? "#" + Integer.toHexString(id) : super.getText(id);
            }

            @Override
            public String getString(final int id)
            {
                return String.valueOf(getText(id));
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return String.valueOf(getText(id));
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static boolean ours(final int id)
    {
        return (id >>> 24) == 0x7f;
    }
}

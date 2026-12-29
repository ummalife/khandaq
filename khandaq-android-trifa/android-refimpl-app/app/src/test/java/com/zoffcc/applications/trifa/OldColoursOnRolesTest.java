package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, PARITY APP-01, design/DESIGN.md "Themes on the clients", Android): the screens of a profile that
 * still named an old colour, or read a token as its colour resource, take the roles of the palette in force. A token's
 * resource is Air's of the side in every theme (ContextCompat.getColor(context, R.color.kq_ink)); its attribute in a
 * layout (?attr/kqInk) and AirUi.color in code read the palette in force, a person's colours included. The app's
 * resources are not loaded in the unit tests: the layouts and the code are read as written, and the roles a person's
 * colours reach are drawn through a context that holds them (KqPalette.Holder), as a KqActivity does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class OldColoursOnRolesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String ROOT = "../../../";
    /** The ratchet's rule (scripts/check-appearance-literals.py, "token read past the palette in code"). */
    private static final Pattern PAST_PALETTE =
            Pattern.compile("\\b(?:getColor|getColorStateList)\\([^;]*?\\bR\\.color\\.kq_\\w+");
    private static final Pattern OLD_COLOUR = Pattern.compile("@color/(?!kq_)\\w+");
    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
    }

    private static String read(final String name)
    {
        return BubbleTokens.read(name);
    }

    private static String xml(final String name)
    {
        return XML_COMMENT.matcher(read(RES + name)).replaceAll(" ");
    }

    /** The source of a method of the app's code, from its signature to the line that closes it. */
    private static String method(final String file, final String signature)
    {
        final String source = read(JAVA + file);
        final int start = source.indexOf(signature);
        assertTrue(file + ": " + signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(file + ": the end of " + signature, end > start);
        return source.substring(start, end);
    }

    /**
     * Every colour of the tokens asked for in code goes through the palette in force; the one left reads the resource on
     * purpose: the crop's controls take the dark side of switch-on whatever the theme (CropBarInkTest; the light side of
     * live before the redesign v2). A call waiting stands on the call's ground through the palette, as the call does
     * (redesign v2, C07).
     */
    @Test
    public void no_token_is_read_past_the_palette_in_code() throws IOException
    {
        final Map<String, Integer> found = new TreeMap<>();
        for (final String base : new String[]{"src/main/java/com/zoffcc", "src/main/java/org/khandaq"})
        {
            final File folder = new File(base).isDirectory() ? new File(base) : new File("app/" + base);
            if (!folder.isDirectory())
            {
                continue;
            }
            try (Stream<Path> files = Files.walk(folder.toPath()))
            {
                for (final Path path : (Iterable<Path>) files::iterator)
                {
                    final String name = path.getFileName().toString();
                    if (!(name.endsWith(".java") || name.endsWith(".kt")) || name.equals("KqPaletteTokens.java")
                        || name.equals("KqDeriveTokens.java"))
                    {
                        continue;
                    }
                    final Matcher matcher = PAST_PALETTE.matcher(new String(Files.readAllBytes(path),
                                                                            StandardCharsets.UTF_8));
                    int hits = 0;
                    while (matcher.find())
                    {
                        hits++;
                    }
                    if (hits > 0)
                    {
                        found.put(name, hits);
                    }
                }
            }
        }
        final Map<String, Integer> expected = new TreeMap<>();
        expected.put("AirUi.java", 1);
        assertEquals(expected, found);
        assertTrue(method("AirUi.java", "static int cropActiveControls(")
                           .contains("ContextCompat.getColor(context.createConfigurationContext(dark), R.color.kq_switch_on)"));
        assertTrue(read(JAVA + "CallingWaitingActivity.java")
                           .contains("final int ground = AirUi.color(this, R.color.kq_call_ground);"));
    }

    /**
     * The main screen: the system bars over Air, the header over Settings and You, its up arrow. KHANDAQ (redesign v2,
     * C02): the kit's bar on the surface, its way back and its actions in the second ink.
     */
    @Test
    public void the_main_screen_takes_its_bars_and_header_from_the_palette_in_force()
    {
        assertTrue(method("MainActivity.java", "private void applyMainSystemBars(")
                           .contains("final int bars = AirUi.color(this, R.color.kq_surface);"));
        assertTrue(method("MainActivity.java", "private void showTabBar(")
                           .contains("paintSystemBars(surface, shown ? AirUi.color(this, R.color.kq_field_fill) : surface);"));
        assertTrue(method("MainActivity.java", "private void updateMainToolbarForTab(")
                           .contains("final int bar = AirBars.colour(this, AirBars.BAR, R.color.kq_surface);"));
        assertTrue(method("MainActivity.java", "private void apply_main_header_icon_tint(")
                           .contains("AirScreenKit.kitBar(toolbar, getSupportActionBar());"));
        assertTrue(method("AirScreenKit.java", "static void kitBar(")
                           .contains("DrawableCompat.setTint(back, AirBars.colour(context, AirBars.INK_2, "
                                     + "R.color.kq_ink_2));"));
        assertTrue(method("MainActivity.java", "private void tint_main_options_menu_icons(")
                           .contains("final int iconTint = AirBars.colour(this, AirBars.INK_2, R.color.kq_ink_2);"));
    }

    /** The bars of a conversation: reply and edit, the jump to the latest, the recording dot. */
    @Test
    public void the_bars_of_a_conversation_take_the_palette_in_force()
    {
        final String reply = method("ChatReplyPreviewController.java", "private static void applyTheme(");
        assertTrue(reply.contains("final Context themed = bar.getContext();"));
        assertTrue(reply.contains("bar.setBackgroundColor(AirUi.color(themed, R.color.kq_surface));"));
        assertTrue(reply.contains("headerView.setTextColor(AirUi.color(themed, R.color.kq_accent));"));
        assertTrue(reply.contains("previewView.setTextColor(AirUi.color(themed, R.color.kq_ink_2));"));
        final String jump = method("MessageListFragment.java", "void tint_jump_button(");
        assertTrue(jump.contains("AirUi.color(c, new_messages ? R.color.kq_ink : R.color.kq_raised)"));
        assertTrue(jump.contains("AirUi.color(c, new_messages ? R.color.kq_on_ink : R.color.kq_ink_2)"));
        // KHANDAQ (redesign v2): the jump to the end gives the button its quiet look back, not the old literal grey.
        final String toBottom = method("MessageListActivity.java", "public void scroll_to_bottom(");
        assertTrue(toBottom.contains("MainActivity.message_list_fragment.tint_jump_button(false);"));
        assertFalse(read(JAVA + "MessageListActivity.java").contains("message_list_scroll_to_bottom_fab_bg"));
        final String voice = read(JAVA + "ChatVoiceRecordingUiHelper.java");
        assertTrue(voice.contains("AirUi.color(dot.getContext(), R.color.kq_ink_3)"));
        assertTrue(voice.contains("AirUi.color(dot.getContext(), R.color.kq_danger)"));

        // Their layouts as drawn before the code styles them, so a first frame is in the roles too.
        final String bar = xml("layout/chat_reply_preview_bar.xml");
        assertFalse(bar, OLD_COLOUR.matcher(bar).find());
        assertTrue(bar.contains("android:background=\"?attr/kqSurface\""));
        assertTrue(bar.contains("android:textColor=\"?attr/kqAccent\""));
        final String recording = xml("layout/chat_voice_recording_bar.xml");
        assertFalse(recording, OLD_COLOUR.matcher(recording).find());
        assertTrue(recording.contains("android:background=\"?attr/kqSurface\""));
    }

    /**
     * The pinned message's title: a role of the palette in force, not the old brand teal in every theme; the kit's
     * action colour (.km-pin b) on Android since the redesign v2, and on iOS since its group conversation took the kit
     * (#1841, AirPinnedStripView: caption at 500 in the accent).
     */
    @Test
    public void the_pinned_title_is_a_role_of_the_palette()
    {
        final String plate = xml("layout/air_pinned_message_bar.xml");
        assertFalse(plate, OLD_COLOUR.matcher(plate).find());
        final Matcher title = Pattern.compile("android:id=\"@\\+id/air_pinned_title\"[^>]*>", Pattern.DOTALL)
                                     .matcher(plate);
        assertTrue(title.find());
        assertTrue(title.group(), title.group().contains("android:textColor=\"?attr/kqAccent\""));
        assertTrue(read(ROOT + "khandaq-ios/Antidote/AirConversationViews.swift")
                           .contains("private let titleLabel = airLabel(.caption, weight: 500, color: KQColor.accent)"));
    }

    /**
     * The attach sheet of a conversation and of a group, in the roles of the palette; since the redesign v2 the kit's:
     * the surface, the options on a round plate of the tint with the glyph in the action colour.
     */
    @Test
    public void the_attach_sheet_takes_the_palette_in_force()
    {
        for (final String name : new String[]{"layout/bottomsheet_attach.xml", "layout/item_media_grid.xml",
                                              "drawable/bg_attach_sheet.xml", "drawable/bg_attach_chip_circle.xml"})
        {
            final String text = xml(name);
            final Matcher old = OLD_COLOUR.matcher(text);
            assertFalse(name + " names " + (old.find() ? old.group() : ""), OLD_COLOUR.matcher(text).find());
        }
        assertTrue(xml("drawable/bg_attach_sheet.xml").contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertTrue(xml("drawable/bg_attach_chip_circle.xml").contains("<solid android:color=\"?attr/kqSelected\" />"));
        assertTrue(xml("layout/item_media_grid.xml").contains("android:background=\"?attr/kqSunken\""));
        final String sheet = xml("layout/bottomsheet_attach.xml");
        assertTrue(sheet.contains("android:backgroundTint=\"?attr/kqLine\""));
        final Matcher send = Pattern.compile("android:id=\"@\\+id/attach_send_selected\"[^>]*>", Pattern.DOTALL)
                                    .matcher(sheet);
        assertTrue(send.find());
        // Redesign v2 (W2): Send of a choice is the action, in the title row.
        assertTrue(send.group(), send.group().contains("android:backgroundTint=\"?attr/kqAccent\""));
        assertTrue(send.group(), send.group().contains("android:textColor=\"?attr/kqOnAccent\""));
        for (final String activity : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String attach = method(activity, "public void send_attatchment(");
            assertTrue(activity, attach.contains("AttachSheet.styleOptions(this, content, sheet);"));
            assertFalse(activity, attach.contains("sizeDp(26)"));
        }
        final String grid = read(JAVA + "MediaGridAdapter.java");
        assertTrue(grid.contains("final int accent = AirUi.color(h.itemView.getContext(), R.color.kq_accent);"));
        assertFalse(grid.contains("khandaq_teal"));
    }

    /**
     * The screens a person reaches less often: the invite picker of a group, the share screen under its sheet, Network >
     * Log for support, the fix of a legacy name (docs/NAMES.md 3.5). Their layouts name roles only, their code reads the
     * roles in the screen's own context.
     */
    @Test
    public void the_less_seen_screens_of_a_profile_take_the_palette_in_force()
    {
        // The fix of a legacy name is the kit's page since registry C10 (19.12.2026, ProfileKitSheetsTest): no layout.
        for (final String name : new String[]{"layout/friend_select_single_single_list_item_view_custom.xml",
                                              "layout/activity_share.xml", "layout/activity_network_diagnostics.xml"})
        {
            final String text = xml(name);
            final Matcher old = OLD_COLOUR.matcher(text);
            assertFalse(name + " names " + (old.find() ? old.group() : ""), OLD_COLOUR.matcher(text).find());
        }
        final String row = xml("layout/friend_select_single_single_list_item_view_custom.xml");
        assertTrue(row.contains("android:textColor=\"?attr/kqInk\""));
        assertTrue(row.contains("android:textColor=\"?attr/kqInk2\""));
        // Redesign v2 (C06 invite): the hairline between the rows is the list's, in the line of the palette.
        assertTrue(method("FriendSelectSingleActivity.java", "private View page(")
                           .contains("list.setDivider(new ColorDrawable(AirUi.color(this, R.color.kq_line)));"));
        final String adapter = read(JAVA + "FriendSelectSingleAdapter.java");
        assertFalse(adapter, adapter.contains("getResources().getColor("));
        assertTrue(adapter.contains("AirUi.color(context, online ? R.color.kq_live : R.color.kq_ink_2)"));
        assertTrue(method("FriendSelectSingleActivity.java", "protected void onCreate(")
                           .contains("getWindow().setBackgroundDrawable(new ColorDrawable(AirUi.color(this, R.color.kq_bg)));"));
        for (final String name : new String[]{"layout/activity_share.xml", "layout/activity_network_diagnostics.xml"})
        {
            final String text = xml(name);
            assertTrue(name, text.contains("android:background=\"?attr/kqBg\""));
            assertTrue(name, text.contains("android:background=\"?attr/kqSurface\""));
        }
    }

    /**
     * The old conference screen (PARITY APP-01 and APP-03): its header and page on the roles, its log on the ground of a
     * conversation and the wallpaper of every chat (KqWallpaper.under with no chat key, as Saved Messages), the old
     * picture gone; its composer, jump button, scroller, days, rows and drawer in the roles; its info and member
     * screens' bars and pages.
     */
    @Test
    public void the_old_conference_screen_takes_the_palette_in_force_and_the_wallpaper_of_every_chat()
    {
        for (final String name : new String[]{"layout/activity_conference_message_list.xml",
                                              "layout/conference_message_list_layout.xml",
                                              "layout/floating_action_button_conference.xml",
                                              "drawable/bg_chat_input_bar.xml", "drawable/bg_chat_message_field.xml",
                                              "layout/activity_conferenceinfo.xml",
                                              "layout/activity_conference_peer_info.xml",
                                              "layout/message_list_entry_read.xml",
                                              "layout/message_list_entry_read_compact.xml",
                                              "layout/message_list_self_entry_read.xml",
                                              "layout/message_list_self_entry_read_compact.xml",
                                              "layout/chat_bubble_text_with_meta.xml", "layout/message_list_error.xml"})
        {
            final String text = xml(name);
            final Matcher old = OLD_COLOUR.matcher(text);
            assertFalse(name + " names " + (old.find() ? old.group() : ""), OLD_COLOUR.matcher(text).find());
        }
        final String log = xml("layout/conference_message_list_layout.xml");
        assertTrue(log.contains("android:background=\"?attr/kqChatGround\""));
        assertFalse("the old picture", log.contains("chat_wallpaper") || log.contains("chat_background_1"));
        assertFalse(new File(RES + "drawable/chat_background_1.jpg").exists()
                    || new File("app/" + RES + "drawable/chat_background_1.jpg").exists());
        assertFalse(new File(RES + "drawable-nodpi/chat_wallpaper.png").exists()
                    || new File("app/" + RES + "drawable-nodpi/chat_wallpaper.png").exists());
        assertTrue(log.contains("app:bubbleColor=\"?attr/kqInk\""));
        assertTrue(log.contains("app:backgroundTint=\"?attr/kqRaised\""));
        final String screen = xml("layout/activity_conference_message_list.xml");
        assertTrue(screen.contains("android:background=\"?attr/kqSurface\""));
        assertFalse(screen.contains("@android:color/primary_text_light"));
        assertTrue(xml("drawable/bg_chat_input_bar.xml").contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertTrue(xml("drawable/bg_chat_message_field.xml").contains("<solid android:color=\"?attr/kqSunken\" />"));

        final String fragment = read(JAVA + "ConferenceMessageListFragment.java");
        assertTrue(method("ConferenceMessageListFragment.java", "public View onCreateView(")
                           .contains("KqWallpaper.under(view, null);"));
        assertTrue(method("ConferenceMessageListFragment.java", "public void onResume(")
                           .contains("KqWallpaper.under(getView(), null);"));
        assertFalse(fragment.contains("message_list_scroll_to_bottom_fab_bg"));
        assertTrue(method("ConferenceMessageListFragment.java", "void tint_jump_button(")
                           .contains("AirUi.color(c, new_messages ? R.color.kq_ink : R.color.kq_raised)"));
        final String activity = read(JAVA + "ConferenceMessageListActivity.java");
        for (final String old : new String[]{"R.color.icon_colors", "R.color.md_green_700", "R.color.md_red_700",
                                             "message_list_scroll_to_bottom_fab_bg"})
        {
            assertFalse(old, activity.contains(old));
        }
        assertEquals(3, activity.split("AirUi\\.color\\(ConferenceMessageListActivity\\.this, R\\.color\\.kq_ink_2\\)",
                                       -1).length - 1);
        assertTrue(activity.contains("offline ? R.color.kq_danger_fill"));
        for (final String values : new String[]{"values/styles.xml", "values-night/styles.xml"})
        {
            final String styles = xml(values);
            assertTrue(values, styles.contains("<item name=\"material_drawer_background\">?attr/kqSurface</item>"));
            assertTrue(values, styles.contains("<item name=\"material_drawer_primary_text\">?attr/kqInk</item>"));
        }
    }

    /**
     * App-wide: the ground of a dialog and of a popup menu is the raised ground of the palette in force (the desktop's
     * dialog card), a screen that sets no status bar of its own has the surface under it, and the drawer's arrow is in
     * ink. The buttons of a dialog are ink, an action that cannot be taken back danger (decision X-8: the desktop's way
     * on every client), and the app's accent is the palette's (the caret, the selected item, progress).
     */
    @Test
    public void dialogs_popups_and_the_bars_of_the_app_theme_take_the_palette_in_force()
    {
        for (final String name : new String[]{"drawable/bg_dialog_rounded.xml", "drawable/bg_popup_menu.xml"})
        {
            final String text = xml(name);
            assertFalse(name, OLD_COLOUR.matcher(text).find());
            assertTrue(name, text.contains("<solid android:color=\"?attr/kqRaised\" />"));
        }
        final String day = xml("values/styles.xml");
        assertTrue(day.contains("<item name=\"android:windowBackground\">@drawable/bg_dialog_rounded</item>"));
        assertTrue(day.contains("<item name=\"android:popupBackground\">@drawable/bg_popup_menu</item>"));
        for (final String values : new String[]{"values/styles.xml", "values-night/styles.xml"})
        {
            final String styles = xml(values);
            final Matcher app = Pattern.compile("<style name=\"AppTheme\" parent=\"Base.AppTheme\">(.*?)</style>",
                                                Pattern.DOTALL).matcher(styles);
            assertTrue(values, app.find());
            assertTrue(values, app.group(1).contains("<item name=\"android:statusBarColor\">?attr/kqSurface</item>"));
            final Matcher arrow = Pattern.compile("<style name=\"DrawerArrowStyle\"[^>]*>(.*?)</style>", Pattern.DOTALL)
                                         .matcher(styles);
            assertTrue(values, arrow.find());
            assertTrue(values, arrow.group(1).contains("<item name=\"color\">?attr/kqInk</item>"));
            assertTrue(values, app.group(1).contains("<item name=\"colorAccent\">?attr/kqAccent</item>"));
        }
        final Matcher dialog = Pattern.compile("<style name=\"KhandaqAlertDialog\"[^>]*>(.*?)</style>", Pattern.DOTALL)
                                      .matcher(day);
        assertTrue(dialog.find());
        assertTrue(dialog.group(1).contains("<item name=\"colorAccent\">?attr/kqInk</item>"));
        assertFalse(dialog.group(1), OLD_COLOUR.matcher(dialog.group(1)).find());
        // An old conference's leave and delete: the action in danger, the way out in the second ink (AirUi.showDialog).
        for (final String signature : new String[]{"static void show_confirm_conference_leave_dialog(",
                                                   "static void show_confirm_conference_del_dialog("})
        {
            final String body = method("ConferenceListHolder.java", signature);
            assertTrue(signature, body.contains("AirUi.showDialog(view.getContext(), dialog, true);"));
            assertFalse(signature, body.contains("dialog.show();"));
        }
        final String shown = method("AirUi.java", "static void showDialog(");
        assertTrue(shown.contains("color(context, destructive ? R.color.kq_danger : R.color.kq_ink)"));
        assertTrue(shown.contains("negative.setTextColor(color(context, R.color.kq_ink_2));"));
    }

    /**
     * The bubble of the old rows (an old conference, a file's frame) is drawn in the fills of the palette in force, a
     * person's own colours included, not in Air's resource.
     */
    @Test
    public void the_bubbles_of_the_old_rows_take_a_persons_colours()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final int[] palette = KqDerive.customPalette("air", KqDerive.colours(seeds("bubble-own", "#2a6fdb",
                                                                                   "bubble-other", "#f4e1c0")),
                                                     "light", false).palette.colors;
        final Holding holding = new Holding(withTokens(app), palette);
        final GradientDrawable own = ChatBubbleUiHelper.create_outgoing_bubble_drawable(holding);
        final GradientDrawable other = ChatBubbleUiHelper.create_incoming_bubble_drawable(holding);
        assertNotNull(own.getColor());
        assertNotNull(other.getColor());
        assertEquals(palette[KqDerive.index("bubble-own")], own.getColor().getDefaultColor());
        assertEquals(palette[KqDerive.index("bubble-other")], other.getColor().getDefaultColor());
        // Air's resource, which the old reading drew in every theme, is another colour.
        assertTrue(BubbleTokens.color("kq_bubble_own", false) != palette[KqDerive.index("bubble-own")]);
    }

    private static Map<String, String> seeds(final String... pairs)
    {
        final Map<String, String> out = new TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2)
        {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    /** The application with the tokens' colours as its resources (Air's light side) and any dimension of 8 px. */
    @SuppressWarnings("deprecation")
    private static Context withTokens(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                return 8f;
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return 8;
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                final String name = BubbleTokens.colorName(id);
                return name == null ? super.getColor(id, theme) : BubbleTokens.color(name, false);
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

    /** A context that holds a person's colours, as a KqActivity does. */
    private static final class Holding extends ContextWrapper implements KqPalette.Holder
    {
        private final int[] palette;

        Holding(final Context base, final int[] palette)
        {
            super(base);
            this.palette = palette;
        }

        @Nullable
        @Override
        public int[] customPalette()
        {
            return palette;
        }
    }
}

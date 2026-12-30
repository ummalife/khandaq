package com.zoffcc.applications.trifa;

import static com.zoffcc.applications.trifa.AirBarsTest.FOCUSED;
import static com.zoffcc.applications.trifa.AirBarsTest.PRESSED;
import static com.zoffcc.applications.trifa.AirBarsTest.REST;
import static com.zoffcc.applications.trifa.AirBarsTest.backOf;
import static com.zoffcc.applications.trifa.AirBarsTest.barButton;
import static com.zoffcc.applications.trifa.AirBarsTest.bars;
import static com.zoffcc.applications.trifa.AirBarsTest.drawn;
import static com.zoffcc.applications.trifa.AirBarsTest.glyph;
import static com.zoffcc.applications.trifa.AirBarsTest.lay;
import static com.zoffcc.applications.trifa.AirBarsTest.method;
import static com.zoffcc.applications.trifa.AirBarsTest.near;
import static com.zoffcc.applications.trifa.AirBarsTest.pixel;
import static com.zoffcc.applications.trifa.AirBarsTest.read;
import static com.zoffcc.applications.trifa.AirBarsTest.role;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Menu;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.ActionMenuView;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.MenuItemCompat;
import androidx.core.widget.ImageViewCompat;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): a person's bars on
 * the header of a conversation and the head of its choice, the bar of a contact's dossier, the counts under the title
 * of Members, the page of a QR code and the band of no network. On the JVM in behaviour: the header
 * (AirChatPanel.barsOnHeader), the grounds behind a conversation (AirChatPanel.barGrounds), the dot on its photo and
 * the disc of its timer (AirBars.presence, AirBars.disc), the head of a choice (ToolbarActionMode.barsOnHead), who is
 * online in a group's counts (AirGroupPanel.liveHeaderLine), the band of no network (AirNoNetworkBand.barsOnBand,
 * glyphColour, stripWords) and the video glyph of a group's header in each state of its video
 * (HelperGroup.ngc_set_video_call_icon), each as before without bars; in their wiring (the source): the
 * conversations, the dossier, Members, the page of a QR code and the band, which the unit tests cannot make (they
 * have no resources of the app).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBarsChatTest
{
    @Rule
    public final Screens screens = new Screens();

    private static Context withBars()
    {
        return new AirBarsTest.Holding(AirReactionFacesTest.appContext(), bars());
    }

    // ---- the header of a conversation ----

    @Test
    public void the_header_of_a_conversation_is_a_bar_and_without_bars_as_it_was()
    {
        final Context screen = withBars();
        final Toolbar header = new Toolbar(new androidx.appcompat.view.ContextThemeWrapper(screen, 0));
        header.setNavigationIcon(new GradientDrawable());
        header.setOverflowIcon(glyph());
        final View rule = new View(screen);
        final TextView name = new TextView(screen);
        final TextView counts = new TextView(screen);
        final View tap = new View(screen);
        final ImageButton search = new ImageButton(screen);
        final ImageButton video = new ImageButton(screen);
        AirChatPanel.barsOnHeader(screen, header, rule, name, counts, tap, search, video);
        assertEquals(role(AirBars.BAR), ((ColorDrawable) header.getBackground()).getColor());
        assertEquals("the hairline under it", role(AirBars.LINE), ((ColorDrawable) rule.getBackground()).getColor());
        assertEquals(role(AirBars.INK), name.getCurrentTextColor());
        assertEquals("a group's counts", role(AirBars.INK_2), counts.getCurrentTextColor());
        assertTrue("the tap on the name on the plate",
                   near(pixel(tap.getBackground(), PRESSED, 24, 24), role(AirBars.SELECTED)));
        assertTrue(near(pixel(tap.getBackground(), FOCUSED, 1, 24), role(AirBars.FOCUS)));
        assertEquals(Color.WHITE, pixel(tap.getBackground(), REST, 24, 24));
        barButton(search, AirBars.INK_2);
        barButton(video, AirBars.INK_2);
        // The way back and the menu where the chat bar's theme draws them in ink.
        barButton(backOf(header), AirBars.INK);
        assertTrue("the glyph of the menu", near(pixel(header.getOverflowIcon(), REST, 24, 24), role(AirBars.INK)));
        // A person's header has no counts, and a layout without the hairline passes it over.
        AirChatPanel.barsOnHeader(screen, header, null, name, null, tap);

        // Without bars each stays as its layout and the chat's style drew it.
        final Context plain = AirReactionFacesTest.appContext();
        final Toolbar bare = new Toolbar(plain);
        bare.setNavigationIcon(new GradientDrawable());
        bare.setOverflowIcon(glyph());
        final View hairline = new View(plain);
        final TextView title = new TextView(plain);
        final TextView line = new TextView(plain);
        final View person = new View(plain);
        final ImageButton call = new ImageButton(plain);
        final ImageButton back = backOf(bare);
        final Drawable ground = bare.getBackground();
        final Drawable under = hairline.getBackground();
        final Drawable tapped = person.getBackground();
        final Drawable backGround = back.getBackground();
        final ColorStateList backTint = ImageViewCompat.getImageTintList(back);
        final Drawable callGround = call.getBackground();
        final ColorStateList callTint = ImageViewCompat.getImageTintList(call);
        final int ink = title.getCurrentTextColor();
        final int second = line.getCurrentTextColor();
        AirChatPanel.barsOnHeader(plain, bare, hairline, title, line, person, call);
        assertSame(ground, bare.getBackground());
        assertSame(under, hairline.getBackground());
        assertSame(tapped, person.getBackground());
        assertEquals(ink, title.getCurrentTextColor());
        assertEquals(second, line.getCurrentTextColor());
        assertSame(backGround, back.getBackground());
        assertSame(backTint, ImageViewCompat.getImageTintList(back));
        assertSame(callGround, call.getBackground());
        assertSame(callTint, ImageViewCompat.getImageTintList(call));
        assertEquals(Color.BLACK, pixel(bare.getOverflowIcon(), REST, 24, 24));
    }

    @Test
    public void behind_a_conversation_the_bar_runs_under_the_status_bar_and_down_to_the_bottom_of_its_header()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        final View header = new View(activity);
        header.setId(R.id.toolbar);
        layout.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 64));
        layout.addView(new View(activity),
                       new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        activity.setContentView(layout);
        final View content = activity.findViewById(android.R.id.content);
        // Edge to edge the content takes the status bar as its padding (ViewUtil.applyImeBottomInsets).
        content.setPadding(0, 24, 0, 0);
        final int surface = 0xFFFAFAF7;
        AirChatPanel.barGrounds(activity, role(AirBars.BAR), surface);
        final AirBarStrips strips = (AirBarStrips) content.getBackground();
        assertEquals("under the status bar", role(AirBars.BAR), strips.statusBar());
        assertEquals("under the navigation bar and the composer", surface, strips.navigationBar());
        final AirBars.TopBand band = (AirBars.TopBand) layout.getBackground();
        assertEquals(role(AirBars.BAR), band.bar());
        assertEquals(surface, band.below());
        lay(layout);
        assertEquals("the bottom of the header", 64, band.bandBottom());
        // The head of a choice is lower than the header and stands over it; the header hides under it.
        header.setVisibility(View.INVISIBLE);
        final Bitmap picture = drawn(layout);
        assertEquals(role(AirBars.BAR), picture.getPixel(50, 0));
        assertEquals("the strip the head of a choice leaves", role(AirBars.BAR), picture.getPixel(50, 63));
        assertEquals(surface, picture.getPixel(50, 64));

        // A screen without the header of a conversation: the strips alone.
        final Activity other = screens.build(Activity.class).setup().get();
        final LinearLayout bare = new LinearLayout(other);
        other.setContentView(bare);
        AirChatPanel.barGrounds(other, role(AirBars.BAR), surface);
        assertTrue(other.findViewById(android.R.id.content).getBackground() instanceof AirBarStrips);
        assertNull(bare.getBackground());
    }

    // ---- the dot on the photo and the timer ----

    @Test
    public void the_dot_on_the_photo_and_the_disc_of_the_timer_stand_on_the_bar_and_without_bars_as_before()
    {
        final Context screen = AirBarsTest.withBars();
        final AirTileView tile = new AirTileView(screen);
        tile.bind(AirTileView.Kind.PERSON, "Aisle Rahman", 2);
        AirBars.presence(tile, screen, true, false);
        assertTrue(tile.presenceShown());
        assertEquals(role(AirBars.LIVE), tile.presenceDotColour());
        assertEquals("cut into the bar", role(AirBars.BAR), tile.presenceGround());
        AirBars.presence(tile, screen, false, false);
        assertFalse(tile.presenceShown());

        final Context plain = AirBarsTest.tokens();
        final AirTileView before = new AirTileView(plain);
        before.bind(AirTileView.Kind.PERSON, "Aisle Rahman", 2);
        AirBars.presence(before, plain, true, false);
        assertTrue(before.presenceShown());
        assertEquals(BubbleTokens.color("kq_live_dot", false), before.presenceDotColour());
        assertEquals(BubbleTokens.color("kq_surface", false), before.presenceGround());

        final ImageView timer = new ImageView(screen);
        AirBars.disc(timer, screen);
        final GradientDrawable disc = (GradientDrawable) timer.getBackground();
        assertEquals(GradientDrawable.OVAL, disc.getShape());
        assertEquals(role(AirBars.BAR), disc.getColor().getDefaultColor());
        final ImageView kept = new ImageView(plain);
        final Drawable plate = new ColorDrawable(Color.WHITE);
        kept.setBackground(plate);
        AirBars.disc(kept, plain);
        assertSame("the layout's plate without bars", plate, kept.getBackground());
        AirBars.disc(null, screen);
    }

    // ---- the head of a choice ----

    /** A head of a choice as AppCompat makes it (ActionBarContextView): the arrow that ends it, then its items. */
    private static final class Head
    {
        final LinearLayout view;
        final ImageView close;
        final ActionMenuView items;

        Head(final Context context)
        {
            view = new LinearLayout(context);
            view.setBackground(new ColorDrawable(0xFFFAFAF7));
            close = new ImageView(context);
            close.setId(androidx.appcompat.R.id.action_mode_close_button);
            close.setImageDrawable(glyph());
            view.addView(close);
            // The items a level deeper than AppCompat has them: found wherever they stand.
            final FrameLayout holder = new FrameLayout(context);
            items = new ActionMenuView(context);
            items.setOverflowIcon(glyph());
            holder.addView(items);
            view.addView(holder);
        }
    }

    /** The items of a choice, each with a black glyph, in a menu of AppCompat. */
    private static Menu menu(final Context context)
    {
        final Menu menu = new PopupMenu(context, new View(context)).getMenu();
        for (final String item : new String[]{"Reply", "Edit", "React"})
        {
            menu.add(item).setIcon(glyph());
        }
        return menu;
    }

    @Test
    public void the_head_of_a_choice_is_the_bar_its_glyphs_in_its_ink_and_without_bars_as_before()
    {
        final Context screen = withBars();
        final Head head = new Head(screen);
        final Menu menu = menu(screen);
        ToolbarActionMode.barsOnHead(screen, head.view, menu);
        assertEquals(role(AirBars.BAR), ((ColorDrawable) head.view.getBackground()).getColor());
        barButton(head.close, AirBars.INK);
        for (int i = 0; i < menu.size(); i++)
        {
            assertEquals(role(AirBars.INK), MenuItemCompat.getIconTintList(menu.getItem(i)).getDefaultColor());
            assertTrue(near(pixel(menu.getItem(i).getIcon(), REST, 24, 24), role(AirBars.INK)));
        }
        assertTrue("the glyph of their menu", near(pixel(head.items.getOverflowIcon(), REST, 24, 24),
                                                   role(AirBars.INK)));
        // Its first preparing comes before AppCompat makes the head: the items alone.
        final Menu first = menu(screen);
        ToolbarActionMode.barsOnHead(screen, null, first);
        assertEquals(role(AirBars.INK), MenuItemCompat.getIconTintList(first.getItem(0)).getDefaultColor());

        // Without bars nothing changes.
        final Context plain = AirReactionFacesTest.appContext();
        final Head bare = new Head(plain);
        final Drawable ground = bare.view.getBackground();
        final Drawable plate = bare.close.getBackground();
        final ColorStateList tint = ImageViewCompat.getImageTintList(bare.close);
        final Menu kept = menu(plain);
        ToolbarActionMode.barsOnHead(plain, bare.view, kept);
        assertSame(ground, bare.view.getBackground());
        assertSame(plate, bare.close.getBackground());
        assertSame(tint, ImageViewCompat.getImageTintList(bare.close));
        assertNull(MenuItemCompat.getIconTintList(kept.getItem(0)));
        assertEquals(Color.BLACK, pixel(kept.getItem(0).getIcon(), REST, 24, 24));
        assertEquals(Color.BLACK, pixel(bare.items.getOverflowIcon(), REST, 24, 24));
    }

    // ---- who is online in a group's counts ----

    @Test
    public void who_is_online_in_the_counts_takes_the_colour_given()
    {
        final Context context = counted();
        final int live = role(AirBars.LIVE);
        final CharSequence line = AirGroupPanel.liveHeaderLine(context, group(AirModel.NetworkState.DIRECT), live);
        assertEquals("4 members, 2 online", line.toString());
        assertTrue(line instanceof Spanned);
        final Spanned spanned = (Spanned) line;
        final ForegroundColorSpan[] spans = spanned.getSpans(0, spanned.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals(live, spans[0].getForegroundColor());
        assertEquals("2 online", spanned.subSequence(spanned.getSpanStart(spans[0]), spanned.getSpanEnd(spans[0]))
                                        .toString());
        // Our node not online: the words alone, as before.
        assertFalse(AirGroupPanel.liveHeaderLine(context, group(AirModel.NetworkState.OFFLINE), live)
                            instanceof Spanned);
    }

    /**
     * The app's words (GroupRelayedHistoryTest.AppStrings) with the count of members in English, which they hold no
     * plurals for.
     */
    private static Context counted()
    {
        final Context words = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        final Resources strings = words.getResources();
        final Resources counts = new Resources(strings.getAssets(), strings.getDisplayMetrics(),
                                               strings.getConfiguration())
        {
            @NonNull
            @Override
            public String getString(final int id)
            {
                return strings.getString(id);
            }

            @NonNull
            @Override
            public String getString(final int id, final Object... arguments)
            {
                return strings.getString(id, arguments);
            }

            @NonNull
            @Override
            public String getQuantityString(final int id, final int quantity, final Object... arguments)
            {
                return quantity + (quantity == 1 ? " member" : " members");
            }
        };
        return new ContextWrapper(words)
        {
            @Override
            public Resources getResources()
            {
                return counts;
            }
        };
    }

    /**
     * A group of four, two of the others online, connected, as AirGroupPanel.read gives it
     * (AirOwnNodeGroupDossierTest).
     */
    private static AirGroupPanel.Snapshot group(final AirModel.NetworkState own)
    {
        final List<AirGroupModel.Member> live = new ArrayList<>();
        live.add(member("02", "Ann", true));
        live.add(member("03", "Bob", true));
        live.add(member("04", "Cy", false));
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.PRIVACY_PRIVATE, own != AirModel.NetworkState.OFFLINE, 1_800_000_000_000L,
                member("01", "Me", true), live, Collections.<AirGroupModel.Member>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), 4L);
        return new AirGroupPanel.Snapshot("0123456789ABCDEF", "Neighbours", counts, AirGroupModel.ComposeRight.WRITE,
                                          own, true);
    }

    private static AirGroupModel.Member member(final String key, final String name, final boolean online)
    {
        return new AirGroupModel.Member(String.join("", Collections.nCopies(32, key)), name, AirGroupModel.ROLE_USER,
                                        online, 0L, "01".equals(key));
    }

    // ---- the band of no network ----

    @Test
    public void the_band_of_no_network_is_a_bar_with_its_check_in_the_live_colour_and_without_bars_as_it_was()
    {
        final Context screen = withBars();
        final View band = new View(screen);
        final Paint rule = new Paint();
        final TextView title = new TextView(screen);
        final TextView note = new TextView(screen);
        AirNoNetworkBand.barsOnBand(screen, band, rule, title, note);
        assertEquals(role(AirBars.BAR), ((ColorDrawable) band.getBackground()).getColor());
        assertEquals("the hairline under it", role(AirBars.LINE), rule.getColor());
        assertEquals("what the messages do", role(AirBars.INK_2), title.getCurrentTextColor());
        assertEquals(role(AirBars.INK_2), note.getCurrentTextColor());
        assertEquals("the title strong", role(AirBars.INK), titleInk(screen));
        assertEquals(role(AirBars.INK_2), AirNoNetworkBand.glyphColour(screen, NoNetworkNotice.Phase.NO_NETWORK));
        assertEquals(role(AirBars.INK_2), AirNoNetworkBand.glyphColour(screen, NoNetworkNotice.Phase.CONNECTING));
        assertEquals("the check of Back online", role(AirBars.LIVE),
                     AirNoNetworkBand.glyphColour(screen, NoNetworkNotice.Phase.BACK_ONLINE));

        // Without bars each stays as the layout and the tokens drew it.
        final Context plain = AirReactionFacesTest.appContext();
        final View bare = new View(plain);
        final Drawable sunken = new ColorDrawable(BubbleTokens.color("kq_sunken", false));
        bare.setBackground(sunken);
        final Paint line = new Paint();
        line.setColor(BubbleTokens.color("kq_line", false));
        final TextView words = new TextView(plain);
        words.setTextColor(BubbleTokens.color("kq_ink_2", false));
        AirNoNetworkBand.barsOnBand(plain, bare, line, words, null);
        assertSame(sunken, bare.getBackground());
        assertEquals(BubbleTokens.color("kq_line", false), line.getColor());
        assertEquals(BubbleTokens.color("kq_ink_2", false), words.getCurrentTextColor());
        assertEquals(BubbleTokens.color("kq_ink", false), titleInk(plain));
        assertEquals(BubbleTokens.color("kq_ink_2", false),
                     AirNoNetworkBand.glyphColour(plain, NoNetworkNotice.Phase.NO_NETWORK));
        assertEquals(BubbleTokens.color("kq_live", false),
                     AirNoNetworkBand.glyphColour(plain, NoNetworkNotice.Phase.BACK_ONLINE));
    }

    /** The colour of the title in the words of the band with no network (AirNoNetworkBand.stripWords). */
    private static int titleInk(final Context context)
    {
        final Spanned words = (Spanned) AirNoNetworkBand.stripWords(context, R.string.air_network_title_offline,
                                                                    R.string.air_no_network_note);
        final ForegroundColorSpan[] inks = words.getSpans(0, 1, ForegroundColorSpan.class);
        assertEquals(1, inks.length);
        return inks[0].getForegroundColor();
    }

    // ---- the video glyph of a group's header ----

    @Test
    public void on_the_bars_the_video_glyph_of_a_group_at_rest_keeps_the_second_ink_of_the_bar()
    {
        final Context screen = withIconTint(withBars());
        final ImageButton video = videoAfter(screen, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_INACTIVE);
        barButton(video, AirBars.INK_2);
        assertEquals(screen.getString(R.string.group_live_video_toggle), video.getContentDescription());
    }

    @Test
    public void on_the_bars_the_video_glyph_of_a_group_while_our_video_goes_takes_the_live_colour_of_the_bar()
    {
        final Context screen = withIconTint(withBars());
        final ImageButton video = videoAfter(screen, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_ACTIVE);
        barButton(video, AirBars.LIVE);
        assertEquals(screen.getString(R.string.group_live_video_toggle_active), video.getContentDescription());
    }

    /** A bar has no role of its own for a video that comes in (the theme's transit): the glyph takes its ink. */
    @Test
    public void on_the_bars_the_video_glyph_of_a_group_while_a_members_video_comes_in_takes_the_ink_of_the_bar()
    {
        final Context screen = withIconTint(withBars());
        final ImageButton video = videoAfter(screen, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_INCOMING);
        barButton(video, AirBars.INK);
        assertEquals(screen.getString(R.string.group_live_video_toggle_incoming), video.getContentDescription());
    }

    @Test
    public void without_bars_the_video_glyph_of_a_group_takes_the_colours_of_the_theme_in_each_state_as_before()
    {
        final Context plain = withIconTint(AirReactionFacesTest.appContext());
        final ColorStateList bare = ComposerLookTest.colours("color/air_icon_button_tint.xml", false);
        final ImageButton rest = videoAfter(plain, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_INACTIVE);
        assertEquals(bare.getColorForState(REST, 0), tint(rest, REST));
        assertEquals(bare.getColorForState(PRESSED, 0), tint(rest, PRESSED));
        assertEquals(plain.getString(R.string.group_live_video_toggle), rest.getContentDescription());
        final ImageButton ours = videoAfter(plain, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_ACTIVE);
        assertEquals(BubbleTokens.color("kq_live", false), tint(ours, REST));
        assertEquals(BubbleTokens.color("kq_live", false), tint(ours, PRESSED));
        assertEquals(plain.getString(R.string.group_live_video_toggle_active), ours.getContentDescription());
        final ImageButton theirs = videoAfter(plain, GroupMessageListActivity.NGC_VIDEO_ICON_STATE_INCOMING);
        assertEquals(BubbleTokens.color("kq_transit", false), tint(theirs, REST));
        assertEquals(BubbleTokens.color("kq_transit", false), tint(theirs, PRESSED));
        assertEquals(plain.getString(R.string.group_live_video_toggle_incoming), theirs.getContentDescription());
    }

    /**
     * The video glyph of a group's header in {@code screen} once HelperGroup.ngc_set_video_call_icon(state) has run on
     * the main looper, drawn first as AirChatPanel.barsOnHeader draws it (on a person's bars a button of the bar in
     * bar-ink-2, nothing without them). GroupMessageListActivity.ml_video_icon and MainActivity.main_handler_s are set
     * for it and given back after.
     */
    private static ImageButton videoAfter(final Context screen, final int state)
    {
        final ImageButton video = new ImageButton(screen);
        AirBars.iconButton(video, screen, AirBars.INK_2);
        final ImageButton iconBefore = GroupMessageListActivity.ml_video_icon;
        final Handler handlerBefore = MainActivity.main_handler_s;
        try
        {
            GroupMessageListActivity.ml_video_icon = video;
            MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
            HelperGroup.ngc_set_video_call_icon(state);
            shadowOf(Looper.getMainLooper()).idle();
        }
        finally
        {
            GroupMessageListActivity.ml_video_icon = iconBefore;
            MainActivity.main_handler_s = handlerBefore;
        }
        return video;
    }

    /** The colour of a glyph's tint in a state. */
    private static int tint(final ImageView glyph, final int[] state)
    {
        return ImageViewCompat.getImageTintList(glyph).getColorForState(state, 0);
    }

    /**
     * {@code base} with the theme's tint of a bare icon button, air_icon_button_tint, as its file writes it
     * (ComposerLookTest.colours; a unit test has no resources of the app). ResourcesCompat leaves a colour of one
     * value to the platform, so the stand-in says the tint is one and gives its list where the platform reads it.
     */
    private static Context withIconTint(final Context base)
    {
        final Resources real = base.getResources();
        final ColorStateList tint = ComposerLookTest.colours("color/air_icon_button_tint.xml", false);
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public void getValue(final int id, final TypedValue outValue, final boolean resolveRefs)
            {
                if (id != R.color.air_icon_button_tint)
                {
                    real.getValue(id, outValue, resolveRefs);
                    return;
                }
                outValue.type = TypedValue.TYPE_INT_COLOR_ARGB8;
                outValue.data = tint.getDefaultColor();
            }

            @NonNull
            @Override
            public ColorStateList getColorStateList(final int id, @Nullable final Theme theme)
            {
                return id == R.color.air_icon_button_tint ? tint : real.getColorStateList(id, theme);
            }

            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return real.getColor(id, theme);
            }

            @NonNull
            @Override
            public String getString(final int id)
            {
                return real.getString(id);
            }

            @NonNull
            @Override
            public CharSequence getText(final int id)
            {
                return real.getText(id);
            }

            @Override
            public float getDimension(final int id)
            {
                return real.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return real.getDimensionPixelSize(id);
            }

            @Override
            public int getInteger(final int id)
            {
                return real.getInteger(id);
            }

            @Override
            public float getFloat(final int id)
            {
                return real.getFloat(id);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return real.getDrawable(id, theme);
            }

            @NonNull
            @Override
            public Configuration getConfiguration()
            {
                return real.getConfiguration();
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

    // ---- the wiring ----

    @Test
    public void the_conversations_draw_their_header_its_grounds_and_the_status_bar_on_the_bars()
    {
        final String panel = read("AirChatPanel.java");
        final String window = method(panel, "static void styleWindow(");
        assertTrue(window.contains("final int[] custom = KqPalette.barsOf(activity);"));
        assertTrue(window.contains("window.setStatusBarColor(bar);"));
        assertTrue(window.contains("bars.setAppearanceLightStatusBars(AirBars.light(bar));"));
        assertTrue(window.contains("barGrounds(activity, bar, surface);"));
        assertTrue("the navigation bar stays on the surface", window.contains("window.setNavigationBarColor(surface);")
                                                              && !window.contains("setNavigationBarColor(bar)"));
        final String grounds = method(panel, "static void barGrounds(");
        assertTrue(grounds.contains("content.setBackground(new AirBarStrips(content, bar, surface));"));
        assertTrue(grounds.contains("screen.setBackground(new AirBars.TopBand(header, screen, bar, surface));"));
        final String header = method(panel, "    void styleHeader()");
        assertTrue(header.contains("barsOnHeader(activity, toolbar, activity.findViewById(R.id.air_chat_rule), name, "
                                   + "null, profileTap, phone,\n                     video);"));
        assertTrue(header.contains("AirBars.disc(autoDeleteMark, activity);"));
        final String on = method(panel, "static void barsOnHeader(");
        assertTrue(on.contains("AirScreenKit.barsOnButtons(toolbar, AirBars.INK);"));
        final String bind = method(panel, "private void bindHeader(");
        assertTrue(bind.contains("autoDeleteMark.setImageTintList(ColorStateList.valueOf(AirBars.colour(activity, "
                                 + "AirBars.INK_2,\n"));
        // The start of both conversations, and the group's call screen as it goes, style the window so.
        assertTrue(method(panel, "    void start()").contains("styleWindow(activity, root);\n        styleHeader();"));
        final String group = read("AirGroupPanel.java");
        assertTrue(method(group, "    void start()").contains("AirChatPanel.styleWindow(activity, root);\n"
                                                              + "        styleHeader();"));
        assertTrue(method(group, "    void styleHeader()")
                           .contains("AirChatPanel.barsOnHeader(activity, toolbar, activity.findViewById("
                                     + "R.id.air_group_rule), name, counts, infoTap,\n"
                                     + "                                  activity.findViewById(R.id.ml_search_icon), "
                                     + "activity.findViewById(R.id.ml_video_icon));"));
        assertTrue(group.contains("liveCounts(s.reach.header(), membersText(activity, s.reach), header,\n"
                                  + "                                                               "
                                  + "AirBars.colour(activity, AirBars.LIVE, R.color.kq_live))"));
    }

    @Test
    public void the_head_of_a_choice_takes_the_bars_once_appcompat_made_it_in_both_conversations()
    {
        final String mode = read("ToolbarActionMode.java");
        final String prepare = method(mode, "public boolean onPrepareActionMode(");
        assertTrue("not in a conference", prepare.contains(
                "final Activity activity = (host == null) ? null : AirSheet.activityOf(context);"));
        assertTrue(prepare.contains("barsOnHead(activity, activity.findViewById(androidx.appcompat.R.id.action_mode_bar"
                                    + "), menu);"));
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String source = read(chat);
            final int start = source.indexOf("startSupportActionMode(new ToolbarActionMode(context));");
            assertTrue(chat, start > 0);
            final int again = source.indexOf("amode.invalidate();", start);
            assertTrue(chat + ": prepared again once the head stands", again > start);
            assertTrue(chat, again < source.indexOf("\n    }\n", start));
        }
    }

    @Test
    public void the_dossier_members_and_the_page_of_a_qr_code_draw_their_bar_on_the_bars()
    {
        final String dossier = read("AirDossier.java");
        assertTrue(dossier.contains("AirBars.ground(root.findViewById(R.id.air_dossier_bar), activity, AirBars.BAR);"));
        assertTrue(dossier.contains("AirBars.text(root.findViewById(R.id.air_dossier_title), activity, AirBars.INK);"));
        for (final String button : new String[]{"back", "rename"})
        {
            assertTrue(button, dossier.contains("AirBars.iconButton(root.findViewById(R.id.air_dossier_" + button
                                                + "), activity, AirBars.INK_2);"));
        }
        assertTrue(method(read("AirGroupDossierActivity.java"), "private void showMembersScreen(")
                           .contains("AirGroupPanel.liveHeaderLine(this, s.group,\n"
                                     + "                                                               "
                                     + "AirBars.colour(this, AirBars.LIVE, R.color.kq_live));"));
        final String qr = read("AirQrFullScreen.java");
        final String bar = method(qr, "private static View bar(");
        assertTrue(bar.contains("AirBars.ground(bar, activity, AirBars.BAR);"));
        assertTrue(bar.contains("AirBars.iconButton(back, activity, AirBars.INK);"));
        assertTrue(bar.contains("AirBars.text(title, activity, AirBars.INK);"));
        assertTrue(method(qr, "private static Dialog show(")
                           .contains("root.setBackground(new AirBarStrips(root, custom[KqDerive.barIndex("
                                     + "AirBars.BAR)],"));
        final String styled = method(qr, "private static void styleBars(");
        assertTrue(styled.contains("window.setStatusBarColor(bar);"));
        assertTrue(styled.contains("bars.setAppearanceLightStatusBars(AirBars.light(bar));"));
        assertTrue("its navigation bar on the surface of the foot", styled.contains(
                "window.setNavigationBarColor(ground);") && !styled.contains("setNavigationBarColor(bar)"));
    }

    @Test
    public void the_band_of_no_network_takes_the_bars_as_it_is_made_and_in_each_phase()
    {
        final String band = read("AirNoNetworkBand.java");
        assertTrue(method(band, "protected void onFinishInflate(")
                           .contains("barsOnBand(getContext(), this, rule, title, note);"));
        assertTrue(method(band, "private void bind(")
                           .contains("ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(glyphColour("
                                     + "getContext(), next)));"));
        assertTrue(method(band, "static CharSequence stripWords(")
                           .contains("new ForegroundColorSpan(AirBars.colour(context, AirBars.INK, R.color.kq_ink))"));
    }
}

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import org.json.JSONException;
import org.json.JSONObject;
import org.khandaq.messenger.R;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): the screen of a person's colours, pushed from
 * Appearance. Top to bottom: the preview (the header of a conversation, the conversation of the text settings,
 * AirTextPreview, and its row in the chat list, in the palette the colours being chosen make as this device draws it,
 * on the side being edited) with the warnings of both sides under it in words, each with Fix and Keep; Light and
 * Dark, the side edited; Accent, Your messages, Their messages and Chat background, then Menu and headers and Screen
 * background (task 56, level 5), each "Theme's", its swatches and "Other colour"; Reset colours; and from the first
 * change on the bar of Cancel and Apply. Nothing is written until Apply (AirColours); Back, and the
 * app going to the background, write nothing. Where the device does not draw a person's screens (Android 8 to 10),
 * Screen background says so under its name, before its colours.
 * <p>
 * KHANDAQ (accessibility A-20, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a choice
 * draws the whole column again; the focus stays on the control chosen (AirFocusKeep). Cancel and Apply go with the
 * bar: the focus comes to the control last chosen, after Apply in the screen made again. A warning's Fix and Keep go
 * with the warning: the focus comes to the warning now in its place, else to the side edited.
 */
public final class AirColoursActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.AirColours";
    private static final String STATE_LIGHT = "kq_colours_light";
    private static final String STATE_DARK = "kq_colours_dark";
    private static final String STATE_SIDE = "kq_colours_dark_edited";
    /** The chroma of "Other colour" goes from none to 0.37, past the most sRGB holds at any hue (thousandths). */
    static final int CHROMA_MAX = 370;
    /** The keys of the screen's controls (AirFocusKeep); a chip's is chipKey. */
    private static final String KEY_SIDE = "colours:side";
    private static final String KEY_RESET = "colours:reset";
    private static final String KEY_APPLY = "colours:apply";
    private static final String KEY_WARNING = "colours:warning";
    /** The row of the preview opens nothing and has no menu. */
    private static final AirAdapter.Listener NO_ROW_ACTIONS = new AirAdapter.Listener()
    {
        @Override
        public void onOpen(final AirModel.Entry entry)
        {
        }

        @Override
        public boolean onMenu(final View anchor, final AirModel.Entry entry)
        {
            return false;
        }

        @Override
        public void onOpenMessage(final AirModel.MessageHit hit)
        {
        }

        @Override
        public void onAccept(final View control, final AirModel.Request request)
        {
        }

        @Override
        public void onDecline(final View control, final AirModel.Request request)
        {
        }
    };

    private AirColours model;
    /** The fixes are worked out here, one change at a time, apart from the screen. */
    private final ExecutorService fixes = Executors.newSingleThreadExecutor();
    /** KHANDAQ (APP-15): the table of the preview's palette, one for the screen, a new palette written in it. */
    private final KqCustomColours.Preview previewTable = new KqCustomColours.Preview();
    @Nullable
    private LinearLayout warnings;
    private LinearLayout bar;
    private TextView applyButton;
    private TextView waits;
    /** KHANDAQ (accessibility A-20): the key of the control last chosen, where the focus goes as the bar goes. */
    @Nullable
    private String lastChosen;
    /**
     * KHANDAQ (APP-15 level 5g): where the focus goes as the fixes come after a Fix or a Keep made while they were
     * worked out (focusAt), as on the screen of an import: a keyboard's then waited on a Keep or the side, the warning
     * in that place having no Fix yet, and TalkBack's on its words; null for none. It goes there only while the focus
     * still stands where it was given (AirFocusKeep.afterWait).
     */
    @Nullable
    private String[] focusWaits;

    @Override
    protected int screenTitle()
    {
        return R.string.air_colours_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        model = AirColours.open(KqPalette.isNight(getResources().getConfiguration()));
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_LIGHT))
        {
            model.restore(seeds(savedInstanceState.getString(STATE_LIGHT)),
                          seeds(savedInstanceState.getString(STATE_DARK)),
                          savedInstanceState.getBoolean(STATE_SIDE, model.editingDark()));
        }
        buildBar();
        // KHANDAQ (accessibility A-20): made again by Apply, the screen gives the focus to the control last chosen.
        build(AirFocusKeep.takeKept());
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_LIGHT, new JSONObject(model.light()).toString());
        outState.putString(STATE_DARK, new JSONObject(model.dark()).toString());
        outState.putBoolean(STATE_SIDE, model.editingDark());
    }

    @NonNull
    private static Map<String, String> seeds(@Nullable final String json)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        if (json == null)
        {
            return out;
        }
        try
        {
            final JSONObject object = new JSONObject(json);
            final Iterator<String> keys = object.keys();
            while (keys.hasNext())
            {
                final String key = keys.next();
                out.put(key, object.optString(key));
            }
        }
        catch (JSONException e)
        {
            Log.i(TAG, "seeds:EE:" + e.getMessage());
        }
        return out;
    }

    /** The app going to the background is Cancel: the changes go, the screen stays. */
    @Override
    protected void onStop()
    {
        if (!isChangingConfigurations() && model.changed())
        {
            model.cancel();
            build();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy()
    {
        fixes.shutdownNow();
        super.onDestroy();
    }

    // ---- the screen ----

    /**
     * The whole column drawn again in the colours now chosen, where it was scrolled. KHANDAQ (accessibility A-20): the
     * focus stays on the control that holds it, or comes to the first of the controls with {@code otherwise} it can.
     */
    private void build(@Nullable final String... otherwise)
    {
        buildAt(AirFocusKeep.keys(AirFocusKeep.keyNow(findViewById(R.id.air_screen_root)), otherwise));
    }

    /**
     * The same, the focus given to the first of the controls with {@code focus} that can hold it. KHANDAQ (APP-15
     * level 6; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the column is drawn anew and laid in
     * place (AirFocusKeep.redraw), as Chat wallpaper draws its own, so a control that reads and looks as before stays
     * as it is drawn, and with it the focus on it: TalkBack, whose focus does not move, says nothing again. The focus
     * is given only where it does not stand on the control it is given to (restoreInPlace).
     */
    private void buildAt(@Nullable final String... focus)
    {
        final View screen = findViewById(R.id.air_screen_root);
        final ScrollView scroll = findViewById(R.id.air_screen_scroll);
        final int scrolled = scroll != null ? scroll.getScrollY() : 0;
        final LinearLayout drawn = new LinearLayout(this);
        drawn.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        warnings = box;
        AirScreenKit.addSection(drawn, null, null, preview(), box);
        final CharSequence[] sides = {getString(R.string.air_theme_light), getString(R.string.air_theme_dark)};
        AirScreenKit.addSection(drawn, null, null, AirScreenKit.segment(
                this, getString(R.string.air_colours_title), sides, model.editingDark() ? 1 : 0,
                index -> changed(AirFocusKeep.key(KEY_SIDE, index), () -> model.editDark(index == 1)), KEY_SIDE));
        for (final String seed : AirColours.SEEDS)
        {
            AirScreenKit.addSection(drawn, getString(AirColours.groupName(seed)), null, groupNote(seed), group(seed));
        }
        final TextView reset = AirScreenKit.button(this, getString(R.string.air_colours_reset), false);
        reset.setEnabled(model.anyColour());
        // Reset is disabled once it is done: a keyboard's focus goes on to Apply.
        reset.setOnClickListener(v -> changed(KEY_RESET, model::reset, KEY_APPLY));
        AirFocusKeep.mark(reset, KEY_RESET);
        AirScreenKit.addSection(drawn, null, null, AirScreenKit.leading(reset));
        showWarnings();
        AirFocusKeep.redraw(column, drawn);
        // The warnings drawn again from now on go into the box shown: the one drawn now, or the one it stood for.
        warnings = AirFocusKeep.standing(box);
        if (scroll != null)
        {
            scroll.post(() -> scroll.scrollTo(0, scrolled));
        }
        AirFocusKeep.restoreInPlace(screen, focus);
        askFixes();
    }

    /**
     * A choice made by the control with {@code key}: the model changes, the screen is drawn again in it. KHANDAQ
     * (accessibility A-20): the focus stays on that control (a sheet it opened held the focus meanwhile), else comes to
     * the first of the controls with {@code otherwise} that can hold it.
     */
    private void changed(@NonNull final String key, @NonNull final Runnable choice, @NonNull final String... otherwise)
    {
        lastChosen = key;
        choice.run();
        build(AirFocusKeep.keys(key, otherwise));
    }

    /**
     * The preview (design/DESIGN.md "Colours of the whole app", task 56 level 5): one card made in the base's overlay
     * on the side edited, in the palette and the bars of the colours chosen as this device draws them
     * (AirColours.shownPalette, shownBars), the person's colours over the roles drawn in code and, on Android 11 and
     * later, over every role (the screen's table of the palette shown, APP-15). Top to bottom: the header of a
     * conversation on the bars, the conversation of the text settings on its ground, and its row in the chat list on
     * the screens, so that every group shows what it changes. TalkBack hears the card as one element, "Preview".
     */
    @NonNull
    private View preview()
    {
        final Resources res = getResources();
        final int[] palette = model.shownPalette();
        final Context themed = new KqPalette.Themed(this, KqPalette.overlay(model.base, model.editedVariant()),
                                                    model.editingDark(), palette)
                .bars(model.shownBars()).lay(previewTable).everyRole();
        final PreviewCard card = new PreviewCard(themed);
        card.setOrientation(LinearLayout.VERTICAL);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(res.getDimension(R.dimen.kq_radius_card));
        fill.setColor(palette[KqDerive.index("chat-ground")]);
        card.setBackground(fill);
        card.setClipToOutline(true);
        card.addView(previewHeader(themed), AirScreenKit.matchWidth());
        final FrameLayout ground = new FrameLayout(themed);
        final int edge = res.getDimensionPixelSize(R.dimen.kq_space_8);
        ground.setPadding(0, edge, 0, edge);
        ground.addView(new AirTextPreview(themed), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(ground, AirScreenKit.matchWidth());
        card.addView(previewRow(themed, card), AirScreenKit.matchWidth());
        oneElement(card, getString(R.string.air_settings_text_preview));
        return card;
    }

    /**
     * KHANDAQ (APP-15 level 6): the card of the preview, of a class of its own, which the drawing in place of the
     * column never keeps (AirFocusKeep.same takes no view of it for plain): it is drawn anew at every choice, in the
     * colours now chosen, as it holds views whose look the drawing in place does not compare (the conversation, the
     * row of the chat list). No control in it holds a focus: TalkBack hears it as one element.
     */
    static final class PreviewCard extends LinearLayout
    {
        PreviewCard(@NonNull final Context context)
        {
            super(context);
        }
    }

    /**
     * The header of the preview's conversation, as the header of a conversation stands (activity_message_list): the
     * way back, the tile of the preview's person with the dot of online, the name and "online", the call and the
     * menu, and the hairline under it; in the colours of {@link #paintHeader}. The preview of an import has it too.
     */
    @NonNull
    static View previewHeader(@NonNull final Context themed)
    {
        final Resources res = themed.getResources();
        final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
        final LinearLayout header = new LinearLayout(themed);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_bar_android));
        final ImageView back = headerGlyph(themed, R.drawable.kq_ic_arrow_left);
        header.addView(back, new LinearLayout.LayoutParams(target, target));
        final AirTileView tile = new AirTileView(themed);
        tile.bind(AirTileView.Kind.PERSON, AirTextPreview.QUOTED, AirModel.Tone.index(AirTextPreview.PERSON));
        final int side = res.getDimensionPixelSize(R.dimen.air_header_tile);
        header.addView(tile, new LinearLayout.LayoutParams(side, side));
        final LinearLayout lines = new LinearLayout(themed);
        lines.setOrientation(LinearLayout.VERTICAL);
        final TextView name = AirScreenKit.text(themed, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setText(AirTextPreview.QUOTED);
        lines.addView(name, AirScreenKit.matchWidth());
        final TextView online = AirScreenKit.text(themed, R.style.TextAppearance_KQ_Time, R.color.kq_live);
        online.setSingleLine(true);
        online.setEllipsize(TextUtils.TruncateAt.END);
        online.setText(R.string.air_reach_live);
        lines.addView(online, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams linesAt = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                1f);
        linesAt.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_10));
        header.addView(lines, linesAt);
        final ImageView call = headerGlyph(themed, R.drawable.kq_ic_phone);
        header.addView(call, new LinearLayout.LayoutParams(target, target));
        final ImageView menu = headerGlyph(themed, R.drawable.kq_ic_ellipsis_vertical);
        header.addView(menu, new LinearLayout.LayoutParams(target, target));
        final View rule = new View(themed);
        paintHeader(themed, header, rule, tile, name, online, call, back, menu);
        final LinearLayout column = new LinearLayout(themed);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(header, AirScreenKit.matchWidth());
        column.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           res.getDimensionPixelSize(R.dimen.kq_stroke_hairline)));
        return column;
    }

    @NonNull
    private static ImageView headerGlyph(@NonNull final Context context, final int drawable)
    {
        final ImageView glyph = new ImageView(context);
        glyph.setImageDrawable(AppCompatResources.getDrawable(context, drawable));
        glyph.setScaleType(ImageView.ScaleType.CENTER);
        return glyph;
    }

    /**
     * The colours of the preview's header: those of the header of a conversation on the bars {@code context} holds
     * (AirChatPanel.barsOnHeader and bindHeader), and without them those the theme draws it in (styleHeader,
     * activity_message_list): the ground {@code bar} or the surface, the hairline {@code bar-line} or the line, the
     * name, the way back and the menu {@code bar-ink} or the ink, online {@code bar-live} or live with the dot on the
     * tile cut into the ground, and the call {@code bar-ink-2} or the second ink.
     */
    static void paintHeader(@NonNull final Context context, @NonNull final View header, @NonNull final View rule,
                            @NonNull final AirTileView tile, @NonNull final TextView name,
                            @NonNull final TextView online, @NonNull final ImageView call,
                            @NonNull final ImageView... inked)
    {
        header.setBackgroundColor(AirBars.colour(context, AirBars.BAR, R.color.kq_surface));
        rule.setBackgroundColor(AirBars.colour(context, AirBars.LINE, R.color.kq_line));
        final int ink = AirBars.colour(context, AirBars.INK, R.color.kq_ink);
        name.setTextColor(ink);
        online.setTextColor(AirBars.colour(context, AirBars.LIVE, R.color.kq_live));
        AirBars.presence(tile, context, true, false);
        ImageViewCompat.setImageTintList(call, ColorStateList.valueOf(
                AirBars.colour(context, AirBars.INK_2, R.color.kq_ink_2)));
        for (final ImageView glyph : inked)
        {
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(ink));
        }
    }

    /**
     * The row of the preview's conversation in the chat list: the list's own (air_row, bound by AirAdapter) on the
     * surface it stands on there, which nothing opens. Its own ground is clear (air_bg_row), so it is given the ground
     * of a row of the list (AirAdapter.rowGround) over the card's chat-ground.
     */
    @NonNull
    private static View previewRow(@NonNull final Context themed, @NonNull final ViewGroup parent)
    {
        final View row = LayoutInflater.from(themed).inflate(R.layout.air_row, parent, false);
        new AirAdapter(NO_ROW_ACTIONS).new EntryHolder(row).bind(previewEntry(themed));
        row.setBackgroundColor(AirAdapter.rowGround(themed, false));
        row.setClickable(false);
        row.setLongClickable(false);
        row.setFocusable(false);
        return row;
    }

    /**
     * What that row shows: the preview's person (AirTextPreview.PERSON and QUOTED) online, our last line of its
     * conversation as the last message, seen, at its time as the chat list writes a time of today.
     */
    @NonNull
    static AirModel.Entry previewEntry(@NonNull final Context context)
    {
        final int last = AirTextPreview.LINES.length - 1;
        final AirTextPreview.Line line = AirTextPreview.LINES[last];
        final String words = AirTextPreview.words(context, line);
        final long at = AirTextPreview.message(last, line, words).sent_timestamp;
        return new AirModel.Entry(AirTextPreview.PERSON, AirModel.EntryKind.DIRECT, AirTextPreview.QUOTED,
                                  AirModel.Reach.DIRECT, words, AirModel.PreviewStyle.MESSAGE, AirModel.Delivery.SEEN,
                                  ChatListUiHelper.format_chat_list_time(context, at), at, 0, 0, false, null,
                                  AirModel.Tone.index(AirTextPreview.PERSON));
    }

    /**
     * The preview is one element for TalkBack, {@code words}, and one stop for a keyboard, as its conversation alone
     * was (AirTextPreview): what stands in it is hidden from both.
     */
    static void oneElement(@NonNull final ViewGroup card, @NonNull final CharSequence words)
    {
        card.setContentDescription(words);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setFocusable(true);
        card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        for (int i = 0; i < card.getChildCount(); i++)
        {
            card.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    /**
     * The warnings under the preview, and the bar that follows them. KHANDAQ (APP-15 level 5g, accessibility A-20):
     * drawn again in place (AirFocusKeep.redraw), so that a warning's words and buttons that read the same stay as
     * they are, with the focus they hold: TalkBack says nothing again.
     */
    private void showWarnings()
    {
        if (warnings != null)
        {
            final LinearLayout fresh = new LinearLayout(this);
            int place = 0;
            for (final AirColours.Line line : model.lines())
            {
                fresh.addView(warningRow(line, place++), AirScreenKit.matchWidth());
            }
            AirFocusKeep.redraw(warnings, fresh);
        }
        showBar();
    }

    /** The words of a line: the colour first, and the side when only one has it. */
    @NonNull
    static String lineText(@NonNull final Context context, @NonNull final AirColours.Line line)
    {
        final KqDerive.Warning warning = line.first();
        final String group = context.getString(AirColours.groupName(warning.seed));
        final String words = context.getString(AirColours.words(warning));
        if (line.both())
        {
            return context.getString(R.string.air_colours_warning, group, words);
        }
        final String side = context.getString(line.light != null ? R.string.air_colours_side_light
                                                                 : R.string.air_colours_side_dark);
        return context.getString(R.string.air_colours_warning_side, group, side, words);
    }

    /**
     * The warning in {@code place} among them: its words, then Fix and Keep where they can be. KHANDAQ (APP-15 level
     * 5g): Fix and Keep act on the warning in their place as they are pressed (fixAt, keepAt), as a drawing in place
     * keeps a Fix or a Keep that reads the same for the warning that comes to it.
     */
    @NonNull
    private View warningRow(@NonNull final AirColours.Line line, final int place)
    {
        final Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
        final TextView words = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
        words.setText(lineText(this, line));
        AirFocusKeep.mark(words, AirFocusKeep.key(KEY_WARNING, place));
        row.addView(words, AirScreenKit.matchWidth());
        final LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        if (line.canFix())
        {
            final TextView fix = AirScreenKit.button(this, getString(R.string.air_colours_fix), false);
            fix.setOnClickListener(v -> fixAt(place));
            AirFocusKeep.mark(fix, AirFocusKeep.key(KEY_WARNING, place) + ":fix");
            buttons.addView(fix, wrap(0));
        }
        if (line.canKeep())
        {
            final TextView keep = AirScreenKit.button(this, getString(R.string.air_colours_keep), false);
            keep.setOnClickListener(v -> keepAt(place));
            AirFocusKeep.mark(keep, AirFocusKeep.key(KEY_WARNING, place) + ":keep");
            buttons.addView(keep, wrap(buttons.getChildCount() == 0 ? 0 : res.getDimensionPixelSize(
                    R.dimen.kq_space_8)));
        }
        if (buttons.getChildCount() > 0)
        {
            final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
            params.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
            row.addView(buttons, params);
        }
        return row;
    }

    /**
     * Fix of the warning now in {@code place}: the colour of each side on its line becomes its fix, the column is drawn
     * again, and the focus comes to the warning now in that place (focusAt).
     */
    private void fixAt(final int place)
    {
        final AirColours.Line line = lineAt(place);
        if (line == null)
        {
            return;
        }
        model.fix(line);
        lastChosen = chosenKey(line.first().seed);
        final String[] keys = warningPlace(place);
        focusWaits = model.fixesKnown() ? null : keys;
        buildAt(keys);
    }

    /**
     * Keep of the warning now in {@code place}: it goes until its colour changes, and the focus comes to the warning
     * now in that place (focusAt).
     */
    private void keepAt(final int place)
    {
        final AirColours.Line line = lineAt(place);
        if (line != null)
        {
            model.keep(line);
        }
        showWarnings();
        focusAt(place);
    }

    /**
     * KHANDAQ (APP-15 level 5g, accessibility A-20): the focus a warning's Keep took away, given to the warning now in
     * its {@code place} once the screen is laid out (warningPlace), as a Fix gives it. While the fixes are worked out
     * no warning has a Fix: a keyboard's focus then waits on the Keep of that warning or on the side, and comes to its
     * Fix as they come (askFixes).
     */
    private void focusAt(final int place)
    {
        final String[] keys = warningPlace(place);
        focusWaits = model.fixesKnown() ? null : keys;
        AirFocusKeep.restore(findViewById(R.id.air_screen_root), keys);
    }

    /** KHANDAQ (APP-15 level 5g): the warning now shown in {@code place}, as a Fix or a Keep there is pressed. */
    @Nullable
    private AirColours.Line lineAt(final int place)
    {
        final List<AirColours.Line> lines = model.lines();
        return place >= 0 && place < lines.size() ? lines.get(place) : null;
    }

    @NonNull
    private static LinearLayout.LayoutParams wrap(final int marginStart)
    {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(marginStart);
        return params;
    }

    /**
     * KHANDAQ (accessibility A-20): where the focus goes once a warning's Fix or Keep took it away: the warning now in
     * its {@code place}, its words for TalkBack, its Fix or Keep for a keyboard; with none left, the side edited.
     */
    @NonNull
    private String[] warningPlace(final int place)
    {
        final String warning = AirFocusKeep.key(KEY_WARNING, place);
        return new String[]{warning, warning + ":fix", warning + ":keep",
                            AirFocusKeep.key(KEY_SIDE, model.editingDark() ? 1 : 0)};
    }

    /** The key of a group's chip (AirFocusKeep): {@code which} is "themes", a swatch's index or "other". */
    @NonNull
    private static String chipKey(@NonNull final String seed, @NonNull final Object which)
    {
        return "colours:" + seed + ":" + which;
    }

    /** The key of the chip of a group now chosen. */
    @NonNull
    private String chosenKey(@NonNull final String seed)
    {
        final int chosen = model.chosen(seed);
        return chipKey(seed, chosen == AirColours.CHOSEN_THEMES ? "themes"
                             : chosen == AirColours.CHOSEN_OTHER ? "other" : Integer.valueOf(chosen));
    }

    /** The fixes of the colours now chosen, worked out apart; the warnings take them when they come. */
    private void askFixes()
    {
        final AirColours.Job job = model.job();
        if (job == null)
        {
            return;
        }
        try
        {
            fixes.execute(() -> {
                try
                {
                    job.run();
                }
                catch (RuntimeException e)
                {
                    Log.i(TAG, "fixes:EE:" + e.getMessage());
                    return;
                }
                runOnUiThread(() -> {
                    if (!isDestroyed() && model.take(job))
                    {
                        // KHANDAQ (accessibility A-20; APP-15 level 5g, as on the screen of an import): the focus
                        // stays on the control holding it, and one that waits where focusAt gave it comes to the Fix;
                        // drawn again in place, the control holding it stays, and TalkBack says nothing again.
                        final View screen = findViewById(R.id.air_screen_root);
                        final String[] keys = AirFocusKeep.afterWait(screen, focusWaits);
                        focusWaits = null;
                        showWarnings();
                        AirFocusKeep.restoreInPlace(screen, keys);
                    }
                });
            });
        }
        catch (java.util.concurrent.RejectedExecutionException e)
        {
            Log.i(TAG, "askFixes:EE:" + e.getMessage());
        }
    }

    // ---- the bar of Apply and Cancel ----

    /** The bar of part 2 at the bottom, on the raised ground: Cancel at the start, Apply at the end. */
    private void buildBar()
    {
        bar = findViewById(R.id.air_screen_bottom);
        bar.removeAllViews();
        bar.setBackgroundColor(AirUi.color(this, R.color.kq_raised));
        waits = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        waits.setText(R.string.air_colours_fix_first);
        // Before Apply, at the end of the bar (AirScreenKit.text aligns to the start).
        waits.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        waits.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final TextView cancel = AirScreenKit.button(this, getString(R.string.cancel), false);
        // KHANDAQ (accessibility A-20): the bar goes; the focus comes to the control last chosen.
        cancel.setOnClickListener(v -> {
            model.cancel();
            build(lastChosen);
        });
        // KHANDAQ (redesign v2, C11): Apply as the kit's main button, in the accent with its check; it still waits
        // while a colour cannot be read, its words quiet then (AirGlyphButton).
        applyButton = AirScreenKit.accentButton(this, getString(R.string.air_theme_apply), R.drawable.kq_ic_check);
        applyButton.setOnClickListener(v -> {
            if (model.apply())
            {
                // The screen stays, now in the palette in force, made again under the cross-fade; the focus comes to
                // the control last chosen.
                ThemeTransitionHelper.recreateWithCrossfade(this, lastChosen);
            }
        });
        AirFocusKeep.mark(applyButton, KEY_APPLY);
        bar.addView(waits, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams row = AirScreenKit.matchWidth();
        row.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        bar.addView(AirScreenKit.buttonRow(this, cancel, applyButton), row);
    }

    /** The bar from the first change on; Apply waits while a colour cannot be read, and says why. */
    private void showBar()
    {
        if (bar == null)
        {
            return;
        }
        final boolean waiting = model.applyWaits();
        bar.setVisibility(model.changed() ? View.VISIBLE : View.GONE);
        applyButton.setEnabled(!waiting);
        waits.setVisibility(waiting ? View.VISIBLE : View.GONE);
        ViewCompat.setStateDescription(applyButton, waiting ? getString(R.string.air_colours_fix_first) : null);
    }

    // ---- the groups ----

    /**
     * Task 56 (level 5): the line under the name of a group (AirColours.noteOf), seen and read before its colours;
     * null for none.
     */
    @Nullable
    private TextView groupNote(@NonNull final String seed)
    {
        final int note = AirColours.noteOf(seed);
        return note != 0 ? AirScreenKit.note(this, getString(note)) : null;
    }

    /** A group: "Theme's", its swatches on the side edited, "Other colour"; the ring on the one chosen. */
    @NonNull
    private View group(@NonNull final String seed)
    {
        final Flow flow = new Flow(this);
        final int chosen = model.chosen(seed);
        final String themes = chipKey(seed, "themes");
        flow.addView(AirFocusKeep.mark(pill(this, getString(R.string.air_colours_themes), model.themes(seed),
                                            chosen == AirColours.CHOSEN_THEMES,
                                            () -> changed(themes, () -> model.pickThemes(seed))), themes));
        final int[][] swatches = AirColours.swatches(seed);
        for (int i = 0; i < swatches.length; i++)
        {
            final int index = i;
            final int colour = swatches[i][model.editingDark() ? 1 : 0];
            final String key = chipKey(seed, index);
            flow.addView(AirFocusKeep.mark(swatch(this, colour, chosen == i,
                                                  () -> changed(key, () -> model.pickSwatch(seed, index))), key));
        }
        final String other = model.seedOnEdited(seed);
        flow.addView(AirFocusKeep.mark(pill(this, getString(R.string.air_colours_other_colour),
                                            chosen == AirColours.CHOSEN_OTHER && other != null
                                            ? KqDerive.parse(other) : null,
                                            chosen == AirColours.CHOSEN_OTHER, () -> otherColour(seed)),
                                       chipKey(seed, "other")));
        return flow;
    }

    /** The room of the ring of the cards around a chip: its gap and its stroke. */
    private static int ringRoom(@NonNull final Context context)
    {
        final Resources res = context.getResources();
        return res.getDimensionPixelSize(R.dimen.kq_space_2) + res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
    }

    /**
     * A chip in the ring of the cards when it is the one chosen, in a frame of the Android target's height; the chips
     * touch, so the room of their rings keeps them apart. The chips of a wallpaper's Solid colour are these too.
     */
    @NonNull
    private static View chip(@NonNull final Context context, @NonNull final View content, final int width,
                             final boolean ringed, final boolean round, @NonNull final CharSequence said,
                             @NonNull final Runnable onTap)
    {
        final Resources res = context.getResources();
        final int chipSize = res.getDimensionPixelSize(R.dimen.kq_size_chip);
        final int ring = ringRoom(context);
        final FrameLayout holder = new FrameLayout(context);
        holder.setPadding(ring, ring, ring, ring);
        if (ringed)
        {
            final GradientDrawable outline = new GradientDrawable();
            final int stroke = res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
            if (round)
            {
                outline.setShape(GradientDrawable.OVAL);
            }
            else
            {
                outline.setCornerRadius(res.getDimension(R.dimen.kq_radius_round));
            }
            outline.setStroke(stroke, AirUi.color(context, R.color.kq_ink));
            holder.setBackground(outline);
        }
        holder.addView(content, new FrameLayout.LayoutParams(width, chipSize));
        final FrameLayout target = new FrameLayout(context);
        final int extra = Math.max(0, (res.getDimensionPixelSize(R.dimen.kq_size_target_android) - chipSize) / 2 - ring);
        target.setPadding(extra, extra, extra, extra);
        target.addView(holder, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
        target.setContentDescription(said);
        target.setSelected(ringed);
        target.setFocusable(true);
        target.setClickable(true);
        AirUi.markAsButton(target);
        target.setOnClickListener(v -> onTap.run());
        return target;
    }

    /** A swatch: a circle of the chip's size in its colour on the side edited, said by its #rrggbb. */
    @NonNull
    static View swatch(@NonNull final Context context, @ColorInt final int colour, final boolean ringed,
                       @NonNull final Runnable onTap)
    {
        final View circle = new View(context);
        circle.setBackground(dot(context, colour));
        circle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return chip(context, circle, context.getResources().getDimensionPixelSize(R.dimen.kq_size_chip), ringed, true,
                    KqDerive.hex(colour), onTap);
    }

    /** A circle of a colour with a hairline, so a colour near the page still shows its edge. */
    @NonNull
    private static GradientDrawable dot(@NonNull final Context context, @ColorInt final int colour)
    {
        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(colour);
        circle.setStroke(context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_hairline),
                         AirUi.color(context, R.color.kq_line_strong));
        return circle;
    }

    /** "Theme's" or "Other colour": a pill as high as a chip with a dot of its colour, or a plus while it holds none. */
    @NonNull
    static View pill(@NonNull final Context context, @NonNull final CharSequence label, @Nullable final Integer colour,
                     final boolean ringed, @NonNull final Runnable onTap)
    {
        final Resources res = context.getResources();
        final LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_12);
        pill.setPaddingRelative(res.getDimensionPixelSize(R.dimen.kq_space_8), 0, side, 0);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(res.getDimension(R.dimen.kq_radius_round));
        fill.setColor(AirUi.color(context, R.color.kq_sunken));
        pill.setBackground(fill);
        final int mark = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        if (colour != null)
        {
            final View dot = new View(context);
            dot.setBackground(dot(context, colour));
            pill.addView(dot, new LinearLayout.LayoutParams(mark, mark));
        }
        else
        {
            final ImageView plus = new ImageView(context);
            plus.setImageResource(R.drawable.kq_ic_plus);
            ImageViewCompat.setImageTintList(plus, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink)));
            pill.addView(plus, new LinearLayout.LayoutParams(mark, mark));
        }
        final TextView text = AirScreenKit.text(context, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
        text.setText(label);
        text.setSingleLine(true);
        final LinearLayout.LayoutParams textParams = wrap(res.getDimensionPixelSize(R.dimen.kq_space_6));
        pill.addView(text, textParams);
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return chip(context, pill, ViewGroup.LayoutParams.WRAP_CONTENT, ringed, false, label, onTap);
    }

    // ---- Other colour ----

    /**
     * A sheet of its own with hue, colour and lightness in OKLCH and a #rrggbb field; Apply writes the side edited
     * only. It starts at the group's colour on that side.
     */
    private void otherColour(@NonNull final String seed)
    {
        final String now = model.seedOnEdited(seed);
        colourSheet(this, now != null ? KqDerive.parse(now) : model.themes(seed),
                    picked -> changed(chipKey(seed, "other"), () -> model.pickOther(seed, picked)));
    }

    /** What the sheet of Other colour does with the colour its Apply takes. */
    interface ColourPicked
    {
        void picked(@ColorInt int colour);
    }

    /**
     * The sheet of Other colour, this phone's colour picker (Your colours, and a wallpaper's Solid colour): hue, colour
     * and lightness in OKLCH and a #rrggbb field, starting at {@code start}; Apply hands the colour over.
     */
    static void colourSheet(@NonNull final Context host, @ColorInt final int start,
                            @NonNull final ColourPicked onApply)
    {
        final AirSheet sheet = AirSheet.create(host, host.getString(R.string.air_colours_other_colour), null);
        if (sheet == null)
        {
            return;
        }
        final Context context = sheet.context;
        final Resources res = context.getResources();
        final int[] colour = {start};
        final double[] lch = KqDerive.oklch(colour[0]);

        final View sample = new View(context);
        final GradientDrawable sampleFill = new GradientDrawable();
        sampleFill.setCornerRadius(res.getDimension(R.dimen.kq_radius_card));
        sampleFill.setColor(colour[0]);
        sampleFill.setStroke(res.getDimensionPixelSize(R.dimen.kq_stroke_hairline),
                             AirUi.color(context, R.color.kq_line_strong));
        sample.setBackground(sampleFill);
        sample.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams sampleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, res.getDimensionPixelSize(R.dimen.kq_size_target_android));
        sampleParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        sheet.add(sample, R.dimen.kq_space_12).setLayoutParams(sampleParams);

        final EditText field = new EditText(context);
        final boolean[] quiet = {false};
        final SeekBar hue = slider(sheet, host.getString(R.string.air_colours_hue), 360,
                                   (int) Math.round(lch[2]) % 360);
        final SeekBar chroma = slider(sheet, host.getString(R.string.air_colours_chroma), CHROMA_MAX,
                                      (int) Math.min(CHROMA_MAX, Math.round(lch[1] * 1000)));
        final SeekBar lightness = slider(sheet, host.getString(R.string.air_colours_lightness), 1000,
                                         (int) Math.round(lch[0] * 1000));
        final Runnable fromSliders = () -> {
            colour[0] = KqDerive.fromOklch(lightness.getProgress() / 1000.0, chroma.getProgress() / 1000.0,
                                           hue.getProgress());
            sampleFill.setColor(colour[0]);
            quiet[0] = true;
            field.setText(KqDerive.hex(colour[0]));
            quiet[0] = false;
        };
        for (final SeekBar slider : new SeekBar[]{hue, chroma, lightness})
        {
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener()
            {
                @Override
                public void onProgressChanged(final SeekBar seekBar, final int progress, final boolean fromUser)
                {
                    if (fromUser)
                    {
                        fromSliders.run();
                    }
                }

                @Override
                public void onStartTrackingTouch(final SeekBar seekBar)
                {
                }

                @Override
                public void onStopTrackingTouch(final SeekBar seekBar)
                {
                }
            });
        }

        TextViewCompat.setTextAppearance(field, R.style.TextAppearance_KQ_Mono);
        field.setTextColor(AirUi.color(context, R.color.kq_ink));
        field.setHintTextColor(AirUi.color(context, R.color.kq_ink_3));
        field.setHint(R.string.air_colours_hex_hint);
        field.setBackgroundResource(R.drawable.air_bg_field);
        final int fieldSide = res.getDimensionPixelSize(R.dimen.kq_space_12);
        final int fieldTop = res.getDimensionPixelSize(R.dimen.kq_space_8);
        field.setPaddingRelative(fieldSide, fieldTop, fieldSide, fieldTop);
        field.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_field));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setTextDirection(View.TEXT_DIRECTION_LTR);
        field.setText(KqDerive.hex(colour[0]));
        field.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable typed)
            {
                if (quiet[0])
                {
                    return;
                }
                final String text = typed.toString().trim();
                final String hex = text.startsWith("#") ? text : "#" + text;
                if (!hex.matches("#[0-9a-fA-F]{6}"))
                {
                    return;
                }
                colour[0] = KqDerive.parse(hex);
                sampleFill.setColor(colour[0]);
                final double[] typedLch = KqDerive.oklch(colour[0]);
                hue.setProgress((int) Math.round(typedLch[2]) % 360);
                chroma.setProgress((int) Math.min(CHROMA_MAX, Math.round(typedLch[1] * 1000)));
                lightness.setProgress((int) Math.round(typedLch[0] * 1000));
            }
        });
        sheet.add(field, R.dimen.kq_space_12);
        sheet.verb(host.getString(R.string.air_theme_apply), false, v -> {
            sheet.dismiss();
            onApply.picked(colour[0]);
        });
        sheet.cancel(null);
        sheet.withKeyboard().show();
    }

    /** A slider of the sheet under its name, from 0 to max. */
    @NonNull
    private static SeekBar slider(@NonNull final AirSheet sheet, @NonNull final CharSequence name, final int max,
                                  final int value)
    {
        final Context context = sheet.context;
        final TextView title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Label, R.color.kq_ink_2);
        title.setText(name);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        sheet.add(title, R.dimen.kq_space_12);
        final SeekBar slider = new SeekBar(context);
        slider.setMax(max);
        slider.setProgress(Math.max(0, Math.min(max, value)));
        slider.setProgressTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_switch_on)));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_line_strong)));
        slider.setThumbTintList(ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink)));
        slider.setContentDescription(name);
        sheet.add(slider, R.dimen.kq_space_4).setMinimumHeight(
                context.getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
        return slider;
    }

    // ---- a row that wraps ----

    /** Chips side by side in the reading direction, onto the next line when the width is full. */
    static final class Flow extends ViewGroup implements AirFocusKeep.PlainGroup
    {
        Flow(@NonNull final Context context)
        {
            super(context);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            int x = 0;
            int y = 0;
            int line = 0;
            int widest = 0;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                              MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + child.getMeasuredWidth() > width)
                {
                    y += line;
                    x = 0;
                    line = 0;
                }
                x += child.getMeasuredWidth();
                widest = Math.max(widest, x);
                line = Math.max(line, child.getMeasuredHeight());
            }
            final int measuredWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED ? widest : width;
            setMeasuredDimension(measuredWidth, resolveSize(y + line, heightMeasureSpec));
        }

        @Override
        protected void onLayout(final boolean changed, final int left, final int top, final int right,
                                final int bottom)
        {
            final int width = right - left;
            final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int x = 0;
            int y = 0;
            int line = 0;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                final int w = child.getMeasuredWidth();
                if (x > 0 && x + w > width)
                {
                    y += line;
                    x = 0;
                    line = 0;
                }
                final int start = rtl ? width - x - w : x;
                child.layout(start, y, start + w, y + child.getMeasuredHeight());
                x += w;
                line = Math.max(line, child.getMeasuredHeight());
            }
        }
    }
}

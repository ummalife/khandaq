package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds"): the screen of Chat wallpaper, the wallpaper
 * of every chat, pushed from Appearance. Top to bottom: the preview (the conversation of the text settings,
 * AirTextPreview, over the wallpaper being chosen, on the side in force), the line of what the fit moved with Set back
 * and the warning; the tiles, each drawn as a tap makes it (None, Gradient, Radial, the nine patterns); the settings of
 * the one chosen (a pattern Intensity, Scale and Brightness, a gradient Brightness); and from the first change on the
 * bar of Cancel and Apply. Nothing is written until Apply (AirWallpapers); Cancel, Back and the app going to the
 * background write nothing. A wallpaper warns, it never holds Apply.
 * <p>
 * Part 2 (design/DESIGN.md "A wallpaper for one chat, in detail"): opened from a chat's menu or dossier with its key
 * and name ({@link #forChat}), the same screen sets that chat's own wallpaper: titled with the chat's name, opening on
 * what the chat draws, with Solid colour after the patterns (the ground swatches of Your colours, Other colour and
 * Brightness; a warning of each side that blends with its Fix) and Reset for this chat at the bottom while the chat has
 * its own entry.
 */
public final class AirWallpaperActivity extends AirScreenActivity
{
    /** The chat whose own wallpaper the screen sets (its key, the person's public key or the group's chat id). */
    static final String EXTRA_CHAT_KEY = "kq_wallpaper_chat_key";
    /** The chat's name, the title of its screen. */
    static final String EXTRA_CHAT_NAME = "kq_wallpaper_chat_name";

    private static final String STATE_CHOSEN = "kq_wallpaper_chosen";
    private static final String STATE_CARRIED = "kq_wallpaper_carried";
    private static final String STATE_SET_BACK = "kq_wallpaper_set_back";
    private static final String STATE_FITTED = "kq_wallpaper_fitted";
    private static final String STATE_SOLID = "kq_wallpaper_solid";

    private AirWallpapers model;
    private LinearLayout bar;
    /** The parts drawn again on each choice: the preview, the line of the fit, the tiles. */
    private View preview;
    private LinearLayout fit;
    private FrameLayout tiles;
    /** The sliders of the settings shown, by setting: they follow what the fit moved. */
    private final java.util.Map<String, SeekBar> sliders = new java.util.HashMap<>();

    @Override
    protected int screenTitle()
    {
        return R.string.air_wallpaper_title;
    }

    /** The screen of one chat's own wallpaper, titled with its name. */
    @NonNull
    static Intent forChat(@NonNull final Context context, @NonNull final String chatKey, @Nullable final String name)
    {
        return new Intent(context, AirWallpaperActivity.class).putExtra(EXTRA_CHAT_KEY, chatKey)
                                                              .putExtra(EXTRA_CHAT_NAME, name);
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final String chatKey = getIntent().getStringExtra(EXTRA_CHAT_KEY);
        model = AirWallpapers.openChat(chatKey == null || chatKey.isEmpty() ? null : chatKey,
                                       KqPalette.isNight(getResources().getConfiguration()));
        final String name = getIntent().getStringExtra(EXTRA_CHAT_NAME);
        final ActionBar actionBar = getSupportActionBar();
        if (model.chatKey != null && name != null && !name.trim().isEmpty() && actionBar != null)
        {
            actionBar.setTitle(name);
        }
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_CHOSEN))
        {
            final org.json.JSONObject carried = json(savedInstanceState.getString(STATE_CARRIED));
            final java.util.Map<String, Double> settings = new java.util.LinkedHashMap<>();
            if (carried != null)
            {
                for (final String key : new String[]{KqBackground.KEY_BRIGHTNESS, KqBackground.KEY_INTENSITY,
                                                     KqBackground.KEY_SCALE})
                {
                    if (carried.opt(key) instanceof Number)
                    {
                        settings.put(key, ((Number) carried.opt(key)).doubleValue());
                    }
                }
            }
            model.restore(KqBackground.read(json(savedInstanceState.getString(STATE_CHOSEN))), settings,
                          savedInstanceState.getStringArray(STATE_SOLID),
                          savedInstanceState.getBoolean(STATE_FITTED, false),
                          savedInstanceState.getBoolean(STATE_SET_BACK, false));
        }
        buildBar();
        build();
    }

    @Nullable
    private static org.json.JSONObject json(@Nullable final String text)
    {
        if (text == null)
        {
            return null;
        }
        try
        {
            return new org.json.JSONObject(text);
        }
        catch (org.json.JSONException e)
        {
            return null;
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_CHOSEN, new org.json.JSONObject(model.chosen().fields()).toString());
        outState.putString(STATE_CARRIED, new org.json.JSONObject(model.carried()).toString());
        outState.putBoolean(STATE_SET_BACK, model.isSetBack());
        outState.putBoolean(STATE_FITTED, model.isFitted());
        outState.putStringArray(STATE_SOLID, model.solidColours());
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

    // ---- the screen ----

    /** The whole column drawn again for the choice now made, where it was scrolled. */
    private void build()
    {
        final ScrollView scroll = findViewById(R.id.air_screen_scroll);
        final int scrolled = scroll != null ? scroll.getScrollY() : 0;
        column.removeAllViews();
        sliders.clear();
        preview = preview();
        fit = new LinearLayout(this);
        fit.setOrientation(LinearLayout.VERTICAL);
        tiles = new FrameLayout(this);
        AirScreenKit.addSection(column, null, null, preview, fit);
        AirScreenKit.addSection(column, null, null, tiles);
        final View solid = solidColours();
        if (solid != null)
        {
            AirScreenKit.addSection(column, getString(R.string.air_wallpaper_solid), null, solid);
        }
        final View settings = settings();
        if (settings != null)
        {
            AirScreenKit.addSection(column, null, null, settings);
        }
        if (model.canReset())
        {
            // Plain, not in the danger style: nothing goes that the screen cannot give back (part 2).
            final TextView reset = AirScreenKit.button(this, getString(R.string.air_wallpaper_reset_chat), false);
            reset.setOnClickListener(v -> changed(model::reset));
            AirScreenKit.addSection(column, null, null, AirScreenKit.leading(reset));
        }
        showChoice();
        if (scroll != null)
        {
            scroll.post(() -> scroll.scrollTo(0, scrolled));
        }
    }

    /**
     * What a choice changes, drawn again: the preview's wallpaper, the line of the fit, the tiles and the bar. The
     * sliders stay, so one being moved keeps its focus.
     */
    private void showChoice()
    {
        // The sliders show what the preview draws: the value the fit moved, or after Set back the person's own.
        for (final java.util.Map.Entry<String, SeekBar> slider : sliders.entrySet())
        {
            final int shown = progressOf(slider.getKey(), model.written());
            if (slider.getValue().getProgress() != shown)
            {
                slider.getValue().setProgress(shown);
            }
        }
        onWallpaper(preview, model.written());
        fit.removeAllViews();
        showFit(fit);
        tiles.removeAllViews();
        tiles.addView(tiles(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
        showBar();
    }

    /** A choice made: the model changes, the screen is drawn again for it. */
    private void changed(@NonNull final Runnable choice)
    {
        choice.run();
        build();
    }

    /** A view standing on a wallpaper, clipped to the card radius. */
    @NonNull
    private View onWallpaper(@NonNull final View view, @NonNull final KqBackground.Background background)
    {
        final float radius = getResources().getDimension(R.dimen.kq_radius_card);
        view.setBackground(new KqWallpaper(background, KqWallpaper.paletteOf(this), KqWallpaper.sideOf(this),
                                           getResources().getDisplayMetrics().density));
        view.setOutlineProvider(new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View v, final Outline outline)
            {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
        return view;
    }

    /** The preview: the conversation of the text settings, on the side in force; showChoice lays the wallpaper. */
    @NonNull
    private View preview()
    {
        final FrameLayout ground = new FrameLayout(this);
        final int edge = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        ground.setPadding(0, edge, 0, edge);
        ground.addView(new AirTextPreview(this), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        return ground;
    }

    /**
     * Under the preview: what the fit moved, a line each in the order they moved, Set back at the end of the first
     * (it puts back all of them); then "Messages blend into the background", by side when only one side blends; a
     * solid colour says it for each side that blends, each line with its Fix.
     */
    private void showFit(@NonNull final LinearLayout into)
    {
        final Resources res = getResources();
        boolean first = true;
        for (final KqBackground.Moved moved : model.moved())
        {
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
            final TextView words = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
            words.setText(AirWallpapers.movedLine(this, moved));
            row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (first)
            {
                final TextView setBack = AirScreenKit.button(this, getString(R.string.air_wallpaper_set_back), false);
                setBack.setOnClickListener(v -> changed(model::setBack));
                final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
                row.addView(setBack, params);
                first = false;
            }
            into.addView(row, AirScreenKit.matchWidth());
        }
        if (KqBackground.SOLID.equals(model.written().kind))
        {
            for (final String side : model.blends())
            {
                into.addView(lineWith(AirWallpapers.blendsLine(this, java.util.Collections.singletonList(side)),
                                      model.fixOf(side) == null ? null : getString(R.string.air_colours_fix),
                                      () -> changed(() -> model.pickFix(side))), AirScreenKit.matchWidth());
            }
        }
        else if (!model.blends().isEmpty())
        {
            final TextView warning = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
            warning.setText(AirWallpapers.blendsLine(this, model.blends()));
            warning.setPadding(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
            into.addView(warning, AirScreenKit.matchWidth());
        }
    }

    /** A line of the fit with its button at its end (Fix), as the line of what moved has Set back. */
    @NonNull
    private View lineWith(@NonNull final String text, @Nullable final String button, @NonNull final Runnable onTap)
    {
        final Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
        final TextView words = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
        words.setText(text);
        row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (button != null)
        {
            final TextView fix = AirScreenKit.button(this, button, false);
            fix.setOnClickListener(v -> onTap.run());
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            row.addView(fix, params);
        }
        return row;
    }

    // ---- the tiles ----

    /** The tiles in rows of three or more, each drawn as a tap makes it, the one chosen in the ring of the cards. */
    @NonNull
    private View tiles()
    {
        final Grid grid = new Grid(this);
        final int chosen = model.chosenTile();
        for (int i = 0; i < model.tileCount(); i++)
        {
            final int index = i;
            grid.addView(tile(AirWallpapers.tileName(this, i), model.tile(i), i == chosen,
                              () -> changed(() -> model.pickTile(index))));
        }
        return grid;
    }

    /** The room of the ring of the cards around a tile: its gap and its stroke. */
    private int ringRoom()
    {
        final Resources res = getResources();
        return res.getDimensionPixelSize(R.dimen.kq_space_2) + res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
    }

    /** A tile: the wallpaper in the ring when it is the one chosen, its name under it; the whole is the button. */
    @NonNull
    private View tile(@NonNull final String name, @NonNull final KqBackground.Background background,
                      final boolean marked, @NonNull final Runnable onTap)
    {
        final Resources res = getResources();
        final int ring = ringRoom();
        final LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        final FrameLayout frame = new FrameLayout(this);
        frame.setPadding(ring, ring, ring, ring);
        if (marked)
        {
            final GradientDrawable outline = new GradientDrawable();
            final int stroke = res.getDimensionPixelSize(R.dimen.kq_stroke_focus);
            outline.setCornerRadius(res.getDimension(R.dimen.kq_radius_card) + ring - stroke / 2f);
            outline.setStroke(stroke, AirUi.color(this, R.color.kq_ink));
            frame.setBackground(outline);
        }
        final View wallpaper = onWallpaper(new View(this), background);
        wallpaper.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(wallpaper, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              res.getDimensionPixelSize(
                                                                      R.dimen.kq_size_theme_card_height)));
        tile.addView(frame, AirScreenKit.matchWidth());
        final TextView label = AirScreenKit.text(this, marked ? R.style.TextAppearance_KQ_Air_LabelStrong
                                                              : R.style.TextAppearance_KQ_Label,
                                                 marked ? R.color.kq_ink : R.color.kq_ink_2);
        label.setText(name);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(label, AirScreenKit.matchWidth());
        tile.setContentDescription(name);
        tile.setSelected(marked);
        tile.setFocusable(true);
        tile.setClickable(true);
        AirUi.markAsButton(tile);
        tile.setOnClickListener(v -> onTap.run());
        return tile;
    }

    // ---- the settings of the one chosen ----

    /**
     * A solid colour's colours: the ground swatches of Your colours on the side in force (a swatch writes its light
     * and its dark colour), then Other colour (the side in force only); the ring on the swatch of both colours, else
     * on Other colour. None for the other kinds.
     */
    @Nullable
    private View solidColours()
    {
        if (!KqBackground.SOLID.equals(model.written().kind))
        {
            return null;
        }
        final AirColoursActivity.Flow flow = new AirColoursActivity.Flow(this);
        final int chosen = model.chosenSwatch();
        final int[][] swatches = AirWallpapers.groundSwatches();
        final int side = model.night ? 1 : 0;
        for (int i = 0; i < swatches.length; i++)
        {
            final int index = i;
            flow.addView(AirColoursActivity.swatch(this, swatches[i][side], chosen == i,
                                                   () -> changed(() -> model.pickSwatch(index))));
        }
        flow.addView(AirColoursActivity.pill(this, getString(R.string.air_colours_other_colour),
                                             chosen < 0 ? model.otherStart() : null, chosen < 0,
                                             () -> AirColoursActivity.colourSheet(
                                                     this, model.otherStart(),
                                                     picked -> changed(() -> model.pickOther(picked)))));
        return flow;
    }

    /**
     * The sliders of the wallpaper chosen in a plate, at what the preview draws (the value the fit moved, or after Set
     * back the person's own); none for None.
     */
    @Nullable
    private View settings()
    {
        final KqBackground.Background shown = model.written();
        final String[] settings = AirWallpapers.settingsOf(shown);
        if (settings.length == 0)
        {
            return null;
        }
        final View[] rows = new View[settings.length];
        for (int i = 0; i < settings.length; i++)
        {
            rows[i] = sliderRow(settings[i], shown);
        }
        return AirScreenKit.plateOf(this, rows);
    }

    /** A setting's range and its step (backgrounds.ranges, backgrounds.steps): low, high, step. */
    @NonNull
    static double[] rangeOf(@NonNull final String setting)
    {
        switch (setting)
        {
            case KqBackground.SETTING_INTENSITY:
                return new double[]{KqBackgroundTokens.INTENSITY_RANGE[0], KqBackgroundTokens.INTENSITY_RANGE[1],
                                    KqBackgroundTokens.STEP_INTENSITY};
            case KqBackground.KEY_SCALE:
                return new double[]{KqBackgroundTokens.SCALE_RANGE[0], KqBackgroundTokens.SCALE_RANGE[1],
                                    KqBackgroundTokens.STEP_SCALE};
            default:
                return new double[]{KqBackgroundTokens.BRIGHTNESS_RANGE[0], KqBackgroundTokens.BRIGHTNESS_RANGE[1],
                                    KqBackgroundTokens.STEP_BRIGHTNESS};
        }
    }

    private static double valueOf(@NonNull final String setting, @NonNull final KqBackground.Background chosen)
    {
        switch (setting)
        {
            case KqBackground.SETTING_INTENSITY:
                return chosen.intensity;
            case KqBackground.KEY_SCALE:
                return chosen.scale;
            default:
                return chosen.brightness;
        }
    }

    /** The place of a setting's slider for a wallpaper: its value in steps from the low end of its range. */
    static int progressOf(@NonNull final String setting, @NonNull final KqBackground.Background background)
    {
        final double[] range = rangeOf(setting);
        return (int) Math.round((valueOf(setting, background) - range[0]) / range[2]);
    }

    private void pick(@NonNull final String setting, final double value)
    {
        switch (setting)
        {
            case KqBackground.SETTING_INTENSITY:
                model.pickIntensity(value);
                break;
            case KqBackground.KEY_SCALE:
                model.pickScale(value);
                break;
            default:
                model.pickBrightness(value);
                break;
        }
    }

    /**
     * A setting: its name and value over its slider. TalkBack hears the slider by the name and its value. A drag is
     * chosen when it ends; a step by the keyboard or TalkBack at once.
     */
    @NonNull
    private View sliderRow(@NonNull final String setting, @NonNull final KqBackground.Background chosen)
    {
        final Resources res = getResources();
        final String name = getString(AirWallpapers.settingName(setting));
        final double[] range = rangeOf(setting);
        final int steps = (int) Math.round((range[1] - range[0]) / range[2]);
        final LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        final TextView title = AirScreenKit.text(this, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        title.setText(name);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        line.addView(value, valueParams);

        final SeekBar slider = new SeekBar(this);
        slider.setMax(steps);
        slider.setProgress(progressOf(setting, chosen));
        sliders.put(setting, slider);
        slider.setProgressTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_switch_on)));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_line_strong)));
        slider.setThumbTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink)));
        slider.setContentDescription(name);
        final Runnable show = () -> {
            final String text = AirWallpapers.number(this, setting, range[0] + slider.getProgress() * range[2]);
            value.setText(text);
            ViewCompat.setStateDescription(slider, text);
        };
        show.run();
        final boolean[] dragging = {false};
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener()
        {
            @Override
            public void onProgressChanged(final SeekBar seekBar, final int progress, final boolean fromUser)
            {
                show.run();
                if (fromUser && !dragging[0])
                {
                    pick(setting, range[0] + progress * range[2]);
                    showChoice();
                }
            }

            @Override
            public void onStartTrackingTouch(final SeekBar seekBar)
            {
                dragging[0] = true;
            }

            @Override
            public void onStopTrackingTouch(final SeekBar seekBar)
            {
                dragging[0] = false;
                pick(setting, range[0] + seekBar.getProgress() * range[2]);
                showChoice();
            }
        });

        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        row.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                               res.getDimensionPixelSize(R.dimen.kq_space_4));
        row.addView(line, AirScreenKit.matchWidth());
        row.addView(slider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          res.getDimensionPixelSize(R.dimen.kq_size_target_android)));
        return row;
    }

    // ---- the bar of Apply and Cancel ----

    /** The bar of part 2 at the bottom, on the raised ground: Cancel at the start, Apply at the end. */
    private void buildBar()
    {
        bar = findViewById(R.id.air_screen_bottom);
        bar.removeAllViews();
        bar.setBackgroundColor(AirUi.color(this, R.color.kq_raised));
        final TextView cancel = AirScreenKit.button(this, getString(R.string.cancel), false);
        cancel.setOnClickListener(v -> changed(model::cancel));
        final TextView apply = AirScreenKit.button(this, getString(R.string.air_theme_apply), true);
        apply.setOnClickListener(v -> changed(model::apply));
        bar.addView(AirScreenKit.buttonRow(this, cancel, apply), AirScreenKit.matchWidth());
    }

    /** The bar from the first change on; a wallpaper that blends warns, it never holds Apply. */
    private void showBar()
    {
        if (bar != null)
        {
            bar.setVisibility(model.changed() ? View.VISIBLE : View.GONE);
        }
    }

    // ---- the rows of tiles ----

    /**
     * Tiles side by side in the reading direction, as many in a row as keep each at least the width of a theme card
     * (three at the least), all of one width, onto the next row when one is full.
     */
    static final class Grid extends ViewGroup
    {
        Grid(@NonNull final Context context)
        {
            super(context);
        }

        private int columns(final int width)
        {
            final int least = getResources().getDimensionPixelSize(R.dimen.kq_size_theme_card);
            final int gap = gap();
            return Math.max(3, (width + gap) / (least + gap));
        }

        private int gap()
        {
            return getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int columns = columns(width);
            final int gap = gap();
            final int cell = Math.max(0, (width - gap * (columns - 1)) / columns);
            int height = 0;
            int line = 0;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                              MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                line = Math.max(line, child.getMeasuredHeight());
                if (i % columns == columns - 1 || i == getChildCount() - 1)
                {
                    height += line + (i == getChildCount() - 1 ? 0 : gap);
                    line = 0;
                }
            }
            setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
        }

        @Override
        protected void onLayout(final boolean changed, final int left, final int top, final int right,
                                final int bottom)
        {
            final int width = right - left;
            final int columns = columns(width);
            final int gap = gap();
            final int cell = Math.max(0, (width - gap * (columns - 1)) / columns);
            final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int y = 0;
            int line = 0;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                final int column = i % columns;
                final int x = column * (cell + gap);
                final int start = rtl ? width - x - cell : x;
                child.layout(start, y, start + cell, y + child.getMeasuredHeight());
                line = Math.max(line, child.getMeasuredHeight());
                if (column == columns - 1)
                {
                    y += line + gap;
                    line = 0;
                }
            }
        }
    }
}

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Layout;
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

import androidx.annotation.DrawableRes;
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
 * <p>
 * Part 3 (design/DESIGN.md "Your photo"): the Your photo tile last: before a photo, or without its file, sunken with the
 * plus in ink-3, and a tap opens the system's picker (ACTION_OPEN_DOCUMENT of images, as the avatar's; no permission is
 * asked, no grant kept); with a photo, the picture aspect-filled, blurred and dimmed as the side in force draws it, a
 * tap choosing it. The decoding, the blur and the JPEG run off the main thread (KqPhotoWork), the tile's ring standing
 * meanwhile and Apply waiting for the file. A photo's settings are Dim (the side in force) and, before Apply, Blur;
 * after Apply "To change the blur, choose the photo again" stands in its place. Choose another photo comes under the
 * controls. A picture that does not open says "This picture could not be opened" in the screen's line, and the screen
 * stays as it was; Cancel of the picker changes nothing.
 * <p>
 * KHANDAQ (accessibility A-20, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a choice
 * draws the column again (build) or its tiles and lines (showChoice); the focus stays on the control chosen, or the one
 * holding it (AirFocusKeep). Set back and Reset go with their choice: the focus comes to the wallpaper chosen; a Fix,
 * to the colour chosen. Cancel and Apply go with the bar: the focus comes to the control last chosen. The picker gives
 * it back to the control that opened it.
 */
public final class AirWallpaperActivity extends AirScreenActivity implements KqPhotoWork.Listener
{
    /** KHANDAQ (follow-ups 09.12): the lines a name may take under its tile, as on iOS and the desktop. */
    static final int TILE_NAME_LINES = 2;

    /** The chat whose own wallpaper the screen sets (its key, the person's public key or the group's chat id). */
    static final String EXTRA_CHAT_KEY = "kq_wallpaper_chat_key";
    /** The chat's name, the title of its screen. */
    static final String EXTRA_CHAT_NAME = "kq_wallpaper_chat_name";

    private static final String STATE_CHOSEN = "kq_wallpaper_chosen";
    private static final String STATE_CARRIED = "kq_wallpaper_carried";
    private static final String STATE_SET_BACK = "kq_wallpaper_set_back";
    private static final String STATE_FITTED = "kq_wallpaper_fitted";
    private static final String STATE_SOLID = "kq_wallpaper_solid";
    private static final String STATE_PHOTO = "kq_wallpaper_photo";
    private static final String STATE_PHOTO_SAMPLES = "kq_wallpaper_photo_samples";
    private static final String STATE_PHOTO_STORED = "kq_wallpaper_photo_stored";
    private static final String STATE_PHOTO_FAILED = "kq_wallpaper_photo_failed";
    /** KHANDAQ (accessibility A-20): the keys of the controls (AirFocusKeep); a tile's and a swatch's by index. */
    private static final String KEY_TILE = "wallpaper:tile";
    private static final String KEY_PHOTO = "wallpaper:photo";
    private static final String KEY_SWATCH = "wallpaper:swatch";
    private static final String KEY_OTHER = "wallpaper:other";
    private static final String KEY_SETTING = "wallpaper:setting:";
    private static final String KEY_SET_BACK = "wallpaper:set-back";
    private static final String KEY_FIX = "wallpaper:fix:";
    private static final String KEY_ANOTHER = "wallpaper:another";
    private static final String KEY_RESET = "wallpaper:reset";

    private AirWallpapers model;
    private LinearLayout bar;
    /** The parts drawn again on each choice: the preview, the line of the fit, the tiles. */
    private View preview;
    private LinearLayout fit;
    private FrameLayout tiles;
    /** The sliders of the settings shown, by setting: they follow what the fit moved. */
    private final java.util.Map<String, SeekBar> sliders = new java.util.HashMap<>();
    /** The photo's pixels and the worker that makes them (outlives a screen made again). */
    private KqPhotoWork work;
    /** Whether the system's picker is over the screen: its stop is not the app going to the background. */
    private boolean picking = false;
    /** Whether the last picture chosen did not open: the screen's line says so until the next choice. */
    private boolean photoFailed = false;
    /** Whether Apply was pressed while the photo's work was under way: it goes on when the work is done. */
    private boolean applyWaits = false;
    /** KHANDAQ (accessibility A-20): the key of the control last chosen, where the focus goes as the bar goes. */
    @Nullable
    private String lastChosen;
    /** KHANDAQ (accessibility A-20): the key of the control that opened the picker, which gets the focus back. */
    @Nullable
    private String pickedFrom;
    /** The system's picker of images, as the avatar's (ProfileContentFragment.avatar_picker_intent). */
    private final androidx.activity.result.ActivityResultLauncher<Intent> picker = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
                picking = false;
                final android.net.Uri uri = result.getData() != null ? result.getData().getData() : null;
                if (result.getResultCode() != RESULT_OK || uri == null)
                {
                    // Cancelling the picker changes nothing; the focus comes back to the control that opened it.
                    AirFocusKeep.restore(findViewById(R.id.air_screen_root), pickedFrom);
                    return;
                }
                work.pick(getContentResolver(), uri, KqPhotoPictures.screenLongest(this));
                build(pickedFrom);
            });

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
        work = new androidx.lifecycle.ViewModelProvider(this).get(KqPhotoWork.class);
        work.listen(this);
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
            // The photo the screen held: a new one only while its pixels outlived the screen (not a new process).
            KqBackground.Background held = KqBackground.read(json(savedInstanceState.getString(STATE_PHOTO)));
            final boolean heldStored = savedInstanceState.getBoolean(STATE_PHOTO_STORED, false);
            if (!KqBackground.PHOTO.equals(held.kind) || (!heldStored && !work.holds(held.photo)))
            {
                held = null;
            }
            final String[] heldSamples = savedInstanceState.getStringArray(STATE_PHOTO_SAMPLES);
            model.restore(KqBackground.read(json(savedInstanceState.getString(STATE_CHOSEN))), settings,
                          savedInstanceState.getStringArray(STATE_SOLID),
                          savedInstanceState.getBoolean(STATE_FITTED, false),
                          savedInstanceState.getBoolean(STATE_SET_BACK, false), held,
                          heldSamples != null && heldSamples.length == 2
                          ? new int[]{KqDerive.parse(heldSamples[0]), KqDerive.parse(heldSamples[1])} : null,
                          heldStored);
            photoFailed = savedInstanceState.getBoolean(STATE_PHOTO_FAILED, false);
        }
        buildBar();
        build();
    }

    @Override
    protected void onDestroy()
    {
        if (work != null)
        {
            work.listen(null);
        }
        super.onDestroy();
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
        final KqBackground.Background held = model.photo();
        if (held != null)
        {
            outState.putString(STATE_PHOTO, new org.json.JSONObject(held.fields()).toString());
            final int[] samples = model.photoSamples();
            outState.putStringArray(STATE_PHOTO_SAMPLES, samples != null ? KqPhoto.sampleWords(samples) : null);
            outState.putBoolean(STATE_PHOTO_STORED, model.photoStored());
        }
        outState.putBoolean(STATE_PHOTO_FAILED, photoFailed);
    }

    /**
     * The app going to the background is Cancel: the changes go, the screen stays. The system's picker over the screen
     * is not: it was opened from here, and what it gives comes back to the screen.
     */
    @Override
    protected void onStop()
    {
        if (!isChangingConfigurations() && model.changed())
        {
            if (!picking)
            {
                cancelChoice();
                build();
            }
        }
        super.onStop();
    }

    // ---- your photo ----

    /**
     * Cancel (the bar's, and the app going to the background): what the screen opened with; the work of an Apply
     * pressed meanwhile is dropped and writes nothing.
     */
    private void cancelChoice()
    {
        applyWaits = false;
        work.cancelApply();
        model.cancel();
    }

    /**
     * Opens the system's picker of images; the app lock lets it pass, as the avatar's picker does. KHANDAQ
     * (accessibility A-20): the control with {@code from} opened it.
     */
    private void openPicker(@NonNull final String from)
    {
        photoFailed = false;
        picking = true;
        pickedFrom = from;
        AppLockHelper.suppressNextLock();
        try
        {
            picker.launch(ProfileContentFragment.avatar_picker_intent());
        }
        catch (android.content.ActivityNotFoundException e)
        {
            picking = false;
            photoFailed = true;
            build(pickedFrom);
        }
    }

    /**
     * The pixels follow the photo the screen holds: its stored file decoded for its tile and preview (its samples
     * taken again when its entry keeps none) when they are not here, as the screen opens, after Cancel or Reset for
     * this chat; none kept when it holds none.
     */
    private void syncPixels()
    {
        final KqBackground.Background held = model.photo();
        if (held == null)
        {
            if (!work.busy())
            {
                work.drop();
            }
            return;
        }
        if (!model.photoStored() || work.holds(held.photo) || work.loading(held.photo))
        {
            return;
        }
        final java.io.File file = ProfileAppearance.photoFile(held.photo);
        if (file != null)
        {
            work.load(held.photo, file, KqPhotoPictures.screenLongest(this), model.photoSamples() == null);
        }
    }

    @Override
    public void picked(@NonNull final String id, @NonNull final int[] samples)
    {
        photoFailed = false;
        model.pickPhoto(id, samples);
        build(pickedFrom);
    }

    @Override
    public void failed()
    {
        // The screen stays as it was; its line says the picture did not open.
        photoFailed = true;
        build(pickedFrom);
    }

    @Override
    public void sampled(@NonNull final String id, @NonNull final int[] samples)
    {
        model.photoReady(id, samples);
        showChoice();
    }

    @Override
    public void shown()
    {
        showChoice();
        if (applyWaits && !work.busy())
        {
            applyWaits = false;
            apply();
        }
    }

    @Override
    public void applied(@NonNull final AirWallpapers.Pending pending, final boolean wrote)
    {
        model.applied(pending, wrote);
        // The bar goes: the focus to the control last chosen.
        build(lastChosen, chosenKey());
    }

    /**
     * Apply: after the photo's work under way (the decoding, a blur and its samples), what the preview draws is
     * written; a new photo's file first, off the main thread (the JPEG, the file, the document, the sweep).
     */
    private void apply()
    {
        if (work.busy())
        {
            applyWaits = true;
            return;
        }
        if (model.needsFile())
        {
            work.apply(model.pending(), true);
            build();
            return;
        }
        barGoes(model::apply);
    }

    // ---- the screen ----

    /**
     * The whole column drawn again for the choice now made, where it was scrolled. KHANDAQ (accessibility A-20): the
     * focus stays on the control that holds it, or comes to the first of the controls with {@code otherwise} it can.
     */
    private void build(@Nullable final String... otherwise)
    {
        buildAt(AirFocusKeep.keys(AirFocusKeep.keyNow(findViewById(R.id.air_screen_root)), otherwise));
    }

    /**
     * The same, the focus given to the first of the controls with {@code focus} that can hold it. KHANDAQ (APP-15
     * level 5h): the column is drawn anew and laid over the one shown, in place (AirFocusKeep.redraw), so a control
     * that reads and looks as before stays as it is, with the focus on it, and TalkBack, whose focus did not move, says
     * nothing again: the tile or the colour chosen, pressed again.
     */
    private void buildAt(@Nullable final String... focus)
    {
        syncPixels();
        final View screen = findViewById(R.id.air_screen_root);
        final ScrollView scroll = findViewById(R.id.air_screen_scroll);
        final int scrolled = scroll != null ? scroll.getScrollY() : 0;
        final LinearLayout drawn = new LinearLayout(this);
        drawn.setOrientation(LinearLayout.VERTICAL);
        sliders.clear();
        preview = preview();
        fit = new LinearLayout(this);
        fit.setOrientation(LinearLayout.VERTICAL);
        tiles = new FrameLayout(this);
        AirScreenKit.addSection(drawn, null, null, preview, fit);
        AirScreenKit.addSection(drawn, null, null, tiles);
        final View solid = solidColours();
        if (solid != null)
        {
            AirScreenKit.addSection(drawn, getString(R.string.air_wallpaper_solid), null, solid);
        }
        final View settings = settings();
        if (settings != null)
        {
            AirScreenKit.addSection(drawn, null, null, settings);
        }
        if (KqBackground.PHOTO.equals(model.written().kind))
        {
            // Choose another photo, under the controls: the picker again.
            final TextView another = AirScreenKit.button(this, getString(R.string.air_wallpaper_choose_another),
                                                         false);
            another.setOnClickListener(v -> openPicker(KEY_ANOTHER));
            AirFocusKeep.mark(another, KEY_ANOTHER);
            AirScreenKit.addSection(drawn, null, null, AirScreenKit.leading(another));
        }
        if (model.canReset())
        {
            // Plain, not in the danger style: nothing goes that the screen cannot give back (part 2).
            final TextView reset = AirScreenKit.button(this, getString(R.string.air_wallpaper_reset_chat), false);
            // Reset goes with its choice: the focus to the wallpaper chosen then.
            reset.setOnClickListener(v -> changed(KEY_RESET, model::reset, this::chosenKey));
            AirFocusKeep.mark(reset, KEY_RESET);
            AirScreenKit.addSection(drawn, null, null, AirScreenKit.leading(reset));
        }
        drawChoice();
        AirFocusKeep.redraw(column, drawn);
        // The parts drawn again on their own are those that stand now; the sliders, never the same, are the new ones.
        preview = AirFocusKeep.standing(preview);
        fit = AirFocusKeep.standing(fit);
        tiles = AirFocusKeep.standing(tiles);
        if (scroll != null)
        {
            scroll.post(() -> scroll.scrollTo(0, scrolled));
        }
        AirFocusKeep.restoreInPlace(screen, focus);
    }

    /**
     * What a choice changes, drawn again: the preview's wallpaper, the line of the fit, the tiles and the bar. The
     * sliders stay, so one being moved keeps its focus. KHANDAQ (accessibility A-20): so does a tile, a line's button
     * or Your photo, drawn again while it holds the focus (a photo's work ends under it). KHANDAQ (APP-15 level 5h):
     * they are drawn again in place, so one that reads and looks as before stays, and TalkBack says nothing again.
     */
    private void showChoice()
    {
        final View screen = findViewById(R.id.air_screen_root);
        final String held = AirFocusKeep.keyNow(screen);
        drawChoice();
        AirFocusKeep.restoreInPlace(screen, held);
    }

    /** showChoice without the focus: build keeps it across the whole column. */
    private void drawChoice()
    {
        // The sliders show what the preview draws: the value the fit moved, or after Set back the person's own.
        for (final java.util.Map.Entry<String, SeekBar> slider : sliders.entrySet())
        {
            final int shown = progressOf(slider.getKey(), model.written(), model.sideInForce());
            if (slider.getValue().getProgress() != shown)
            {
                slider.getValue().setProgress(shown);
            }
        }
        onWallpaper(preview, model.written());
        // KHANDAQ (APP-15 level 5h): the lines of the fit and the tiles drawn anew, and laid in place.
        final LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        showFit(lines);
        AirFocusKeep.redraw(fit, lines);
        final FrameLayout drawn = new FrameLayout(this);
        drawn.addView(tiles(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT));
        AirFocusKeep.redraw(tiles, drawn);
        showBar();
    }

    /**
     * A choice made by the control with {@code key}: the model changes, the screen is drawn again for it. KHANDAQ
     * (accessibility A-20): the focus stays on that control (a sheet it opened held the focus meanwhile).
     */
    private void changed(@NonNull final String key, @NonNull final Runnable choice)
    {
        changed(key, choice, () -> null);
    }

    /** The same; when the control goes with the choice, the focus comes to the control {@code then} names after it. */
    private void changed(@NonNull final String key, @NonNull final Runnable choice,
                         @NonNull final java.util.function.Supplier<String> then)
    {
        photoFailed = false;
        lastChosen = key;
        choice.run();
        build(key, then.get());
    }

    /** Cancel or Apply: the model changes and the bar goes; the focus comes to the control last chosen. */
    private void barGoes(@NonNull final Runnable choice)
    {
        photoFailed = false;
        choice.run();
        build(lastChosen, chosenKey());
    }

    /** KHANDAQ (accessibility A-20): the key of the wallpaper chosen, its tile's or Your photo's. */
    @NonNull
    private String chosenKey()
    {
        final int chosen = model.chosenTile();
        return chosen == model.photoTile() ? KEY_PHOTO : AirFocusKeep.key(KEY_TILE, chosen);
    }

    /** The key of the colour of Solid colour chosen, its swatch's or Other colour's. */
    @NonNull
    private String swatchKey()
    {
        final int chosen = model.chosenSwatch();
        return chosen >= 0 ? AirFocusKeep.key(KEY_SWATCH, chosen) : KEY_OTHER;
    }

    /** A view standing on a wallpaper, clipped to the card radius. */
    @NonNull
    private View onWallpaper(@NonNull final View view, @NonNull final KqBackground.Background background)
    {
        final float radius = getResources().getDimension(R.dimen.kq_radius_card);
        // A photo is drawn from the screen's pixels: its picture as it will be stored (none while it is being made).
        view.setBackground(new KqWallpaper(background, KqWallpaper.paletteOf(this), KqWallpaper.sideOf(this),
                                           getResources().getDisplayMetrics().density,
                                           work.picture(background.photo)));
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
        if (photoFailed)
        {
            final TextView failed = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink);
            failed.setText(R.string.air_wallpaper_photo_failed);
            failed.setPadding(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
            into.addView(failed, AirScreenKit.matchWidth());
        }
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
                // Set back goes with its choice: the focus to the wallpaper chosen.
                setBack.setOnClickListener(v -> changed(KEY_SET_BACK, model::setBack, this::chosenKey));
                AirFocusKeep.mark(setBack, KEY_SET_BACK);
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
                // A Fix goes with its warning: the focus to the colour chosen then.
                into.addView(lineWith(AirWallpapers.blendsLine(this, java.util.Collections.singletonList(side)),
                                      model.fixOf(side) == null ? null : getString(R.string.air_colours_fix),
                                      () -> changed(KEY_FIX + side, () -> model.pickFix(side), this::swatchKey),
                                      KEY_FIX + side), AirScreenKit.matchWidth());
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

    /**
     * A line of the fit with its button at its end (Fix), as the line of what moved has Set back; the button's key
     * {@code key} (AirFocusKeep).
     */
    @NonNull
    private View lineWith(@NonNull final String text, @Nullable final String button, @NonNull final Runnable onTap,
                          @NonNull final String key)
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
            AirFocusKeep.mark(fix, key);
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            row.addView(fix, params);
        }
        return row;
    }

    // ---- the tiles ----

    /**
     * The tiles in rows of three or more, each drawn as a tap makes it, the one chosen in the ring of the cards; then
     * Your photo as the kit's row on a card of its own (photoRow).
     */
    @NonNull
    private View tiles()
    {
        final Grid grid = new Grid(this);
        final int chosen = model.chosenTile();
        for (int i = 0; i < model.tileCount(); i++)
        {
            final int index = i;
            if (index == model.photoTile())
            {
                continue;
            }
            final String key = AirFocusKeep.key(KEY_TILE, index);
            grid.addView(AirFocusKeep.mark(tile(model.name(this, i), model.tile(i), i == chosen,
                                                () -> changed(key, () -> model.pickTile(index))), key));
        }
        final LinearLayout both = new LinearLayout(this);
        both.setOrientation(LinearLayout.VERTICAL);
        both.addView(grid, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        both.addView(photoRow(model.name(this, model.photoTile()), model.photoTile() == chosen), params);
        return both;
    }

    /**
     * KHANDAQ (redesign v2, C11 Wallpaper; DIFFS.md W1, main's decisions 17.12.2026): Your photo as the kit's row on a
     * card of its own under the tiles, its glyph at the start, where it was the last tile. Before a photo, or without
     * its file, it opens the picker (its chevron); with a photo it is one answer of the choice, as a tile is: a tap
     * marks it, its check while it is the one chosen, and Choose another photo under the controls opens the picker
     * again. The ring of the work at its end while the picture is being decoded, blurred or written.
     */
    @NonNull
    private View photoRow(@NonNull final String name, final boolean marked)
    {
        final Resources res = getResources();
        final KqBackground.Background held = model.photo();
        final AirSettingRow row = new AirSettingRow(this, name, held == null).icon(R.drawable.kq_ic_image);
        if (held == null)
        {
            row.setOnClickListener(v -> openPicker(KEY_PHOTO));
        }
        else
        {
            row.asChoice();
            row.setChosen(marked);
            row.setOnClickListener(v -> changed(KEY_PHOTO, model::pickHeldPhoto));
        }
        AirFocusKeep.mark(row, KEY_PHOTO);
        if (work.busy())
        {
            final android.widget.ProgressBar ring = new android.widget.ProgressBar(this);
            ring.setIndeterminate(true);
            ring.setIndeterminateTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink)));
            ring.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon);
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            // Before the chevron or the check, which ends the row.
            row.addView(ring, row.getChildCount() - 1, params);
        }
        return AirScreenKit.plateOf(this, row);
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
        // Redesign v2 (16.12.2026): the name under a tile is a caption, as in the kit; the label grew to the 15sp of a
        // list's second line on Android, and a long name of one word (Radial in Russian) no longer stood whole in it.
        final TextView label = AirScreenKit.text(this, marked ? R.style.TextAppearance_KQ_Air_CaptionStrong
                                                              : R.style.TextAppearance_KQ_Caption,
                                                 marked ? R.color.kq_ink : R.color.kq_ink_2);
        label.setText(name);
        // KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): a second line where one is not enough
        // ("Godadka shinnida"), broken between words and never hyphenated; only a longer name is cut at its end. The
        // grid gives each row the height of its tallest tile.
        label.setMaxLines(TILE_NAME_LINES);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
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
            final String key = AirFocusKeep.key(KEY_SWATCH, index);
            flow.addView(AirFocusKeep.mark(AirColoursActivity.swatch(this, swatches[i][side], chosen == i,
                                                                     () -> changed(key, () -> model.pickSwatch(index))),
                                           key));
        }
        flow.addView(AirFocusKeep.mark(AirColoursActivity.pill(
                this, getString(R.string.air_colours_other_colour), chosen < 0 ? model.otherStart() : null, chosen < 0,
                () -> AirColoursActivity.colourSheet(this, model.otherStart(),
                                                     picked -> changed(KEY_OTHER, () -> model.pickOther(picked)))),
                                       KEY_OTHER));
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
            if (KqBackground.KEY_BLUR.equals(settings[i]) && !model.canBlur())
            {
                // After Apply the blur is the file's: choosing the photo again is the way to change it.
                rows[i] = blurAgain();
                continue;
            }
            rows[i] = sliderRow(settings[i], shown);
        }
        // KHANDAQ (redesign v2, C11): one card per setting, as the kit draws its sliders, 8 apart.
        final LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        for (final View row : rows)
        {
            final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
            params.topMargin = cards.getChildCount() == 0 ? 0
                                                          : getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            cards.addView(AirScreenKit.plateOf(this, row), params);
        }
        return cards;
    }

    /** "To change the blur, choose the photo again", in the place of the Blur slider. */
    @NonNull
    private View blurAgain()
    {
        final Resources res = getResources();
        final TextView line = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink_2);
        line.setText(R.string.air_wallpaper_blur_again);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        line.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                                res.getDimensionPixelSize(R.dimen.kq_space_12));
        return line;
    }

    /** A setting's range and its step (backgrounds.ranges, backgrounds.steps): low, high, step. */
    @NonNull
    static double[] rangeOf(@NonNull final String setting)
    {
        switch (setting)
        {
            case KqBackground.SETTING_DIM:
                return new double[]{KqBackgroundTokens.DIM_RANGE[0], KqBackgroundTokens.DIM_RANGE[1],
                                    KqBackgroundTokens.STEP_DIM};
            case KqBackground.KEY_BLUR:
                return new double[]{KqBackgroundTokens.BLUR_RANGE[0], KqBackgroundTokens.BLUR_RANGE[1],
                                    KqBackgroundTokens.STEP_BLUR};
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

    private static double valueOf(@NonNull final String setting, @NonNull final KqBackground.Background chosen,
                                  @NonNull final String side)
    {
        switch (setting)
        {
            case KqBackground.SETTING_DIM:
                return chosen.dim(side);
            case KqBackground.KEY_BLUR:
                return chosen.blur;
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
        return progressOf(setting, background, AppearanceDocument.VARIANT_LIGHT);
    }

    /** As {@link #progressOf(String, KqBackground.Background)}, a photo's Dim on a side (the side in force). */
    static int progressOf(@NonNull final String setting, @NonNull final KqBackground.Background background,
                          @NonNull final String side)
    {
        final double[] range = rangeOf(setting);
        return (int) Math.round((valueOf(setting, background, side) - range[0]) / range[2]);
    }

    private void pick(@NonNull final String setting, final double value)
    {
        switch (setting)
        {
            case KqBackground.SETTING_DIM:
                model.pickDim(value);
                break;
            case KqBackground.KEY_BLUR:
            {
                final KqBackground.Background before = model.written();
                model.pickBlur((int) Math.round(value));
                if (before.photo != null && model.written().blur != before.blur)
                {
                    // The preview blurred again off the main thread, its samples taken again; the ring meanwhile
                    // (showChoice draws the tile again after the pick).
                    work.blur(before.photo, model.written().blur);
                }
                break;
            }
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
        slider.setProgress(progressOf(setting, chosen, model.sideInForce()));
        sliders.put(setting, slider);
        AirFocusKeep.mark(slider, KEY_SETTING + setting);
        slider.setProgressTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_switch_on)));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_line_strong)));
        slider.setThumbTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink)));
        slider.setContentDescription(name);
        final Runnable show = () -> {
            final String text = AirWallpapers.number(this, setting, range[0] + slider.getProgress() * range[2]);
            // KHANDAQ (APP-15 level 5h): the value shown, an earlier drawing's when it read the same (buildAt).
            AirFocusKeep.standing(value).setText(AirUi.isolatedValue(this, text));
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

        // KHANDAQ (redesign v2, C11 Wallpaper; main, 17.12.2026): the kit's minus and plus at the ends of the slider,
        // pictures only (the kit's aria-hidden), the low end at the start in either direction.
        final LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setGravity(Gravity.CENTER_VERTICAL);
        track.addView(sliderEnd(R.drawable.kq_ic_minus));
        final LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(
                0, res.getDimensionPixelSize(R.dimen.kq_size_target_android), 1f);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        sliderParams.setMarginStart(gap);
        sliderParams.setMarginEnd(gap);
        track.addView(slider, sliderParams);
        track.addView(sliderEnd(R.drawable.kq_ic_plus));

        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        row.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_12), side,
                               res.getDimensionPixelSize(R.dimen.kq_space_4));
        row.addView(line, AirScreenKit.matchWidth());
        row.addView(track, AirScreenKit.matchWidth());
        return row;
    }

    /** A glyph at an end of a slider: the kit's minus or plus, 16, in the second ink; TalkBack leaves it out. */
    @NonNull
    private View sliderEnd(@DrawableRes final int glyph)
    {
        final android.widget.ImageView end = new android.widget.ImageView(this);
        end.setImageResource(glyph);
        androidx.core.widget.ImageViewCompat.setImageTintList(
                end, ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink_2)));
        end.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int size = getResources().getDimensionPixelSize(R.dimen.kq_size_icon_small);
        end.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return end;
    }

    // ---- the bar of Apply and Cancel ----

    /** The bar of part 2 at the bottom, on the raised ground: Cancel at the start, Apply at the end. */
    private void buildBar()
    {
        bar = findViewById(R.id.air_screen_bottom);
        bar.removeAllViews();
        bar.setBackgroundColor(AirUi.color(this, R.color.kq_raised));
        final TextView cancel = AirScreenKit.button(this, getString(R.string.cancel), false);
        cancel.setOnClickListener(v -> barGoes(this::cancelChoice));
        // KHANDAQ (redesign v2, C11): Apply as the kit's main button, in the accent with its check.
        final AirGlyphButton apply = AirScreenKit.accentButton(this, getString(R.string.air_theme_apply),
                                                               R.drawable.kq_ic_check);
        apply.setOnClickListener(v -> apply());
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
    static final class Grid extends ViewGroup implements AirFocusKeep.PlainGroup
    {
        Grid(@NonNull final Context context)
        {
            super(context);
        }

        private int columns(final int width)
        {
            return columns(width, getResources().getDimensionPixelSize(R.dimen.kq_size_theme_card), gap());
        }

        /** Three columns at least, more where tiles of `least` fit `gap` apart. */
        static int columns(final int width, final int least, final int gap)
        {
            return Math.max(3, (width + gap) / (least + gap));
        }

        /** The width of a tile in a grid `width` wide: its columns share the width less their gaps. */
        static int cell(final int width, final int least, final int gap)
        {
            final int columns = columns(width, least, gap);
            return Math.max(0, (width - gap * (columns - 1)) / columns);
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
            final int cell = cell(width, getResources().getDimensionPixelSize(R.dimen.kq_size_theme_card), gap);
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
            final int cell = cell(width, getResources().getDimensionPixelSize(R.dimen.kq_size_theme_card), gap);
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

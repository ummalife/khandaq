package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;

import org.json.JSONObject;
import org.khandaq.messenger.R;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail", "Applying"): the preview of an imported
 * appearance, from a file chosen with Import appearance or a link of kind a (scanned, or opened from outside through
 * the router). The file is read off the main thread, a ring standing meanwhile; a refusal says its words in the line of
 * the screen. A look read is drawn as Apply would write it and as this device will draw it then (task 56, level 5):
 * the header of a conversation on its bars over the conversation of the theme screens on its wallpaper, one element
 * for TalkBack, then two rows of the chat list in its density on its screens, in its palette on the side its mode
 * shows here, in its text settings; the warnings of a person's colours with Fix and Keep, those of its bars and
 * screens among them, a warning of the screens that holds Apply with the line that they keep the theme's background
 * until it is fixed; the line of what Apply replaces and, when its photo did not travel, the line that the wallpaper
 * stays. Nothing is written until Apply, which waits for a colour that cannot be read but for the screens (their side
 * keeps the theme's); Cancel, Back and leaving put nothing in place. Apply replaces the look as a whole, and the screen
 * under this one is made again in it (ProfileAppearance.takeRemake). Fix and Keep of a warning keep the focus as in
 * Your colours (APP-15 level 5; docs/PARITY-settings.md, "Where the focus stays"): on the warning now in their place,
 * else on the preview, a keyboard's waiting for the fixes to come to a Fix.
 */
public final class AirAppearanceImportActivity extends AirScreenActivity implements KqLookWork.Listener
{
    private static final String TAG = "trifa.AirLookImport";
    static final String EXTRA_LINK = "org.khandaq.messenger.APPEARANCE_LINK";
    /** The names of the rows of the chat list in the preview: a sample of the list, not translated. */
    static final String[] ROW_NAMES = {"Amina", "Yusuf"};
    /** KHANDAQ (APP-15 level 5): the keys of the preview and of each warning by its place (AirFocusKeep). */
    private static final String KEY_PREVIEW = "import:preview";
    private static final String KEY_WARNING = "import:warning";

    private KqLookWork work;
    /** The look as Apply would write it: what was read, with the fixes of its colours made here. */
    @Nullable
    private Map<String, Object> look;
    /** The warnings of the look's colours (a person's colours only), with their fixes. */
    @Nullable
    private AirColours colours;
    private final ExecutorService fixes = Executors.newSingleThreadExecutor();
    /** KHANDAQ (APP-15): the table of the preview's palette, one for the screen, a new palette written in it. */
    private final KqCustomColours.Preview previewTable = new KqCustomColours.Preview();
    @Nullable
    private LinearLayout warnings;
    private LinearLayout bar;
    private TextView applyButton;
    private TextView waits;
    private boolean applyFailed;
    /**
     * Where the focus goes as the fixes come after a Fix or a Keep made while they were worked out (focusAt): a
     * keyboard's then waited on a Keep or the preview, the warning in that place having no Fix yet, and TalkBack's on
     * its words; null for none. It goes there only while the focus still stands where it was given (afterWait).
     */
    @Nullable
    private String[] focusWaits;

    /** The preview of a file chosen with the system's "open"; its address readable by this screen. */
    @NonNull
    static Intent forFile(@NonNull final Context context, @NonNull final Uri uri)
    {
        return new Intent(context, AirAppearanceImportActivity.class).setData(uri)
                                                                     .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    /** The preview of a link of kind a, from the router (any context). */
    @NonNull
    static Intent forLink(@NonNull final Context context, @NonNull final String link)
    {
        return new Intent(context, AirAppearanceImportActivity.class).putExtra(EXTRA_LINK, link);
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_appearance_import;
    }

    @Override
    protected boolean takesRemake()
    {
        // The look applied here is for the screen under this one, which comes to the front as this one goes.
        return false;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        work = new ViewModelProvider(this).get(KqLookWork.class);
        if (work.state() == KqLookWork.State.APPLIED)
        {
            // Made again by the new mode while it went: the look is in place, the screen goes.
            finish();
            return;
        }
        work.listen(this);
        buildBar();
        if (work.state() == KqLookWork.State.IDLE)
        {
            final Intent intent = getIntent();
            final String link = intent == null ? null : intent.getStringExtra(EXTRA_LINK);
            final Uri uri = intent == null ? null : intent.getData();
            final int longest = KqPhotoPictures.screenLongest(this);
            if (link != null)
            {
                work.readLink(link, longest);
            }
            else if (uri != null)
            {
                work.readFile(getContentResolver(), uri, longest);
            }
            else
            {
                finish();
                return;
            }
        }
        build();
    }

    @Override
    protected void onStop()
    {
        // Leaving puts nothing in place: an Apply under way writes nothing.
        if (!isChangingConfigurations() && work != null)
        {
            work.cancelApply();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy()
    {
        fixes.shutdownNow();
        if (work != null)
        {
            work.listen(null);
        }
        super.onDestroy();
    }

    // ---- the work ----

    @Override
    public void changed()
    {
        if (!isDestroyed())
        {
            build();
        }
    }

    @Override
    public void applied(@Nullable final String choice, final boolean failed)
    {
        if (choice != null)
        {
            // The look is in place: the screen under this one is made again in it as it comes to the front.
            finish();
            return;
        }
        applyFailed = failed;
        if (!isDestroyed())
        {
            build();
        }
    }

    // ---- the screen ----

    private void build()
    {
        column.removeAllViews();
        warnings = null;
        switch (work.state())
        {
            case READY:
            case APPLYING:
                buildPreview();
                break;
            case REFUSED:
            {
                final TextView words = AirScreenKit.body(this, getString(refusalWords(work.code())));
                words.setTextColor(AirUi.color(this, R.color.kq_danger));
                AirScreenKit.addSection(column, null, null, words);
                break;
            }
            default:
                AirScreenKit.addSection(column, null, null, ring());
                break;
        }
        showBar();
    }

    /** The words of a refusal of a file (design/DESIGN.md, the table of refusals); a link's are those of a file. */
    @StringRes
    static int refusalWords(@Nullable final String code)
    {
        if (KqExchange.TOO_LARGE.equals(code))
        {
            return R.string.air_appearance_refused_too_large;
        }
        if (KqExchange.NOT_APPEARANCE.equals(code))
        {
            return R.string.air_appearance_refused_not_appearance;
        }
        if (KqExchange.NEWER.equals(code) || KhandaqLink.CODE_UNSUPPORTED_VERSION.equals(code)
            || KhandaqLink.CODE_UNSUPPORTED_KIND.equals(code))
        {
            return R.string.air_appearance_refused_newer;
        }
        if (KqExchange.PHOTO.equals(code))
        {
            return R.string.air_appearance_refused_photo;
        }
        return R.string.air_appearance_refused_damaged;
    }

    /** The ring while the file is read: 24 dp in ink, in the middle of the column. */
    @NonNull
    private View ring()
    {
        final FrameLayout frame = new FrameLayout(this);
        final ProgressBar ring = new ProgressBar(this);
        ring.setIndeterminate(true);
        ring.setIndeterminateTintList(ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink)));
        final int size = getResources().getDimensionPixelSize(R.dimen.kq_space_24);
        frame.addView(ring, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        final int edge = getResources().getDimensionPixelSize(R.dimen.kq_space_24);
        frame.setPadding(0, edge, 0, edge);
        return frame;
    }

    /**
     * The look as Apply would write it into the document {@code device} (the open profile's), read as this phone reads
     * its own document: what the preview draws, its text settings among it.
     */
    @NonNull
    static AppearanceDocument previewDocument(@Nullable final JSONObject device, @NonNull final Map<String, Object> look,
                                              @Nullable final String photoId, @Nullable final String[] samples)
    {
        final JSONObject written = KqExchange.applyLook(device, look, photoId, samples);
        final AppearanceDocument document = AppearanceDocument.read(written.toString());
        return document != null ? document : new AppearanceDocument();
    }

    /**
     * The warnings of a look's colours, with Fix and Keep, as Your colours shows them: those of the person's colours of
     * {@code document} (a preview's) on both sides, every seed of each (task 56, level 5: its bars and screens among
     * them), edited on the side drawn ({@code night}); null for an authored theme, which has none.
     */
    @Nullable
    static AirColours coloursOf(@NonNull final AppearanceDocument document, final boolean night)
    {
        if (!AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return null;
        }
        return new AirColours(new ProfileAppearance.Opening(
                document.theme(false).base, document.everySeed(AppearanceDocument.VARIANT_LIGHT),
                document.everySeed(AppearanceDocument.VARIANT_DARK), document.black()), night);
    }

    /**
     * Task 56 (level 5): the line under the preview of a look whose person's colours hold screens, where this device
     * draws no screens of a person (Android 8 to 10, KqCustomColours.drawsScreens): that its screens keep the theme's
     * background, the line of Your colours; or 0.
     */
    @StringRes
    static int screensNote(@NonNull final AppearanceDocument document)
    {
        if (KqCustomColours.drawsScreens() || !AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return 0;
        }
        return document.everySeed(AppearanceDocument.VARIANT_LIGHT).containsKey(KqDerive.SEED_SCREENS)
               || document.everySeed(AppearanceDocument.VARIANT_DARK).containsKey(KqDerive.SEED_SCREENS)
               ? R.string.air_colours_screens_not_drawn : 0;
    }

    /**
     * Task 56 (level 5, Q1 of the import): the line under a warning, where this device draws a person's screens: under
     * one of the screens that holds Apply, that they keep the theme's background until it is fixed, Apply passing it
     * (AirColours.importWaits); or 0.
     */
    @StringRes
    static int lineNote(@NonNull final AirColours.Line line)
    {
        return KqCustomColours.drawsScreens() && line.holdsScreensBack() ? R.string.air_appearance_screens_until_fixed
                                                                         : 0;
    }

    private void buildPreview()
    {
        final Map<String, Object> read = work.look();
        if (read == null)
        {
            return;
        }
        if (look == null)
        {
            look = read;
        }
        final AppearanceDocument document = previewDocument(ProfileAppearance.documentJson(), look, work.photoId(),
                                                            work.samples());
        final boolean night = ProfileAppearance.nightOf(ProfileAppearance.choiceOf(document.mode()),
                                                        systemNightOfSystem());
        final AppearanceDocument.Theme theme = document.theme(systemNightOfSystem());
        // As the app will draw the look once applied (task 56, level 5): every seed, its screens where this device
        // draws them and no warning of theirs holds Apply, and its bars; null for an authored theme.
        final KqDerive.Palette drawn = ProfileAppearance.drawnOf(document, theme.variant);
        final int[] palette = drawn != null ? drawn.colors : KqDerive.themePalette(theme.base, theme.variant).colors;
        // A look with a person's colours draws them on every role of its preview on Android 11 and later (APP-15);
        // an authored theme's stays on its overlay.
        final Context themed = new KqPalette.Themed(this, KqPalette.overlay(theme.base, theme.variant), night,
                                                    drawn != null ? palette : null)
                .bars(drawn != null ? drawn.bars : null).lay(previewTable).everyRole();
        if (colours == null || !AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            // Made once per look: a Fix changes the model, and the look follows it (fixAt()).
            colours = coloursOf(document, night);
        }
        warnings = new LinearLayout(this);
        warnings.setOrientation(LinearLayout.VERTICAL);
        final int note = screensNote(document);
        AirScreenKit.addSection(column, null, null, conversation(themed, document, palette, theme.variant),
                                rows(themed, document.density()),
                                note != 0 ? AirScreenKit.body(this, getString(note)) : null, warnings);
        final TextView replaces = AirScreenKit.body(this, getString(R.string.air_appearance_apply_replaces));
        final TextView stays = KqExchange.photoLeftBehind(look)
                               ? AirScreenKit.body(this, getString(R.string.air_appearance_photo_not_included))
                               : null;
        TextView failed = null;
        if (applyFailed)
        {
            failed = AirScreenKit.body(this, getString(R.string.air_appearance_refused_photo));
            failed.setTextColor(AirUi.color(this, R.color.kq_danger));
        }
        AirScreenKit.addSection(column, null, null, replaces, stays, failed);
        showWarnings();
        askFixes();
    }

    /** Whether the system draws dark now: the side a look of mode "system" shows on this phone. */
    private static boolean systemNightOfSystem()
    {
        return ProfileAppearance.nightOf(Resources.getSystem().getConfiguration());
    }

    /**
     * The card of the conversation: the header of a conversation (AirColoursActivity.previewHeader, on the look's bars
     * or as its theme draws that header), then the conversation of the theme screens (AirTextPreview) in the look's
     * palette and text settings, over its wallpaper: the picture that came with it, or this phone's own when the
     * look's photo stays behind. For TalkBack one element, "Preview", and one stop for a keyboard, as the conversation
     * alone was.
     */
    @NonNull
    private View conversation(@NonNull final Context themed, @NonNull final AppearanceDocument document,
                              @NonNull final int[] palette, @NonNull final String side)
    {
        final Resources res = getResources();
        final LinearLayout card = new LinearLayout(themed);
        card.setOrientation(LinearLayout.VERTICAL);
        card.addView(AirColoursActivity.previewHeader(themed), AirScreenKit.matchWidth());
        final FrameLayout ground = new FrameLayout(themed);
        final int edge = res.getDimensionPixelSize(R.dimen.kq_space_8);
        ground.setPadding(0, edge, 0, edge);
        ground.addView(new AirTextPreview(themed, document), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final KqBackground.Background background = document.background();
        final android.graphics.Bitmap picture = KqExchange.travelled(look) ? work.picture()
                                                : KqExchange.photoLeftBehind(look) ? work.own() : null;
        ground.setBackground(new KqWallpaper(background, palette, side, res.getDisplayMetrics().density, picture));
        card.addView(ground, AirScreenKit.matchWidth());
        final float radius = res.getDimension(R.dimen.kq_radius_card);
        card.setOutlineProvider(new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View v, final Outline outline)
            {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        card.setClipToOutline(true);
        AirColoursActivity.oneElement(card, getString(R.string.air_settings_text_preview));
        return AirFocusKeep.mark(card, KEY_PREVIEW);
    }

    /** Two rows of the chat list in the look's density, on the ground of its list: its screens (task 56, level 5). */
    @NonNull
    private View rows(@NonNull final Context themed, @NonNull final String density)
    {
        final LinearLayout list = new LinearLayout(themed);
        list.setOrientation(LinearLayout.VERTICAL);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(getResources().getDimension(R.dimen.kq_radius_card));
        fill.setColor(AirUi.color(themed, R.color.kq_surface));
        list.setBackground(fill);
        list.setClipToOutline(true);
        list.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final LayoutInflater inflater = LayoutInflater.from(themed);
        // Our messages of the conversation above as the last of each chat, at its clock (AirTranscript.timeText).
        final int[] lines = {2, 1};
        for (int i = 0; i < ROW_NAMES.length; i++)
        {
            final View row = inflater.inflate(R.layout.air_row, list, false);
            row.setClickable(false);
            row.setLongClickable(false);
            row.setFocusable(false);
            final AirTileView tile = row.findViewById(R.id.air_row_tile);
            tile.bind(AirTileView.Kind.PERSON, ROW_NAMES[i], i * 3 + 2);
            ((TextView) row.findViewById(R.id.air_row_name)).setText(ROW_NAMES[i]);
            final AirTextPreview.Line line = AirTextPreview.LINES[lines[i]];
            final String words = AirTextPreview.words(themed, line);
            ((TextView) row.findViewById(R.id.air_row_preview)).setText(words);
            ((TextView) row.findViewById(R.id.air_row_time)).setText(
                    AirTranscript.timeText(themed, AirTextPreview.message(lines[i], line, words), line.ours));
            for (final int id : new int[]{R.id.air_row_delivery, R.id.air_row_transit,
                                          R.id.air_row_reaction, R.id.air_row_mention, R.id.air_row_unread,
                                          R.id.air_row_pin})
            {
                final View part = row.findViewById(id);
                if (part != null)
                {
                    part.setVisibility(View.GONE);
                }
            }
            AirAdapter.showDensity(row, density);
            list.addView(row, AirScreenKit.matchWidth());
        }
        return list;
    }

    // ---- the warnings of a person's colours ----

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
            if (colours != null)
            {
                int place = 0;
                for (final AirColours.Line line : colours.lines())
                {
                    fresh.addView(warningRow(line, place++), AirScreenKit.matchWidth());
                }
            }
            AirFocusKeep.redraw(warnings, fresh);
        }
        showBar();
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
        words.setText(AirColoursActivity.lineText(this, line));
        AirFocusKeep.mark(words, AirFocusKeep.key(KEY_WARNING, place));
        row.addView(words, AirScreenKit.matchWidth());
        final int note = lineNote(line);
        if (note != 0)
        {
            // What Apply leaves of the screens on that side until a Fix, read with its warning as one.
            final TextView after = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
            after.setText(note);
            after.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            words.setContentDescription(words.getText() + SpokenJoin.of(this).sentences + after.getText());
            row.addView(after, AirScreenKit.matchWidth());
        }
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
     * Fix of the warning now in {@code place}: the colour of each side on its line becomes its fix, in the look Apply
     * writes; the preview follows, and the focus comes to the warning now in that place.
     */
    private void fixAt(final int place)
    {
        final AirColours.Line line = lineAt(place);
        if (colours == null || look == null || line == null)
        {
            return;
        }
        colours.fix(line);
        look = KqExchange.withCustom(look, colours.base, colours.light(), colours.dark());
        build();
        focusAt(place);
    }

    /**
     * Keep of the warning now in {@code place}: it goes until its colour changes, and the focus comes to the warning
     * now in that place.
     */
    private void keepAt(final int place)
    {
        final AirColours.Line line = lineAt(place);
        if (colours != null && line != null)
        {
            colours.keep(line);
        }
        showWarnings();
        focusAt(place);
    }

    /** KHANDAQ (APP-15 level 5g): the warning now shown in {@code place}, as a Fix or a Keep there is pressed. */
    @Nullable
    private AirColours.Line lineAt(final int place)
    {
        final List<AirColours.Line> lines = colours != null ? colours.lines() : null;
        return lines != null && place >= 0 && place < lines.size() ? lines.get(place) : null;
    }

    /**
     * KHANDAQ (APP-15 level 5, accessibility A-20): the focus a warning's Fix or Keep took away, given to the warning
     * now in its {@code place} once the screen is laid out (warningPlace). While the fixes are worked out no warning
     * has a Fix: a keyboard's focus then waits on the Keep of that warning or on the preview, and comes to its Fix as
     * they come (askFixes).
     */
    private void focusAt(final int place)
    {
        final String[] keys = warningPlace(place);
        focusWaits = colours != null && !colours.fixesKnown() ? keys : null;
        AirFocusKeep.restore(findViewById(R.id.air_screen_root), keys);
    }

    /**
     * Where the focus goes once a warning's Fix or Keep took it away, as in Your colours: the warning now in its
     * {@code place}, its words for TalkBack, its Fix or Keep for a keyboard; with none left there, the preview above
     * the warnings, from which TalkBack reads on through those left to what Apply replaces.
     */
    @NonNull
    private static String[] warningPlace(final int place)
    {
        final String warning = AirFocusKeep.key(KEY_WARNING, place);
        return new String[]{warning, warning + ":fix", warning + ":keep", KEY_PREVIEW};
    }

    @NonNull
    private static LinearLayout.LayoutParams wrap(final int marginStart)
    {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(marginStart);
        return params;
    }

    /** The fixes of the colours now shown, worked out apart; the warnings take them when they come. */
    private void askFixes()
    {
        final AirColours model = colours;
        final AirColours.Job job = model == null ? null : model.job();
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
                    Log.i(TAG, "fixes:EE");
                    return;
                }
                runOnUiThread(() -> {
                    if (!isDestroyed() && model == colours && model.take(job))
                    {
                        // KHANDAQ (APP-15 level 5, 5g; accessibility A-20): the focus stays on the control holding
                        // it, and one that waits where focusAt gave it comes to the Fix; drawn again in place, the
                        // control holding it stays, and TalkBack says nothing again.
                        final View screen = findViewById(R.id.air_screen_root);
                        final String[] keys = AirFocusKeep.afterWait(screen, focusWaits);
                        focusWaits = null;
                        showWarnings();
                        AirFocusKeep.restoreInPlace(screen, keys);
                    }
                });
            });
        }
        catch (RejectedExecutionException e)
        {
            Log.i(TAG, "askFixes:EE");
        }
    }

    // ---- the bar of Cancel and Apply ----

    /** The bar at the bottom, on the raised ground: Cancel at the start, Apply at the end. */
    private void buildBar()
    {
        bar = findViewById(R.id.air_screen_bottom);
        bar.removeAllViews();
        bar.setBackgroundColor(AirUi.color(this, R.color.kq_raised));
        waits = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        waits.setText(R.string.air_colours_fix_first);
        waits.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        waits.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final TextView cancel = AirScreenKit.button(this, getString(R.string.cancel), false);
        cancel.setOnClickListener(v -> {
            work.cancelApply();
            finish();
        });
        applyButton = AirScreenKit.button(this, getString(R.string.air_theme_apply), true);
        applyButton.setOnClickListener(v -> {
            if (look != null && (colours == null || !colours.importWaits()))
            {
                applyFailed = false;
                work.apply(look);
            }
        });
        bar.addView(waits, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams row = AirScreenKit.matchWidth();
        row.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        bar.addView(AirScreenKit.buttonRow(this, cancel, applyButton), row);
    }

    /**
     * The bar while a look is shown; Apply waits while a colour cannot be read, but for the screens
     * (AirColours.importWaits), and while Apply works.
     */
    private void showBar()
    {
        if (bar == null)
        {
            return;
        }
        final KqLookWork.State state = work.state();
        final boolean shown = state == KqLookWork.State.READY || state == KqLookWork.State.APPLYING;
        final boolean blocked = colours != null && colours.importWaits();
        bar.setVisibility(shown ? View.VISIBLE : View.GONE);
        applyButton.setEnabled(state == KqLookWork.State.READY && !blocked);
        waits.setVisibility(blocked ? View.VISIBLE : View.GONE);
        ViewCompat.setStateDescription(applyButton, blocked ? getString(R.string.air_colours_fix_first) : null);
    }
}

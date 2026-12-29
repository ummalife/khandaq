package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.LayoutRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, Air): the frame of a screen reached from settings or a dossier, as
 * AirScrollController on iOS. The header carries the way back and the title; the screen fills one
 * scrolling column with AirScreenKit sections. The system bars take the page colour, so the screen
 * reads as one surface from edge to edge in both themes.
 * <p>
 * KHANDAQ (task 56, PARITY APP-15, Android level 4): on a person's bars a closed header is a bar (AirBars): its
 * ground, its title and second line, its way back and its actions, and the status bar over it take their roles of
 * the bar; the page under it keeps its ground.
 */
abstract class AirScreenActivity extends KqActivity
{
    /** The column the screen fills; 16dp from the sides, centred at the text measure on a wide window. */
    protected LinearLayout column;

    @StringRes
    protected abstract int screenTitle();

    /**
     * The layout of the screen: air_screen, or for a screen that is one list (AirLongTextActivity) a layout with
     * the same root, header and bottom bar around the list in place of the column.
     */
    @LayoutRes
    protected int screenLayout()
    {
        return R.layout.air_screen;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        if (beforeProfile())
        {
            ProfileAppearance.beforeProfile(this);
        }
        super.onCreate(savedInstanceState);
        setContentView(screenLayout());
        // Edge to edge (targetSdk 35 and later): the header clears the status bar and the bottom bar
        // the keyboard, as in the conversation.
        ViewUtil.applyImeBottomInsets(this);
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        setSupportActionBar(toolbar);
        final ActionBar bar = getSupportActionBar();
        if (bar != null)
        {
            bar.setDisplayHomeAsUpEnabled(true);
            bar.setTitle(screenTitle());
        }
        final int ink = AirBars.colour(this, AirBars.INK, R.color.kq_ink);
        toolbar.setTitleTextAppearance(this, R.style.TextAppearance_KQ_Air_BarTitle);
        toolbar.setTitleTextColor(ink);
        // KHANDAQ (redesign v2, C02): the kit's way back and its title's place, as the header over Settings has them.
        AirScreenKit.kitBar(toolbar, bar);
        if (!headerRule())
        {
            toolbar.setBackgroundColor(AirUi.color(this, R.color.kq_bg));
        }
        AirBars.ground(toolbar, this, AirBars.BAR);
        column = findViewById(R.id.air_screen_column);
        keepTextMeasure(findViewById(R.id.air_screen_root), column, findViewById(R.id.air_screen_bottom));
        styleWindow();
    }

    /**
     * Whether the header is closed, the kit's bar (redesign v2): a band of the surface over the page's ground,
     * the system bars on the same surface; content the keyboard lifts slides under its edge. False keeps an
     * open header on the page's ground, as the first-launch and sign-in pages had it before their redesign.
     */
    protected boolean headerRule()
    {
        return true;
    }

    /**
     * KHANDAQ (task 56, level 4): the person's bars of the screen, while its header is closed: an open header stands
     * on the page's ground and draws none.
     */
    @Nullable
    @Override
    public int[] customBars()
    {
        final int[] bars = super.customBars();
        return bars != null && headerRule() ? bars : null;
    }

    /**
     * KHANDAQ (task 16, stage 2): whether this page comes before a profile is open (the first launch, the sign-in):
     * it then follows the system's light or dark whatever a profile chose (ProfileAppearance.beforeProfile).
     */
    protected boolean beforeProfile()
    {
        return false;
    }

    @Override
    public boolean onSupportNavigateUp()
    {
        getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    /**
     * KHANDAQ (redesign v2): a word action at the end of the bar, as the kit's Done: in the action colour, at least
     * 48dp high, after the title in every direction.
     */
    protected TextView barLink(@StringRes final int words, final Runnable onTap)
    {
        final TextView link = AirScreenKit.linkButton(this, getString(words), 0);
        link.setOnClickListener(v -> onTap.run());
        // KHANDAQ (task 56, level 4): on a person's bars, the bar's accent on its plate and ring.
        AirBars.textButton(link, this, AirBars.ACCENT);
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        toolbar.addView(link, new Toolbar.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                       Gravity.END | Gravity.CENTER_VERTICAL));
        return link;
    }

    /**
     * KHANDAQ (redesign v2): an action of the header as a glyph at the end of the bar (AirScreenKit.BarAction): the
     * glyph, the words TalkBack says, what a tap does. A screen has none unless it asks for one.
     */
    protected ImageButton barIcon(@DrawableRes final int glyph, @StringRes final int label, final Runnable onTap)
    {
        return AirScreenKit.putBarIcon(findViewById(R.id.air_screen_toolbar),
                                       new AirScreenKit.BarAction(glyph, label, onTap));
    }

    /**
     * KHANDAQ (redesign v2, W4): one more action of the header beside the ones it has (AirScreenKit.addBarIcon): the
     * first one added stands at the very end of the bar.
     */
    protected ImageButton addBarIcon(@DrawableRes final int glyph, @StringRes final int label, final Runnable onTap,
                                     @IdRes final int id)
    {
        return AirScreenKit.addBarIcon(findViewById(R.id.air_screen_toolbar),
                                       new AirScreenKit.BarAction(glyph, label, onTap), id);
    }

    /**
     * KHANDAQ (redesign v2, W4): the line under the bar's title, as the kit's Members has its counts: caption in the
     * second ink; null for none.
     */
    protected void setBarSubtitle(@Nullable final CharSequence line)
    {
        final Toolbar toolbar = findViewById(R.id.air_screen_toolbar);
        toolbar.setSubtitleTextAppearance(this, R.style.TextAppearance_KQ_Caption);
        toolbar.setSubtitleTextColor(AirBars.colour(this, AirBars.INK_2, R.color.kq_ink_2));
        toolbar.setSubtitle(line);
    }

    /** A toast over this screen. */
    protected void toast(@StringRes final int text)
    {
        AirToast.show(findViewById(R.id.air_screen_root), getString(text));
    }

    /**
     * On a tablet, or a phone on its side, the column and the bar under it keep the text measure of
     * the design (kq_size_text_measure) in the middle of the window instead of running edge to edge;
     * a window narrower than the measure keeps its 16dp sides.
     */
    protected static void keepTextMeasure(final View host, final View... columns)
    {
        final int measure = host.getResources().getDimensionPixelSize(R.dimen.kq_size_text_measure);
        final int least = host.getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        host.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            final int side = Math.max(least, (right - left - measure) / 2);
            for (final View column : columns)
            {
                if (column != null && (column.getPaddingStart() != side || column.getPaddingEnd() != side))
                {
                    column.setPaddingRelative(side, column.getPaddingTop(), side, column.getPaddingBottom());
                }
            }
        });
    }

    /**
     * The system bars in the header's colour: the surface under a closed header, the page's ground under an open
     * one. Edge to edge (Android 15 and later) the bars are clear over the content frame, whose padding
     * (ViewUtil.applyImeBottomInsets) shows its background there, so the frame takes the same colour.
     */
    @SuppressWarnings("deprecation")
    private void styleWindow()
    {
        final int ground = AirUi.color(this, headerRule() ? R.color.kq_surface : R.color.kq_bg);
        styleBars(this, ground);
        final View frame = findViewById(android.R.id.content);
        if (frame != null)
        {
            frame.setBackgroundColor(ground);
        }
        // KHANDAQ (task 56, level 4): on a person's bars the status bar takes the bar of the header under it, its icons
        // the bar's side whatever the mode; the navigation bar stays on the surface, as the page's bottom. Edge to edge
        // the frame paints the two strips (AirBarStrips).
        final int[] bars = KqPalette.barsOf(this);
        if (bars != null)
        {
            final int bar = bars[KqDerive.barIndex(AirBars.BAR)];
            final Window window = getWindow();
            window.setStatusBarColor(bar);
            WindowCompat.getInsetsController(window, window.getDecorView())
                        .setAppearanceLightStatusBars(AirBars.light(bar));
            if (frame != null)
            {
                frame.setBackground(new AirBarStrips(frame, bar, ground));
            }
        }
    }

    /**
     * Both system bars on {@code ground}, their icons dark in the light theme and light in the dark one. A screen of
     * the app that cannot extend this one calls it itself (FriendSelectSingleActivity, a list activity): the theme
     * puts both on the surface, not on the ground of a page.
     */
    @SuppressWarnings("deprecation")
    static void styleBars(final Activity activity, @ColorInt final int ground)
    {
        final boolean night = HelperGeneric.is_nightmode_active(activity);
        final Window window = activity.getWindow();
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(!night);
        bars.setAppearanceLightNavigationBars(!night);
    }
}

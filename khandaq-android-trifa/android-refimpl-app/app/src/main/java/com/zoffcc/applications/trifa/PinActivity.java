package com.zoffcc.applications.trifa;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.DimenRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.StyleRes;
import androidx.appcompat.app.ActionBar;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

import java.security.GeneralSecurityException;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import javax.crypto.Cipher;

/**
 * KHANDAQ PIN screen. A LOCAL UI gate: it never touches DB encryption or DbSecretKeyStorage; the database
 * still opens with its own key. Three modes via the {@link #EXTRA_MODE} extra:
 * <ul>
 * <li>MODE_SET, from Password and PIN: a new lock, its PIN entered and repeated, then the lock vault made
 * (LockSession.make). Six digits unless {@link #EXTRA_FORMAT} says 4 digits or a password (7.2). Returns
 * RESULT_OK only after a successful set, so the caller enables the lock only then.</li>
 * <li>MODE_UNLOCK, from {@link AppLockHelper} after a background timeout, or on a not yet unlocked fresh
 * process: the PIN to return to the app. Back does nothing here.</li>
 * <li>MODE_CHANGE, from Password and PIN: the current PIN, then a new one entered and repeated (13.3).</li>
 * <li>MODE_BIOMETRIC, from Settings > Privacy > Lock: the current PIN, then the system's prompt, which seals the main
 * space's slot into lock/bio.bin (task 18, A5; 9.1).</li>
 * <li>MODE_FORMAT, from Settings > Privacy > Lock: the current PIN in the format in force, then a new one in the format
 * of {@link #EXTRA_FORMAT}, entered and repeated; the vault is made again in it with the same space key (7.2, 13.3).</li>
 * </ul>
 * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 6, 7, 14): the lock is the vault's. The input is the vault's format: 4
 * or 6 cells with the keypad, which submits at the last digit, or a password field, which submits with Enter; a PIN of
 * the builds before the vault is 4 digits, and its first right entry makes the vault. Every try goes through
 * LockSession off the main thread, and its answer never comes before 600 ms after the last key; every wrong one has
 * the same shake (not with reduced motion), haptic and words, and the waits of section 6 stand under the cells with
 * the keys off until they end. The screens draw nothing of the open profile: the system's light or dark and the
 * default palette, at the system's text size (7.1).
 * <p>
 * The vault is behind a switch of the build (AppLockHelper.LOCK_VAULT), off until A11 brings the recovery key. While
 * it is off, a new lock is the PIN record of 4 digits and the lock checks that record, as before the vault, with the
 * waits of section 6: no move into a vault and no Change the PIN.
 * <p>
 * KHANDAQ (redesign stage 4, E20): drawn as the PIN screens on iOS (PinInputView): the cells of kq-pin,
 * then a keypad of 64dp circles low on the page, in the thumb's reach, with the digits in the app's
 * numerals and the order kept left to right in right-to-left languages, and Delete as a key. Since stage 5
 * the lock stands on the flat lock ground of the call screens (lock-top), dark in both themes as on iOS
 * (EnterPinController on AirCallBackdropView): the wordmark with white letters, white words, the cells and
 * the keys translucent white with no outline, a key turning white while pressed. Setting or changing it is a
 * page on the background colour with the way back, and setting it has a note on what a forgotten PIN means.
 */
public class PinActivity extends AirScreenActivity
{
    static final String EXTRA_MODE = "mode";
    static final String MODE_SET = "set";
    static final String MODE_UNLOCK = "unlock";
    static final String MODE_CHANGE = "change";
    static final String MODE_BIOMETRIC = "biometric";
    /** The lock before the profile opens, at level 2: the PIN opens key.bin, the profile's key (task 18, A7; 5.6). */
    static final String MODE_OPEN = "open";
    /** Settings > Privacy > Lock: the current PIN, then the main space moves to EXTRA_LEVEL (task 18, A7). */
    static final String MODE_LEVEL = "level";
    static final String EXTRA_LEVEL = "level";
    /** Settings > Privacy > Lock: the current PIN, then a new one in the format of EXTRA_FORMAT (7.2, 13.3). */
    static final String MODE_FORMAT = "format";
    /**
     * The input of a new lock in MODE_SET: LockVault.FORMAT_SIX (when not given), FORMAT_FOUR or FORMAT_PASSWORD; in
     * MODE_FORMAT the format the lock moves to.
     */
    static final String EXTRA_FORMAT = "format";

    private static final String TAG = "trifa.PinActivity";
    /** The full cells stay this long after a refusal, so the shake is seen on them before they empty. */
    private static final long CLEAR_DELAY_MS = 120;
    /** No answer to a try comes before this long after its last key (7.3). */
    static final long ANSWER_FLOOR_MS = 600;
    /** The running clock is written about once a minute while the lock is up (section 6). */
    private static final long CLOCK_WRITE_MS = 60_000L;
    /** The two taps of the refusal's haptic below Android 11, which has no REJECT. */
    private static final long SECOND_TAP_MS = 100;

    /** The lock's work, one at a time and off the main thread: Argon2id, the key store, the files. */
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    /** Where a set or a change stands: the lock's own PIN (to open it), a new one, its repetition. */
    private enum Step
    {
        CURRENT, NEW, REPEAT
    }

    private String mode;
    /** The lock vault is on in this build (AppLockHelper.vaultOn); else the PIN record is the lock. */
    private boolean vault;
    private int format;
    /** MODE_FORMAT: the format the new PIN or password takes once the current one opened the lock. */
    private int newFormat = -1;
    /** The PIN's digits, 0 for a password. */
    private int length;
    private Step step;
    private LockSession session;
    private final Handler main = new Handler(Looper.getMainLooper());

    private final StringBuilder entered = new StringBuilder();
    private String firstEntry; // a new PIN from the first pass, awaiting its repeat
    /** In a change: the main space, opened by the current PIN. */
    @Nullable
    private LockVault.Slot openedMain;
    private boolean refused = false;
    /** A try or a write is under way: the input waits for its answer. */
    private boolean busy = false;
    /** When the wait ends, on SystemClock.elapsedRealtime; 0 without a wait. */
    private long waitEndsAt = 0L;

    private TextView titleView;
    @Nullable
    private LinearLayout cellsRow;
    private View[] cells = new View[0];
    private View[] dots = new View[0];
    @Nullable
    private LinearLayout keypad;
    @Nullable
    private AirStepKit.LineField passwordField;
    private TextView refusal;

    private final Runnable complete = this::onComplete;
    private final Runnable emptyCells = this::updateCells;
    private final Runnable waitTick = this::onWaitTick;
    private final Runnable clockWrite = this::writeClock;

    /**
     * KHANDAQ (task 18, A5; DESIGN-spaces.md 9.1): biometrics offered on this lock, the system's prompt over the key
     * that unwraps lock/bio.bin; the prompt asked once by itself when the lock shows with no wait; its cancel.
     */
    private boolean biometrics = false;
    private boolean prompted = false;
    @Nullable
    private CancellationSignal biometricCancel;
    @Nullable
    private View biometricKey;

    @Override
    protected int screenTitle()
    {
        return isUnlockIntent() ? R.string.air_pin_enter_title : R.string.pin_set_title;
    }

    private boolean isUnlockIntent()
    {
        final String asked = getIntent().getStringExtra(EXTRA_MODE);
        return MODE_UNLOCK.equals(asked) || MODE_OPEN.equals(asked);
    }

    /** The lock: over the open profile, or before it opens at level 2 (MODE_OPEN), on the lock ground, no way back. */
    private boolean unlockMode()
    {
        return MODE_UNLOCK.equals(mode) || MODE_OPEN.equals(mode);
    }

    /** The lock has no header, so no line under it; setting a PIN keeps both, as the other settings. */
    @Override
    protected boolean headerRule()
    {
        return !isUnlockIntent();
    }

    /** The system's light or dark, whatever the open profile chose (7.1). */
    @Override
    protected boolean beforeProfile()
    {
        return true;
    }

    /** The default palette at the system's text size: nothing of the open profile (7.1). */
    @Override
    protected boolean profileLook()
    {
        return false;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final String asked = getIntent().getStringExtra(EXTRA_MODE);
        mode = MODE_UNLOCK.equals(asked) || MODE_CHANGE.equals(asked) || MODE_BIOMETRIC.equals(asked)
               || MODE_OPEN.equals(asked) || MODE_LEVEL.equals(asked) || MODE_FORMAT.equals(asked) ? asked : MODE_SET;
        vault = AppLockHelper.vaultOn;
        session = AppLockHelper.lockSession(this);
        if (MODE_SET.equals(mode))
        {
            final int wanted = getIntent().getIntExtra(EXTRA_FORMAT, LockVault.FORMAT_SIX);
            if (!vault)
            {
                // The PIN record takes 4 digits, as before the vault.
                format = LockVault.FORMAT_FOUR;
            }
            else
            {
                format = wanted == LockVault.FORMAT_FOUR || wanted == LockVault.FORMAT_PASSWORD ? wanted
                                                                                                : LockVault.FORMAT_SIX;
            }
            step = Step.NEW;
        }
        else
        {
            if (!vault && (MODE_CHANGE.equals(mode) || MODE_BIOMETRIC.equals(mode) || MODE_OPEN.equals(mode)
                           || MODE_LEVEL.equals(mode) || MODE_FORMAT.equals(mode)))
            {
                // Changing the PIN and biometrics come with the vault: biometrics unwrap its slot (9.1).
                finish();
                return;
            }
            // Without the vault, the session reads only the PIN record: 4 digits.
            format = session.format();
            step = Step.CURRENT;
            if (MODE_FORMAT.equals(mode))
            {
                newFormat = getIntent().getIntExtra(EXTRA_FORMAT, -1);
                if (!formatOffered(newFormat) || newFormat == format)
                {
                    // Nothing to move to: the lock stays as it is.
                    finish();
                    return;
                }
            }
            if (format < 0)
            {
                // No lock to open (taken away under this screen): nothing to gate with.
                if (unlockMode())
                {
                    AppLockHelper.markProcessUnlocked();
                }
                finish();
                return;
            }
        }
        length = format == LockVault.FORMAT_PASSWORD ? 0 : format;
        biometrics = MODE_UNLOCK.equals(mode) && vault && LockBiometric.on(this) && LockBiometric.available(this);
        final Resources res = getResources();

        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null)
        {
            // The title stands over the cells; the header keeps only the way back.
            actionBar.setTitle(null);
        }
        if (unlockMode())
        {
            // The lock has no way back: no header, and Back does nothing.
            findViewById(R.id.air_screen_toolbar).setVisibility(View.GONE);
            getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
            {
                @Override
                public void handleOnBackPressed()
                {
                    // Do NOT let the user bypass the lock with the back button.
                }
            });
            styleLockGround();
        }

        column.setGravity(Gravity.CENTER_HORIZONTAL);
        if (unlockMode())
        {
            final ImageView wordmark = new ImageView(this);
            wordmark.setImageDrawable(lockWordmark());
            wordmark.setAdjustViewBounds(true);
            wordmark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            wordmark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.kq_space_40));
            markParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_24);
            column.addView(wordmark, markParams);
        }
        // The height left over goes above the title, so the keypad stands low, in the thumb's reach.
        column.addView(new Space(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        titleView = centred(AirScreenKit.text(this, R.style.TextAppearance_KQ_Heading,
                                              unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink));
        ViewCompat.setAccessibilityHeading(titleView, true);
        column.addView(titleView, unlockMode() ? spaced(R.dimen.kq_space_24) : AirScreenKit.matchWidth());
        if (MODE_SET.equals(mode))
        {
            // With the vault, the format a new lock starts at and what it can become (Settings, PIN or password); the
            // PIN record of the builds before: what a forgotten PIN means here.
            final String note = vault && format == LockVault.FORMAT_SIX ? setNote()
                                                                        : getString(R.string.air_pin_set_note);
            column.addView(centred(AirScreenKit.body(this, note)), spaced(R.dimen.kq_space_8));
        }

        if (length > 0)
        {
            cellsRow = buildCells();
            column.addView(cellsRow, centredWrap(R.dimen.kq_space_24));
        }
        else
        {
            passwordField = buildPasswordField();
            column.addView(passwordField, spaced(R.dimen.kq_space_24));
        }
        // The refusal under the input keeps its two lines of room, so nothing below moves when it comes.
        refusal = centred(AirStepKit.fieldNote(this, null));
        column.addView(refusal, spaced(R.dimen.kq_space_8));
        if (length > 0)
        {
            keypad = buildKeypad();
            column.addView(keypad, centredWrap(R.dimen.kq_space_16));
            fitKeypad(keypad);
        }
        showTitle(titleFor(step));
        restRefusal();
        updateCells();
        if (passwordField != null)
        {
            AirStepKit.showKeyboard(passwordField.edit);
        }
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if (locking())
        {
            // Section 6: the running clock written each time the lock is shown, and about once a minute while it is up.
            checkWait();
            main.removeCallbacks(clockWrite);
            main.postDelayed(clockWrite, CLOCK_WRITE_MS);
        }
    }

    @Override
    protected void onPause()
    {
        main.removeCallbacks(clockWrite);
        if (locking() && session != null)
        {
            // And each time it leaves the screen.
            final LockSession lock = session;
            WORK.execute(lock::waitLeft);
        }
        super.onPause();
    }

    /** A lock is being opened: the lock screen, or the current PIN of a change. Its tries count (section 6). */
    private boolean locking()
    {
        return step == Step.CURRENT;
    }

    @StringRes
    private int titleFor(final Step at)
    {
        final boolean password = length == 0;
        switch (at)
        {
            case CURRENT:
                if (unlockMode())
                {
                    return password ? R.string.air_lock_enter_password : R.string.air_pin_enter_title;
                }
                return password ? R.string.air_lock_current_password : R.string.air_lock_current_pin;
            case NEW:
                if (MODE_CHANGE.equals(mode) || MODE_FORMAT.equals(mode))
                {
                    return password ? R.string.air_lock_new_password : R.string.air_lock_new_pin;
                }
                return password ? R.string.air_lock_set_password : R.string.pin_set_title;
            default:
                return password ? R.string.air_lock_repeat_password : R.string.air_pin_repeat_title;
        }
    }

    /**
     * The lock on the flat lock ground (lock-top) in both themes, as on iOS: the page and the bars take it,
     * and the bars keep light icons. Setting a PIN keeps the theme ground of AirScreenActivity.
     */
    @SuppressWarnings("deprecation")
    private void styleLockGround()
    {
        final int ground = AirUi.color(this, R.color.kq_lock_top);
        findViewById(R.id.air_screen_root).setBackgroundColor(ground);
        final Window window = getWindow();
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);
    }

    /**
     * The wordmark with white letters (its night form) whatever the theme, since the lock ground is dark in
     * both, as iOS shows it on the lock.
     */
    private Drawable lockWordmark()
    {
        final Configuration night = new Configuration(getResources().getConfiguration());
        night.uiMode = (night.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
        return ContextCompat.getDrawable(createConfigurationContext(night), R.drawable.khandaq_wordmark);
    }

    @Override
    protected void onDestroy()
    {
        if (biometricCancel != null)
        {
            biometricCancel.cancel();
            biometricCancel = null;
        }
        main.removeCallbacks(waitTick);
        main.removeCallbacks(clockWrite);
        if (cellsRow != null)
        {
            cellsRow.removeCallbacks(emptyCells);
            cellsRow.removeCallbacks(complete);
        }
        wipeOpened();
        firstEntry = null;
        entered.setLength(0);
        super.onDestroy();
    }

    /** "Choose a PIN of 6 digits. Later you can make it 4 digits or a password." in the app's numerals. */
    private String setNote()
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        return getString(R.string.air_lock_set_note, numerals.format(LockVault.FORMAT_SIX),
                         numerals.format(LockVault.FORMAT_FOUR));
    }

    /** The formats a lock may take, in the order Settings offers them: 6 digits, 4 digits, a password (7.2). */
    static boolean formatOffered(final int format)
    {
        return format == LockVault.FORMAT_SIX || format == LockVault.FORMAT_FOUR || format == LockVault.FORMAT_PASSWORD;
    }

    /**
     * MODE_FORMAT, once the current PIN opened the lock: the input made again in the format the lock moves to, the
     * cells and the keypad or the password field, where the old one stood.
     */
    private void useFormat(final int next)
    {
        if (cellsRow != null)
        {
            cellsRow.removeCallbacks(emptyCells);
            cellsRow.removeCallbacks(complete);
            column.removeView(cellsRow);
            cellsRow = null;
        }
        if (keypad != null)
        {
            column.removeView(keypad);
            keypad = null;
        }
        if (passwordField != null)
        {
            AirStepKit.hideKeyboard(this, column);
            column.removeView(passwordField);
            passwordField = null;
        }
        format = next;
        length = next == LockVault.FORMAT_PASSWORD ? 0 : next;
        entered.setLength(0);
        cells = new View[0];
        dots = new View[0];
        final int at = column.indexOfChild(refusal);
        if (length > 0)
        {
            cellsRow = buildCells();
            column.addView(cellsRow, at, centredWrap(R.dimen.kq_space_24));
            keypad = buildKeypad();
            column.addView(keypad, column.indexOfChild(refusal) + 1, centredWrap(R.dimen.kq_space_16));
            fitKeypad(keypad);
        }
        else
        {
            passwordField = buildPasswordField();
            column.addView(passwordField, at, spaced(R.dimen.kq_space_24));
        }
    }

    private void wipeOpened()
    {
        if (openedMain != null)
        {
            openedMain.wipe();
            openedMain = null;
        }
    }

    /**
     * On a short screen (360 by 640, a large font) the keys shrink from 64dp towards the 48dp touch target
     * until the whole step fits without scrolling; past that the column scrolls, as on every Air screen.
     */
    private void fitKeypad(final LinearLayout keypad)
    {
        final View scroll = findViewById(R.id.air_screen_scroll);
        if (scroll == null)
        {
            return;
        }
        final int smallest = getResources().getDimensionPixelSize(R.dimen.kq_size_target_android);
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener()
        {
            @Override
            public void onGlobalLayout()
            {
                final int over = column.getHeight() - scroll.getHeight();
                final int rows = keypad.getChildCount();
                final int size = rows == 0 ? 0
                                 : ((ViewGroup) keypad.getChildAt(0)).getChildAt(0).getLayoutParams().height;
                if (over <= 0 || size <= smallest)
                {
                    scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    return;
                }
                final int next = Math.max(smallest, size - (over + rows - 1) / rows);
                for (int r = 0; r < rows; r++)
                {
                    final ViewGroup row = (ViewGroup) keypad.getChildAt(r);
                    for (int k = 0; k < row.getChildCount(); k++)
                    {
                        final View key = row.getChildAt(k);
                        final ViewGroup.LayoutParams params = key.getLayoutParams();
                        params.width = next;
                        params.height = next;
                        key.setLayoutParams(params);
                    }
                }
            }
        });
    }

    // ---- the cells and the keypad ----

    /**
     * The cells of kq-pin, 4 or 6, left to right in every language. TalkBack reads them as one: the title, and
     * how many digits are in.
     */
    private LinearLayout buildCells()
    {
        final Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setScreenReaderFocusable(row, true);
        final int width = res.getDimensionPixelSize(R.dimen.kq_size_target_ios);
        final int height = res.getDimensionPixelSize(R.dimen.kq_size_pin_cell);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_8);
        final int dotSize = res.getDimensionPixelSize(R.dimen.kq_size_dot);
        // On the lock the cells are translucent white with white dots, as AirPinCell on iOS.
        final ColorStateList ink = ColorStateList.valueOf(
                AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink));
        cells = new View[length];
        dots = new View[length];
        for (int i = 0; i < length; i++)
        {
            final FrameLayout cell = new FrameLayout(this);
            cell.setBackgroundResource(unlockMode() ? R.drawable.air_bg_pin_cell_lock : R.drawable.air_bg_pin_cell);
            cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            final View dot = new View(this);
            dot.setBackgroundResource(R.drawable.air_bg_dot);
            dot.setBackgroundTintList(ink);
            dot.setVisibility(View.INVISIBLE);
            cell.addView(dot, new FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER));
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
            params.setMarginStart(i == 0 ? 0 : gap);
            row.addView(cell, params);
            cells[i] = cell;
            dots[i] = dot;
        }
        return row;
    }

    /** 1 to 9 in three rows, then 0 and Delete; left to right in every language, as on iOS. */
    private LinearLayout buildKeypad()
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        final LinearLayout keypad = new LinearLayout(this);
        keypad.setOrientation(LinearLayout.VERTICAL);
        keypad.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        final int down = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        for (int row = 0; row < 3; row++)
        {
            addKeyRow(keypad, row == 0 ? 0 : down, digitKey(numerals, row * 3 + 1), digitKey(numerals, row * 3 + 2),
                      digitKey(numerals, row * 3 + 3));
        }
        addKeyRow(keypad, down, biometrics ? biometricKey() : new Space(this), digitKey(numerals, 0), deleteKey());
        return keypad;
    }

    private void addKeyRow(final LinearLayout keypad, final int top, final View... keys)
    {
        final Resources res = getResources();
        final int size = res.getDimensionPixelSize(R.dimen.kq_space_64);
        final int across = res.getDimensionPixelSize(R.dimen.kq_space_24);
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (int i = 0; i < keys.length; i++)
        {
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
            params.setMarginStart(i == 0 ? 0 : across);
            row.addView(keys[i], params);
        }
        final LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                  ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = top;
        keypad.addView(row, rowParams);
    }

    /** A digit in the display face, in the numerals of the app's language (Arabic-Indic in Arabic). */
    private TextView digitKey(final NumberFormat numerals, final int digit)
    {
        final TextView key = keyView(R.style.TextAppearance_KQ_Display,
                                     unlockMode() ? R.drawable.air_bg_pin_key_lock : R.drawable.air_bg_pin_key);
        if (unlockMode())
        {
            // White, and lock-top on the white circle while pressed, as AirPinKey on iOS.
            key.setTextColor(ContextCompat.getColorStateList(this, R.color.air_pin_key_lock_text));
        }
        // Digits of one width, as on the keys of iOS.
        key.setFontFeatureSettings("tnum");
        key.setText(numerals.format(digit));
        final char typed = (char) ('0' + digit);
        key.setOnClickListener(v -> onDigit(typed));
        return key;
    }

    /** The biometric key, in the corner the keypad leaves empty, as the lock screen of the system has it. */
    private View biometricKey()
    {
        final ImageView key = new ImageView(this);
        key.setImageResource(R.drawable.kq_ic_fingerprint);
        key.setScaleType(ImageView.ScaleType.CENTER);
        key.setBackgroundResource(unlockMode() ? R.drawable.air_bg_pin_delete_lock : R.drawable.air_bg_pin_delete);
        key.setImageTintList(ColorStateList.valueOf(
                AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink)));
        key.setContentDescription(getString(R.string.air_lock_biometric_row));
        key.setClickable(true);
        key.setFocusable(true);
        key.setOnClickListener(v -> promptUnlock());
        AirUi.markAsButton(key);
        biometricKey = key;
        return key;
    }

    private TextView deleteKey()
    {
        final TextView key = keyView(R.style.TextAppearance_KQ_Label,
                                     unlockMode() ? R.drawable.air_bg_pin_delete_lock : R.drawable.air_bg_pin_delete);
        if (unlockMode())
        {
            key.setTextColor(AirUi.color(this, R.color.kq_fixed_white));
        }
        key.setText(R.string.pin_delete);
        key.setContentDescription(getString(R.string.air_pin_delete_digit));
        key.setOnClickListener(v -> onDelete());
        return key;
    }

    /** A key: its label centred in the 64dp circle and shrunk at a large font size instead of clipped. */
    private TextView keyView(@StyleRes final int appearance, @DrawableRes final int background)
    {
        final TextView key = AirScreenKit.text(this, appearance, R.color.kq_ink);
        key.setGravity(Gravity.CENTER);
        key.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        key.setIncludeFontPadding(false);
        key.setLineSpacing(0f, 1f);
        key.setMaxLines(1);
        key.setBackgroundResource(background);
        final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        key.setPadding(pad, pad, pad, pad);
        key.setClickable(true);
        key.setFocusable(true);
        final int full = Math.round(key.getTextSize());
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(key, Math.max(1, Math.round(full * 0.4f)),
                                                                   Math.max(2, full), 1, TypedValue.COMPLEX_UNIT_PX);
        AirUi.markAsButton(key);
        return key;
    }

    /**
     * The password field (7.4): no suggestions and no learning, never kept in the page's saved state or offered to a
     * password manager; Enter submits. On the lock it stands on the lock ground as the cells do.
     */
    private AirStepKit.LineField buildPasswordField()
    {
        final AirStepKit.LineField field = new AirStepKit.LineField(this, null, true);
        final EditText edit = field.edit;
        // As LineField: the input type sets the monospace face, and the dots keep the body face.
        final Typeface face = edit.getTypeface();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                          | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTypeface(face);
        edit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        edit.setSaveEnabled(false);
        edit.setOnEditorActionListener((v, actionId, event) -> {
            if (AirStepKit.enterArming(actionId, event))
            {
                return true;
            }
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_NULL)
            {
                onPasswordEntered();
                return true;
            }
            return false;
        });
        edit.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence text, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence text, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable text)
            {
                if (refused && text.length() > 0 && waitEndsAt == 0L)
                {
                    // The next try begins: the words of the refusal give way.
                    refused = false;
                    restRefusal();
                }
            }
        });
        if (unlockMode())
        {
            final int white = AirUi.color(this, R.color.kq_fixed_white);
            field.setBackgroundResource(R.drawable.air_bg_pin_cell_lock);
            field.setActivated(true);
            edit.setTextColor(white);
            edit.setHintTextColor(white);
            for (int i = 0; i < field.getChildCount(); i++)
            {
                if (field.getChildAt(i) instanceof ImageView)
                {
                    ((ImageView) field.getChildAt(i)).setImageTintList(ColorStateList.valueOf(white));
                }
            }
        }
        return field;
    }

    // ---- typing ----

    /** A hardware keyboard types the PIN too: its digits, the number pad and Delete. */
    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event)
    {
        if (length > 0 && event.getRepeatCount() == 0)
        {
            if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)
            {
                onDigit((char) ('0' + keyCode - KeyEvent.KEYCODE_0));
                return true;
            }
            if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9)
            {
                onDigit((char) ('0' + keyCode - KeyEvent.KEYCODE_NUMPAD_0));
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DEL)
            {
                onDelete();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean inputOpen()
    {
        return !busy && waitEndsAt == 0L && !isFinishing();
    }

    private void onDigit(final char digit)
    {
        if (!inputOpen() || entered.length() >= length)
        {
            return;
        }
        if (refused)
        {
            // The next try begins: the words of the refusal give way.
            refused = false;
            restRefusal();
        }
        entered.append(digit);
        updateCells();
        if (entered.length() == length && cellsRow != null)
        {
            // let the last cell render before acting
            cellsRow.post(complete);
        }
    }

    private void onDelete()
    {
        if (inputOpen() && entered.length() > 0)
        {
            entered.deleteCharAt(entered.length() - 1);
            updateCells();
        }
    }

    /** The keypad submits by itself at the last digit (7.2). */
    private void onComplete()
    {
        if (entered.length() < length || !inputOpen())
        {
            return;
        }
        submit(entered.toString());
    }

    /** A password submits with Enter (7.2); an empty field submits nothing. */
    private void onPasswordEntered()
    {
        if (passwordField == null || !inputOpen())
        {
            return;
        }
        final String typed = passwordField.text();
        if (typed.isEmpty())
        {
            return;
        }
        submit(typed);
    }

    private void submit(final String typed)
    {
        switch (step)
        {
            case CURRENT:
                attempt(typed);
                break;
            case NEW:
                chooseNew(typed);
                break;
            default:
                confirmNew(typed);
                break;
        }
    }

    // ---- the lock's answers ----

    /** One try at the lock, off the main thread; its answer not before 600 ms after the last key (7.3). */
    private void attempt(final String typed)
    {
        if (MODE_LEVEL.equals(mode))
        {
            attemptLevel(typed);
            return;
        }
        setBusy(true);
        final long lastKey = SystemClock.uptimeMillis();
        final LockSession lock = session;
        WORK.execute(() -> {
            final LockSession.Result result = lock.attempt(typed);
            final long early = lastKey + ANSWER_FLOOR_MS - SystemClock.uptimeMillis();
            main.postDelayed(() -> answered(result), Math.max(0L, early));
        });
    }

    private void answered(final LockSession.Result result)
    {
        if (isDestroyed() || isFinishing())
        {
            if (result.opened != null)
            {
                result.opened.wipe();
            }
            return;
        }
        setBusy(false);
        if (result.right)
        {
            if (unlockMode())
            {
                if (MODE_OPEN.equals(mode) && result.opened != null)
                {
                    openProfile(result.opened);
                    return;
                }
                if (result.opened != null)
                {
                    result.opened.wipe();
                }
                // KHANDAQ (audit #8): this process is now unlocked. Must happen BEFORE finish(): the screen
                // underneath gets onStart() again and would otherwise re-raise the gate.
                AppLockHelper.markProcessUnlocked();
                finish();
                return;
            }
            if (result.opened == null)
            {
                // The PIN of the builds before was right, and its vault could not be made now: nothing to change.
                refuse(R.string.air_lock_not_written);
                return;
            }
            openedMain = result.opened;
            if (MODE_BIOMETRIC.equals(mode))
            {
                promptTurnOn();
                return;
            }
            if (MODE_FORMAT.equals(mode))
            {
                // The new PIN or password is typed in the format it moves to.
                useFormat(newFormat);
            }
            moveTo(Step.NEW);
            return;
        }
        if (result.noAnswer)
        {
            Log.i(TAG, "attempt: the key store gave no answer; nothing was counted");
            refuse(R.string.air_lock_no_answer);
            return;
        }
        if (result.refusedByWait)
        {
            clearInput();
            startWait(result.wait);
            return;
        }
        refuse(length == 0 ? R.string.air_lock_wrong_password : R.string.air_pin_wrong);
        if (result.wait > 0)
        {
            startWait(result.wait);
        }
    }

    /**
     * A new PIN: one of the weak list, a password the rule refuses or (in a change) one that opens the other slot is
     * refused with the same words (7.2); else it waits for its repetition.
     */
    private void chooseNew(final String typed)
    {
        if (MODE_SET.equals(mode))
        {
            // The weak PINs are refused with the vault; the PIN record takes any, as before it.
            chosen(typed, vault && weakNew(typed));
            return;
        }
        if (MODE_FORMAT.equals(mode))
        {
            // The vault is made again in the new format: no other slot can open with it, only the rules of 7.2.
            chosen(typed, LockSession.formatRefusal(typed, format) != null);
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        WORK.execute(() -> {
            final boolean refusedNew = lock.changeRefusal(typed) != null;
            main.post(() -> {
                if (!isDestroyed())
                {
                    setBusy(false);
                    chosen(typed, refusedNew);
                }
            });
        });
    }

    private boolean weakNew(final String typed)
    {
        if (length == 0)
        {
            return LockVault.passwordProblem(typed) != null;
        }
        final String pin = LockVault.normalizePin(typed, length);
        return pin == null || LockVault.weakReason(pin) != null;
    }

    private void chosen(final String typed, final boolean refusedNew)
    {
        if (refusedNew)
        {
            refuse(length == 0 ? R.string.air_lock_cannot_use_password : R.string.air_lock_cannot_use_pin);
            return;
        }
        firstEntry = typed;
        moveTo(Step.REPEAT);
        titleView.announceForAccessibility(titleView.getText());
    }

    /** The repetition: the lock made (set) or its PIN changed (change), off the main thread. */
    private void confirmNew(final String typed)
    {
        final String first = firstEntry;
        if (first == null || !Arrays.equals(LockVault.normalizeInput(first, format),
                                            LockVault.normalizeInput(typed, format)))
        {
            // mismatch: the new PIN is chosen again, and the refusal stands under the input
            // (KHANDAQ redesign E21: a refusal stands at its place, never in a toast)
            firstEntry = null;
            moveTo(Step.NEW);
            refuse(length == 0 ? R.string.air_lock_password_mismatch : R.string.air_pin_mismatch);
            return;
        }
        if (!vault)
        {
            // The PIN record, as before the vault.
            AppLockHelper.savePin(this, first);
            firstEntry = null;
            setResult(RESULT_OK);
            finish();
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        final LockVault.Slot opened = openedMain;
        final boolean change = MODE_CHANGE.equals(mode);
        final boolean reformat = MODE_FORMAT.equals(mode);
        final int into = format;
        WORK.execute(() -> {
            boolean written;
            if (change)
            {
                written = opened != null && lock.changePin(opened, first);
            }
            else if (reformat)
            {
                written = opened != null && lock.changeFormat(opened, first, into);
            }
            else
            {
                final LockVault.Slot made = lock.make(first, format);
                written = made != null;
                if (made != null)
                {
                    made.wipe();
                }
            }
            final boolean done = written;
            main.post(() -> written(done));
        });
    }

    private void written(final boolean done)
    {
        if (isDestroyed())
        {
            return;
        }
        setBusy(false);
        firstEntry = null;
        if (done)
        {
            setResult(RESULT_OK);
            finish();
            return;
        }
        Log.i(TAG, "the lock was not written");
        moveTo(Step.NEW);
        refuse(R.string.air_lock_not_written);
    }

    private void moveTo(final Step next)
    {
        step = next;
        clearInput();
        showTitle(titleFor(next));
        restRefusal();
        if (passwordField != null)
        {
            AirStepKit.showKeyboard(passwordField.edit);
        }
    }

    // ---- level 2 (task 18, A7; DESIGN-spaces.md 5.1, 5.6) ----

    /**
     * MODE_OPEN, the right PIN: key.bin opened with the slot's SK gives the profile's key, which goes to memory only,
     * as a typed password's does, and the profile opens; SK is wiped. Biometrics are not offered here: after a restart
     * the PIN is entered once (5.6), and the biometric copy holds SK without the space id key.bin is bound to.
     */
    private void openProfile(final LockVault.Slot slot)
    {
        setBusy(true);
        final LockSession lock = session;
        final android.content.Context app = getApplicationContext();
        WORK.execute(() -> {
            final byte[] secret = lock.profileSecret(slot);
            if (secret != null)
            {
                AppLockHelper.finishLevelTwo(app);
            }
            slot.wipe();
            main.post(() -> {
                if (secret == null)
                {
                    setBusy(false);
                    refuse(R.string.air_lock_open_failed);
                    return;
                }
                TRIFAGlobals.PREF__DB_secrect_key__user_hash =
                        new String(secret, java.nio.charset.StandardCharsets.UTF_8);
                Arrays.fill(secret, (byte) 0);
                AppLockHelper.markProcessUnlocked();
                setResult(RESULT_OK);
                finish();
            });
        });
    }

    /**
     * MODE_LEVEL: the current PIN tried at the lock (its tries count), then the move to EXTRA_LEVEL with the same PIN,
     * in the same work, so the PIN never outlives its try (5.1). The key of the open profile goes into key.bin.
     */
    private void attemptLevel(final String typed)
    {
        setBusy(true);
        final long lastKey = SystemClock.uptimeMillis();
        final LockSession lock = session;
        final android.content.Context app = getApplicationContext();
        final int level = getIntent().getIntExtra(EXTRA_LEVEL, 2);
        WORK.execute(() -> {
            final LockSession.Result result = lock.attempt(typed);
            boolean moved = false;
            if (result.right && result.opened != null)
            {
                final String key = MainActivity.PREF__DB_secrect_key;
                moved = level == 2 ? AppLockHelper.toLevelTwo(app, result.opened, typed, key)
                                   : AppLockHelper.toLevelOne(app, result.opened, typed);
                result.opened.wipe();
            }
            final boolean done = moved;
            final long early = lastKey + ANSWER_FLOOR_MS - SystemClock.uptimeMillis();
            main.postDelayed(() -> {
                if (isDestroyed() || isFinishing())
                {
                    return;
                }
                if (done)
                {
                    setResult(RESULT_OK);
                    finish();
                    return;
                }
                if (result.right)
                {
                    setBusy(false);
                    refuse(R.string.air_lock_not_written);
                    return;
                }
                answered(result);
            }, Math.max(0L, early));
        });
    }

    // ---- biometrics (task 18, A5; DESIGN-spaces.md 9.1) ----

    /** The prompt at the lock, over the key that unwraps lock/bio.bin; a key a new enrolment invalidated turns off. */
    private void promptUnlock()
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !biometrics || !inputOpen() || biometricCancel != null)
        {
            return;
        }
        final byte[] record = LockBiometric.record(this);
        final Cipher cipher;
        try
        {
            cipher = LockBiometric.decryptCipher(record);
        }
        catch (android.security.keystore.KeyPermanentlyInvalidatedException e)
        {
            biometricsGone();
            return;
        }
        catch (GeneralSecurityException e)
        {
            Log.i(TAG, "promptUnlock:EE:" + e.getClass().getSimpleName());
            return;
        }
        if (cipher == null)
        {
            biometricsGone();
            return;
        }
        prompt(cipher, R.string.air_lock_biometric_title, answered -> openedByBiometric(answered, record));
    }

    /** A new enrolment, or a key gone: biometrics off, the PIN asked, and they can be turned on again (9.1). */
    private void biometricsGone()
    {
        Log.i(TAG, "biometrics: the key is gone or invalidated; turned off");
        LockBiometric.turnOff(this);
        biometrics = false;
        if (biometricKey != null)
        {
            biometricKey.setVisibility(View.INVISIBLE);
        }
        sayRefusal(getString(R.string.air_lock_biometric_invalidated));
        refused = true;
    }

    /** The slot the prompt unwrapped counts as a right PIN for section 6 (LockSession.biometricOpened). */
    private void openedByBiometric(final Cipher cipher, final byte[] record)
    {
        setBusy(true);
        final LockSession lock = session;
        WORK.execute(() -> {
            final LockVault.Slot slot = LockBiometric.open(cipher, record);
            final LockSession.Result result = slot != null ? lock.biometricOpened(slot) : null;
            main.post(() -> {
                if (result == null)
                {
                    setBusy(false);
                    return;
                }
                answered(result);
            });
        });
    }

    /** MODE_BIOMETRIC, the current PIN right: the prompt seals the main space's slot into lock/bio.bin. */
    private void promptTurnOn()
    {
        final LockVault.Slot slot = openedMain;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || slot == null)
        {
            finish();
            return;
        }
        final Cipher cipher = LockBiometric.encryptCipher();
        if (cipher == null)
        {
            // No strong biometrics enrolled on the phone: the key that needs them cannot be made.
            refuse(R.string.air_lock_biometric_none);
            return;
        }
        prompt(cipher, R.string.air_lock_biometric_turn_on, answered -> {
            setBusy(true);
            final android.content.Context app = getApplicationContext();
            WORK.execute(() -> {
                boolean written;
                try
                {
                    written = LockBiometric.write(app, LockBiometric.seal(answered, slot.index, slot.sk));
                }
                catch (GeneralSecurityException e)
                {
                    written = false;
                }
                final boolean done = written;
                main.post(() -> {
                    if (isDestroyed())
                    {
                        return;
                    }
                    setBusy(false);
                    if (done)
                    {
                        setResult(RESULT_OK);
                        finish();
                        return;
                    }
                    LockBiometric.turnOff(app);
                    refuse(R.string.air_lock_not_written);
                });
            });
        });
    }

    /**
     * The platform's BiometricPrompt (no androidx.biometric, F7) over a CryptoObject: strong biometrics only, no
     * confirmation step; Use PIN leaves the keypad. done gets the cipher the prompt answered.
     */
    private void prompt(final Cipher cipher, @StringRes final int title, final Consumer<Cipher> done)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P)
        {
            return;
        }
        final BiometricPrompt.Builder builder = new BiometricPrompt.Builder(this)
                .setTitle(getString(title))
                .setNegativeButton(getString(R.string.air_lock_biometric_use_pin), getMainExecutor(),
                                   (dialog, which) -> promptEnded());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            builder.setConfirmationRequired(false);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        }
        final CancellationSignal cancel = new CancellationSignal();
        biometricCancel = cancel;
        builder.build().authenticate(new BiometricPrompt.CryptoObject(cipher), cancel, getMainExecutor(),
                                     new BiometricPrompt.AuthenticationCallback()
                                     {
                                         @Override
                                         public void onAuthenticationSucceeded(
                                                 final BiometricPrompt.AuthenticationResult result)
                                         {
                                             biometricCancel = null;
                                             final BiometricPrompt.CryptoObject crypto = result.getCryptoObject();
                                             if (crypto != null && crypto.getCipher() != null && !isDestroyed())
                                             {
                                                 done.accept(crypto.getCipher());
                                             }
                                         }

                                         @Override
                                         public void onAuthenticationError(final int code, final CharSequence text)
                                         {
                                             biometricCancel = null;
                                             promptEnded();
                                         }
                                     });
    }

    /** The prompt closed without an answer: the keypad stays at the lock; turning them on ends without them. */
    private void promptEnded()
    {
        biometricCancel = null;
        if (MODE_BIOMETRIC.equals(mode) && !isFinishing())
        {
            setResult(RESULT_CANCELED);
            finish();
        }
    }

    // ---- refusals and waits ----

    /**
     * The same reaction for every refusal (7.3): the input shakes once (not with reduced motion), the haptic of a
     * rejection, the words under it; then it empties.
     */
    private void refuse(@StringRes final int words)
    {
        refused = true;
        final View shaken = cellsRow != null ? cellsRow : passwordField;
        if (shaken != null)
        {
            AirStepKit.shakeOnce(shaken);
            rejectHaptic(shaken);
        }
        if (cellsRow != null)
        {
            entered.setLength(0);
            cellsRow.removeCallbacks(emptyCells);
            cellsRow.postDelayed(emptyCells, CLEAR_DELAY_MS);
        }
        else if (passwordField != null)
        {
            passwordField.clear();
        }
        sayRefusal(getString(words));
    }

    /** Android 11 and later: REJECT; before: two keyboard taps. Both follow the system's touch feedback setting. */
    private static void rejectHaptic(final View view)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            view.performHapticFeedback(HapticFeedbackConstants.REJECT);
            return;
        }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        view.postDelayed(() -> view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP), SECOND_TAP_MS);
    }

    private void sayRefusal(final CharSequence words)
    {
        AirUi.sayOnLine(refusal, words, true);
        if (unlockMode())
        {
            // White on the dark lock ground, where the danger colour of the light theme does not read; iOS
            // says it on the lock in white too.
            refusal.setTextColor(AirUi.color(this, R.color.kq_fixed_white));
        }
    }

    /** The line under the input at rest: the rule of a new password, else empty. */
    private void restRefusal()
    {
        AirStepKit.showHint(refusal, length == 0 && step == Step.NEW ? getString(R.string.air_first_password_rule)
                                                                       : null);
        if (unlockMode())
        {
            refusal.setTextColor(AirUi.color(this, R.color.kq_fixed_white));
        }
    }

    /** The lock asked what is left of a wait, which also writes its running clock (section 6). */
    private void checkWait()
    {
        final LockSession lock = session;
        WORK.execute(() -> {
            final long left = lock.waitLeft();
            main.post(() -> {
                if (isDestroyed() || !locking())
                {
                    return;
                }
                if (left > 0)
                {
                    if (waitEndsAt == 0L)
                    {
                        startWait(left);
                    }
                    else
                    {
                        waitEndsAt = SystemClock.elapsedRealtime() + left * 1000L;
                    }
                }
                else if (waitEndsAt != 0L)
                {
                    endWait();
                }
                // The prompt asks by itself once, when the lock shows with no wait (9.1).
                if (left == 0 && biometrics && !prompted)
                {
                    prompted = true;
                    promptUnlock();
                }
            });
        });
    }

    /** A wait: said once, then counted down under the input with the keys off until it ends. */
    private void startWait(final long seconds)
    {
        waitEndsAt = SystemClock.elapsedRealtime() + seconds * 1000L;
        setInputEnabled(false);
        sayRefusal(waitWords(seconds));
        // The count is not read out every second; the words were said once.
        ViewCompat.setAccessibilityLiveRegion(refusal, ViewCompat.ACCESSIBILITY_LIVE_REGION_NONE);
        main.removeCallbacks(waitTick);
        main.postDelayed(waitTick, 1000L);
    }

    private void onWaitTick()
    {
        if (waitEndsAt == 0L)
        {
            return;
        }
        final long left = (waitEndsAt - SystemClock.elapsedRealtime() + 999L) / 1000L;
        if (left > 0)
        {
            refusal.setText(waitWords(left));
            main.postDelayed(waitTick, 1000L);
            return;
        }
        // The lock has the last word on whether the wait is over.
        checkWait();
    }

    private void endWait()
    {
        waitEndsAt = 0L;
        main.removeCallbacks(waitTick);
        ViewCompat.setAccessibilityLiveRegion(refusal, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        refused = false;
        restRefusal();
        setInputEnabled(!busy);
        if (passwordField != null)
        {
            AirStepKit.showKeyboard(passwordField.edit);
        }
    }

    /** "Too many tries. Try again in 4:59." in the app's numerals. */
    private String waitWords(final long seconds)
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        numerals.setGroupingUsed(false);
        final NumberFormat twoDigits = AppDigits.integerFormat(AirUi.locale(this));
        twoDigits.setMinimumIntegerDigits(2);
        final String time = numerals.format(seconds / 60) + ":" + twoDigits.format(seconds % 60);
        return getString(R.string.air_lock_wait, time);
    }

    private void writeClock()
    {
        if (!locking() || isFinishing())
        {
            return;
        }
        final LockSession lock = session;
        WORK.execute(lock::waitLeft);
        main.postDelayed(clockWrite, CLOCK_WRITE_MS);
    }

    private void setBusy(final boolean now)
    {
        busy = now;
        setInputEnabled(!now && waitEndsAt == 0L);
    }

    /** The keys (or the field) on or off: dimmed while a wait or a try holds them. */
    private void setInputEnabled(final boolean enabled)
    {
        if (keypad != null)
        {
            keypad.setAlpha(enabled ? 1f : 0.4f);
            for (int r = 0; r < keypad.getChildCount(); r++)
            {
                final ViewGroup row = (ViewGroup) keypad.getChildAt(r);
                for (int k = 0; k < row.getChildCount(); k++)
                {
                    row.getChildAt(k).setEnabled(enabled);
                }
            }
        }
        if (passwordField != null)
        {
            passwordField.edit.setEnabled(enabled);
        }
    }

    private void clearInput()
    {
        entered.setLength(0);
        if (cellsRow != null)
        {
            cellsRow.removeCallbacks(emptyCells);
        }
        if (passwordField != null)
        {
            passwordField.clear();
        }
        updateCells();
    }

    private void showTitle(@StringRes final int title)
    {
        titleView.setText(title);
        setTitle(getString(title));
        if (cellsRow != null)
        {
            cellsRow.setContentDescription(titleView.getText());
        }
        if (passwordField != null)
        {
            passwordField.edit.setContentDescription(titleView.getText());
        }
    }

    /** One dot per digit typed; the cell the next digit goes into has the ink frame. */
    private void updateCells()
    {
        if (cellsRow == null)
        {
            return;
        }
        final int count = entered.length();
        for (int i = 0; i < length; i++)
        {
            dots[i].setVisibility(i < count ? View.VISIBLE : View.INVISIBLE);
            cells[i].setActivated(i == count);
        }
        cellsRow.setContentDescription(titleView.getText());
        ViewCompat.setStateDescription(cellsRow, getString(R.string.air_pin_entered_format, count, length));
    }

    // ---- layout ----

    private static TextView centred(final TextView view)
    {
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        return view;
    }

    private LinearLayout.LayoutParams spaced(@DimenRes final int top)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(top);
        return params;
    }

    private LinearLayout.LayoutParams centredWrap(@DimenRes final int top)
    {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = getResources().getDimensionPixelSize(top);
        return params;
    }
}

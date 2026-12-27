package com.zoffcc.applications.trifa;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import androidx.annotation.RequiresApi;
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
 * <li>MODE_RECOVERY, from Settings > Privacy > Lock: the current PIN, then a new recovery key, shown once (11).</li>
 * </ul>
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 11, 13.3): the way back. A new lock, another format and level 2 end
 * on a new recovery key, shown once on a page of its own, kept nowhere but as the key of its slot; one not kept is said
 * in one sentence. The lock has Forgot PIN: a recovery key, the profile's password where the profile has one (both on
 * the one counter of wrong tries), or Erase everything after a question held for 3 seconds; opened without the PIN,
 * the lock is made anew with a new PIN and a new recovery key. With erasing after ten wrong tries on, the lock says
 * from the seventh how many are left, and the tenth erases everything.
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
 * (EnterPinController on AirCallBackdropView): the app's Night tile (the wordmark until 18.12.2026), white words,
 * the cells and the keys translucent white with no outline, a key turning white while pressed. Setting or changing it is a
 * page on the background colour with the way back, and setting it has a note on what a forgotten PIN means.
 * Redesign v2 (the kit's PIN): dots in place of the cells, white rings on the lock that fill white, rings of the
 * second ink that fill with the action colour on a page; the keys are pills of 100 by 54dp (narrower on a narrow
 * screen), Delete a glyph at the end of the last row, the fingerprint at its start. The lock still draws nothing
 * of the profile: no photo and no name (the owner's choice).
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
    /** Settings > Privacy > Lock: the current PIN, then a new recovery key, shown once (task 18, A11; 11). */
    static final String MODE_RECOVERY = "recovery";
    /**
     * Settings > Privacy > Lock of the main space: the current PIN, then the second space's PIN, entered and repeated,
     * then its recovery key (task 18, A9; docs/DESIGN-spaces.md 13.3).
     */
    static final String MODE_SPACE = "space";
    /** Settings > Privacy > Lock of the second space: its PIN once more, then the space is deleted (A9; 13.3). */
    static final String MODE_DELETE = "delete";
    /** MODE_SPACE: the new space takes the profile file picked before (SpaceKeeper.importStaging) (3.1). */
    static final String EXTRA_IMPORT = "import";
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
    enum Step
    {
        CURRENT, NEW, REPEAT,
        /** Forgot PIN (11): a recovery key, or the profile's password, typed in a field of their own. */
        RECOVERY, PROFILE,
        /** A new recovery key on its page, shown once. */
        KEY,
        /** The lock's PIN asked again before a recovery key held over an absence past the interval (11). */
        AGAIN
    }

    /** afterAway: the page goes on as it is. */
    static final int AWAY_STAY = 0;
    /** afterAway: what the lock's check opened goes, and the check is asked again (backToCheck). */
    static final int AWAY_CHECK = 1;
    /** afterAway: the recovery key's page goes, the key held, and the lock's PIN is asked before it (askBeforeKey). */
    static final int AWAY_PIN_KEY = 2;

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): what a page of the lock does at step at, back from an
     * absence past the interval (away), opened when a check of this page has opened the lock (a current PIN in
     * Settings, a recovery key or the profile's password after Forgot PIN). A step after that check goes back to it:
     * the new PIN, its repetition, a current PIN answered after the absence. The recovery key's page asks the lock's
     * PIN before the key shows again. A check itself, a new lock's first PIN with nothing to check, and the PIN asked
     * again stay.
     */
    static int afterAway(final boolean away, final Step at, final boolean opened)
    {
        if (!away)
        {
            return AWAY_STAY;
        }
        switch (at)
        {
            case KEY:
                return AWAY_PIN_KEY;
            case CURRENT:
            case NEW:
            case REPEAT:
                return opened ? AWAY_CHECK : AWAY_STAY;
            default:
                return AWAY_STAY;
        }
    }

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): a page of the lock and the app's returns from an absence
     * past its interval (AppLockHelper.longLeaves). The page keeps the count it last saw; one more since is owed an
     * answer (afterAway), given at the step the page is at once no try or write is under way, and once.
     */
    static final class AwayWatch
    {
        private int seen;
        private boolean owed = false;

        AwayWatch(final int longLeaves)
        {
            seen = longLeaves;
        }

        /** The page starts: a return past the interval since it last looked is owed an answer. */
        void started(final int longLeaves)
        {
            if (longLeaves != seen)
            {
                seen = longLeaves;
                owed = true;
            }
        }

        /** What the page does now at step at (afterAway); nothing while busy, and the answer owed then waits. */
        int now(final boolean busy, final Step at, final boolean opened)
        {
            if (busy)
            {
                return AWAY_STAY;
            }
            final int then = afterAway(owed, at, opened);
            owed = false;
            return then;
        }

        boolean owed()
        {
            return owed;
        }
    }

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the step a page goes to when its write was refused. A new
     * recovery key (MODE_RECOVERY) asks the current PIN again, and its right answer tries the key once more: the lock
     * stays as it was, its recovery key, the second space's slots, key.bin and lock/bio.bin with it. Before, that page
     * went on to Set a PIN, and a new PIN typed twice made a whole new lock in place of the one there was. Any other
     * page asks its new PIN again.
     */
    static Step afterNotWritten(final String mode)
    {
        return MODE_RECOVERY.equals(mode) ? Step.CURRENT : Step.NEW;
    }

    /**
     * Whether a new PIN typed twice makes a whole new lock (LockSession.make): on a new lock's page (MODE_SET) only.
     * Change the PIN, another format and a second space write their own, after Forgot PIN the lock is made anew
     * (remake), and any other page writes nothing there.
     */
    static boolean newPinMakesLock(final String mode)
    {
        return MODE_SET.equals(mode);
    }

    private String mode;
    /** The lock vault is on in this build (AppLockHelper.vaultOn); else the PIN record is the lock. */
    private boolean vault;
    private int format;
    /** MODE_FORMAT: the format the new PIN or password takes once the current one opened the lock. */
    private int newFormat = -1;
    /**
     * Opened without the PIN (11): the new PIN makes the lock anew (LockSession.remake). forgotSk is the space key a
     * recovery key gave, null after the profile's password; forgotDbKey the database key that password gives.
     */
    private boolean forgot = false;
    @Nullable
    private byte[] forgotSk;
    /** Forgot PIN, when the recovery key opened the second space's slot (A9): its new PIN seals that slot only. */
    @Nullable
    private LockVault.Slot forgotSecond;
    /** The slot of the space this process runs (A9): 0, or 1 in the second space; the settings open only it. */
    private int spaceIndex = 0;
    @Nullable
    private String forgotDbKey;
    /** The recovery key on its page, until it is closed; then overwritten. */
    @Nullable
    private byte[] shownKey;
    @Nullable
    private Runnable afterKey;
    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the app's absences past the interval, as this page saw
     * them; the format of the lock its check is asked in; the slot whose PIN is asked again before a held recovery key
     * (0, or 1 for the second space's); the page's tile of a secret while the key's own stands in its place.
     */
    private final AwayWatch awayWatch = new AwayWatch(AppLockHelper.longLeaves());
    private int checkFormat;
    private int keySlot = 0;
    @Nullable
    private View keyholeHero;
    private final Runnable settle = this::settleAway;
    /** The words under the title: what a new lock or one opened without the PIN means, the recovery key's note. */
    private TextView noteView;
    /** Forgot PIN? on the lock (11), with the vault. */
    @Nullable
    private TextView forgotButton;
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
    /**
     * The tries left before the erase that the last wrong try told, or -1 (section 6). It stays with the wait's words
     * for the whole wait, until the next try (DESIGN-spaces.md 7.3).
     */
    private int triesLeft = -1;

    private TextView titleView;
    @Nullable
    private LinearLayout cellsRow;
    private View[] cells = new View[0];
    private View[] dots = new View[0];
    @Nullable
    private LinearLayout keypad;
    /**
     * The height left over: above the title on the lock, so the keypad stands low in the thumb's reach; on a page
     * between the input and the keypad, as the kit's PIN page has it (the title and the dots at the top).
     */
    private Space room;
    /** On a page, the kit's tile of a secret over the title; the recovery key's own takes its place. */
    @Nullable
    private View pageHero;
    @Nullable
    private AirStepKit.LineField passwordField;
    private TextView refusal;
    /** The refusal while the clock of a wait runs on it: its words read once, its clock unread (A-56, level 3). */
    private RunningLine waitLine;

    /** The keys of a hardware keyboard on the keypad (dispatchKeyEvent). */
    private final PinKeys.Keypad keyboard = new PinKeys.Keypad()
    {
        @Override
        public void digit(final char digit)
        {
            onDigit(digit);
        }

        @Override
        public void delete()
        {
            onDelete();
        }
    };

    /** Where a keyboard's focus goes back to when the keys come on again (setInputEnabled). */
    private final PinKeys.KeysFocus keysFocus = new PinKeys.KeysFocus();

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

    /** The lock has no header, so no band; setting a PIN keeps the closed header of the other settings. */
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
               || MODE_OPEN.equals(asked) || MODE_LEVEL.equals(asked) || MODE_FORMAT.equals(asked)
               || MODE_RECOVERY.equals(asked) || MODE_SPACE.equals(asked) || MODE_DELETE.equals(asked) ? asked
                                                                                                   : MODE_SET;
        vault = AppLockHelper.vaultOn;
        session = AppLockHelper.lockSession(this);
        // KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, 13.1): the second space has no lock screen of its own (its
        // lock ends it, and the main space's opens), and changes only its own PIN, biometrics and recovery key; making
        // a second space and deleting one belong to the main space and to the second.
        spaceIndex = Spaces.secondLive() ? 1 : 0;
        // A new second space's key belongs to its slot; any other key to the slot of the space this process runs.
        keySlot = MODE_SPACE.equals(mode) ? 1 : spaceIndex;
        if (Spaces.secondLive() && unlockMode())
        {
            SpaceKeeper.close(this, true);
            return;
        }
        if ((Spaces.secondLive() && (MODE_SET.equals(mode) || MODE_LEVEL.equals(mode) || MODE_FORMAT.equals(mode)
                                     || MODE_SPACE.equals(mode)))
            || (!Spaces.secondLive() && MODE_DELETE.equals(mode)) || (MODE_SPACE.equals(mode) && !Spaces.spacesOn))
        {
            finish();
            return;
        }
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
                           || MODE_LEVEL.equals(mode) || MODE_FORMAT.equals(mode) || MODE_RECOVERY.equals(mode)
                           || MODE_SPACE.equals(mode) || MODE_DELETE.equals(mode)))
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
        checkFormat = format;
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
            // The lock has no way back: no header, and Back does nothing (onBack).
            findViewById(R.id.air_screen_toolbar).setVisibility(View.GONE);
            styleLockGround();
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                onBack();
            }
        });

        column.setGravity(Gravity.CENTER_HORIZONTAL);
        // KHANDAQ (accessibility, 22.12.2026): the page's scroll takes no focus of its own here. Out of touch mode it took
        // the first focus before the keys were laid out, and a keyboard's user saw no focus anywhere; now the first
        // focus lands on a key, where it shows (PinKeys).
        findViewById(R.id.air_screen_scroll).setFocusable(false);
        if (unlockMode())
        {
            // KHANDAQ (brand, 18.12.2026): the app's tile of the start in its Night form whatever the theme, the lock
            // ground being dark in both, as iOS shows it on the lock; at the size of the kit's photo there.
            final ImageView tile = new ImageView(this);
            tile.setImageResource(R.drawable.launch_tile_night);
            tile.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int side = res.getDimensionPixelSize(R.dimen.air_brand_tile);
            final LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(side, side);
            markParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_24);
            column.addView(tile, markParams);
        }
        room = new Space(this);
        final LinearLayout.LayoutParams roomParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                   0, 1f);
        if (unlockMode())
        {
            column.addView(room, roomParams);
        }
        else
        {
            // KHANDAQ (redesign v2, registry C01, 19.12.2026): a PIN set, repeated, changed or asked on a page is the
            // kit's page: the tile of a secret over a page's title, as on the password page of the first launch.
            final int heroSide = res.getDimensionPixelSize(R.dimen.kq_size_hero_tile);
            pageHero = AirScreenKit.centred(AirScreenKit.heroTile(this, R.drawable.kq_ic_lock_keyhole,
                                                                  R.color.kq_sunken, R.color.kq_accent),
                                            heroSide, heroSide);
            column.addView(pageHero, AirScreenKit.matchWidth());
        }

        titleView = centred(AirScreenKit.text(this, unlockMode() ? R.style.TextAppearance_KQ_Heading
                                                                 : R.style.TextAppearance_KQ_Display,
                                              unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink));
        ViewCompat.setAccessibilityHeading(titleView, true);
        column.addView(titleView, spaced(unlockMode() ? R.dimen.kq_space_24 : R.dimen.kq_space_16));
        // With the vault, the format a new lock starts at and what it can become (Settings, PIN or password); the PIN
        // record of the builds before: what a forgotten PIN means here. Later the words of the other steps (11).
        noteView = centred(AirScreenKit.body(this, null));
        column.addView(noteView, spaced(R.dimen.kq_space_8));
        if (MODE_SET.equals(mode))
        {
            // KHANDAQ (parity X-2, DESIGN-spaces.md 13.2): with the vault, a PIN can be recovered (11), so the words of
            // the PIN record before it never show there; a new lock of another format than 6 digits has no note.
            showNote(!vault ? getString(R.string.air_pin_set_note)
                            : format == LockVault.FORMAT_SIX ? setNote() : null);
        }
        else
        {
            showNote(null);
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
        waitLine = RunningLine.of(column, refusal);
        if (!unlockMode())
        {
            column.addView(room, roomParams);
        }
        if (length > 0)
        {
            keypad = buildKeypad();
            column.addView(keypad, centredWrap(R.dimen.kq_space_16));
            fitKeypad(keypad);
        }
        if (unlockMode() && vault)
        {
            // Forgot PIN? (11): the last thing on the lock, under the keypad or the field.
            forgotButton = buildForgotButton();
            column.addView(forgotButton, centredWrap(R.dimen.kq_space_16));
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
    protected void onStart()
    {
        super.onStart();
        // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): AppLockHelper has counted this start. The page of the
        // lock takes no absence of the app (AppLockHelper.isAuthScreen), so it answers one past the interval itself: a
        // step after its check goes back to it, the recovery key's page asks the PIN first (afterAway).
        awayWatch.started(AppLockHelper.longLeaves());
        settleAway();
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

    /**
     * A lock is being opened: the lock screen, the current PIN of a change, or the PIN asked again before a held
     * recovery key. Its tries count (section 6).
     */
    private boolean locking()
    {
        return step == Step.CURRENT || step == Step.RECOVERY || step == Step.PROFILE || step == Step.AGAIN;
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
            case RECOVERY:
                return R.string.air_lock_use_recovery;
            case PROFILE:
                return R.string.air_lock_use_profile_password;
            case KEY:
                return R.string.air_lock_recovery_title;
            case AGAIN:
                return password ? R.string.air_lock_enter_password : R.string.air_pin_enter_title;
            case NEW:
                if (forgot)
                {
                    return R.string.air_lock_set_new_title;
                }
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
        // Edge to edge the bars are clear over the content frame (AirScreenActivity.styleWindow).
        findViewById(android.R.id.content).setBackgroundColor(ground);
        final Window window = getWindow();
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);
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
        main.removeCallbacks(settle);
        if (cellsRow != null)
        {
            cellsRow.removeCallbacks(emptyCells);
            cellsRow.removeCallbacks(complete);
        }
        wipeOpened();
        wipeForgot();
        if (shownKey != null)
        {
            Arrays.fill(shownKey, (byte) 0);
            shownKey = null;
        }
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
        removeInput();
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
            column.addView(keypad, column.indexOfChild(unlockMode() ? refusal : room) + 1,
                           centredWrap(R.dimen.kq_space_16));
            fitKeypad(keypad);
        }
        else
        {
            passwordField = buildPasswordField();
            column.addView(passwordField, at, spaced(R.dimen.kq_space_24));
        }
    }

    /** The input taken away: the cells and the keypad, a field, or the recovery key's page. */
    private void removeInput()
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
        for (int i = column.getChildCount() - 1; i >= 0; i--)
        {
            final Object tag = column.getChildAt(i).getTag(R.id.air_screen_root);
            // The key's card and its tile too, when the page goes before the PIN asked again (askBeforeKey).
            if ("recovery_key".equals(tag) || "recovery_kept".equals(tag) || "recovery_card".equals(tag)
                || "recovery_hero".equals(tag))
            {
                column.removeViewAt(i);
            }
        }
        entered.setLength(0);
        cells = new View[0];
        dots = new View[0];
    }

    /** The words under the title, or none. */
    private void showNote(@Nullable final CharSequence words)
    {
        noteView.setText(words);
        noteView.setVisibility(words == null || words.length() == 0 ? View.GONE : View.VISIBLE);
        if (unlockMode())
        {
            noteView.setTextColor(AirUi.color(this, R.color.kq_fixed_white));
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
     * On a short screen (360 by 640, a large font) the keys grow lower, from 54dp towards the 48dp touch target,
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
                        params.height = next;
                        key.setLayoutParams(params);
                    }
                }
            }
        });
    }

    // ---- the cells and the keypad ----

    /**
     * The dots of the PIN, 4 or 6, left to right in every language, as the kit's: an empty ring for a digit to come,
     * filled for one typed. On the lock white rings that fill white (the lock ground is dark in both themes); on a
     * page, rings of the second ink that fill with the action colour. TalkBack reads them as one: the title, and how
     * many digits are in.
     */
    private LinearLayout buildCells()
    {
        final Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setScreenReaderFocusable(row, true);
        final int side = res.getDimensionPixelSize(R.dimen.kq_size_pin_dot);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int ring = res.getDimensionPixelSize(R.dimen.air_pin_dot_ring);
        final int empty = AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink_2);
        final ColorStateList full = ColorStateList.valueOf(
                AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_accent));
        cells = new View[length];
        dots = new View[length];
        for (int i = 0; i < length; i++)
        {
            final FrameLayout cell = new FrameLayout(this);
            final GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setStroke(ring, empty);
            cell.setBackground(circle);
            cell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            final View dot = new View(this);
            dot.setBackgroundResource(R.drawable.air_bg_dot);
            dot.setBackgroundTintList(full);
            dot.setVisibility(View.INVISIBLE);
            cell.addView(dot, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.MATCH_PARENT));
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(side, side);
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
        final int down = getResources().getDimensionPixelSize(R.dimen.kq_space_10);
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
        final int width = keyWidth();
        final int height = res.getDimensionPixelSize(R.dimen.kq_size_pin_key);
        final int across = res.getDimensionPixelSize(R.dimen.kq_space_10);
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (int i = 0; i < keys.length; i++)
        {
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
            params.setMarginStart(i == 0 ? 0 : across);
            row.addView(keys[i], params);
        }
        final LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                  ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = top;
        keypad.addView(row, rowParams);
    }

    /**
     * The kit's key width, or a third of the page's room on a narrow screen (three keys and their gaps fit 320dp),
     * never under the touch target.
     */
    private int keyWidth()
    {
        final Resources res = getResources();
        final int most = res.getDimensionPixelSize(R.dimen.air_pin_key_width);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_10);
        final int room = res.getDisplayMetrics().widthPixels - column.getPaddingLeft() - column.getPaddingRight();
        final int third = (room - 2 * gap) / 3;
        return Math.max(res.getDimensionPixelSize(R.dimen.kq_size_target_android), Math.min(most, third));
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

    /** Delete, the kit's glyph at the end of the last row, named for TalkBack. */
    private View deleteKey()
    {
        final ImageView key = new ImageView(this);
        key.setImageResource(R.drawable.kq_ic_delete);
        key.setScaleType(ImageView.ScaleType.CENTER);
        key.setBackgroundResource(unlockMode() ? R.drawable.air_bg_pin_delete_lock : R.drawable.air_bg_pin_delete);
        key.setImageTintList(ColorStateList.valueOf(
                AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink)));
        key.setContentDescription(getString(R.string.air_pin_delete_digit));
        key.setClickable(true);
        key.setFocusable(true);
        key.setOnClickListener(v -> onDelete());
        AirUi.markAsButton(key);
        return key;
    }

    /** A key: its label centred in the pill and shrunk at a large font size instead of clipped. */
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
        return buildPasswordField(false);
    }

    /**
     * recovery: the field of a recovery key (11), its 28 characters seen as typed, in capitals, left to right, with
     * the same rules of no suggestions, no learning, no saved state and no autofill.
     */
    private AirStepKit.LineField buildPasswordField(final boolean recovery)
    {
        final AirStepKit.LineField field = new AirStepKit.LineField(this, null, !recovery);
        final EditText edit = field.edit;
        // As LineField: the input type sets the monospace face, and the dots keep the body face.
        final Typeface face = edit.getTypeface();
        if (recovery)
        {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                              | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            edit.setHint(R.string.air_lock_recovery_hint);
            edit.setTextDirection(View.TEXT_DIRECTION_LTR);
        }
        else
        {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                              | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        edit.setTypeface(face);
        if (!recovery)
        {
            edit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        }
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

    /**
     * A hardware keyboard types the PIN too: its digits, the number pad and Delete, before any view sees them
     * (PinKeys). In onKeyDown, after the views, the page's scroll could spend the first digit on moving the focus.
     */
    @Override
    public boolean dispatchKeyEvent(final KeyEvent event)
    {
        if (keypad != null && PinKeys.route(event, getCurrentFocus(), keyboard))
        {
            return true;
        }
        return super.dispatchKeyEvent(event);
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
            case RECOVERY:
                attemptForgot(typed, true);
                break;
            case PROFILE:
                attemptForgot(typed, false);
                break;
            case KEY:
                break;
            case AGAIN:
                attemptAgain(typed);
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
        // The lock opens either space; a setting only the space this process runs (A9: the other's PIN counts wrong).
        final int only = unlockMode() ? -1 : spaceIndex;
        WORK.execute(() -> {
            final LockSession.Result result = lock.attemptAt(typed, only);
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
                if (result.opened != null && result.opened.index == 1)
                {
                    // The second space's PIN (A9; 3.3): this process ends and the next one opens that space.
                    openSecond(result.opened);
                    return;
                }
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
            if (awayNow(Step.CURRENT) == AWAY_CHECK)
            {
                // KHANDAQ (lock, 23.12.2026; 11): typed before an absence past the interval, answered after it.
                backToCheck();
                return;
            }
            if (MODE_DELETE.equals(mode))
            {
                deleteSpace();
                return;
            }
            if (MODE_BIOMETRIC.equals(mode))
            {
                promptTurnOn();
                return;
            }
            if (MODE_RECOVERY.equals(mode))
            {
                makeRecoveryKey();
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
        refuseWrong(length == 0 ? R.string.air_lock_wrong_password : R.string.air_pin_wrong, result);
    }

    /**
     * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the PIN asked again before a held recovery key, tried at
     * the slot of that key's space only, as a setting of a space tries it; its answer not before 600 ms (7.3).
     */
    private void attemptAgain(final String typed)
    {
        setBusy(true);
        final long lastKey = SystemClock.uptimeMillis();
        final LockSession lock = session;
        final int only = keySlot;
        WORK.execute(() -> {
            final LockSession.Result result = lock.attemptAt(typed, only);
            final long early = lastKey + ANSWER_FLOOR_MS - SystemClock.uptimeMillis();
            main.postDelayed(() -> answeredAgain(result), Math.max(0L, early));
        });
    }

    /** Right: the same key on its page again. Else the answer of any try: the refusal, a wait, the erase. */
    private void answeredAgain(final LockSession.Result result)
    {
        if (!result.right || isDestroyed() || isFinishing())
        {
            answered(result);
            return;
        }
        if (result.opened != null)
        {
            result.opened.wipe();
        }
        setBusy(false);
        showKey(shownKey, afterKey);
    }

    /**
     * A wrong try: the same reaction, with the tries left before the erase from the seventh when erasing is on (6);
     * the tenth with erasing on erases everything at once (eraseNow); else the wait it starts.
     */
    private void refuseWrong(@StringRes final int words, final LockSession.Result result)
    {
        triesLeft = result.remaining;
        if (result.remaining >= 0)
        {
            refuse(getString(words) + " " + triesLeftWords());
        }
        else
        {
            refuse(words);
        }
        if (result.erase)
        {
            Log.i(TAG, "the tenth wrong try with erasing on: erase everything");
            eraseNow();
            return;
        }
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
        if (MODE_FORMAT.equals(mode) || forgot)
        {
            // The vault is made again (in the new format, or anew after Forgot PIN): no other slot can open with it,
            // only the rules of 7.2; nothing here needs the binding's key, which may be what was lost.
            chosen(typed, LockSession.formatRefusal(typed, format) != null);
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        WORK.execute(() -> {
            // A new second space's PIN may not be the main space's, nor a space's the other's (7.2).
            final boolean refusedNew = lock.changeRefusal(typed, MODE_SPACE.equals(mode) ? 1 : spaceIndex) != null;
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

    /** The words of a new PIN or password refused by 7.2, whatever the reason. */
    @StringRes
    private int cannotUseWords()
    {
        return length == 0 ? R.string.air_lock_cannot_use_password : R.string.air_lock_cannot_use_pin;
    }

    private void chosen(final String typed, final boolean refusedNew)
    {
        if (refusedNew)
        {
            refuse(cannotUseWords());
            return;
        }
        firstEntry = typed;
        moveTo(Step.REPEAT);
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
        if (forgot)
        {
            remakeAfterForgot(first);
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        final LockVault.Slot opened = openedMain;
        final boolean change = MODE_CHANGE.equals(mode);
        final boolean reformat = MODE_FORMAT.equals(mode);
        final boolean create = MODE_SPACE.equals(mode);
        final boolean makes = newPinMakesLock(mode);
        final java.io.File imported = create && getIntent().getBooleanExtra(EXTRA_IMPORT, false)
                                      ? SpaceKeeper.importStaging(this) : null;
        final int into = format;
        final android.content.Context app = getApplicationContext();
        WORK.execute(() -> {
            boolean written;
            // A new lock and another format end on a new recovery key (11); Change the PIN keeps the one there is.
            final byte[] key = change ? null : lock.newRecoveryKeyBytes();
            if (change)
            {
                written = opened != null && lock.changePin(opened, first);
            }
            else if (reformat)
            {
                written = opened != null && lock.changeFormat(opened, first, into, key);
            }
            else if (create)
            {
                // A9 (13.3): any older second space erased, then the new one's folder, key.bin, settings and slots.
                final LockVault.Slot made = opened != null ? SpaceKeeper.create(app, lock, LockVault.NATIVE,
                                                                                SpaceKeeper.DATABASES, first, key,
                                                                                imported)
                                                           : null;
                written = made != null;
                if (made != null)
                {
                    made.wipe();
                }
            }
            else if (makes)
            {
                final LockVault.Slot made = lock.make(first, format, key);
                written = made != null;
                if (made != null)
                {
                    made.wipe();
                }
            }
            else
            {
                // KHANDAQ (lock, 23.12.2026; 11): no other page makes a lock over the one there is.
                written = false;
            }
            final boolean done = written;
            if (!done && key != null)
            {
                Arrays.fill(key, (byte) 0);
            }
            main.post(() -> written(done, done ? key : null));
        });
    }

    private void written(final boolean done, @Nullable final byte[] key)
    {
        if (isDestroyed())
        {
            if (key != null)
            {
                Arrays.fill(key, (byte) 0);
            }
            return;
        }
        setBusy(false);
        firstEntry = null;
        if (done)
        {
            setResult(RESULT_OK);
            if (key != null)
            {
                showKey(key, this::finish);
                return;
            }
            finish();
            return;
        }
        Log.i(TAG, "the lock was not written");
        if (afterNotWritten(mode) == Step.CURRENT)
        {
            // KHANDAQ (lock, 23.12.2026; 11): a new recovery key not written: the lock as it was, its PIN asked again.
            backToCheck();
        }
        else
        {
            moveTo(Step.NEW);
        }
        refuse(R.string.air_lock_not_written);
    }

    private void moveTo(final Step next)
    {
        if (awayNow(next) == AWAY_CHECK)
        {
            // KHANDAQ (lock, 23.12.2026; 11): back from an absence past the interval, a step after the check goes.
            backToCheck();
            return;
        }
        step = next;
        clearInput();
        showTitle(titleFor(next));
        if (forgot && (next == Step.NEW || next == Step.REPEAT))
        {
            showNote(getString(R.string.air_lock_set_new_message));
        }
        else if (MODE_SPACE.equals(mode) && (next == Step.NEW || next == Step.REPEAT))
        {
            showNote(getString(R.string.air_space_pin_note));
        }
        if (forgotButton != null)
        {
            forgotButton.setVisibility(next == Step.CURRENT ? View.VISIBLE : View.GONE);
        }
        restRefusal();
        // KHANDAQ (accessibility, 22.12.2026): each step says its title. Only Repeat said it, so Change PIN went on
        // from the right current PIN to the new one in silence, as did the steps after Forgot PIN and a mismatch.
        // Accessibility A (docs/SPOKEN.md): the title of the step is the title of the PIN's pane, which a screen
        // reader says as a new screen's title.
        ViewCompat.setAccessibilityPaneTitle(column, titleView.getText());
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
            byte[] recovery = null;
            if (result.right && result.opened != null)
            {
                final String key = MainActivity.PREF__DB_secrect_key;
                moved = level == 2 ? AppLockHelper.toLevelTwo(app, result.opened, typed, key)
                                   : AppLockHelper.toLevelOne(app, result.opened, typed);
                if (moved && level == 2)
                {
                    // Level 2 is offered a new recovery key (11): with key.bin, it is the way back without the PIN.
                    recovery = lock.newRecoveryKeyBytes();
                    final LockVault.Slot atTwo = new LockVault.Slot(0, LockVault.KIND_MAIN, 2, result.opened.spaceId,
                                                                    result.opened.sk);
                    if (!lock.newRecoveryKey(atTwo, recovery))
                    {
                        Arrays.fill(recovery, (byte) 0);
                        recovery = null;
                    }
                }
                result.opened.wipe();
            }
            final boolean done = moved;
            final byte[] shown = recovery;
            final long early = lastKey + ANSWER_FLOOR_MS - SystemClock.uptimeMillis();
            main.postDelayed(() -> {
                if (isDestroyed() || isFinishing())
                {
                    if (shown != null)
                    {
                        Arrays.fill(shown, (byte) 0);
                    }
                    return;
                }
                if (done)
                {
                    setResult(RESULT_OK);
                    if (shown != null)
                    {
                        setBusy(false);
                        showKey(shown, this::finish);
                        return;
                    }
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

    // ---- the way back (task 18, A11; DESIGN-spaces.md 6, 11, 13.3) ----

    /** Back: from a field of Forgot PIN to the PIN; on the key's page the key is not kept; the lock has no way back. */
    private void onBack()
    {
        if (step == Step.KEY)
        {
            declineKey();
            return;
        }
        if (step == Step.AGAIN)
        {
            // The PIN asked again before the key: on a page Back leaves the key unseen, as on its page; the lock has
            // no way back.
            if (!unlockMode() && !busy)
            {
                declineKey();
            }
            return;
        }
        if (step == Step.RECOVERY || step == Step.PROFILE)
        {
            backToPin();
            return;
        }
        if (unlockMode() || forgot || busy)
        {
            // Do NOT let the user bypass the lock with the back button, nor leave a lock half made.
            return;
        }
        finish();
    }

    /** Forgot PIN? (or Forgot password?): quiet, under the keypad or the field. */
    private TextView buildForgotButton()
    {
        final TextView button = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label,
                                                  unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink_2);
        button.setText(format == LockVault.FORMAT_PASSWORD ? R.string.air_lock_forgot_password
                                                           : R.string.air_lock_forgot_pin);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundResource(R.drawable.air_bg_icon_button);
        final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        button.setPadding(pad, pad, pad, pad);
        button.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
        button.setOnClickListener(v -> showForgot());
        AirUi.markAsButton(button);
        return button;
    }

    /**
     * The three ways (11): a recovery key, always; the profile's password only where the profile has one, which says
     * nothing of any other space; Erase everything, always. Nothing here names a space.
     */
    private void showForgot()
    {
        if (busy || step != Step.CURRENT)
        {
            return;
        }
        final AirSheet sheet = AirSheet.create(this, getString(R.string.air_lock_forgot_title),
                                               getString(R.string.air_lock_forgot_message));
        if (sheet == null)
        {
            return;
        }
        sheet.verbThen(getString(R.string.air_lock_use_recovery), false, () -> toField(Step.RECOVERY));
        if (DbSecretKeyStorage.prefersManualPasswordUnlock(this))
        {
            sheet.otherVerb(getString(R.string.air_lock_use_profile_password), () -> toField(Step.PROFILE));
        }
        sheet.otherVerb(getString(R.string.air_lock_erase_everything), this::askErase);
        sheet.cancel(null);
        sheet.show();
    }

    /** The question of Erase everything, held for 3 seconds (LockEraseQuestion). */
    private void askErase()
    {
        LockEraseQuestion.ask(this, this::eraseNow);
    }

    /** Erase everything now: the preferences and the lock at once, then the app starts again and finishes it. */
    private void eraseNow()
    {
        setBusy(true);
        if (!AppLockHelper.eraseEverything(this))
        {
            setBusy(false);
            sayRefusal(getString(R.string.air_lock_erase_failed));
        }
    }

    /** A field of Forgot PIN in place of the keypad: the recovery key, or the profile's password. */
    private void toField(final Step field)
    {
        removeInput();
        length = 0;
        passwordField = buildPasswordField(field == Step.RECOVERY);
        column.addView(passwordField, column.indexOfChild(refusal), spaced(R.dimen.kq_space_24));
        moveTo(field);
    }

    /** Back from a field of Forgot PIN to the PIN, in the lock's format. */
    private void backToPin()
    {
        useFormat(format);
        moveTo(Step.CURRENT);
        checkWait();
    }

    /**
     * A recovery key (recovery) or the profile's password tried at the lock, off the main thread and on the one counter
     * of wrong tries, its answer not before 600 ms after the last key (7.3). The password is checked as the sign-in
     * checks it: its key, from the profile's salt, opens the database.
     */
    private void attemptForgot(final String typed, final boolean recovery)
    {
        setBusy(true);
        final long lastKey = SystemClock.uptimeMillis();
        final LockSession lock = session;
        final android.content.Context app = getApplicationContext();
        WORK.execute(() -> {
            final String[] dbKey = new String[1];
            final LockSession.Result result = recovery ? lock.attemptRecovery(typed) : lock.attemptPassword(() -> {
                dbKey[0] = profileKey(app, typed);
                return dbKey[0] != null && DbSecretKeyStorage.opensDatabase(app, dbKey[0]);
            });
            final long early = lastKey + ANSWER_FLOOR_MS - SystemClock.uptimeMillis();
            main.postDelayed(() -> answeredForgot(result, recovery, result.right ? dbKey[0] : null),
                             Math.max(0L, early));
        });
    }

    /** The database key the profile's password gives (the sign-in's PBKDF2 with the profile's salt), or null. */
    @Nullable
    private static String profileKey(final android.content.Context app, final String password)
    {
        try
        {
            final String salt = androidx.preference.PreferenceManager.getDefaultSharedPreferences(app)
                                                                     .getString("DB_secret_salt", null);
            return salt == null || password.isEmpty() ? null
                                                      : DbSecretKeyStorage.deriveManualPasswordHashWithSalt(password, salt);
        }
        catch (Exception e)
        {
            Log.i(TAG, "profileKey:EE:" + e.getClass().getSimpleName());
            return null;
        }
    }

    private void answeredForgot(final LockSession.Result result, final boolean recovery, @Nullable final String dbKey)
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
        if (result.notRecoveryKey)
        {
            // Not a key at all: said so, and nothing was counted.
            refuse(R.string.air_lock_not_recovery);
            return;
        }
        if (result.refusedByWait)
        {
            clearInput();
            startWait(result.wait);
            return;
        }
        if (!result.right)
        {
            refuseWrong(recovery ? R.string.air_lock_not_recovery : R.string.air_lock_wrong_password, result);
            return;
        }
        // Opened without the PIN: a new PIN in the lock's format, and the lock made anew with a new recovery key.
        forgot = true;
        if (result.opened != null && result.opened.index == 1)
        {
            // The second space's recovery key (A9; 11): only its slot is sealed again, under its new PIN.
            forgotSecond = result.opened;
            forgotSk = null;
        }
        else
        {
            forgotSk = result.opened != null ? Arrays.copyOf(result.opened.sk, result.opened.sk.length) : null;
            if (result.opened != null)
            {
                result.opened.wipe();
            }
        }
        forgotDbKey = dbKey;
        useFormat(format);
        moveTo(Step.NEW);
    }

    /**
     * The new PIN after Forgot PIN: the lock made anew (LockSession.remake) at the level the lock is at (key.bin says
     * level 2), with the space key the recovery key gave, or a new one after the profile's password, whose database key
     * then goes into key.bin under it at level 2; a biometric copy of an old key goes. Then the new recovery key, then
     * the lock opens (MODE_OPEN: the profile, from key.bin). KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 7.2, 11):
     * with a second space there only the main space's slots are written, and a new PIN that opens the second space is
     * refused with the words of a weak one.
     */
    private void remakeAfterForgot(final String first)
    {
        if (forgotSecond != null)
        {
            remakeSecondAfterForgot(first);
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        final android.content.Context app = getApplicationContext();
        final byte[] sk = forgotSk;
        final String dbKey = forgotDbKey;
        WORK.execute(() -> {
            final int level = lock.levelTwo() ? 2 : 1;
            final byte[] key = lock.newRecoveryKeyBytes();
            LockVault.Slot made = lock.remake(sk, level, first, key);
            // Not written: a PIN that opens the other space (7.2) is told apart from a write refused.
            final boolean refused = made == null && lock.forgotRefusal(first, 0) != null;
            if (made != null && sk == null)
            {
                // A new space key: the biometric copy of the old one opens nothing (9.1).
                LockBiometric.turnOff(app);
                if (level == 2)
                {
                    final byte[] secret = dbKey != null ? dbKey.getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                                        : null;
                    if (secret == null || !lock.writeProfileSecret(made, secret))
                    {
                        Log.i(TAG, "forgot: key.bin was not written under the new key");
                    }
                    if (secret != null)
                    {
                        Arrays.fill(secret, (byte) 0);
                    }
                }
            }
            final LockVault.Slot opened = made;
            main.post(() -> {
                if (isDestroyed())
                {
                    Arrays.fill(key, (byte) 0);
                    if (opened != null)
                    {
                        opened.wipe();
                    }
                    return;
                }
                setBusy(false);
                firstEntry = null;
                if (opened == null)
                {
                    Arrays.fill(key, (byte) 0);
                    Log.i(TAG, "forgot: the lock was not made anew");
                    moveTo(Step.NEW);
                    refuse(refused ? cannotUseWords() : R.string.air_lock_not_written);
                    return;
                }
                wipeForgot();
                showKey(key, () -> {
                    if (MODE_OPEN.equals(mode))
                    {
                        openProfile(opened);
                        return;
                    }
                    opened.wipe();
                    AppLockHelper.markProcessUnlocked();
                    finish();
                });
            });
        });
    }

    private void wipeForgot()
    {
        if (forgotSk != null)
        {
            Arrays.fill(forgotSk, (byte) 0);
            forgotSk = null;
        }
        if (forgotSecond != null)
        {
            forgotSecond.wipe();
            forgotSecond = null;
        }
        forgotDbKey = null;
    }

    /**
     * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 11): the new PIN after the second space's recovery key: its slot sealed
     * under it, its recovery slot under a new key, the main space's slots kept; the new key shown once, then that
     * space opens. A PIN the rules refuse, or one the key store does not seal, is asked again.
     */
    private void remakeSecondAfterForgot(final String first)
    {
        setBusy(true);
        final LockSession lock = session;
        final LockVault.Slot opened = forgotSecond;
        WORK.execute(() -> {
            final byte[] key = lock.newRecoveryKeyBytes();
            final LockVault.Slot made = lock.remakeSecond(opened, first, key);
            // Not written: a PIN that opens the main space (7.2) is told apart from a write refused.
            final boolean refused = made == null && lock.forgotRefusal(first, 1) != null;
            main.post(() -> {
                if (isDestroyed())
                {
                    Arrays.fill(key, (byte) 0);
                    if (made != null)
                    {
                        made.wipe();
                    }
                    return;
                }
                setBusy(false);
                firstEntry = null;
                if (made == null)
                {
                    Arrays.fill(key, (byte) 0);
                    moveTo(Step.NEW);
                    refuse(refused ? cannotUseWords() : R.string.air_lock_not_written);
                    return;
                }
                wipeForgot();
                // The key of the second space: its new PIN is the one asked again before it (askBeforeKey).
                keySlot = 1;
                showKey(key, () -> openSecond(made));
            });
        });
    }

    // ---- the second space (task 18, A9; docs/DESIGN-spaces.md 3.3, 13.3, F14) ----

    /**
     * The second space's slot opened at the lock (its PIN, its recovery key, or biometrics that open it): a running
     * call or file transfer, which the restart would end, is asked about first; then the slot is handed over and this
     * process ends, the next one opening into that space. The lock's ground stays until it does.
     */
    private void openSecond(final LockVault.Slot slot)
    {
        setBusy(true);
        final java.io.File files = Spaces.unwrapped(this).getFilesDir();
        WORK.execute(() -> {
            // Biometrics hold the slot index and SK only (5.1): the space whose key.bin opens under that SK.
            final boolean named = !Arrays.equals(slot.spaceId, new byte[LockVault.SPACE_ID_SIZE]);
            final byte[] id = named ? slot.spaceId : SpaceKeeper.idOf(files, LockVault.NATIVE, slot.sk);
            final LockVault.Slot handed = id == null ? null
                                                     : new LockVault.Slot(1, LockVault.KIND_SECOND, 2, id, slot.sk);
            main.post(() -> {
                if (isDestroyed() || handed == null)
                {
                    slot.wipe();
                    if (!isDestroyed())
                    {
                        setBusy(false);
                        refuse(R.string.air_lock_open_failed);
                    }
                    return;
                }
                if (Callstate.state != 0 || TransferWakeLock.movingNow())
                {
                    final boolean[] going = {false};
                    final com.google.android.material.bottomsheet.BottomSheetDialog sheet = AirQuestion.ask(
                            this, getString(R.string.air_space_switch_question),
                            getString(R.string.air_space_switch_message), getString(R.string.air_space_open_verb), true,
                            () -> {
                                going[0] = true;
                                handOver(handed);
                            });
                    if (sheet == null)
                    {
                        slot.wipe();
                        setBusy(false);
                        return;
                    }
                    // Dismissed without the verb: the keypad again, and the key overwritten.
                    sheet.setOnDismissListener(d -> main.post(() -> {
                        if (!going[0] && !isDestroyed())
                        {
                            slot.wipe();
                            setBusy(false);
                            clearInput();
                        }
                    }));
                    return;
                }
                handOver(handed);
            });
        });
    }

    private void handOver(final LockVault.Slot slot)
    {
        if (!SpaceKeeper.switchTo(this, slot))
        {
            setBusy(false);
            refuse(R.string.air_lock_not_written);
        }
    }

    /** MODE_DELETE, the second space's PIN right: its slots drawn anew, its folders gone, the main space locked. */
    private void deleteSpace()
    {
        final LockVault.Slot slot = openedMain;
        openedMain = null;
        if (slot != null)
        {
            slot.wipe();
        }
        if (!SpaceKeeper.delete(this, session))
        {
            refuse(R.string.air_lock_not_written);
        }
    }

    /** MODE_RECOVERY, the current PIN right: a new recovery key for the main space, then its page. */
    private void makeRecoveryKey()
    {
        final LockVault.Slot slot = openedMain;
        if (slot == null)
        {
            finish();
            return;
        }
        setBusy(true);
        final LockSession lock = session;
        WORK.execute(() -> {
            final byte[] key = lock.newRecoveryKeyBytes();
            final boolean done = lock.newRecoveryKey(slot, key);
            if (!done)
            {
                Arrays.fill(key, (byte) 0);
            }
            main.post(() -> written(done, done ? key : null));
        });
    }

    /**
     * The recovery key on its page, shown once (11): its 28 characters left to right, what it is for, and I wrote it
     * down, which closes the page; Back closes it too, as a key not kept, which one sentence says. Nothing copies it.
     * KHANDAQ (redesign v2, C01, no mockup; as iOS's AirLockRecovery): the nearest pieces of the kit: the hero tile of a
     * secret (the key) over the title, the key on the kit's card (the ID card's paper and mono), I wrote it down filled.
     */
    private void showKey(final byte[] key, final Runnable done)
    {
        shownKey = key;
        afterKey = done;
        if (awayNow(Step.KEY) == AWAY_PIN_KEY)
        {
            // KHANDAQ (lock, 23.12.2026; 11): back from an absence past the interval before it showed: the PIN first.
            askBeforeKey();
            return;
        }
        removeInput();
        length = 0;
        keyholeHero = pageHero;
        if (pageHero != null)
        {
            column.removeView(pageHero);
            pageHero = null;
        }
        final int heroSide = getResources().getDimensionPixelSize(R.dimen.kq_size_hero_tile);
        final View hero = AirScreenKit.centred(AirScreenKit.heroTile(this, R.drawable.kq_ic_key_round,
                                                                     R.color.kq_sunken, R.color.kq_accent),
                                               heroSide, heroSide);
        hero.setTag(R.id.air_screen_root, "recovery_hero");
        column.addView(hero, column.indexOfChild(titleView), AirScreenKit.matchWidth());
        // The mono face of the design system, as an ID is shown, so each character reads apart; on the kit's card, the
        // paper of an ID card, in its ink whatever the ground of the lock.
        final TextView text = AirScreenKit.text(this, R.style.TextAppearance_KQ_MonoEntry, R.color.kq_ink);
        text.setText(LockVault.recoveryText(key));
        text.setTextDirection(View.TEXT_DIRECTION_LTR);
        text.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        text.setTextIsSelectable(false);
        text.setTag(R.id.air_screen_root, "recovery_key");
        centred(text);
        final LinearLayout card = AirScreenKit.card(this, true);
        card.addView(text, AirScreenKit.matchWidth());
        card.setTag(R.id.air_screen_root, "recovery_card");
        column.addView(card, column.indexOfChild(refusal), spaced(R.dimen.kq_space_24));
        final TextView kept;
        if (unlockMode())
        {
            // On the dark lock ground the ink button would not show its shape: the lock's own translucent white.
            kept = AirScreenKit.button(this, getString(R.string.air_lock_recovery_kept), true);
            kept.setBackgroundResource(R.drawable.air_bg_pin_cell_lock);
            kept.setTextColor(AirUi.color(this, R.color.kq_fixed_white));
        }
        else
        {
            // On a page the kit's main action: the accent pill.
            kept = AirScreenKit.accentButton(this, getString(R.string.air_lock_recovery_kept), 0);
        }
        kept.setTag(R.id.air_screen_root, "recovery_kept");
        kept.setOnClickListener(v -> closeKey());
        column.addView(kept, column.indexOfChild(refusal) + 1, spaced(R.dimen.kq_space_24));
        step = Step.KEY;
        showTitle(titleFor(Step.KEY));
        showNote(getString(R.string.air_lock_recovery_message));
        if (forgotButton != null)
        {
            forgotButton.setVisibility(View.GONE);
        }
        restRefusal();
        ViewCompat.setAccessibilityPaneTitle(column, titleView.getText());
    }

    /** I wrote it down: the key overwritten, and on. */
    private void closeKey()
    {
        final Runnable done = afterKey;
        afterKey = null;
        if (shownKey != null)
        {
            Arrays.fill(shownKey, (byte) 0);
            shownKey = null;
        }
        if (done != null)
        {
            done.run();
        }
    }

    /** A key not kept: one sentence says what that means (11), then on, as with the key kept. */
    private void declineKey()
    {
        final AirSheet sheet = AirSheet.create(this, getString(R.string.air_lock_recovery_declined_title),
                                               getString(R.string.air_lock_recovery_declined));
        if (sheet == null)
        {
            closeKey();
            return;
        }
        sheet.verbThen(getString(R.string.error_ok_button), false, this::closeKey);
        sheet.holdOpen();
        sheet.show();
    }

    // ---- an absence past the interval (KHANDAQ, lock, 23.12.2026; docs/DESIGN-spaces.md 11) ----

    /**
     * What the page does at step at about a return from an absence past the interval it has not answered yet
     * (afterAway): opened when a check of this page opened the lock, a current PIN or Forgot PIN's way.
     */
    private int awayNow(final Step at)
    {
        return awayWatch.now(busy, at, forgot || openedMain != null);
    }

    /** The return owed an answer, at the step the page stands at: on its start, and once a try or a write ended. */
    private void settleAway()
    {
        if (step == null || isFinishing() || isDestroyed())
        {
            return;
        }
        final int then = awayNow(step);
        if (then == AWAY_CHECK)
        {
            backToCheck();
        }
        else if (then == AWAY_PIN_KEY)
        {
            askBeforeKey();
        }
    }

    /**
     * Back to the lock's check: what it opened is overwritten and a new PIN half chosen goes; the check is asked again
     * in the lock's format, on the lock the PIN with Forgot PIN? under it. A biometric prompt to turn biometrics on is
     * cancelled, which ends that page (promptEnded).
     */
    private void backToCheck()
    {
        if (biometricCancel != null)
        {
            biometricCancel.cancel();
            biometricCancel = null;
        }
        wipeOpened();
        wipeForgot();
        forgot = false;
        firstEntry = null;
        useFormat(checkFormat);
        showNote(null);
        moveTo(Step.CURRENT);
        checkWait();
    }

    /**
     * The recovery key's page goes and the key stays held: the PIN of the lock it belongs to, as it is now, is asked,
     * and once it is right the same key shows again (answeredAgain). No biometrics here.
     */
    private void askBeforeKey()
    {
        removeInput();
        if (keyholeHero != null)
        {
            pageHero = keyholeHero;
            keyholeHero = null;
            column.addView(pageHero, column.indexOfChild(titleView), AirScreenKit.matchWidth());
        }
        biometrics = false;
        useFormat(format);
        showNote(MODE_SPACE.equals(mode) ? getString(R.string.air_space_pin_note) : null);
        moveTo(Step.AGAIN);
        checkWait();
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
                                     answered(done));
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private BiometricPrompt.AuthenticationCallback answered(final Consumer<Cipher> done)
    {
        return new BiometricPrompt.AuthenticationCallback()
        {
            @Override
            public void onAuthenticationSucceeded(final BiometricPrompt.AuthenticationResult result)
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
        };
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
        refuse(getString(words));
    }

    private void refuse(final CharSequence words)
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
            // The next try is typed in the same field: the focus stays there, not on the show-password toggle.
            passwordField.edit.requestFocus();
        }
        sayRefusal(words);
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
            // The tries left stay with a wait the lock shows again, the screen made anew during it (7.3).
            final int remaining = left > 0 ? lock.remaining() : -1;
            main.post(() -> {
                if (isDestroyed() || !locking())
                {
                    return;
                }
                if (left > 0)
                {
                    if (waitEndsAt == 0L)
                    {
                        if (triesLeft < 0)
                        {
                            triesLeft = remaining;
                        }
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
        // The count is not read out every second: the line is no live region of its own during the wait. KHANDAQ
        // (accessibility A-56, 27.12.2026): taken off before the words, which the line then says once as a line
        // that is none (SpokenOnce). Taken off after them, with reduced motion the words went out from its own
        // live region and it was none in the same moment, so TalkBack, which reads the change a moment later, said
        // nothing.
        ViewCompat.setAccessibilityLiveRegion(refusal, ViewCompat.ACCESSIBILITY_LIVE_REGION_NONE);
        // KHANDAQ (accessibility A-56, level 3, 27.12.2026): the words are read once, with the time left. A lock shown
        // again during a wait had TalkBack read them three times in 8 seconds: said by the line, read again by
        // TalkBack's first focus of the screen, which goes to the line while the keys are off, and read at each second
        // of the clock its focus stood on. The clock's changes go out unread now (RunningLine); on a screen that comes
        // the words are only shown, and said after TalkBack's first focus of it only if that focus went elsewhere.
        waitLine.start();
        if (waitLine.settled())
        {
            sayRefusal(waitWords(seconds));
        }
        else
        {
            showWaitWords(waitWords(seconds));
            waitLine.owe(this::sayWaitLeft);
        }
        main.removeCallbacks(waitTick);
        main.postDelayed(waitTick, 1000L);
    }

    /** The words of a wait on the line, in the colour of a refusal, with nothing said (RunningLine.owe). */
    private void showWaitWords(final CharSequence words)
    {
        AirStepKit.showHint(refusal, words);
        refusal.setTextColor(AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_danger));
    }

    /** The words of a wait owed to a screen that comes, said by the line as it shows them now: no fade again. */
    private void sayWaitLeft()
    {
        final SpokenOnce spoken = AirUi.heldForWords(refusal, null);
        if (spoken != null)
        {
            spoken.say(refusal.getText());
        }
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
        triesLeft = -1;
        main.removeCallbacks(waitTick);
        // Every change of the line told again, and nothing owed, before it is a live region of its own again.
        waitLine.stop();
        ViewCompat.setAccessibilityLiveRegion(refusal, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        refused = false;
        restRefusal();
        setInputEnabled(!busy);
        if (!busy)
        {
            // KHANDAQ (accessibility, 22.12.2026): the keys work again, and a screen reader hears it, as it heard the
            // wait begin; before, the wait's words just went from the line.
            titleView.announceForAccessibility(titleView.getText());
        }
        if (passwordField != null)
        {
            AirStepKit.showKeyboard(passwordField.edit);
        }
    }

    /**
     * "Too many tries. Try again in 4:59." in the app's numerals, and from the seventh wrong try with erasing on the
     * tries left after it, for the whole wait (DESIGN-spaces.md 7.3).
     */
    private String waitWords(final long seconds)
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        numerals.setGroupingUsed(false);
        final NumberFormat twoDigits = AppDigits.integerFormat(AirUi.locale(this));
        twoDigits.setMinimumIntegerDigits(2);
        final String time = numerals.format(seconds / 60) + ":" + twoDigits.format(seconds % 60);
        return withTriesLeft(getString(R.string.air_lock_wait, time), triesLeft >= 0 ? triesLeftWords() : null);
    }

    /** "Tries left before everything on this device is erased: 3." in the app's numerals. */
    private String triesLeftWords()
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        return getString(R.string.air_lock_remaining, numerals.format(triesLeft));
    }

    /**
     * The words of a wait with the tries left as a sentence of its own after them, one line or two as the line wraps
     * (DESIGN-spaces.md 7.3); the wait's words alone when nothing is to be said of the tries.
     */
    static String withTriesLeft(final String wait, @Nullable final String left)
    {
        return left == null || left.isEmpty() ? wait : wait + " " + left;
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
        if (!now && awayWatch.owed())
        {
            // KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): a return past the interval came while a try or a
            // write was under way: answered once its outcome stands, if no step took it first (awayNow).
            main.post(settle);
        }
    }

    /**
     * The keys (or the field) on or off: dimmed while a wait or a try holds them. The key a keyboard's focus was on
     * gets it back when they come on (PinKeys.KeysFocus).
     */
    private void setInputEnabled(final boolean enabled)
    {
        if (keypad != null)
        {
            final View before = getCurrentFocus();
            keypad.setAlpha(enabled ? 1f : 0.4f);
            for (int r = 0; r < keypad.getChildCount(); r++)
            {
                final ViewGroup row = (ViewGroup) keypad.getChildAt(r);
                for (int k = 0; k < row.getChildCount(); k++)
                {
                    row.getChildAt(k).setEnabled(enabled);
                }
            }
            if (enabled)
            {
                keysFocus.on(getCurrentFocus());
            }
            else
            {
                keysFocus.off(keypad, before, getCurrentFocus());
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
        // KHANDAQ (accessibility A-56, 27.12.2026): the title is the label of the step's field, the name TalkBack
        // gives it, and the field keeps no description: described as the title, it could be read as the title in
        // place of what is typed in it, a recovery key's 28 characters among them, and of its hint. The row of the
        // dots is no field: it keeps its description and its state (updateCells).
        titleView.setLabelFor(passwordField != null ? passwordField.edit.getId() : View.NO_ID);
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

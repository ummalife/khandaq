/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AnimationUtils;
import android.view.autofill.AutofillManager;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.io.File;

import static com.zoffcc.applications.trifa.TRIFAGlobals.PREF__DB_secrect_key__user_hash;

/**
 * KHANDAQ (redesign stage 4, E20): sign-in, as AirSignInController on iOS. The profile's name stands as
 * the title and is the username half of the form, so a password manager saves and offers the pair; the
 * password field carries the password autofill hint. Why the profile did not open stands under the field
 * in red, never in a dialog: a wrong password (the field shakes once, not with reduced motion), a damaged
 * file, or no access to it. A profile without a password shows its name and Log in only.
 *
 * What opens a profile is unchanged: a session still logged in opens by itself with the key kept for it,
 * a typed password is checked by DbSecretKeyStorage against the database, and "Forgot the password?"
 * deletes the profile only after a sheet has said so and the verb on its button was tapped. Android
 * keeps one profile, so the new profile takes the place of this one.
 */
public class CheckPasswordActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.CheckPasswordActy";
    /**
     * KHANDAQ (stage 5): set when the database, the file store or the Tox save of this profile would not
     * open with its key (noteProfileNotOpened), and cleared when the profile is opened again or deleted.
     * While it is set, this page says so and offers Delete and create new instead of opening by itself
     * into the same failure.
     */
    static final String PREF_PROFILE_NOT_OPENED = "kq_profile_not_opened";
    /** The Tox save next to the database; read only to tell a damaged profile from a wrong password. */
    private static final String SAVEDATA_NAME = "savedata.tox";
    /** The sign-in page grows by this much as it lifts away into Air (design/DESIGN.md). */
    private static final float LIFT_SCALE = 1.04f;

    private final Handler main = new Handler(Looper.getMainLooper());
    private AirStepKit.MainBar bar;
    @Nullable
    private AirStepKit.LineField passwordField;
    @Nullable
    private TextView note;
    @Nullable
    private TextView forgotButton;
    /** Delete and create new, shown only while this profile's files do not open (PREF_PROFILE_NOT_OPENED). */
    @Nullable
    private TextView startOverButton;
    private boolean busy = false;
    private boolean opening = false;
    private boolean destroyed = false;
    /** The profile's name on the page (keyRead), for the title of the window as the profile opens. */
    @Nullable
    private String profileName;
    /** The title of the page as it asks (keyRead): a Log in that does not open the profile gives it back. */
    @Nullable
    private CharSequence pageTitle;
    /**
     * KHANDAQ (19.12.2026): the launch screen over the page while the key is read and while the profile opens
     * (showLaunchCover), whether it is the lock's, and its spinner, if it came.
     */
    @Nullable
    private FrameLayout launchCover;
    private boolean launchCoverLock;
    @Nullable
    private android.widget.ProgressBar spinner;
    /** The spinner comes under the tile only after this, so a quick start does not flash it (iOS: spinnerDelay). */
    private static final long LAUNCH_SPINNER_MS = 1000L;
    /** The system bars of the page, given back when the cover goes: their colours, and whether their icons are dark. */
    private int pageStatusBar;
    private int pageNavigationBar;
    private boolean pageLightBars;

    @Override
    protected int screenTitle()
    {
        return R.string.air_signin_go;
    }

    @Override
    protected boolean beforeProfile()
    {
        return true;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        Log.i(TAG, "onCreate");
        super.onCreate(savedInstanceState);

        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null)
        {
            // Sign-in is the first page of the app: there is nothing behind it to go back to. Redesign v2: the bar
            // names the page; the window's title says what the page says (titleWindow).
            actionBar.setDisplayHomeAsUpEnabled(false);
            actionBar.setTitle(R.string.air_signin_go);
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                // KHANDAQ (#9): a single-profile app has nowhere to navigate back to, so the app goes to
                // the background instead of leaving this page sitting on the screen.
                moveTaskToBack(true);
            }
        });

        // KHANDAQ (04.12.2026): the key (the Android Keystore) and the profile's files are read off the main thread,
        // which on a busy device was still in them when the start of the app ran out. Until then the page is bare and
        // says that the profile opens, to TalkBack too.
        showReading();
        final Context app = getApplicationContext();
        OffMainStart.run(this, "kq-signin-key", () -> KeyRead.of(app), CheckPasswordActivity::keyRead);
    }

    /** What the page reads before it knows what to show: the key a profile opens with by itself, and its files. */
    static final class KeyRead
    {
        @Nullable
        final String key;
        @Nullable
        final AirProfileCheck.Verdict noAccess;

        KeyRead(@Nullable final String key, @Nullable final AirProfileCheck.Verdict noAccess)
        {
            this.key = key;
            this.noAccess = noAccess;
        }

        /** Off the main thread: it calls the Android Keystore and reads files. */
        static KeyRead of(final Context context)
        {
            String key = null;
            try
            {
                /* if the database secret key is saved in preferences, it means the user did NOT want to set a password.
                 * and for our purpose we can also skip the password enter screen
                 */
                key = DbSecretKeyStorage.loadAutoGeneratedKey(context);
                if (TextUtils.isEmpty(key))
                {
                    key = DbSecretKeyStorage.resolveDbSecretKey(context);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "EE:002");
            }
            // KHANDAQ (stage 5): a profile file the app cannot read stops the start on this page with the reason
            // and its code, as iOS does (ProfileOpening 1 and 2); opening on would start Tox without its save,
            // under an ID that is not this profile's. Nothing is written, so the next start looks again.
            return new KeyRead(key, AirProfileCheck.unreadable(databaseFile(context), saveFile(context)));
        }
    }

    /**
     * The page while the key is read: the launch screen, its words for TalkBack at once (the window's title), the
     * spinner after a second. KHANDAQ (19.12.2026, as iOS's LaunchPlaceholderController, #1844): it was a bare page
     * under the header "Log in", which came for a moment between the launch screen and what the page showed then.
     */
    private void showReading()
    {
        titleWindow(getString(R.string.air_signin_opening));
        showLaunchCover();
    }

    /**
     * The launch screen over the whole window, the tile where the launcher's window has it (splash_bg; with the lock on
     * splash_bg_lock, as SplashTheme.Lock): the app's tile at 120dp in the middle, no header. The page under it is
     * hidden, from TalkBack too, and takes no touch. Once: a profile that opens after the key was read keeps it.
     */
    @SuppressWarnings("deprecation")
    private void showLaunchCover()
    {
        if (launchCover != null)
        {
            return;
        }
        final boolean lock = AppLockHelper.isEnabled(this) && AppLockHelper.hasPin(this);
        final FrameLayout cover = new FrameLayout(this);
        cover.setBackgroundResource(lock ? R.drawable.splash_bg_lock : R.drawable.splash_bg);
        // It takes the touches, and is no button for TalkBack: the window's title and the spinner say what it is.
        cover.setClickable(true);
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final Window window = getWindow();
        ((ViewGroup) window.getDecorView()).addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                      ViewGroup.LayoutParams.MATCH_PARENT));
        final View page = findViewById(R.id.air_screen_root);
        if (page != null)
        {
            page.setVisibility(View.INVISIBLE);
        }
        // The system bars on the launch screen's ground, as the launch themes have them.
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        pageStatusBar = window.getStatusBarColor();
        pageNavigationBar = window.getNavigationBarColor();
        pageLightBars = bars.isAppearanceLightStatusBars();
        final int ground = AirUi.color(this, lock ? R.color.launch_bg_lock : R.color.kq_bg);
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        final boolean lightBars = !lock && !HelperGeneric.is_nightmode_active(this);
        bars.setAppearanceLightStatusBars(lightBars);
        bars.setAppearanceLightNavigationBars(lightBars);
        launchCover = cover;
        launchCoverLock = lock;
        main.postDelayed(showSpinner, LAUNCH_SPINNER_MS);
    }

    /** The spinner under the tile, 28 below it as on iOS, named for TalkBack: the start takes longer than a second. */
    private final Runnable showSpinner = () -> {
        if (destroyed || (launchCover == null) || (spinner != null))
        {
            return;
        }
        final Resources res = getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        spinner = new android.widget.ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(
                AirUi.color(this, launchCoverLock ? R.color.kq_fixed_white : R.color.kq_ink_2)));
        spinner.setContentDescription(getString(R.string.air_signin_opening));
        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(side, side, Gravity.CENTER);
        // From the middle of the window: half the tile, the gap, half the spinner.
        spinner.setTranslationY(res.getDimensionPixelSize(R.dimen.air_launch_tile) / 2f
                                + res.getDimensionPixelSize(R.dimen.kq_space_28) + side / 2f);
        launchCover.addView(spinner, params);
    };

    /** The cover goes when the page asks for something: the password, or Log in without one, or why it did not open. */
    @SuppressWarnings("deprecation")
    private void hideLaunchCover()
    {
        main.removeCallbacks(showSpinner);
        if (launchCover == null)
        {
            return;
        }
        final Window window = getWindow();
        ((ViewGroup) window.getDecorView()).removeView(launchCover);
        launchCover = null;
        spinner = null;
        final View page = findViewById(R.id.air_screen_root);
        if (page != null)
        {
            page.setVisibility(View.VISIBLE);
        }
        window.setStatusBarColor(pageStatusBar);
        window.setNavigationBarColor(pageNavigationBar);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(pageLightBars);
        bars.setAppearanceLightNavigationBars(pageLightBars);
    }

    /** The key and the files are read: the profile opens by itself, or the page says how to open it. */
    /** KHANDAQ (task 18, A7): the PIN of level 2, opening the profile's key before the profile. */
    private static final int REQ_OPEN_LEVEL_TWO = 4810;

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, @Nullable final Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_OPEN_LEVEL_TWO)
        {
            return;
        }
        if (resultCode == RESULT_OK && !TextUtils.isEmpty(PREF__DB_secrect_key__user_hash))
        {
            finishUnlock(PREF__DB_secrect_key__user_hash);
        }
        else
        {
            // The lock has no way back, so this is the system ending it: the next start asks again.
            finish();
        }
    }

    private void keyRead(@Nullable final KeyRead read)
    {
        final String key = (read != null) ? read.key : null;
        final AirProfileCheck.Verdict noAccess = (read != null) ? read.noAccess : null;

        // KHANDAQ (session persistence): a profile still LOGGED IN (never Log out) is not asked again just
        // because the OS killed the idle process; the app-lock PIN is the idle gate. The Keystore-wrapped
        // last-working key is probed against the real DB, so a wrong key can never auto-unlock.
        // KHANDAQ (redesign stage 4, E20): after an explicit Log out a profile without a password waits for
        // Log in on this page instead of opening by itself (it used to be routed to onboarding).
        // KHANDAQ (stage 5): a profile whose files did not open last time waits here with the reason, even when
        // its session was never logged out, so a start never runs into the same failure by itself again.
        final boolean notOpened = PreferenceManager.getDefaultSharedPreferences(this)
                                                   .getBoolean(PREF_PROFILE_NOT_OPENED, false);
        if (noAccess != null)
        {
            // A warning, so release builds log it too.
            Log.w(TAG, "profile files not readable: " + noAccess.code);
        }
        if (!notOpened && noAccess == null && TextUtils.isEmpty(key) && DbSecretKeyStorage.deviceCopiesForbidden(this)
            && (DbSecretKeyStorage.isSessionLoggedIn(this) || !DbSecretKeyStorage.prefersManualPasswordUnlock(this)))
        {
            // KHANDAQ (task 18, A7; DESIGN-spaces.md 5.6): level 2. The profile's key is in key.bin under the main
            // space's SK only, and the PIN opens it (PinActivity MODE_OPEN), which leaves the key in memory as a typed
            // password does; the start goes on from there. A profile with a password that was logged out is asked for
            // its password below, as before; one without a password has only the PIN.
            final Intent open = new Intent(this, PinActivity.class);
            open.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_OPEN);
            startActivityForResult(open, REQ_OPEN_LEVEL_TWO);
            return;
        }
        if (!notOpened && noAccess == null && !TextUtils.isEmpty(key) && DbSecretKeyStorage.isSessionLoggedIn(this))
        {
            Log.i(TAG, "auto_generated_password:true");
            finishUnlock(key);
            return;
        }
        // The page asks: the launch screen goes (the lock of level 2 and a profile that opens by itself keep it).
        hideLaunchCover();
        final boolean needsPassword = TextUtils.isEmpty(key) || DbSecretKeyStorage.prefersManualPasswordUnlock(this);

        // Done in the field hands the focus to the column, so the field does not raise the keyboard again.
        column.setFocusableInTouchMode(true);
        column.setDefaultFocusHighlightEnabled(false);

        final String name = DbSecretKeyStorage.loadProfileName(this);
        final boolean named = !TextUtils.isEmpty(name);
        final CharSequence title = named ? name : getString(R.string.air_signin_profile_fallback);
        profileName = name;
        pageTitle = windowTitle(this, name, needsPassword ? R.string.air_signin_enter_password
                                                          : R.string.air_signin_no_password);
        titleWindow(pageTitle);
        // Redesign v2 (the kit's sign-in): the profile's tile and name over the page, centred.
        addPortrait(name);
        // The name is the username half of the password form; a profile whose name is not known yet (one
        // logged out before this version wrote it down) is not offered to password managers under a stand-in.
        final TextView nameView = named && needsPassword
                                  ? new AirStepKit.UsernameText(this, R.style.TextAppearance_KQ_Display, R.color.kq_ink)
                                  : AirScreenKit.text(this, R.style.TextAppearance_KQ_Display, R.color.kq_ink);
        nameView.setText(title);
        centreName(nameView);
        column.addView(nameView, spaced(R.dimen.kq_space_8));

        if (!needsPassword)
        {
            final String profileKey = key;
            column.addView(AirScreenKit.pageBody(this, getString(R.string.air_signin_no_password)),
                           spaced(R.dimen.kq_space_8));
            TextView why = null;
            if (notOpened || noAccess != null)
            {
                why = AirStepKit.fieldNote(this, null);
                column.addView(why, spaced(R.dimen.kq_space_16));
            }
            final TextView reason = why;
            bar = new AirStepKit.MainBar(column, getString(R.string.air_signin_go), mainGap(),
                                         () -> logInWithoutPassword(profileKey, reason));
            if (notOpened)
            {
                // No password to forget, so the way out stands here: the reason, then Delete and create new.
                AirUi.sayOnLine(why, getString(R.string.air_signin_not_opened), true);
                addStartOverButton();
            }
            else if (noAccess != null)
            {
                AirUi.sayOnLine(why, getString(R.string.air_signin_no_access), true, noAccess.code);
            }
            return;
        }

        final AirStepKit.LineField field = new AirStepKit.LineField(this, getString(R.string.air_first_password_placeholder),
                                                                    true);
        field.edit.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);
        field.edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        // The password never goes into the saved state of the page.
        field.edit.setSaveEnabled(false);
        field.edit.setContentDescription(getString(R.string.air_first_password_placeholder));
        field.edit.setImeOptions(EditorInfo.IME_ACTION_GO);
        field.edit.setOnEditorActionListener((v, actionId, event) -> {
            if (AirStepKit.enterArming(actionId, event))
            {
                return true;
            }
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                || actionId == EditorInfo.IME_NULL)
            {
                signIn();
                return true;
            }
            return false;
        });
        field.edit.addTextChangedListener(new TextWatcher()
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
            public void afterTextChanged(final Editable s)
            {
                passwordChanged();
            }
        });
        passwordField = field;
        // The field under its name, as the kit's; TalkBack has the name from the field itself.
        final TextView label = AirScreenKit.fieldLabel(this, getString(R.string.air_first_password_placeholder),
                                                       field.edit);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        column.addView(label, spaced(R.dimen.kq_space_24));
        field.pageLook(0);
        column.addView(field, spaced(R.dimen.kq_space_8));
        note = AirStepKit.fieldNote(this, null);
        column.addView(note, spaced(R.dimen.kq_space_6));
        // Log in under the field, the way out under it.
        bar = new AirStepKit.MainBar(column, getString(R.string.air_signin_go), mainGap(), this::signIn);
        forgotButton = AirScreenKit.linkButton(this, getString(R.string.air_signin_forgot), 0);
        forgotButton.setOnClickListener(v -> forgotTapped());
        column.addView(forgotButton, spaced(R.dimen.kq_space_8));
        if (notOpened)
        {
            // The right password opens the database but not the files left with it: the reason stands under
            // the field, and Delete and create new under Forgot the password?, which leads to the same.
            AirUi.sayOnLine(note, getString(R.string.air_signin_not_opened), true);
            addStartOverButton();
        }
        else if (noAccess != null)
        {
            // No password opens a file that does not read: the reason and its code stand under the field.
            AirUi.sayOnLine(note, getString(R.string.air_signin_no_access), true, noAccess.code);
        }
        updateWaiting();
        AirStepKit.showKeyboard(field.edit);
    }

    @Override
    protected void onStop()
    {
        super.onStop();
        if (!opening && !isChangingConfigurations() && isFinishing())
        {
            // Left another way than into the profile: a typed password is not offered for saving.
            forgetPassword();
        }
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---- the password ----

    private void passwordChanged()
    {
        if (busy)
        {
            return;
        }
        if (note != null)
        {
            AirStepKit.showHint(note, null);
        }
        updateWaiting();
    }

    private void updateWaiting()
    {
        if (bar == null || busy || passwordField == null)
        {
            return;
        }
        bar.setWaiting(passwordField.text().isEmpty() ? getString(R.string.air_signin_enter_password) : null);
    }

    private void signIn()
    {
        final AirStepKit.LineField field = passwordField;
        if (busy || opening || field == null)
        {
            return;
        }
        final String password = field.text();
        if (password.isEmpty())
        {
            updateWaiting();
            return;
        }
        setBusy(true);
        final Context app = getApplicationContext();
        new Thread(() -> {
            final File database = databaseFile(app);
            final File save = saveFile(app);
            // A file that does not read fails before the password is tried: no password opens it.
            AirProfileCheck.Verdict failure = AirProfileCheck.unreadable(database, save);
            String hash = null;
            if (failure == null)
            {
                try
                {
                    hash = DbSecretKeyStorage.unlockManualPasswordHash(app, password);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "unlock:EE:" + e.getMessage());
                }
                if (TextUtils.isEmpty(hash))
                {
                    failure = AirProfileCheck.check(database, save);
                }
            }
            final String opened = hash;
            final AirProfileCheck.Verdict why = failure;
            main.post(() -> unlockDone(opened, why));
        }, "kq-signin").start();
    }

    private void unlockDone(@Nullable final String hash, @Nullable final AirProfileCheck.Verdict verdict)
    {
        if (destroyed || passwordField == null || note == null)
        {
            return;
        }
        if (TextUtils.isEmpty(hash))
        {
            setBusy(false);
            final AirProfileCheck.Failure why = verdict == null ? AirProfileCheck.Failure.WRONG_PASSWORD
                                                                : verdict.failure;
            // A file it cannot read or a damaged save ends in Details with the code iOS gives (AirErrorCode).
            final String code = verdict == null ? null : verdict.code;
            final @StringRes int words = why == AirProfileCheck.Failure.DAMAGED ? R.string.air_signin_damaged
                                         : why == AirProfileCheck.Failure.NO_ACCESS ? R.string.air_signin_no_access
                                         : R.string.air_signin_wrong_password;
            Log.i(TAG, "unlock: not opened: " + why + (code == null ? "" : " (" + code + ")"));
            AirUi.sayOnLine(note, getString(words), true, code);
            AirStepKit.showKeyboard(passwordField.edit);
            if (why == AirProfileCheck.Failure.WRONG_PASSWORD)
            {
                AirStepKit.shakeOnce(passwordField);
                passwordField.edit.selectAll();
            }
            return;
        }
        // KHANDAQ (audit #8): the user just TYPED the profile password; that is an authentication, so the
        // cold-start gate must not ask for the PIN on top of it (one gate, as before). Only this path marks
        // it: the auto-unlock in onCreate() and Log in without a password take no secret at all.
        AppLockHelper.markProcessUnlocked();
        // The password opened the profile: a password manager may save it with the name.
        final AutofillManager autofill = getSystemService(AutofillManager.class);
        if (autofill != null)
        {
            autofill.commit();
        }
        openProfile(hash);
    }

    private void setBusy(final boolean on)
    {
        busy = on;
        if (bar != null)
        {
            bar.setBusy(on ? getString(R.string.air_signin_opening) : null);
        }
        // The window says what the page says: that the profile opens while the password is tried, then what it asks
        // again if the profile did not open.
        if (on || pageTitle != null)
        {
            titleWindow(on ? windowTitle(this, profileName, R.string.air_signin_opening) : pageTitle);
        }
        if (passwordField != null)
        {
            passwordField.edit.setEnabled(!on);
        }
        if (forgotButton != null)
        {
            forgotButton.setEnabled(!on);
            forgotButton.setAlpha(on ? 0.5f : 1f);
        }
        if (startOverButton != null)
        {
            startOverButton.setEnabled(!on);
            startOverButton.setAlpha(on ? 0.5f : 1f);
        }
        if (!on)
        {
            updateWaiting();
        }
    }

    private void forgetPassword()
    {
        if (passwordField != null)
        {
            passwordField.clear();
        }
        final AutofillManager autofill = getSystemService(AutofillManager.class);
        if (autofill != null)
        {
            autofill.cancel();
        }
    }

    // ---- forgot the password ----

    // KHANDAQ (#5a): a lost password cannot be recovered (the data is encrypted with it). The sheet says what
    // starting over does to this profile before anything is deleted; the verb on its button does it.
    private void forgotTapped()
    {
        if (busy || opening)
        {
            return;
        }
        AirStepKit.hideKeyboard(this, column);
        AirQuestion.ask(this, getString(R.string.air_signin_forgot_title), getString(R.string.air_signin_forgot_message),
                        getString(R.string.air_signin_start_over), true, this::performRecoveryWipe);
    }

    /** KHANDAQ (stage 5): Delete and create new for a profile whose files do not open, under the reason. */
    private void addStartOverButton()
    {
        startOverButton = AirScreenKit.linkButton(this, getString(R.string.air_signin_start_over), 0);
        startOverButton.setOnClickListener(v -> startOverTapped());
        column.addView(startOverButton, spaced(R.dimen.kq_space_2));
    }

    /**
     * Redesign v2: the profile's tile over its name, as the kit's sign-in; its initials, since the photo is in the
     * profile, which is not open yet. None for a profile whose name is not known.
     */
    private void addPortrait(@Nullable final String name)
    {
        if (TextUtils.isEmpty(name))
        {
            return;
        }
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_size_signin_portrait);
        final AirTileView portrait = new AirTileView(this);
        portrait.bind(AirTileView.Kind.ME, name, 0);
        portrait.setLargeInitials(getResources().getDimension(R.dimen.kq_text_display));
        portrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        column.addView(AirScreenKit.centred(portrait, side, side), spaced(R.dimen.kq_space_16));
    }

    /** The name centred under its tile. */
    private static void centreName(final TextView nameView)
    {
        nameView.setGravity(Gravity.CENTER_HORIZONTAL);
        nameView.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        nameView.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        ViewCompat.setAccessibilityHeading(nameView, true);
    }

    private int mainGap()
    {
        return getResources().getDimensionPixelSize(R.dimen.kq_space_16);
    }

    // The same consequence as Forgot the password?, asked from below before anything is deleted.
    private void startOverTapped()
    {
        if (busy || opening)
        {
            return;
        }
        AirStepKit.hideKeyboard(this, column);
        AirQuestion.ask(this, getString(R.string.air_signin_not_opened_title), getString(R.string.air_signin_not_opened_message),
                        getString(R.string.air_signin_start_over), true, this::performRecoveryWipe);
    }

    /**
     * Notes that this profile's files did not open and ends the remembered session, so the next start stops
     * on this page with the reason instead of opening by itself into the same failure.
     */
    static void noteProfileNotOpened(final Context context)
    {
        if (context == null)
        {
            return;
        }
        // A warning, so release builds log it too: it is the trace of this route on a phone.
        Log.w(TAG, "profile not opened: the next start stops on sign-in");
        try
        {
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                             .putBoolean(PREF_PROFILE_NOT_OPENED, true)
                             .commit();
            DbSecretKeyStorage.setSessionLoggedIn(context, false);
        }
        catch (Exception e)
        {
            Log.i(TAG, "profile not opened:EE:" + e.getMessage());
        }
    }

    /** Opening again or deleting the profile ends the "did not open" state; a new failure sets it again. */
    private void forgetNotOpened()
    {
        try
        {
            PreferenceManager.getDefaultSharedPreferences(this).edit().remove(PREF_PROFILE_NOT_OPENED).commit();
        }
        catch (Exception ignored)
        {
        }
    }

    // KHANDAQ (#5a): as ProfileDetailsActivity.wipeProfile, flag a pending wipe and end the process, so
    // StartMainActivityWrapper deletes the profile in a fresh process (no open file handles). The wrapper is
    // started first, so the app comes back by itself on the first step of first launch.
    private void performRecoveryWipe()
    {
        forgetPassword();
        try
        {
            MainActivity.manually_log_out();
        }
        catch (Exception ignored)
        {
        }
        try
        {
            PreferenceManager.getDefaultSharedPreferences(this).edit()
                    .putBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, true)
                    .putBoolean("PW_SET_SCREEN_DONE", false)
                    .remove(PREF_PROFILE_NOT_OPENED)
                    .commit();
            PREF__DB_secrect_key__user_hash = "";
        }
        catch (Exception ignored)
        {
        }
        try
        {
            final Intent restart = new Intent(getApplicationContext(), StartMainActivityWrapper.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(restart);
        }
        catch (Exception e)
        {
            Log.i(TAG, "recovery: restart:EE:" + e.getMessage());
            try
            {
                finishAffinity();
            }
            catch (Exception ignored)
            {
            }
        }
        System.exit(0);
    }

    // ---- into the profile ----

    /** The profile's history database, the file the password opens. */
    private static File databaseFile(final Context context)
    {
        return new File(context.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME);
    }

    /** The profile's Tox save, with its ID and contacts. */
    private static File saveFile(final Context context)
    {
        return new File(Spaces.savedataDir(context), SAVEDATA_NAME);
    }

    /**
     * Log in of a profile without a password. The files are looked at again first, since a restart of the
     * phone may have given them back; while one does not read, the reason stands on the page, or the page
     * is built again to show it.
     */
    private void logInWithoutPassword(final String key, @Nullable final TextView why)
    {
        if (busy || opening)
        {
            return;
        }
        final AirProfileCheck.Verdict noAccess = AirProfileCheck.unreadable(databaseFile(this), saveFile(this));
        if (noAccess == null)
        {
            openProfile(key);
            return;
        }
        Log.w(TAG, "profile files not readable: " + noAccess.code);
        if (why == null)
        {
            recreate();
            return;
        }
        AirUi.sayOnLine(why, getString(R.string.air_signin_no_access), true, noAccess.code);
    }

    /**
     * The profile opens into Air: the session is marked logged in at once, then the page lifts away (scale
     * 1.04 and a fade in the reveal time, a fade alone with reduced motion) and Air comes in.
     */
    private void openProfile(final String key)
    {
        if (opening)
        {
            return;
        }
        opening = true;
        busy = true;
        // After the password's Log in the bar says it already and is not said again (MainBar.setBusy); the Log in of
        // a profile without a password comes here at once.
        if (bar != null)
        {
            bar.setBusy(getString(R.string.air_signin_opening));
        }
        titleWindow(windowTitle(this, profileName, R.string.air_signin_opening));
        AirStepKit.hideKeyboard(this, column);
        PREF__DB_secrect_key__user_hash = key;
        // KHANDAQ (session persistence): unlock succeeded; mark the session logged in (re-arms after an
        // explicit logout; also reached by the auto-unlock path for skip-password users).
        DbSecretKeyStorage.setSessionLoggedIn(this, true);
        forgetNotOpened();
        openStore(this::liftIntoAir);
    }

    /** The page lifts away into Air, once the profile is open. */
    private void liftIntoAir()
    {
        final View page = findViewById(R.id.air_screen_root);
        final Runnable enter = () -> {
            if (destroyed)
            {
                return;
            }
            startActivity(new Intent(this, MainActivity.class));
            finish();
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        };
        if (page == null)
        {
            enter.run();
            return;
        }
        page.animate().cancel();
        page.setPivotX(page.getWidth() / 2f);
        page.setPivotY(page.getHeight() / 2f);
        final float scale = AirUi.reducedMotion() ? 1f : LIFT_SCALE;
        page.animate().alpha(0f).scaleX(scale).scaleY(scale)
            .setDuration(AirUi.duration(this, R.integer.kq_dur_reveal))
            .setInterpolator(AnimationUtils.loadInterpolator(this, R.interpolator.kq_ease_out))
            .withEndAction(enter).start();
    }

    /**
     * KHANDAQ (task 16, stage 2): the profile's database opens here, on a thread, with the mode the profile chose,
     * which is in force before MainActivity is made, and MainActivity takes the database (ProfileStore): the key is
     * not resolved again and the database not opened again. A key that opens nothing goes on to MainActivity, which
     * says so as before; a database that does not open goes the way MainActivity sent it (ProfileStore.notOpened).
     */
    private void openStore(final Runnable enter)
    {
        final Context app = getApplicationContext();
        new Thread(() -> {
            ProfileStore.Opened opened = null;
            boolean failed = false;
            try
            {
                opened = ProfileStore.openForSignIn(app);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                Log.i(TAG, "db:EE1:" + e.getMessage());
                failed = true;
            }
            final ProfileStore.Opened done = opened;
            final boolean notOpened = failed;
            main.post(() -> {
                if (notOpened)
                {
                    ProfileStore.notOpened(this);
                    return;
                }
                if (done != null)
                {
                    ProfileStore.handOver(done.key);
                    ProfileAppearance.apply(done.choice);
                }
                enter.run();
            });
        }, "kq-open").start();
    }

    private void finishUnlock(final String try_password_hash)
    {
        PREF__DB_secrect_key__user_hash = try_password_hash;

        // KHANDAQ (session persistence): unlock succeeded; mark the session logged in (re-arms after an
        // explicit logout; also reached by the auto-unlock path for skip-password users).
        DbSecretKeyStorage.setSessionLoggedIn(this, true);
        forgetNotOpened();

        // KHANDAQ (task 16, stage 2): the profile opens on this page, which says so, and its main screen comes in its
        // mode.
        showOpening();
        openStore(() -> {
            if (destroyed)
            {
                return;
            }
            Intent main_act = new Intent(this, MainActivity.class);
            startActivity(main_act);
            finish();
            // The main screen comes with its waiting picture, the same launch screen: at once, nothing moves.
            overridePendingTransition(0, 0);
        });
    }

    /**
     * The page of a profile that opens by itself, or after the lock of level 2 took its code: the launch screen while
     * it opens (showLaunchCover), no header, the spinner only after a second. KHANDAQ (tester, Khandaq Testers
     * 19.12.2026, 0.2.113; the owner's lock of 16.12: no photo and no name before the profile is open): it showed the
     * profile's tile and name about a second after the lock; then the app's tile under the header "Log in", which jumped
     * from the middle of the launch screen to the top and back (19.12.2026, as iOS's placeholder, #1844).
     */
    private void showOpening()
    {
        opening = true;
        busy = true;
        titleWindow(getString(R.string.air_signin_opening));
        showLaunchCover();
    }

    /**
     * KHANDAQ (05.12.2026): the title of the window, which TalkBack says as the page comes: the profile's name, then what
     * the page says of it, that it asks for the password, opens without one or opens now (state). The label of the
     * activity is the words of the bare page, "Opening the profile"; it was "Enter Password", for a profile without a
     * password too, whose page says that it opens without one.
     */
    static CharSequence windowTitle(final Context context, @Nullable final CharSequence name, @StringRes final int state)
    {
        return windowTitle(context.getString(R.string.air_signin_window_title), name,
                           context.getString(R.string.air_signin_profile_fallback), context.getString(state));
    }

    /**
     * The words of windowTitle: format is air_signin_window_title, fallback what the page shows for a name not known;
     * the name stands between FSI and PDI, as every name in our words (CNT-09).
     */
    static String windowTitle(final String format, @Nullable final CharSequence name, final String fallback,
                              final String state)
    {
        final boolean named = (name != null) && (name.length() > 0);
        return String.format(format, named ? NameRules.isolate(name.toString()) : fallback, state);
    }

    /** The title of the window and the pane title of the page alike: TalkBack says the pane title when it changes. */
    private void titleWindow(final CharSequence title)
    {
        setTitle(title);
        ViewCompat.setAccessibilityPaneTitle(column, title);
    }

    private LinearLayout.LayoutParams spaced(final int topDimen)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(topDimen);
        return params;
    }
}

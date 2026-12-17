package com.zoffcc.applications.trifa;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SwitchCompat;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.1, 13.2, 9.7): Settings > Privacy > Lock. The rows of the lock moved
 * here from Password and PIN, where the profile password stays: App lock, Lock after with the list every client has
 * (immediately, 1, 5, 15, 30 minutes, 1 hour; 1 minute for a lock turned on for the first time), and Change the PIN
 * with the lock vault. The note under them says what the lock keeps out of the recent apps (ScreenshotGuard).
 * <p>
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 7.2, 13.1, 13.3): PIN or password, the input format of the device's lock (6
 * digits, 4 digits, a password), with the lock vault: another format asks for the current PIN, then a new one in it
 * (PinActivity MODE_FORMAT), and the vault is made again with the same space key.
 * <p>
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 6, 11, 13.1, 13.3): New recovery key (the current PIN, then the key
 * shown once), Erase after 10 wrong tries (a setting of the device, off by default), and Erase everything, after the
 * question held for 3 seconds. Another format says first that it brings a new recovery key.
 * <p>
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 9.1, 13.1, 13.3): Create a second space in the main space, after its
 * warning shown every time (PinActivity MODE_SPACE); in the second space only its own rows: its interval, its PIN, its
 * recovery key, Unlock this space with biometrics (after the warning of 9.1) and Delete this space (MODE_DELETE). The
 * device's rows (the lock, its format, erasing after ten, level 2, Erase everything) belong to the main space.
 * <p>
 * KHANDAQ (parity X-2, item A4; docs/DESIGN-spaces.md 13.2): the rows in the order and the words of every client, with
 * no heading: App lock with its sentence under it, Lock timeout, PIN or password, Change the PIN, biometrics and Open
 * the profile only with the PIN, the note of the recent apps under them while a lock is set; New recovery key and Erase
 * after 10 wrong tries; Create a second space; Erase everything last.
 */
public class AirLockSettingsActivity extends AirScreenActivity
{
    private static final int REQ_SET_PIN = 4801;
    private static final int REQ_CHANGE_PIN = 4802;
    private static final int REQ_BIOMETRIC = 4803;
    private static final int REQ_LEVEL = 4804;
    private static final int REQ_FORMAT = 4805;
    private static final int REQ_RECOVERY = 4806;
    private static final int REQ_SPACE = 4807;
    private static final int REQ_DELETE = 4808;
    /** Erase after this many wrong tries in a row (section 6). */
    static final int ERASE_AFTER = LockTries.ERASE_AFTER;

    /** The input formats the lock offers, in their order (7.2): 6 digits for a new lock, 4 digits, a password. */
    static final int[] FORMATS = {LockVault.FORMAT_SIX, LockVault.FORMAT_FOUR, LockVault.FORMAT_PASSWORD};

    /** The intervals of auto-lock, in seconds (13.1), with their labels (timeoutLabels). */
    static final int[] TIMEOUT_SECONDS = LockTries.AUTOLOCK_INTERVALS;

    private SharedPreferences prefs;
    /** The note under the first group (13.2): shown while a lock is set. */
    @Nullable
    private TextView recentsNote;
    /** The group of New recovery key and Erase after 10 wrong tries (13.2, rows 7 and 8): shown while either is. */
    @Nullable
    private View keyGroup;
    /** Lock now, the main action of the screen while a lock is on (redesign v2, C11). */
    @Nullable
    private View lockNowGroup;
    /** Create a second space, where a refused profile file is said (E21: at its place). */
    @Nullable
    private View spaceRowView;
    /** The profile file for a second space (3.1), picked by the system's document picker. */
    private final androidx.activity.result.ActivityResultLauncher<String[]> importPicker =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                                      this::readImport);
    private SwitchCompat lockSwitch;
    private AirSettingRow timeoutRow;
    /** PIN or password: the input format, while a lock of the vault is on (7.2). */
    private AirSettingRow formatRow;
    /** New recovery key, and Erase after 10 wrong tries, while a lock of the vault is on (A11). */
    private AirSettingRow recoveryRow;
    private AirSettingRow eraseTenRow;
    private SwitchCompat eraseTenSwitch;
    /** Change the PIN (or the lock password): while a PIN lock is on (task 18, A3; docs/DESIGN-spaces.md 13.3). */
    private AirSettingRow changeRow;
    /** Unlock with biometrics (task 18, A5; DESIGN-spaces.md 9.1): with the vault, on a phone that can. */
    private AirSettingRow biometricRow;
    private SwitchCompat biometricSwitch;
    /** Open the profile only with the PIN: level 2 (task 18, A7; DESIGN-spaces.md 5.6), with the vault. */
    private AirSettingRow levelRow;
    private SwitchCompat levelSwitch;
    @Nullable
    private AlertDialog timeoutDialog;
    @Nullable
    private AlertDialog formatDialog;
    // guards programmatic setChecked() from re-entering the toggle listener
    private boolean suppressToggle = false;

    @Override
    protected int screenTitle()
    {
        return R.string.air_lock_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        if (Spaces.secondLive())
        {
            buildSecondSpace();
            return;
        }

        // ---- app lock toggle ----
        // KHANDAQ (parity X-2, DESIGN-spaces.md 13.2): App lock with its sentence under it, and no heading over the
        // first group, as a heading "PIN" is wrong for a lock that takes a password.
        final AirSettingRow lockRow = new AirSettingRow(this, getString(R.string.pd_lock_title), false)
                .detail(getString(AppLockHelper.vaultOn ? R.string.air_lock_section_note
                                                        : R.string.air_security_pin_note));
        // The device's switch (Spaces.devicePreferences): the same file as prefs in the main space.
        lockSwitch = lockRow.withSwitch(AppLockHelper.isEnabled(this), new CompoundButton.OnCheckedChangeListener()
        {
            @Override
            public void onCheckedChanged(final CompoundButton buttonView, final boolean isChecked)
            {
                if (suppressToggle)
                {
                    return;
                }
                if (isChecked)
                {
                    // Enabling requires setting a PIN first. Keep the switch OFF until the PIN
                    // is confirmed (onActivityResult); revert the visual state meanwhile.
                    suppressToggle = true;
                    buttonView.setChecked(false);
                    suppressToggle = false;
                    final Intent pin = new Intent(AirLockSettingsActivity.this, PinActivity.class);
                    pin.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_SET);
                    startActivityForResult(pin, REQ_SET_PIN);
                }
                else if (DbSecretKeyStorage.deviceCopiesForbidden(AirLockSettingsActivity.this))
                {
                    // KHANDAQ (task 18, A7): at level 2 the lock holds the profile's only key; level 1 comes first.
                    suppressToggle = true;
                    buttonView.setChecked(true);
                    suppressToggle = false;
                    AirQuestion.ask(AirLockSettingsActivity.this, getString(R.string.air_lock_level2_first_question),
                                    getString(R.string.air_lock_level2_first_note),
                                    getString(R.string.air_lock_level2_off_verb), false, () -> askLevel(1));
                }
                else
                {
                    prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, false).apply();
                    AppLockHelper.clearPin(AirLockSettingsActivity.this);
                    showTimeoutRow();
                }
            }
        });

        // ---- lock timeout ----
        // KHANDAQ (redesign v2, C11): the rows that open something carry a glyph, as the kit's Set PIN does (grid-3x3);
        // the switches carry none.
        timeoutRow = new AirSettingRow(this, getString(R.string.pd_timeout_title), true).icon(R.drawable.kq_ic_timer);
        timeoutRow.setOnClickListener(v -> showTimeoutPicker());
        updateTimeoutValueLabel();
        formatRow = new AirSettingRow(this, getString(R.string.air_lock_format_row), true)
                .icon(R.drawable.kq_ic_keyboard);
        formatRow.setOnClickListener(v -> showFormatPicker());
        changeRow = new AirSettingRow(this, getString(R.string.air_lock_change_pin), true)
                .icon(R.drawable.kq_ic_grid_3x3);
        changeRow.setOnClickListener(v -> {
            final Intent change = new Intent(AirLockSettingsActivity.this, PinActivity.class);
            change.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_CHANGE);
            startActivityForResult(change, REQ_CHANGE_PIN);
        });
        recoveryRow = new AirSettingRow(this, getString(R.string.air_lock_new_recovery), true)
                .icon(R.drawable.kq_ic_key).detail(getString(R.string.air_lock_new_recovery_detail));
        recoveryRow.setOnClickListener(v -> {
            final Intent renew = new Intent(AirLockSettingsActivity.this, PinActivity.class);
            renew.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_RECOVERY);
            startActivityForResult(renew, REQ_RECOVERY);
        });
        final java.text.NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(this));
        eraseTenRow = new AirSettingRow(this, getString(R.string.air_lock_erase_after_ten,
                                                        numerals.format(ERASE_AFTER)), false)
                .detail(getString(R.string.air_lock_erase_after_ten_detail));
        // A setting of the device, off by default; the lock reads it at every try (AppLockHelper.lockSession).
        eraseTenSwitch = eraseTenRow.withSwitch(AppLockHelper.eraseAfterTen(this), (button, checked) -> {
            if (!suppressToggle)
            {
                prefs.edit().putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, checked).apply();
            }
        });
        // The rows of 13.2 in its order: the lock and how it opens (1 to 6) with what the lock keeps out of the recent
        // apps, and below Android 13 out of screenshots too (9.7), under them while a lock is set; then what a
        // forgotten or guessed PIN leads to (7, 8); the second space (9); Erase everything last (10).
        recentsNote = recentsNote();
        AirScreenKit.addSection(column, null, null,
                                AirScreenKit.plateOf(this, lockRow, timeoutRow, formatRow, changeRow, biometricRow(),
                                                     levelRow()), recentsNote);
        // KHANDAQ (redesign v2, C11): Lock now, the kit's main button, under the group while a lock is on: the lock
        // by hand of the header of Chats (AppLockHelper.lockNow), not a row of the contract's table.
        final AirGlyphButton lockNow = AirScreenKit.accentButton(this, getString(R.string.air_lock_now),
                                                                 R.drawable.kq_ic_lock);
        lockNow.setOnClickListener(v -> AppLockHelper.lockNow(AirLockSettingsActivity.this));
        lockNowGroup = AirScreenKit.addSection(column, null, null, lockNow);
        keyGroup = AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, recoveryRow, eraseTenRow));
        if (Spaces.spacesOn && AppLockHelper.vaultOn && AppLockHelper.lockSession(this).vault() != null)
        {
            // Create a second space (13.3): the same entry and the same warning whether one exists or not.
            final AirSettingRow spaceRow = new AirSettingRow(this, getString(R.string.air_space_create_row), true)
                    .icon(R.drawable.kq_ic_user_round_plus).detail(getString(R.string.air_space_create_detail));
            // A new ID, or a profile file of another account (3.1).
            spaceRow.setOnClickListener(v -> {
                final AirSheet sheet = AirSheet.create(this, getString(R.string.air_space_create_question),
                                                       getString(R.string.air_space_create_warning));
                if (sheet == null)
                {
                    return;
                }
                sheet.verbThen(getString(R.string.air_space_create_verb), true, () -> makeSpace(false));
                sheet.otherVerb(getString(R.string.air_space_import_verb), () -> {
                    AppLockHelper.suppressNextLock();
                    importPicker.launch(ToxProfileImportHelper.TOX_IMPORT_MIME_TYPES);
                });
                sheet.cancel(null);
                sheet.show();
            });
            spaceRowView = spaceRow;
            AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, spaceRow));
        }
        if (AppLockHelper.vaultOn)
        {
            // Erase everything (13.3): with or without a lock, after the question held for 3 seconds; last, as every
            // destructive row of Settings is (13.2). Its line is the contract's; the question keeps its own words.
            final AirSettingRow eraseRow = new AirSettingRow(this, getString(R.string.air_lock_erase_everything), true)
                    .danger().icon(R.drawable.kq_ic_trash_2)
                    .detail(getString(R.string.air_lock_erase_everything_detail));
            eraseRow.setOnClickListener(v -> LockEraseQuestion.ask(this, () -> {
                if (!AppLockHelper.eraseEverything(this))
                {
                    toast(R.string.air_lock_erase_failed);
                }
            }));
            AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, eraseRow));
        }
        showTimeoutRow();

    }

    /** What the lock keeps out of the recent apps, and below Android 13 out of screenshots too (9.7). */
    private TextView recentsNote()
    {
        return AirScreenKit.note(this, getString(ScreenshotGuard.lockHidesScreenshots()
                                                 ? R.string.air_lock_recents_note_secure
                                                 : R.string.air_lock_recents_note));
    }

    @Override
    protected void onDestroy()
    {
        if (timeoutDialog != null)
        {
            timeoutDialog.dismiss();
            timeoutDialog = null;
        }
        if (formatDialog != null)
        {
            formatDialog.dismiss();
            formatDialog = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, final Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SET_PIN && resultCode == RESULT_OK)
        {
            // PIN was set + confirmed: now it's safe to enable the lock.
            AppLockHelper.turnedOn(prefs);
            if (lockSwitch != null)
            {
                suppressToggle = true;
                lockSwitch.setChecked(true);
                suppressToggle = false;
            }
            showTimeoutRow();
        }
        else if (requestCode == REQ_BIOMETRIC)
        {
            setBiometricSwitch(LockBiometric.opensThisSpace(this));
        }
        else if (requestCode == REQ_SPACE)
        {
            // A profile file picked for it waits no longer, whatever came of it.
            // noinspection ResultOfMethodCallIgnored
            SpaceKeeper.importStaging(this).delete();
            if (resultCode == RESULT_OK)
            {
                toast(R.string.air_space_created);
            }
        }
        else if (requestCode == REQ_LEVEL)
        {
            setLevelSwitch(DbSecretKeyStorage.deviceCopiesForbidden(this));
        }
        else if (requestCode == REQ_CHANGE_PIN && resultCode == RESULT_OK)
        {
            toast(R.string.air_lock_changed);
        }
        else if ((requestCode == REQ_FORMAT || requestCode == REQ_RECOVERY) && resultCode == RESULT_OK)
        {
            toast(R.string.air_lock_changed);
            showTimeoutRow();
        }
    }

    /**
     * When it locks means something only while the lock is on, as on iOS; changing the PIN only while a PIN (not the
     * profile password alone) is the lock.
     */
    /**
     * The biometric switch: on, the current PIN and the system's prompt seal the main space's slot (PinActivity
     * MODE_BIOMETRIC); off, the record and its key go. The row says Khandaq never sees or keeps a face or a
     * fingerprint.
     */
    private AirSettingRow biometricRow()
    {
        biometricRow = new AirSettingRow(this, getString(R.string.air_lock_biometric_row), false)
                .detail(getString(R.string.air_lock_biometric_note));
        biometricSwitch = biometricRow.withSwitch(LockBiometric.opensThisSpace(this), (button, checked) -> {
            if (suppressToggle)
            {
                return;
            }
            if (checked)
            {
                // On only once the prompt sealed the slot: the switch waits for the answer.
                setBiometricSwitch(false);
                final Intent on = new Intent(AirLockSettingsActivity.this, PinActivity.class);
                on.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_BIOMETRIC);
                startActivityForResult(on, REQ_BIOMETRIC);
            }
            else
            {
                LockBiometric.turnOff(AirLockSettingsActivity.this);
            }
        });
        return biometricRow;
    }

    /**
     * Level 2: on after the question that says what a forgotten PIN means, then the current PIN (PinActivity
     * MODE_LEVEL); off with the current PIN too. The switch follows only what was written.
     */
    private AirSettingRow levelRow()
    {
        levelRow = new AirSettingRow(this, getString(R.string.air_lock_level2_row), false)
                .detail(getString(R.string.air_lock_level2_note));
        levelSwitch = levelRow.withSwitch(DbSecretKeyStorage.deviceCopiesForbidden(this), (button, checked) -> {
            if (suppressToggle)
            {
                return;
            }
            setLevelSwitch(!checked);
            if (checked)
            {
                AirQuestion.ask(this, getString(R.string.air_lock_level2_question),
                                getString(R.string.air_lock_level2_warning), getString(R.string.air_lock_level2_verb),
                                true, () -> askLevel(2));
            }
            else
            {
                askLevel(1);
            }
        });
        return levelRow;
    }

    private void askLevel(final int level)
    {
        final Intent move = new Intent(this, PinActivity.class);
        move.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_LEVEL);
        move.putExtra(PinActivity.EXTRA_LEVEL, level);
        startActivityForResult(move, REQ_LEVEL);
    }

    private void setLevelSwitch(final boolean on)
    {
        if (levelSwitch != null)
        {
            suppressToggle = true;
            levelSwitch.setChecked(on);
            suppressToggle = false;
        }
    }

    private void setBiometricSwitch(final boolean on)
    {
        if (biometricSwitch != null)
        {
            suppressToggle = true;
            biometricSwitch.setChecked(on);
            suppressToggle = false;
        }
    }

    private void showTimeoutRow()
    {
        if (levelRow != null && lockSwitch != null)
        {
            // Level 2 needs the vault's lock: the PIN of the builds before has no key.bin to seal.
            final boolean offered = lockSwitch.isChecked() && AppLockHelper.vaultOn
                                    && AppLockHelper.lockSession(this).vault() != null;
            levelRow.setVisibility(offered ? View.VISIBLE : View.GONE);
            setLevelSwitch(offered && DbSecretKeyStorage.deviceCopiesForbidden(this));
        }
        if (biometricRow != null && lockSwitch != null)
        {
            // Biometrics unwrap the vault's slot (9.1): with the vault on, a PIN lock and a phone that can.
            final boolean offered = lockSwitch.isChecked() && AppLockHelper.vaultOn && AppLockHelper.hasPin(this)
                                    && LockBiometric.available(this);
            biometricRow.setVisibility(offered ? View.VISIBLE : View.GONE);
            // On when biometrics open this space (9.1: its own row says so, whichever space they open).
            setBiometricSwitch(offered && LockBiometric.opensThisSpace(this));
        }
        if (timeoutRow != null && lockSwitch != null)
        {
            timeoutRow.setVisibility(lockSwitch.isChecked() ? View.VISIBLE : View.GONE);
        }
        if (recentsNote != null && lockSwitch != null)
        {
            recentsNote.setVisibility(lockSwitch.isChecked() ? View.VISIBLE : View.GONE);
        }
        if (lockNowGroup != null && lockSwitch != null)
        {
            // Where Lock now would lock: a lock that is on, with its PIN (AppLockHelper.lockNow).
            lockNowGroup.setVisibility(lockSwitch.isChecked() && AppLockHelper.hasPin(this) ? View.VISIBLE : View.GONE);
        }
        if (changeRow != null && lockSwitch != null)
        {
            // Changing the PIN comes with the lock vault (AppLockHelper.LOCK_VAULT, off until A11).
            final int format = lockSwitch.isChecked() && AppLockHelper.vaultOn
                               ? AppLockHelper.lockSession(this).format() : -1;
            changeRow.setVisibility(format >= 0 ? View.VISIBLE : View.GONE);
            changeRow.setTitleText(getString(format == LockVault.FORMAT_PASSWORD ? R.string.air_lock_change_password
                                                                              : R.string.air_lock_change_pin));
            // A recovery key and erasing after ten come with the vault's lock (A11).
            if (recoveryRow != null)
            {
                recoveryRow.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);
            }
            if (eraseTenRow != null)
            {
                eraseTenRow.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);
                if (eraseTenSwitch != null)
                {
                    suppressToggle = true;
                    eraseTenSwitch.setChecked(AppLockHelper.eraseAfterTen(this));
                    suppressToggle = false;
                }
            }
            if (formatRow != null)
            {
                // The format moves with the vault: the PIN of the builds before has none to make again (14).
                formatRow.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);
                if (formatShown(format))
                {
                    formatRow.setValue(formatName(this, format));
                }
            }
            if (keyGroup != null)
            {
                // No empty plate and no gap of its own while neither row is shown.
                keyGroup.setVisibility(formatShown(format) ? View.VISIBLE : View.GONE);
            }
        }
    }

    /**
     * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 9.1, 13.1, 13.3): the second space's own rows. Its interval, its PIN
     * and its recovery key; Unlock this space with biometrics, after the warning that whoever can unlock the phone
     * with a face or finger opens it and sees that it exists; Delete this space, its PIN once more.
     */
    private void buildSecondSpace()
    {
        timeoutRow = new AirSettingRow(this, getString(R.string.pd_timeout_title), true).icon(R.drawable.kq_ic_timer);
        timeoutRow.setOnClickListener(v -> showTimeoutPicker());
        updateTimeoutValueLabel();
        final int format = AppLockHelper.lockSession(this).format();
        changeRow = new AirSettingRow(this, getString(format == LockVault.FORMAT_PASSWORD
                                                      ? R.string.air_lock_change_password
                                                      : R.string.air_lock_change_pin), true)
                .icon(R.drawable.kq_ic_grid_3x3);
        changeRow.setOnClickListener(v -> {
            final Intent change = new Intent(AirLockSettingsActivity.this, PinActivity.class);
            change.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_CHANGE);
            startActivityForResult(change, REQ_CHANGE_PIN);
        });
        recoveryRow = new AirSettingRow(this, getString(R.string.air_lock_new_recovery), true)
                .icon(R.drawable.kq_ic_key).detail(getString(R.string.air_lock_new_recovery_detail));
        recoveryRow.setOnClickListener(v -> {
            final Intent renew = new Intent(AirLockSettingsActivity.this, PinActivity.class);
            renew.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_RECOVERY);
            startActivityForResult(renew, REQ_RECOVERY);
        });
        biometricRow = new AirSettingRow(this, getString(R.string.air_space_biometric_row), false)
                .detail(getString(R.string.air_lock_biometric_note));
        biometricSwitch = biometricRow.withSwitch(LockBiometric.opensThisSpace(this), (button, checked) -> {
            if (suppressToggle)
            {
                return;
            }
            if (checked)
            {
                setBiometricSwitch(false);
                AirQuestion.ask(this, getString(R.string.air_space_biometric_row),
                                getString(R.string.air_space_biometric_warning),
                                getString(R.string.air_space_biometric_verb), true, () -> {
                            final Intent on = new Intent(AirLockSettingsActivity.this, PinActivity.class);
                            on.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_BIOMETRIC);
                            startActivityForResult(on, REQ_BIOMETRIC);
                        });
            }
            else
            {
                // Off, not moved to the main space (9.1).
                LockBiometric.turnOff(AirLockSettingsActivity.this);
            }
        });
        biometricRow.setVisibility(LockBiometric.available(this) ? View.VISIBLE : View.GONE);
        // The rows of 13.2 a second space has, in its order and with no heading: its interval, its PIN and its
        // biometrics, with the note under them (below Android 13 every window of the second space is kept out of the
        // recent apps and of screenshots); its recovery key; Delete this space.
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, timeoutRow, changeRow, biometricRow),
                                recentsNote());
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, recoveryRow));
        final AirSettingRow deleteRow = new AirSettingRow(this, getString(R.string.air_space_delete_row), true)
                .danger().icon(R.drawable.kq_ic_trash_2).detail(getString(R.string.air_space_delete_detail));
        deleteRow.setOnClickListener(v -> AirQuestion.ask(this, getString(R.string.air_space_delete_question),
                                                          getString(R.string.air_space_delete_warning),
                                                          getString(R.string.air_space_delete_verb), true, () -> {
                    final Intent delete = new Intent(AirLockSettingsActivity.this, PinActivity.class);
                    delete.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_DELETE);
                    startActivityForResult(delete, REQ_DELETE);
                }));
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, deleteRow));
    }

    /** The current PIN, then the new space's PIN and its recovery key (PinActivity MODE_SPACE). */
    private void makeSpace(final boolean imported)
    {
        final Intent make = new Intent(AirLockSettingsActivity.this, PinActivity.class);
        make.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_SPACE);
        make.putExtra(PinActivity.EXTRA_IMPORT, imported);
        startActivityForResult(make, REQ_SPACE);
    }

    /**
     * KHANDAQ (task 18; docs/DESIGN-spaces.md 3.1, 13.3): a profile file for the second space, read off the main
     * thread as the first start reads one: a Tox save without a password, of another account than the main space's;
     * then the PINs. A refusal stands under the row.
     */
    private void readImport(@Nullable final android.net.Uri uri)
    {
        if (uri == null)
        {
            return;
        }
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            final java.io.File staging = SpaceKeeper.importStaging(app);
            int refusal = 0;
            try
            {
                if (!ToxProfileImportHelper.copyUriToFile(app, uri, staging)
                    || staging.length() > SpaceKeeper.MAX_IMPORT_BYTES)
                {
                    refusal = R.string.air_import_not_profile;
                }
                else if (ToxProfileImportHelper.validateToxSaveFile(staging) == ToxProfileImportHelper.TOXSAVE_ENCRYPTED)
                {
                    refusal = R.string.air_import_encrypted;
                }
                else
                {
                    final ToxSaveSummary summary = ToxSaveSummary.read(
                            java.nio.file.Files.readAllBytes(staging.toPath()));
                    if (summary == null)
                    {
                        refusal = R.string.air_import_not_profile;
                    }
                    else if (SpaceKeeper.sameAsMain(app, summary.toxId))
                    {
                        refusal = R.string.air_space_import_same;
                    }
                }
            }
            catch (Exception e)
            {
                refusal = R.string.air_import_not_profile;
            }
            if (refusal != 0)
            {
                // noinspection ResultOfMethodCallIgnored
                staging.delete();
            }
            final int refused = refusal;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed())
                {
                    return;
                }
                if (refused != 0)
                {
                    ToxProfileImportHelper.showImportError(this, getString(refused), spaceRowView);
                    return;
                }
                makeSpace(true);
            });
        }, "kq-space-import").start();
    }

    /** The format row is shown for a lock of the vault: format is the vault's, or -1 without one. */
    static boolean formatShown(final int format)
    {
        return PinActivity.formatOffered(format);
    }

    /** "6 digits", "4 digits" or "Password", in the app's numerals. */
    static String formatName(final android.content.Context context, final int format)
    {
        if (format == LockVault.FORMAT_PASSWORD)
        {
            return context.getString(R.string.air_lock_format_password);
        }
        final String digits = AppDigits.integerFormat(AirUi.locale(context)).format(format);
        return context.getString(format == LockVault.FORMAT_FOUR ? R.string.air_lock_format_four
                                                                 : R.string.air_lock_format_six, digits);
    }

    /**
     * The formats as radio rows, the one in force checked; another one asks for the current PIN, then a new one in it
     * (PinActivity MODE_FORMAT), and the row follows only what was written.
     */
    private void showFormatPicker()
    {
        if (isFinishing() || isDestroyed())
        {
            return;
        }
        final int current = AppLockHelper.lockSession(this).format();
        if (!formatShown(current))
        {
            return;
        }
        final Resources res = getResources();
        final LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setPaddingRelative(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(choices, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(this)
                .setTitle(R.string.air_lock_format_row)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .create();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_24);
        for (final int each : FORMATS)
        {
            final LinearLayout choice = AirScreenKit.choiceRow(this, formatName(this, each), null, side);
            AirScreenKit.applyChoice(choice, each == current);
            choice.setOnClickListener(v -> {
                dialog.dismiss();
                if (each == current)
                {
                    return;
                }
                // What another format brings (11), then the current PIN and the new one.
                AirQuestion.ask(this, getString(R.string.air_lock_format_title, formatName(this, each)),
                                getString(R.string.air_lock_format_message), getString(R.string.air_lock_change),
                                false, () -> {
                                    final Intent move = new Intent(AirLockSettingsActivity.this, PinActivity.class);
                                    move.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_FORMAT);
                                    move.putExtra(PinActivity.EXTRA_FORMAT, each);
                                    startActivityForResult(move, REQ_FORMAT);
                                });
            });
            choices.addView(choice, AirScreenKit.matchWidth());
        }
        if (formatDialog != null)
        {
            formatDialog.dismiss();
        }
        formatDialog = dialog;
        AirUi.showDialog(this, dialog, false);
    }

    /** The labels of TIMEOUT_SECONDS, in its order. */
    private String[] timeoutLabels()
    {
        return new String[]{
                getString(R.string.pd_timeout_now),
                getString(R.string.pd_timeout_1m),
                getString(R.string.pd_timeout_5m),
                getString(R.string.pd_timeout_15m),
                getString(R.string.pd_timeout_30m),
                getString(R.string.pd_timeout_1h)};
    }

    private int currentTimeoutIndex()
    {
        // The timeout the lock itself uses, so a legacy implicit 0 reads as the default it is migrated to.
        final int cur = AppLockHelper.timeoutSec(this);
        for (int i = 0; i < TIMEOUT_SECONDS.length; i++)
        {
            if (TIMEOUT_SECONDS[i] == cur)
            {
                return i;
            }
        }
        return 0;
    }

    private void updateTimeoutValueLabel()
    {
        if (timeoutRow != null)
        {
            timeoutRow.setValue(timeoutLabels()[currentTimeoutIndex()]);
        }
    }

    /** The choice as radio rows, as the choices of Settings; picking one closes it. */
    private void showTimeoutPicker()
    {
        if (isFinishing() || isDestroyed())
        {
            return;
        }
        final Resources res = getResources();
        final String[] labels = timeoutLabels();
        final int current = currentTimeoutIndex();
        final LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setPaddingRelative(0, res.getDimensionPixelSize(R.dimen.kq_space_8), 0, 0);
        final ScrollView scroll = new ScrollView(this);
        scroll.addView(choices, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(this)
                .setTitle(R.string.pd_timeout_title)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .create();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_24);
        for (int i = 0; i < TIMEOUT_SECONDS.length; i++)
        {
            final LinearLayout choice = AirScreenKit.choiceRow(this, labels[i], null, side);
            AirScreenKit.applyChoice(choice, i == current);
            final int which = i;
            choice.setOnClickListener(v -> {
                dialog.dismiss();
                prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, TIMEOUT_SECONDS[which])
                        .putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true).apply();
                updateTimeoutValueLabel();
            });
            choices.addView(choice, AirScreenKit.matchWidth());
        }
        // From when the time is counted, under the choices.
        final TextView note = AirScreenKit.note(this, getString(R.string.air_security_lock_note));
        note.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_8), side, 0);
        choices.addView(note, AirScreenKit.matchWidth());
        if (timeoutDialog != null)
        {
            timeoutDialog.dismiss();
        }
        timeoutDialog = dialog;
        AirUi.showDialog(this, dialog, false);
    }

}

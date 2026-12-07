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
 */
public class AirLockSettingsActivity extends AirScreenActivity
{
    private static final int REQ_SET_PIN = 4801;
    private static final int REQ_CHANGE_PIN = 4802;
    private static final int REQ_BIOMETRIC = 4803;

    /** The intervals of auto-lock, in seconds (13.1), with their labels (timeoutLabels). */
    static final int[] TIMEOUT_SECONDS = LockTries.AUTOLOCK_INTERVALS;

    private SharedPreferences prefs;
    private SwitchCompat lockSwitch;
    private AirSettingRow timeoutRow;
    /** Change the PIN (or the lock password): while a PIN lock is on (task 18, A3; docs/DESIGN-spaces.md 13.3). */
    private AirSettingRow changeRow;
    /** Unlock with biometrics (task 18, A5; DESIGN-spaces.md 9.1): with the vault, on a phone that can. */
    private AirSettingRow biometricRow;
    private SwitchCompat biometricSwitch;
    @Nullable
    private AlertDialog timeoutDialog;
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

        // ---- app lock toggle ----
        final AirSettingRow lockRow = new AirSettingRow(this, getString(R.string.pd_lock_title), false)
                .detail(getString(R.string.air_security_pin));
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
                else
                {
                    prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, false).apply();
                    AppLockHelper.clearPin(AirLockSettingsActivity.this);
                    showTimeoutRow();
                }
            }
        });

        // ---- lock timeout ----
        timeoutRow = new AirSettingRow(this, getString(R.string.pd_timeout_title), true);
        timeoutRow.setOnClickListener(v -> showTimeoutPicker());
        updateTimeoutValueLabel();
        changeRow = new AirSettingRow(this, getString(R.string.air_lock_change_pin), true);
        changeRow.setOnClickListener(v -> {
            final Intent change = new Intent(AirLockSettingsActivity.this, PinActivity.class);
            change.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_CHANGE);
            startActivityForResult(change, REQ_CHANGE_PIN);
        });
        AirScreenKit.addSection(column, getString(R.string.air_security_pin_section),
                                getString(R.string.air_security_pin_note),
                                AirScreenKit.plateOf(this, lockRow, timeoutRow, changeRow, biometricRow()));
        // What the lock keeps out of the recent apps, and below Android 13 out of screenshots too (9.7).
        final TextView recents = AirScreenKit.note(this, getString(ScreenshotGuard.lockHidesScreenshots()
                                                                   ? R.string.air_lock_recents_note_secure
                                                                   : R.string.air_lock_recents_note));
        column.addView(recents, AirScreenKit.matchWidth());
        showTimeoutRow();

    }

    @Override
    protected void onDestroy()
    {
        if (timeoutDialog != null)
        {
            timeoutDialog.dismiss();
            timeoutDialog = null;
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
            setBiometricSwitch(LockBiometric.on(this));
        }
        else if (requestCode == REQ_CHANGE_PIN && resultCode == RESULT_OK)
        {
            toast(R.string.air_lock_changed);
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
        biometricSwitch = biometricRow.withSwitch(LockBiometric.on(this), (button, checked) -> {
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
        if (biometricRow != null && lockSwitch != null)
        {
            // Biometrics unwrap the vault's slot (9.1): with the vault on, a PIN lock and a phone that can.
            final boolean offered = lockSwitch.isChecked() && AppLockHelper.vaultOn && AppLockHelper.hasPin(this)
                                    && LockBiometric.available(this);
            biometricRow.setVisibility(offered ? View.VISIBLE : View.GONE);
            setBiometricSwitch(offered && LockBiometric.on(this));
        }
        if (timeoutRow != null && lockSwitch != null)
        {
            timeoutRow.setVisibility(lockSwitch.isChecked() ? View.VISIBLE : View.GONE);
        }
        if (changeRow != null && lockSwitch != null)
        {
            // Changing the PIN comes with the lock vault (AppLockHelper.LOCK_VAULT, off until A11).
            final int format = lockSwitch.isChecked() && AppLockHelper.vaultOn
                               ? AppLockHelper.lockSession(this).format() : -1;
            changeRow.setVisibility(format >= 0 ? View.VISIBLE : View.GONE);
            changeRow.setTitleText(getString(format == LockVault.FORMAT_PASSWORD ? R.string.air_lock_change_password
                                                                              : R.string.air_lock_change_pin));
        }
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

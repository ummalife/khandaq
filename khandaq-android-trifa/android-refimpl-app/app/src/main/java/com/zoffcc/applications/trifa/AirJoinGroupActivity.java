package com.zoffcc.applications.trifa;

import android.Manifest;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C02; main, 17.12.2026; as iOS's AirJoinGroupController): Join a group, the third way of the
 * create sheet. The group's key, typed, pasted or read from a QR code (by the camera or from a photo), with what it
 * holds said under it (AirGroupKeyVerdict): how many characters so far, a person's ID, not a key, or a group already
 * here with Open the group; the group's password when its founder set one; how joining works; Join on the bar at the
 * bottom with the reason it waits, and what refused the join said there (E21).
 *
 * <p>Join goes the way of the command line's group row (AirFragment.onGroupKeyRow, E3): HelperGroup.
 * join_public_group_by_id, a cold join by the key whose online contacts are asked for an invitation (docs/
 * GROUP-SETTINGS.md section 2, rule 8), off the main thread; once joined the group opens and this screen goes.
 */
public class AirJoinGroupActivity extends AirScreenActivity
{
    /** A key to start with (a link opened with no group behind it yet), as the field's own text. */
    static final String EXTRA_KEY = "air_join_key";
    /** The longest password a group takes, in UTF-8 bytes (TOX_GROUP_MAX_PASSWORD_SIZE). */
    private static final int PASSWORD_MAX_BYTES = 32;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText keyField;
    private TextView paste;
    private TextView clear;
    private TextView keyNote;
    /** The hint back on the key's note once, as the field changes after words said there (APP-13 a3b). */
    private AirStepKit.HintBack keyHint;
    private View openLine;
    private TextView scanNote;
    private AirStepKit.LineField password;
    private AirGlyphButton join;
    private TextView why;
    private AirGroupKeyVerdict verdict;
    /** Whether the key field shows its words in mono, null before the first look. */
    @Nullable
    private Boolean keyMono;
    /** The key a join runs for, null while none does. Main thread only. */
    @Nullable
    private String joining;

    private final ActivityResultLauncher<String> cameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted)
                {
                    launchScan();
                }
                else
                {
                    sayAtScan(R.string.air_nc_scan_needs_camera, false);
                }
            });

    private final ActivityResultLauncher<Intent> scanner =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null)
                {
                    applyQr(QrScanActivity.codesOf(result.getData()));
                    return;
                }
                final String error = result.getData() == null
                                     ? null : result.getData().getStringExtra(QrScanActivity.EXTRA_ERROR);
                if (QrScanActivity.ERROR_PERMISSION.equals(error))
                {
                    sayAtScan(R.string.air_nc_scan_needs_camera, false);
                }
                else if (QrScanActivity.ERROR_CAMERA.equals(error))
                {
                    sayAtScan(R.string.air_nc_scan_camera_failed, true);
                }
            });

    private final ActivityResultLauncher<String> photoPicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null)
                {
                    return;
                }
                QrImageDecoder.decodeFromUri(this, uri, new QrImageDecoder.Callback()
                {
                    @Override
                    public void onSuccess(final List<String> texts)
                    {
                        runOnUiThread(() -> applyQr(texts));
                    }

                    @Override
                    public void onFailure()
                    {
                        runOnUiThread(() -> applyQr(Collections.emptyList()));
                    }
                });
            });

    static void open(final Context context, @Nullable final String key)
    {
        final Intent intent = new Intent(context, AirJoinGroupActivity.class);
        if (key != null)
        {
            intent.putExtra(EXTRA_KEY, key);
        }
        context.startActivity(intent);
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_join_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        buildKey();
        buildPassword();
        AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, getString(R.string.air_join_how)));
        buildJoinBar();
        final String prefill = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_KEY);
        if (savedInstanceState == null && !TextUtils.isEmpty(prefill))
        {
            keyField.setText(prefill);
        }
        refresh();
        // An empty key field takes the keyboard at once, as New contact's.
        final boolean empty = keyField.length() == 0;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                     | (empty ? WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                                              : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        if (empty)
        {
            keyField.requestFocus();
        }
    }

    // ---- the form ----

    /** The key under its heading with Paste or Clear at its end, its note, Open the group, the two ways to scan. */
    private void buildKey()
    {
        final TextView heading = AirScreenKit.heading(this, getString(R.string.air_group_key));
        keyField = new EditText(this);
        keyField.setId(R.id.air_join_key_field);
        heading.setLabelFor(keyField.getId());
        // Visible-password text keeps the keyboard from suggesting words in a key.
        keyField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                              | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                              | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        TextViewCompat.setTextAppearance(keyField, R.style.TextAppearance_KQ_MonoEntry);
        keyField.setTextColor(AirUi.color(this, R.color.kq_ink));
        keyField.setHintTextColor(AirUi.color(this, R.color.kq_ink_3));
        keyField.setHint(R.string.air_join_key_placeholder);
        // The kit's field of a page, as New contact's ID.
        keyField.setBackgroundResource(R.drawable.air_bg_page_field);
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_14);
        final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        keyField.setPaddingRelative(side, pad, side, pad);
        keyField.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_id_field));
        keyField.setGravity(Gravity.TOP | Gravity.START);
        keyField.setHorizontallyScrolling(false);
        keyField.setMaxLines(Integer.MAX_VALUE);
        keyField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // The key runs left to right in every language; its hint, a sentence, in the direction of the interface.
        keyField.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        keyField.addTextChangedListener(new TextWatcher()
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
            public void afterTextChanged(final Editable editable)
            {
                refresh();
            }
        });

        paste = headingButton(getString(R.string.air_nc_paste));
        paste.setOnClickListener(v -> pasteKey());
        clear = headingButton(getString(R.string.air_nc_clear));
        clear.setOnClickListener(v -> {
            keyField.setText("");
            keyField.requestFocus();
        });
        final LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(heading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(paste);
        head.addView(clear);

        keyNote = AirStepKit.fieldNote(this, getString(R.string.air_join_key_hint));
        keyHint = new AirStepKit.HintBack(keyNote, getString(R.string.air_join_key_hint));
        final AirGlyphButton open = AirScreenKit.linkButton(this, getString(R.string.air_join_open_group), 0);
        open.setOnClickListener(v -> openMember());
        openLine = AirScreenKit.leading(open);

        final View scan = AirScreenKit.softButton(this, getString(R.string.air_nc_scan), R.drawable.kq_ic_scan, false);
        scan.setOnClickListener(v -> scanQr());
        final View photo = AirScreenKit.softButton(this, getString(R.string.air_nc_scan_photo), R.drawable.kq_ic_image,
                                                   false);
        photo.setOnClickListener(v -> photoPicker.launch("image/*"));
        scanNote = AirScreenKit.note(this, "");
        scanNote.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, head, keyField, keyNote, openLine,
                                AirScreenKit.buttonRow(this, scan, photo), scanNote);
    }

    /** Paste or Clear at the end of the key's heading, in the action colour, a 48dp target. */
    private TextView headingButton(final CharSequence label)
    {
        final TextView button = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, R.color.kq_accent);
        button.setText(label);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        button.setBackgroundResource(R.drawable.air_bg_icon_button);
        button.setPaddingRelative(side, 0, side, 0);
        AirUi.markAsButton(button);
        return button;
    }

    /** The group's password, if its founder set one, under its heading, and that it may stay empty. */
    private void buildPassword()
    {
        password = new AirStepKit.LineField(this, getString(R.string.air_join_password_placeholder), true)
                .pageLook(0);
        password.limitBytes(PASSWORD_MAX_BYTES);
        password.edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        final TextView heading = AirScreenKit.heading(this, getString(R.string.air_gs_password));
        heading.setLabelFor(password.edit.getId());
        password.edit.addTextChangedListener(new TextWatcher()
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
            public void afterTextChanged(final Editable editable)
            {
                // A new password is a new try: the words of the last refusal go.
                if (joining == null)
                {
                    showWhy();
                }
            }
        });
        AirScreenKit.addSection(column, null, getString(R.string.air_join_password_note), heading, password);
    }

    /** Join on the bar at the bottom, the reason it waits under it (E21). */
    private void buildJoinBar()
    {
        final LinearLayout bottom = findViewById(R.id.air_screen_bottom);
        join = AirScreenKit.accentButton(this, getString(R.string.air_invite_join), 0);
        join.setId(R.id.air_join_button);
        join.setOnClickListener(v -> startJoin());
        why = AirScreenKit.note(this, "");
        bottom.addView(join, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams whyParams = AirScreenKit.matchWidth();
        whyParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        bottom.addView(why, whyParams);
        bottom.setVisibility(View.VISIBLE);
    }

    // ---- the key ----

    /** What the key field holds now: the note, Open the group, Paste or Clear, and whether Join may go. */
    private void refresh()
    {
        verdict = AirGroupKeyVerdict.of(String.valueOf(keyField.getText()), HelperGroup::is_member);
        final boolean empty = keyField.length() == 0;
        if (keyMono == null || keyMono == empty)
        {
            // The key in mono once typed; the hint is a sentence in the body face, in the interface's direction.
            keyMono = !empty;
            TextViewCompat.setTextAppearance(keyField, empty ? R.style.TextAppearance_KQ_Body
                                                             : R.style.TextAppearance_KQ_MonoEntry);
            keyField.setTextColor(AirUi.color(this, R.color.kq_ink));
            keyField.setTextDirection(empty ? View.TEXT_DIRECTION_LOCALE : View.TEXT_DIRECTION_LTR);
        }
        paste.setVisibility(empty ? View.VISIBLE : View.GONE);
        clear.setVisibility(empty ? View.GONE : View.VISIBLE);
        final String words = noteOf(verdict);
        if (words == null)
        {
            keyHint.key();
        }
        else
        {
            AirUi.sayOnLine(keyNote, words, false);
            keyHint.away();
        }
        openLine.setVisibility(verdict.kind == AirGroupKeyVerdict.Kind.MEMBER ? View.VISIBLE : View.GONE);
        endScanNote();
        showWhy();
    }

    /** The words under the field for {@code verdict}; null keeps the hint. */
    @Nullable
    private String noteOf(final AirGroupKeyVerdict verdict)
    {
        switch (verdict.kind)
        {
            case PARTIAL:
                return getString(R.string.air_join_key_partial_format, verdict.typed);
            case PERSON_ID:
                return getString(R.string.air_join_key_person);
            case NOT_KEY:
                return getString(R.string.air_join_key_not_key);
            case MEMBER:
                return getString(R.string.air_join_key_member);
            case EMPTY:
            case OK:
            default:
                return null;
        }
    }

    /** Join waits for a key to join with, and for the join that runs; the line under it says why it waits. */
    private void showWhy()
    {
        final boolean ready = verdict != null && verdict.joinKey() != null && joining == null;
        join.setEnabled(ready);
        if (joining != null)
        {
            AirUi.sayOnLine(why, getString(R.string.air_cmd_group_joining), false);
        }
        else if (verdict != null && verdict.kind == AirGroupKeyVerdict.Kind.EMPTY)
        {
            AirUi.sayOnLine(why, getString(R.string.air_join_why_key), false);
        }
        else
        {
            AirUi.endLine(why);
        }
    }

    private void pasteKey()
    {
        final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip() || clipboard.getPrimaryClip() == null
            || clipboard.getPrimaryClip().getItemCount() == 0)
        {
            return;
        }
        final CharSequence text = clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
        if (!TextUtils.isEmpty(text))
        {
            setKey(text.toString());
        }
    }

    /** A key put in whole (pasted, scanned): the group's link reads as its key, the caret at its end. */
    private void setKey(final String raw)
    {
        final String linked = ShareActivity.parseKhandaqGroupId(raw.trim());
        final String key = linked != null ? linked.toUpperCase(Locale.ROOT) : AirGroupKeyVerdict.clean(raw);
        keyField.setText(key);
        keyField.setSelection(keyField.length());
    }

    private void openMember()
    {
        if (verdict == null || verdict.kind != AirGroupKeyVerdict.Kind.MEMBER || verdict.key == null)
        {
            return;
        }
        GroupListHolder.open_group_chat(this, verdict.key.toLowerCase(Locale.ROOT));
        finish();
    }

    // ---- scanning ----

    private void scanQr()
    {
        endScanNote();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        {
            launchScan();
        }
        else
        {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    private void launchScan()
    {
        scanner.launch(new Intent(this, QrScanActivity.class));
    }

    /**
     * The codes of a picture, read as docs/LINKS.md section 7 says (QrCodes, parity CNT-03): a group's link gives its
     * key and a person's its ID, a bare key or ID goes in as if pasted, and the field's note then says what it is; a
     * link of ours that does not open says why (section 4.1); anything else, or nothing read, says what a key is.
     */
    private void applyQr(final List<String> texts)
    {
        final QrCodes.Outcome outcome = QrCodes.read(texts);
        final String hex = outcome.hex();
        if (hex != null)
        {
            setKey(hex);
            return;
        }
        sayAtScan(outcome.kind == QrCodes.Kind.REFUSED ? LinkCardActivity.errorText(outcome.message)
                                                       : R.string.air_join_key_not_key, false);
    }

    /** E21: a scan that gave nothing says why under the scan row, until the key changes or a new scan starts. */
    private void sayAtScan(final int words, final boolean failed)
    {
        if (scanNote == null || isFinishing())
        {
            return;
        }
        AirUi.sayOnLine(scanNote, getString(words), failed);
    }

    private void endScanNote()
    {
        if (scanNote != null && scanNote.getVisibility() != View.GONE)
        {
            AirUi.endLine(scanNote);
        }
    }

    // ---- joining ----

    /** Join: the key and the password, off the main thread; the group opens once joined, a refusal says why. */
    private void startJoin()
    {
        refresh();
        final String key = verdict == null ? null : verdict.joinKey();
        if (key == null || joining != null)
        {
            return;
        }
        final String typed = password.text();
        final String pass = typed.isEmpty() ? null : typed;
        joining = key;
        AirStepKit.hideKeyboard(this, keyField);
        showWhy();
        new Thread(() -> {
            final String[] refusal = {null};
            final boolean joined = HelperGroup.join_public_group_by_id(key, pass, false,
                                                                       words -> refusal[0] = words);
            handler.post(() -> onJoined(key, joined, refusal[0]));
        }, "air-join-group-screen").start();
    }

    private void onJoined(final String key, final boolean joined, @Nullable final String refusal)
    {
        joining = null;
        if (isFinishing() || isDestroyed())
        {
            return;
        }
        if (joined)
        {
            GroupListHolder.open_group_chat(this, key.toLowerCase(Locale.ROOT));
            finish();
            return;
        }
        showWhy();
        AirUi.sayOnLine(why, refusal != null ? refusal : getString(R.string.air_cmd_group_failed), true);
    }
}

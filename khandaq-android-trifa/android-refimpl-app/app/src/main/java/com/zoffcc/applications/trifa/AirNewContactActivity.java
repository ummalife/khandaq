package com.zoffcc.applications.trifa;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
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
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.TextViewCompat;

import com.zoffcc.applications.sorm.FriendList;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, E11): New contact, as AirNewContactController on iOS and design/DESIGN.md "New contact
 * and requests on the phone". The ID field cleans what is pasted and shows it in groups of four; the
 * ruler under it counts key, antispam and check, the check computed for real; the verdict says what is
 * wrong or what happens next; "Send request" waits on a bar above the keyboard with the reason it is off.
 * After sending, the screen says the request is on its way and turns to "Request accepted" when the
 * person comes online. Replaces the fork's add-contact screen.
 */
public final class AirNewContactActivity extends AirScreenActivity
{
    /** An ID, or the start of one, to fill the field with (the command line hands it over). */
    static final String EXTRA_ID = "org.khandaq.messenger.NEW_CONTACT_ID";

    private static final long WATCH_MS = 2000L;
    private static final int NAME_CHECKS = 15;
    private static final String STATE_SENT = "air_nc_sent_key";
    /** The whole ID the request went to, for its card; a state saved before it came has the key only. */
    private static final String STATE_SENT_ID = "air_nc_sent_id";

    private EditText idField;
    private EditText messageField;
    private TextView paste;
    private TextView clear;
    private AirIdRulerView ruler;
    private TextView verdictText;
    /** KHANDAQ (APP-13 a3, docs/SPOKEN.md section 4): the verdict says a change of its kind, an offer that waits. */
    private SpokenOnce verdictSpoken;
    private TextView verdictLink;
    private View verdictLinkLine;
    private TextView messageError;
    /** E21: why a scan gave no ID (no camera, no ID in the code), under the Scan row. */
    private TextView scanNote;
    private TextView why;
    private TextView sendError;
    /** KHANDAQ (accessibility A, docs/SPOKEN.md): the two lines at Send say their words once, as they show them. */
    private SpokenOnce whySpoken;
    private SpokenOnce sendErrorSpoken;
    private TextView send;
    private LinearLayout bottom;

    private String ownAddress = "";
    private AirNewContactModel.Verdict verdict;
    private boolean formatting = false;
    /** The face the ID field shows now: mono for a typed ID, the body face for the hint (null: not set yet). */
    private Boolean idFieldMono = null;
    private String lastHex = "";
    /**
     * KHANDAQ (29.11.2026): the verdict on the 64 characters in the field, read once for them: it asks toxcore and the
     * database, and the field is read again on every character of the message too.
     */
    private String keyVerdictHex = null;
    private AirNewContactModel.Verdict keyVerdict = null;

    @Nullable
    private String sentKey;
    @Nullable
    private String sentId;
    /** The top of the sent state: the clock while the request waits, their tile once they accept. */
    private FrameLayout sentHero;
    /** My QR code at the end of the bar, while the form is up; null until our ID is there. */
    @Nullable
    private ImageButton myQr;
    private TextView sentTitle;
    private TextView sentText;
    private boolean accepted = false;
    /** After "Request accepted" the name follows a moment later; it is looked for this many more times. */
    private int nameChecksLeft = NAME_CHECKS;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable watch = this::watchFriend;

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

    @Override
    protected int screenTitle()
    {
        return R.string.air_new_contact;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        ownAddress = TRIFAGlobals.global_my_toxid == null ? "" : TRIFAGlobals.global_my_toxid;
        buildForm();
        buildSendBar();
        final String sent = savedInstanceState == null ? null : savedInstanceState.getString(STATE_SENT);
        if (sent != null)
        {
            showSent(sent, savedInstanceState.getString(STATE_SENT_ID), false);
            return;
        }
        final String prefill = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_ID);
        final boolean empty = TextUtils.isEmpty(prefill);
        // An ID handed over is checked as if pasted; an empty field takes the keyboard at once.
        setId(AirNewContactModel.clean(prefill), !empty);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                     | (empty ? WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                                              : WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN));
        if (empty)
        {
            idField.requestFocus();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        if (sentKey != null)
        {
            outState.putString(STATE_SENT, sentKey);
            if (sentId != null)
            {
                outState.putString(STATE_SENT_ID, sentId);
            }
        }
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if (sentKey != null && (!accepted || nameChecksLeft > 0))
        {
            handler.removeCallbacks(watch);
            handler.post(watch);
        }
    }

    @Override
    protected void onPause()
    {
        handler.removeCallbacks(watch);
        super.onPause();
    }

    // ---- the form ----

    private void buildForm()
    {
        final Resources res = getResources();
        // Redesign v2 (the kit's newContact): the field's name as the kit's section heading, Paste or Clear at its end.
        final TextView idLabel = AirScreenKit.heading(this, getString(R.string.air_nc_id_label));
        // Visible-password text keeps the keyboard from suggesting words in an ID.
        idField = field(R.style.TextAppearance_KQ_MonoEntry,
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                        getString(R.string.air_nc_id_placeholder), res.getDimensionPixelSize(R.dimen.kq_size_id_field));
        // The heading names the field for TalkBack: an edit text reads its text, not a description.
        idField.setId(R.id.air_nc_id_field);
        idLabel.setLabelFor(idField.getId());
        idField.setHorizontallyScrolling(false);
        idField.setMaxLines(Integer.MAX_VALUE);
        idField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        // The ID runs left to right in every language, like the ruler under it; the hint in the direction of the
        // interface (applyIdFieldFace).
        idField.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        applyIdFieldFace(idField.getText());
        idField.addTextChangedListener(new TextWatcher()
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
                applyIdFieldFace(editable);
                if (!formatting)
                {
                    regroup(editable);
                }
            }
        });

        paste = quietButton(getString(R.string.air_nc_paste), R.color.kq_accent);
        paste.setOnClickListener(v -> pasteId());
        clear = quietButton(getString(R.string.air_nc_clear), R.color.kq_accent);
        clear.setOnClickListener(v -> {
            setId("", false);
            idField.requestFocus();
        });
        final LinearLayout idHead = new LinearLayout(this);
        idHead.setOrientation(LinearLayout.HORIZONTAL);
        idHead.setGravity(Gravity.CENTER_VERTICAL);
        idHead.addView(idLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        idHead.addView(paste);
        idHead.addView(clear);

        ruler = new AirIdRulerView(this);
        // The verdict with its glyph in its colour: the check for an ID that will do, the alert for one that will not.
        verdictText = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        verdictText.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_8));
        // KHANDAQ (accessibility, APP-13 a7): a keyboard reaches the verdict, as it reaches the parts of the ruler
        // above it, and the line takes the focus of its link as the link goes (refreshVerdict).
        verdictText.setFocusable(true);
        verdictSpoken = new SpokenOnce(verdictText);
        verdictLink = quietButton(getString(R.string.air_nc_open_chat), R.color.kq_accent);
        verdictLink.setOnClickListener(v -> followVerdict());
        verdictLinkLine = AirScreenKit.leading(verdictLink);

        // Both ways to read a code side by side, each with its glyph on the surface (the kit's id-act).
        final View scan = AirScreenKit.softButton(this, getString(R.string.air_nc_scan), R.drawable.kq_ic_scan, false);
        scan.setOnClickListener(v -> scanQr());
        final View photo = AirScreenKit.softButton(this, getString(R.string.air_nc_scan_photo), R.drawable.kq_ic_image,
                                                   false);
        photo.setOnClickListener(v -> photoPicker.launch("image/*"));
        final View scanRow = AirScreenKit.buttonRow(this, scan, photo);
        scanNote = AirScreenKit.note(this, "");
        scanNote.setVisibility(View.GONE);

        AirScreenKit.addSection(column, null, null, idHead, idField, ruler, verdictText, verdictLinkLine, scanRow,
                                scanNote);

        messageField = field(R.style.TextAppearance_KQ_Body,
                             InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                             | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                             getString(R.string.air_nc_greeting), res.getDimensionPixelSize(R.dimen.kq_size_field));
        messageField.setMaxLines(6);
        messageField.setId(R.id.air_nc_message_field);
        final TextView messageLabel = AirScreenKit.heading(this, getString(R.string.air_nc_message_label));
        messageLabel.setLabelFor(messageField.getId());
        messageField.addTextChangedListener(new TextWatcher()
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
                refreshVerdict(false);
            }
        });
        messageError = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);
        messageError.setText(R.string.air_nc_message_too_long);
        messageError.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, getString(R.string.air_nc_message_note), messageLabel, messageField,
                                messageError);

        final String own = AirNewContactModel.clean(ownAddress);
        final TextView ownId = AirScreenKit.text(this, R.style.TextAppearance_KQ_Mono, R.color.kq_ink_2);
        ownId.setTextDirection(View.TEXT_DIRECTION_LTR);
        ownId.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        ownId.setText(AirConversationModel.keyLines(own, 4));
        ownId.setContentDescription(getString(R.string.air_nc_own_title) + SpokenJoin.of(this).label
                                    + AirConversationModel.keyLines(own, 0));
        // KHANDAQ (29.11.2026): "Copy ID", as everywhere our own whole ID is copied (DESIGN-contact-ids.md §2).
        final View copy = AirScreenKit.iconButton(this, getString(R.string.air_you_copy), R.drawable.kq_ic_copy);
        copy.setOnClickListener(v -> {
            final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null && !own.isEmpty())
            {
                clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.air_nc_own_title), own));
                toast(R.string.air_nc_copied);
            }
        });
        AirScreenKit.addSection(column, getString(R.string.air_nc_own_title), getString(R.string.air_nc_own_note),
                                ownId, AirScreenKit.leading(copy));
        // Redesign v2 (the kit's newContact): My QR code at the end of the bar opens our own code full screen, as My
        // profile shows it, once our ID is there.
        if (ProfileContentFragment.myIdNow() != null)
        {
            myQr = barIcon(R.drawable.kq_ic_qr_code, R.string.air_you_qr_title, this::showOwnQr);
        }
    }

    /** Our code full screen with our ID, Copy ID, Copy link and Share profile (AirQrFullScreen.showOwn). */
    private void showOwnQr()
    {
        final String id = ProfileContentFragment.myIdNow();
        if (id != null)
        {
            final String own = TRIFAGlobals.global_my_name;
            AirQrFullScreen.showOwn(this, OwnLink.of(id, own), own, id);
        }
    }

    private void buildSendBar()
    {
        bottom = findViewById(R.id.air_screen_bottom);
        why = AirScreenKit.note(this, "");
        whySpoken = new SpokenOnce(why);
        sendError = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);
        sendError.setVisibility(View.GONE);
        sendErrorSpoken = new SpokenOnce(sendError);
        // Redesign v2: the kit's filled action with its glyph; sunken while it is off.
        send = AirScreenKit.accentButton(this, getString(R.string.air_nc_send), R.drawable.kq_ic_user_round_plus);
        send.setOnClickListener(v -> sendRequest());
        // TalkBack hears why the button is off as its hint, as VoiceOver does on iOS.
        ViewCompat.setAccessibilityDelegate(send, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                if (!host.isEnabled() && why.getVisibility() == View.VISIBLE)
                {
                    info.setHintText(why.getText());
                }
            }
        });
        final int gap = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        final LinearLayout.LayoutParams errorParams = AirScreenKit.matchWidth();
        errorParams.bottomMargin = gap;
        bottom.addView(sendError, errorParams);
        bottom.addView(send, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams whyParams = AirScreenKit.matchWidth();
        whyParams.topMargin = gap;
        bottom.addView(why, whyParams);
        bottom.setVisibility(View.VISIBLE);
    }

    private EditText field(final int appearance, final int inputType, final CharSequence hint, final int minHeight)
    {
        final EditText field = new EditText(this);
        // The input type first: a password variation sets the system monospace, the appearance then wins.
        field.setInputType(inputType);
        TextViewCompat.setTextAppearance(field, appearance);
        field.setTextColor(AirUi.color(this, R.color.kq_ink));
        field.setHintTextColor(AirUi.color(this, R.color.kq_ink_3));
        field.setHint(hint);
        // Redesign v2: the kit's field of a page, on the surface in the form radius, the accent edge with the focus.
        field.setBackgroundResource(R.drawable.air_bg_page_field);
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_14);
        final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        field.setPaddingRelative(side, pad, side, pad);
        field.setMinHeight(minHeight);
        field.setGravity(Gravity.TOP | Gravity.START);
        return field;
    }

    /**
     * Mono only for the ID itself (the brief: mono for IDs and keys); the hint is a sentence, so the empty
     * field shows it in the body face. The ID runs left to right in every language; the hint, in the direction
     * of the interface: laid out left to right, a right-to-left hint with Latin in it ("ID", "A", "F") put its
     * words out of order and stood at the left edge (09.12.2026).
     */
    private void applyIdFieldFace(final CharSequence text)
    {
        final boolean mono = text != null && text.length() > 0;
        if (idFieldMono != null && idFieldMono == mono)
        {
            return;
        }
        idFieldMono = mono;
        TextViewCompat.setTextAppearance(idField, mono ? R.style.TextAppearance_KQ_MonoEntry
                                                       : R.style.TextAppearance_KQ_Body);
        idField.setTextDirection(mono ? View.TEXT_DIRECTION_LTR : View.TEXT_DIRECTION_LOCALE);
    }

    private TextView quietButton(final CharSequence label, final int colorRes)
    {
        final TextView button = AirScreenKit.text(this, R.style.TextAppearance_KQ_Label, colorRes);
        button.setText(label);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
        final int side = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        button.setBackgroundResource(R.drawable.air_bg_icon_button);
        button.setPaddingRelative(side, 0, side, 0);
        button.setClickable(true);
        button.setFocusable(true);
        AirUi.markAsButton(button);
        return button;
    }

    // ---- the ID ----

    /** Keeps the field in groups of four while typing, the caret after the same character as before. */
    private void regroup(final Editable editable)
    {
        final String raw = editable.toString();
        final int caret = Math.max(0, Math.min(idField.getSelectionEnd(), raw.length()));
        final String hex = AirNewContactModel.clean(raw);
        int before = 0;
        for (int i = 0; i < caret; i++)
        {
            if (Character.digit(raw.charAt(i), 16) >= 0)
            {
                before++;
            }
        }
        final String grouped = AirNewContactModel.grouped(hex);
        if (!grouped.equals(raw))
        {
            formatting = true;
            editable.replace(0, editable.length(), grouped);
            formatting = false;
            idField.setSelection(caretOffset(Math.min(before, hex.length()), hex.length(), grouped.length()));
        }
        refreshVerdict(true);
    }

    private void setId(final String hex, final boolean fromUser)
    {
        final String grouped = AirNewContactModel.grouped(hex);
        formatting = true;
        idField.setText(grouped);
        formatting = false;
        idField.setSelection(grouped.length());
        refreshVerdict(fromUser);
    }

    /** Where the caret goes in the grouped text after this many characters of the ID. */
    static int caretOffset(final int hexBefore, final int hexTotal, final int groupedLength)
    {
        int offset = hexBefore + Math.max(0, (hexBefore - 1) / 4);
        if (hexBefore > 0 && hexBefore % 4 == 0 && hexBefore < hexTotal)
        {
            offset++;
        }
        return Math.min(offset, groupedLength);
    }

    private void pasteId()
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
            setId(AirNewContactModel.clean(text.toString()), true);
        }
    }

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
     * KHANDAQ (parity CNT-03): the codes of a picture, read as docs/LINKS.md section 7 says (QrCodes): a person's link
     * gives its ID, and a bare ID or key goes in as if pasted; a link of ours that does not open says why (section
     * 4.1); anything else, a group's link too, that there is no ID in the code. An ID in other words is not taken out.
     */
    private void applyQr(final List<String> texts)
    {
        final QrCodes.Outcome outcome = QrCodes.read(texts);
        final String hex = outcome.kind == QrCodes.Kind.LINK && outcome.link.isGroup() ? null : outcome.hex();
        if (hex != null)
        {
            setId(hex, true);
            return;
        }
        sayAtScan(outcome.kind == QrCodes.Kind.REFUSED ? LinkCardActivity.errorText(outcome.message)
                                                       : R.string.air_nc_wrong_qr, false);
    }

    /** E21: a scan that gave no ID says why under the Scan row, until the ID changes or a new scan starts. */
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

    // ---- the verdict ----

    private AirNewContactModel.Verdict decide(final String hex)
    {
        final boolean key = hex.length() == AirNewContactModel.KEY_LENGTH;
        if (key && hex.equals(keyVerdictHex) && keyVerdict != null)
        {
            return keyVerdict;
        }
        final AirNewContactModel.Verdict next = AirNewContactModel.Verdict.of(
                hex, ownAddress, publicKey -> HelperFriend.lookup_friendlist_by_pubkey(publicKey) != null,
                AirNewContactActivity::hasRequest, AirBlockList::isBlocked,
                new AirNewContactModel.KeyChecks(GroupContactExchange::isOwnGroupKey,
                                                 GroupContactExchange::contactOfMemberKey,
                                                 GroupContactExchange::findMember));
        keyVerdictHex = key ? hex : null;
        keyVerdict = key ? next : null;
        return next;
    }

    private static boolean hasRequest(final String publicKey)
    {
        for (AirRequestStore.Pending pending : AirRequestStore.snapshot())
        {
            if (publicKey.equalsIgnoreCase(pending.publicKey))
            {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private void refreshVerdict(final boolean fromUser)
    {
        if (idField == null || send == null)
        {
            return;
        }
        final String hex = AirNewContactModel.clean(idField.getText().toString());
        if (!hex.equals(lastHex))
        {
            // An error from the last attempt belongs to that ID.
            sendError.setVisibility(View.GONE);
            endScanNote();
            lastHex = hex;
        }
        final AirNewContactModel.Verdict previous = verdict;
        verdict = decide(hex);
        paste.setVisibility(hex.isEmpty() ? View.VISIBLE : View.GONE);
        clear.setVisibility(hex.isEmpty() ? View.GONE : View.VISIBLE);
        ruler.update(hex.length(), verdict.checkState(), previous != null);
        if (fromUser && verdict.kind == AirNewContactModel.Verdict.Kind.BAD_CHECK
            && (previous == null || previous.kind != AirNewContactModel.Verdict.Kind.BAD_CHECK))
        {
            ruler.shakeCheck();
        }

        int link = 0;
        final String words;
        final int color;
        switch (verdict.kind)
        {
            case EMPTY:
                words = getString(R.string.air_nc_verdict_empty);
                color = R.color.kq_ink_3;
                break;
            case PARTIAL:
                words = getResources().getQuantityString(R.plurals.air_nc_verdict_left, verdict.left, verdict.left);
                color = R.color.kq_ink_2;
                break;
            case BAD_CHECK:
                words = getString(R.string.air_nc_verdict_bad);
                color = R.color.kq_danger;
                break;
            case BAD_KEY:
                words = getString(R.string.id_not_valid);
                color = R.color.kq_danger;
                break;
            case OWN:
                words = getString(R.string.air_nc_verdict_own);
                color = R.color.kq_danger;
                break;
            case CONTACT:
                words = getString(R.string.air_nc_verdict_contact_format, NameRules.isolate(contactName(verdict.publicKey)));
                color = R.color.kq_ink_2;
                link = R.string.air_nc_open_chat;
                break;
            case THEY_ASKED:
                words = getString(R.string.air_nc_verdict_they_asked);
                color = R.color.kq_ink_2;
                link = R.string.air_nc_open_requests;
                break;
            case BLOCKED:
                words = getString(R.string.air_nc_verdict_blocked);
                color = R.color.kq_ink_2;
                break;
            case GROUP_MEMBER:
                // KHANDAQ (26.11.2026): a member's key in a group, never an ID: the request goes through the group.
                // KHANDAQ (29.11.2026): while an offer to them waits, the line says when it goes, with no link.
                if (verdict.member.waiting)
                {
                    words = getString(R.string.air_group_contact_waiting_format, NameRules.isolate(verdict.member.name),
                                      NameRules.isolate(GroupContactExchange.groupLabel(verdict.member.groupId,
                                                                          verdict.member.groupName)));
                    color = R.color.kq_ink_2;
                    break;
                }
                words = verdict.member.groupName.isEmpty()
                        ? getString(R.string.air_nc_verdict_member_unnamed_format, NameRules.isolate(verdict.member.name))
                        : getString(R.string.air_nc_verdict_member_format, NameRules.isolate(verdict.member.name),
                                    NameRules.isolate(verdict.member.groupName));
                color = R.color.kq_ink_2;
                link = R.string.air_nc_send_member_request;
                break;
            // KHANDAQ (29.11.2026): 64 characters, never 12 short of an ID (DESIGN-contact-ids.md §3).
            case OWN_KEY:
                words = getString(R.string.air_nc_verdict_own_key);
                color = R.color.kq_danger;
                break;
            case KEY_CONTACT:
                words = getString(R.string.air_nc_verdict_key_contact_format, NameRules.isolate(contactName(verdict.publicKey)));
                color = R.color.kq_ink_2;
                link = R.string.air_nc_open_chat;
                break;
            case KEY_ONLY:
                words = getString(R.string.air_nc_verdict_key_only);
                color = R.color.kq_ink_2;
                break;
            default:
                words = getString(R.string.air_nc_verdict_ok);
                color = R.color.kq_live;
                break;
        }
        verdictText.setText(AirUi.localDigits(this, words));
        verdictText.setTextColor(AirUi.color(this, color));
        showVerdictGlyph(verdictGlyph(verdict.kind), color);
        if (link == 0)
        {
            // KHANDAQ (accessibility, APP-13 a7; docs/SPOKEN.md section 5): the link goes, its offer now waiting: a
            // focus on it, TalkBack's or a keyboard's, goes to the line of the verdict above it first, which shows
            // what became of the offer; it went with the link.
            AirFocusKeep.pass(verdictLinkLine, verdictText);
        }
        verdictLinkLine.setVisibility(link == 0 ? View.GONE : View.VISIBLE);
        if (link != 0)
        {
            verdictLink.setText(link);
        }

        final boolean tooLong = AirNewContactModel.messageBytes(messageField.getText().toString())
                                > AirNewContactModel.MAX_MESSAGE_BYTES;
        messageError.setVisibility(tooLong ? View.VISIBLE : View.GONE);
        final boolean ready = verdict.address() != null && !tooLong;
        send.setEnabled(ready);
        final int reason;
        switch (verdict.kind)
        {
            case OWN:
                reason = R.string.air_nc_why_own;
                break;
            case BAD_CHECK:
            case BAD_KEY:
                reason = R.string.air_nc_why_fix;
                break;
            case CONTACT:
                reason = R.string.air_nc_why_contact;
                break;
            case THEY_ASKED:
                reason = R.string.air_nc_why_they_asked;
                break;
            case GROUP_MEMBER:
            case OWN_KEY:
            case KEY_CONTACT:
            case KEY_ONLY:
                // The line above says what the 64 characters are and what to do instead.
                reason = 0;
                break;
            case OK:
            case BLOCKED:
                reason = tooLong ? R.string.air_nc_message_too_long : 0;
                break;
            default:
                reason = R.string.air_nc_why_whole;
                break;
        }
        why.setVisibility(ready || reason == 0 ? View.GONE : View.VISIBLE);
        if (reason != 0)
        {
            why.setText(AirUi.localDigits(this, getString(reason)));
        }
        if (fromUser && previous != null && group(previous) != group(verdict) && group(verdict) != 0)
        {
            // KHANDAQ (APP-13 a3, docs/SPOKEN.md section 4): the line says its words once through its own live region,
            // in place of an announcement; its other changes in that time, as more keys come, are held back.
            verdictSpoken.say(verdictText.getText());
        }
    }

    /**
     * Redesign v2 (the kit's id-note): the glyph before the verdict: the check for an ID that will do, the alert for
     * one that cannot be sent; none for the others, which say what the ID is or what to do instead.
     */
    static int verdictGlyph(final AirNewContactModel.Verdict.Kind kind)
    {
        switch (kind)
        {
            case OK:
                return R.drawable.kq_ic_circle_check;
            case BAD_CHECK:
            case BAD_KEY:
            case OWN:
            case OWN_KEY:
                return R.drawable.kq_ic_circle_alert;
            default:
                return 0;
        }
    }

    private void showVerdictGlyph(final int glyph, final int color)
    {
        Drawable icon = null;
        if (glyph != 0)
        {
            final Drawable loaded = AppCompatResources.getDrawable(this, glyph);
            if (loaded != null)
            {
                icon = DrawableCompat.wrap(loaded.mutate());
                DrawableCompat.setTint(icon, AirUi.color(this, color));
                final int size = getResources().getDimensionPixelSize(R.dimen.air_nc_verdict_glyph);
                icon.setBounds(0, 0, size, size);
            }
        }
        verdictText.setCompoundDrawablesRelative(icon, null, null, null);
    }

    /** The verdicts the line says when one turns into another: not every character typed. */
    private static int group(final AirNewContactModel.Verdict verdict)
    {
        switch (verdict.kind)
        {
            case EMPTY:
            case PARTIAL:
                return 0;
            case BAD_CHECK:
            case BAD_KEY:
                return 1;
            case OWN:
            case OWN_KEY:
                return 2;
            case CONTACT:
            case THEY_ASKED:
            case GROUP_MEMBER:
            case KEY_CONTACT:
                return 3;
            case KEY_ONLY:
                return 5;
            default:
                return 4;
        }
    }

    private String contactName(@Nullable final String publicKey)
    {
        final FriendList friend = publicKey == null ? null : HelperFriend.lookup_friendlist_by_pubkey(publicKey);
        if (friend == null)
        {
            return getString(R.string.air_nc_them);
        }
        // KHANDAQ (docs/NAMES.md §5): the alias, else the name, cleaned.
        final String shown = HelperFriend.display_name_from_friendlist(friend, publicKey);
        return TextUtils.isEmpty(shown) ? getString(R.string.air_nc_them) : shown;
    }

    private void followVerdict()
    {
        if (verdict == null)
        {
            return;
        }
        if ((verdict.kind == AirNewContactModel.Verdict.Kind.CONTACT
             || verdict.kind == AirNewContactModel.Verdict.Kind.KEY_CONTACT) && verdict.publicKey != null)
        {
            FriendListHolder.show_messagelist_acticvity_for_friend(this, verdict.publicKey);
            finish();
        }
        else if (verdict.kind == AirNewContactModel.Verdict.Kind.GROUP_MEMBER && verdict.member != null)
        {
            // The offer with our ID goes to the member over the group: sent, the words come as a toast and
            // the screen is done. KHANDAQ (29.11.2026): not online there, it waits for them and the line says so
            // (DESIGN-contact-ids.md §3); failed, the words stand under the verdict.
            final AirNewContactModel.GroupMember member = verdict.member;
            final CharSequence[] said = new CharSequence[1];
            final GroupContactExchange.Offered offered =
                    GroupContactExchange.offer(this, member.groupId, member.memberKey, member.name,
                                               (text, failed) -> said[0] = text);
            if (offered == GroupContactExchange.Offered.SENT)
            {
                HelperGeneric.display_toast(String.valueOf(said[0]), false, 0);
                finish();
            }
            else if (offered == GroupContactExchange.Offered.WAITING)
            {
                keyVerdictHex = null;
                refreshVerdict(false);
                // The line of the verdict shows when the offer goes, and says it once (APP-13 a3); with TalkBack's
                // focus come to it from the link (APP-13 a7), TalkBack reads it as its focus comes: not said again.
                if (said[0] != null && !AirFocusKeep.spokenOn(verdictText))
                {
                    verdictSpoken.say(verdictText.getText());
                }
            }
            else if (said[0] != null)
            {
                showAndSay(why, whySpoken, AirUi.localDigits(this, said[0].toString()));
            }
        }
        else if (verdict.kind == AirNewContactModel.Verdict.Kind.THEY_ASKED)
        {
            final Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.putExtra(MainActivity.EXTRA_OPEN_REQUESTS, true);
            startActivity(intent);
            finish();
        }
    }

    // ---- sending ----

    @SuppressWarnings("deprecation")
    private void sendRequest()
    {
        refreshVerdict(false);
        final String address = verdict == null ? null : verdict.address();
        if (address == null || !send.isEnabled())
        {
            return;
        }
        final String message = AirNewContactModel.requestMessage(messageField.getText().toString(),
                                                                 getString(R.string.air_nc_greeting));
        final String error = HelperFriend.send_friend_request(address, message);
        if (error != null)
        {
            // Said where the action is, not in a dialog (E21).
            showAndSay(sendError, sendErrorSpoken, error);
            return;
        }
        showSent(address.substring(0, AirNewContactModel.KEY_LENGTH), address, true);
    }

    /**
     * {@code words} on {@code line}, the line under or over Send, said once by it as it shows them (docs/SPOKEN.md
     * section 5). APP-13 a3a: the line is held from before its text changes (SpokenOnce.hold), as the plate of the
     * counter of the preview is for a failed edit. A line in sight given other words, or before Android 13 the same
     * words again, at a second failure, tells that change at once when nothing was told for 100 ms, and a screen reader
     * reads it a moment later from the line as it is then: a live region described as the words, which would be said
     * twice.
     */
    static void showAndSay(final TextView line, final SpokenOnce spoken, final CharSequence words)
    {
        spoken.hold();
        line.setText(words);
        line.setVisibility(View.VISIBLE);
        spoken.say(words);
    }

    @SuppressWarnings("deprecation")
    private void showSent(final String key, @Nullable final String id, final boolean animated)
    {
        sentKey = key;
        sentId = id;
        // The sent state's bar is the way back and the title only (the kit's requestSent).
        if (myQr != null)
        {
            myQr.setVisibility(View.GONE);
        }
        final View focused = getCurrentFocus();
        if (focused != null)
        {
            final android.view.inputmethod.InputMethodManager keyboard =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null)
            {
                keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
            }
            focused.clearFocus();
        }
        column.removeAllViews();
        // Redesign v2 (the kit's requestSent): the amber clock while the request waits, the page's title and words
        // under it, centred, and the card of the ID it went to; Done at the foot.
        final Resources res = getResources();
        final String them = getString(R.string.air_nc_them);
        sentHero = new FrameLayout(this);
        sentHero.addView(AirScreenKit.heroDisc(this, R.drawable.kq_ic_clock_3, R.color.kq_transit_soft,
                                               R.color.kq_transit, R.dimen.air_nc_sent_glyph),
                         heroLine());
        sentHero.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        sentHero.setContentDescription(getString(R.string.air_nc_path_label_format, NameRules.isolate(them)));
        sentTitle = AirScreenKit.pageTitle(this, getString(R.string.air_nc_sent_title));
        sentText = AirScreenKit.pageBody(this, getString(R.string.air_nc_sent_text));
        final LinearLayout.LayoutParams heroParams = AirScreenKit.matchWidth();
        heroParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_24);
        column.addView(sentHero, heroParams);
        final LinearLayout.LayoutParams titleParams = AirScreenKit.matchWidth();
        titleParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_16);
        column.addView(sentTitle, titleParams);
        final LinearLayout.LayoutParams textParams = AirScreenKit.matchWidth();
        textParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
        column.addView(sentText, textParams);
        if (id != null)
        {
            final LinearLayout.LayoutParams cardParams = AirScreenKit.matchWidth();
            cardParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_24);
            column.addView(AirScreenKit.idCard(this, getString(R.string.air_nc_id_label), id), cardParams);
        }
        final TextView done = AirScreenKit.button(this, getString(R.string.air_nc_done), true);
        done.setOnClickListener(v -> finish());
        bottom.removeAllViews();
        bottom.addView(done, AirScreenKit.matchWidth());
        bottom.setVisibility(View.VISIBLE);
        if (animated)
        {
            column.setAlpha(0f);
            column.animate().alpha(1f).setDuration(AirUi.duration(this, R.integer.kq_dur_reveal)).start();
            // KHANDAQ (accessibility A, docs/SPOKEN.md): the page's title as its pane's, which a screen reader says as
            // a new screen's title; it then gives its focus, gone with Send and the form, to the new page.
            ViewCompat.setAccessibilityPaneTitle(column, getString(R.string.air_nc_sent_title));
        }
        handler.removeCallbacks(watch);
        handler.postDelayed(watch, WATCH_MS);
    }

    private void showAcceptedTile(final String name)
    {
        final Resources res = getResources();
        final AirTileView tile = new AirTileView(this);
        tile.setLargeInitials(res.getDimension(R.dimen.kq_text_display));
        tile.bind(AirTileView.Kind.PERSON, name, AirModel.Tone.index(sentKey));
        tile.setPresence(true, AirUi.color(this, R.color.kq_bg), false);
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final int side = res.getDimensionPixelSize(R.dimen.kq_size_hero_disc);
        sentHero.removeAllViews();
        sentHero.addView(AirScreenKit.centred(tile, side, side), heroLine());
    }

    private static FrameLayout.LayoutParams heroLine()
    {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** While the screen is open, the clock turns to their tile when the person accepts and comes online. */
    @SuppressWarnings("deprecation")
    private void watchFriend()
    {
        if (sentKey == null || isFinishing() || (accepted && nameChecksLeft <= 0))
        {
            return;
        }
        final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(sentKey);
        if (!accepted && (friend == null || friend.TOX_CONNECTION == AirModel.TOX_CONNECTION_NONE))
        {
            handler.postDelayed(watch, WATCH_MS);
            return;
        }
        final boolean first = !accepted;
        accepted = true;
        final String name = contactName(sentKey);
        // The name comes with the contact's first packets, often a moment after the connection: until
        // then "them" stands in, and the screen is filled again once it is there.
        final boolean nameKnown = !name.equals(getString(R.string.air_nc_them));
        nameChecksLeft = nameKnown ? 0 : nameChecksLeft - 1;
        if (nameKnown || first)
        {
            // Their tile with the dot of someone online in place of the clock; how the link goes (direct or through a
            // relay) is in their profile, as the chat's header has it.
            showAcceptedTile(name);
            sentHero.setContentDescription(getString(R.string.air_nc_path_live_format, NameRules.isolate(name)));
            sentTitle.setText(R.string.air_nc_accepted_title);
            sentText.setText(getString(R.string.air_nc_accepted_text_format, NameRules.isolate(name)));
        }
        if (first)
        {
            ViewCompat.setAccessibilityPaneTitle(column, getString(R.string.air_nc_accepted_title));
        }
        if (nameChecksLeft > 0)
        {
            handler.postDelayed(watch, WATCH_MS);
        }
    }
}

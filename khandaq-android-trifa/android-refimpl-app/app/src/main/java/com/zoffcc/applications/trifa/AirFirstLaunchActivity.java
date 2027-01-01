package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.autofill.AutofillManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.ViewCompat;
import androidx.preference.PreferenceManager;

import com.yalantis.ucrop.UCrop;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LEN_TRIFA_AUTOGEN_PASSWORD;

/**
 * KHANDAQ (redesign stage 4, E19): first launch, as AirFirstLaunch.swift on iOS. Step 1 asks for the
 * name, with the quieter way of moving a profile in from a file; step 2 is the profile password; step 3,
 * the ID, needs Tox running with the new profile and stands over Air (AirIdReadyActivity). Steps 1 and 2
 * share this window, so a password manager sees the name and the new password in one form.
 *
 * What the profile gets is exactly what SetPasswordActivity gave it (the brief forbids new security
 * mechanisms): a password becomes the PBKDF2 database key; without one a random key is kept wrapped
 * by the Android Keystore, so the database, the file store and the Tox save are encrypted either way.
 * A moved-in profile opens with such a key, as before. Unlike before, the file is read first: its
 * name and ID are shown before anything is written, and a password-protected or foreign file is
 * refused under the button that picked it.
 */
public class AirFirstLaunchActivity extends AirScreenActivity implements AirBand.NoBand
{
    private static final String TAG = "trifa.AirFirstLaunch";

    /** Set when a new profile was made here; MainActivity then opens "Your ID is ready" over Air. */
    static final String PREF_ID_PENDING = "khandaq_first_launch_id_pending";

    private static final String STATE_PAGE = "air_first_page";
    private static final String STATE_NAME = "air_first_name";
    private static final String STATE_WITH_PASSWORD = "air_first_with_password";

    private static final int PAGE_NAME = 0;
    private static final int PAGE_PASSWORD = 1;
    private static final int PAGE_IMPORT = 2;
    /** The steps of making a profile: the name, the password. The ID page after them counts no step (the kit). */
    private static final int STEPS = 2;
    /** A Tox save is a few kilobytes; a file far larger than this is no profile. */
    private static final long MAX_PROFILE_BYTES = 16L * 1024 * 1024;
    /** The new-password autofill hint (androidx.autofill HintConstants.AUTOFILL_HINT_NEW_PASSWORD). */
    private static final String AUTOFILL_HINT_NEW_PASSWORD = "newPassword";
    private static final String IMPORT_STAGING = "import_savedata.tox";
    /** Where uCrop writes the photo of the first page before it joins the name (AirFirstPhoto). */
    private static final String PHOTO_CROP = "first_launch_photo_crop.jpg";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ActivityResultLauncher<String[]> pickProfile =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::onProfilePicked);
    // KHANDAQ (testers' ideas, 0.2.67): the photo that can come with the name, picked and cropped as on You.
    private final ActivityResultLauncher<Intent> pickPhoto =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onPhotoPicked);
    private final ActivityResultLauncher<Intent> cropPhoto =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onPhotoCropped);

    private AirStepKit.Progress progress;
    /** KHANDAQ (redesign v2): each page has its main action under its fields, as the kit's pages. */
    private final AirStepKit.MainBar[] bars = new AirStepKit.MainBar[3];
    private FrameLayout stage;
    private View[] pages;

    private AirStepKit.LineField nameField;
    /** KHANDAQ (docs/NAMES.md §3.3): the name's error, under its field; the check of what is typed. */
    private TextView nameError;
    private OwnNameField nameCheck;
    private FrameLayout photoButton;
    private AirTileView photoTile;
    private TextView photoNote;
    private AirSettingRow moveButton;
    /** KHANDAQ (docs/KEEP-HISTORY.md, level B): the rows of the profiles set aside, over Move a profile. */
    private LinearLayout keptRows;
    /** "Have an invitation link?" under Move a profile (the kit's start). */
    private TextView inviteLink;
    /** Its Paste and the line under it, which its tap brings (as iOS's AirInvitePasteView collapsed). */
    private LinearLayout invitePaste;
    private TextView inviteNote;
    private TextView moveNote;

    /** KHANDAQ (redesign v2): the link that turns the page to making the profile with no password, and back. */
    private AirGlyphButton modeLink;
    /** What the way chosen means, read before Create profile makes it so. */
    private TextView modeNote;
    private LinearLayout passwordFields;
    private AirStepKit.UsernameText username;
    private AirStepKit.LineField passwordField;
    private AirStepKit.LineField repeatField;
    private TextView passwordNote;
    /** The rule back on the password's note once, at a key after words said there (APP-13 a3b). */
    private AirStepKit.HintBack passwordHint;

    private LinearLayout importColumn;
    private AirGlyphButton otherFileButton;
    private TextView otherFileNote;
    @Nullable
    private ToxSaveSummary picked;

    private int page = PAGE_NAME;
    private boolean withPassword = true;
    private boolean busy = false;
    private boolean reading = false;
    private boolean destroyed = false;

    @Override
    protected int screenTitle()
    {
        return R.string.air_first_name_title;
    }

    @Override
    protected boolean beforeProfile()
    {
        return true;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        // A profile already on the device is opened, never made over (as SetPasswordActivity did).
        if (DbSecretKeyStorage.hasExistingUserDatabase(this))
        {
            Log.i(TAG, "existing profile: to sign-in");
            startActivity(new Intent(this, CheckPasswordActivity.class));
            finish();
            return;
        }

        if (savedInstanceState == null)
        {
            // A photo picked on a first launch that was left: this one starts without it. A recreation keeps it.
            AirFirstPhoto.forget(this);
        }

        // KHANDAQ (redesign v2): the steps stand over the pages, which slide under them; the title is the bar's.
        progress = new AirStepKit.Progress(this, STEPS);
        column.addView(progress, AirScreenKit.matchWidth());
        // The pages slide across the whole width, past the column's margins.
        column.setClipToPadding(false);
        column.setClipChildren(false);
        stage = new FrameLayout(this);
        stage.setClipChildren(false);
        // The stage takes the rest of the window, so the name page keeps moving a profile in at the foot.
        final LinearLayout.LayoutParams stageParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                    0, 1f);
        stageParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        column.addView(stage, stageParams);
        pages = new View[]{buildNamePage(), buildPasswordPage(), buildImportPage()};
        // TalkBack says the title of each page as it comes in.
        ViewCompat.setAccessibilityPaneTitle(pages[PAGE_NAME], getString(R.string.air_first_name_title));
        ViewCompat.setAccessibilityPaneTitle(pages[PAGE_PASSWORD], getString(R.string.air_first_password_title));
        ViewCompat.setAccessibilityPaneTitle(pages[PAGE_IMPORT], getString(R.string.air_import_preview_title));
        // Done in a field hands the focus to the column, so no other field takes it and raises the keyboard.
        column.setFocusableInTouchMode(true);
        column.setDefaultFocusHighlightEnabled(false);
        for (final View p : pages)
        {
            p.setVisibility(View.GONE);
            stage.addView(p, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.MATCH_PARENT));
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                if (busy)
                {
                    return;
                }
                if (page != PAGE_NAME)
                {
                    showPage(PAGE_NAME, true);
                    return;
                }
                // Nothing to go back to: the app goes to the background and this page waits.
                moveTaskToBack(true);
            }
        });

        int startPage = PAGE_NAME;
        if (savedInstanceState != null)
        {
            nameField.edit.setText(savedInstanceState.getString(STATE_NAME, ""));
            withPassword = savedInstanceState.getBoolean(STATE_WITH_PASSWORD, true);
            // A picked file is not kept across a recreation: the person picks it again.
            final int saved = savedInstanceState.getInt(STATE_PAGE, PAGE_NAME);
            startPage = saved == PAGE_IMPORT ? PAGE_NAME : saved;
        }
        updateChoice(false);
        showPage(startPage, false);
    }

    @Override
    protected void onSaveInstanceState(final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_PAGE, page);
        outState.putString(STATE_NAME, nameField.text());
        outState.putBoolean(STATE_WITH_PASSWORD, withPassword);
        // The passwords are not kept: they are typed again after a recreation.
    }

    @Override
    protected void onStop()
    {
        super.onStop();
        endInvitationWords();
        if (!busy && !isChangingConfigurations() && isFinishing())
        {
            forgetPasswords();
        }
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---- page 1: the name ----

    private View buildNamePage()
    {
        final LinearLayout page = pageColumn();
        // KHANDAQ (testers' ideas, 0.2.67): a photo can come with the name. Redesign v2: it stands over the title, as
        // the kit's first page has it, with the camera that changes it; empty, the tile is a quiet plus and nothing
        // waits on it (AirFirstPhoto).
        photoTile = new AirTileView(this);
        photoButton = new FrameLayout(this);
        final int photoSide = getResources().getDimensionPixelSize(R.dimen.kq_size_avatar_large);
        photoButton.addView(photoTile, new FrameLayout.LayoutParams(photoSide, photoSide, Gravity.TOP | Gravity.START));
        final int action = getResources().getDimensionPixelSize(R.dimen.air_photo_action);
        photoButton.addView(AirScreenKit.photoAction(this, R.drawable.kq_ic_camera),
                            new FrameLayout.LayoutParams(action, action, Gravity.BOTTOM | Gravity.END));
        AirScreenKit.veilPhoto(photoTile, photoSide);
        photoButton.setClickable(true);
        photoButton.setFocusable(true);
        AirUi.markAsButton(photoButton);
        photoButton.setOnClickListener(v -> offerPhoto());
        // The camera stands a little past the photo's corner, as in the kit.
        final int past = getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        page.addView(AirScreenKit.centred(photoButton, photoSide + past, photoSide + past), AirScreenKit.matchWidth());
        // E21: a photo that could not be taken is said under it, until the next try.
        photoNote = AirScreenKit.note(this, "");
        photoNote.setGravity(Gravity.CENTER_HORIZONTAL);
        photoNote.setVisibility(View.GONE);
        page.addView(photoNote, spaced(R.dimen.kq_space_6));

        page.addView(AirScreenKit.pageTitle(this, getString(R.string.air_first_name_title)),
                     spaced(R.dimen.kq_space_16));
        page.addView(AirScreenKit.pageBody(this, getString(R.string.air_first_name_body)), spaced(R.dimen.kq_space_8));

        nameField = new AirStepKit.LineField(this, getString(R.string.air_first_name_placeholder), false);
        nameField.pageLook(R.drawable.kq_ic_pencil);
        nameField.limitBytes(ToxVars.TOX_MAX_NAME_LENGTH);
        // A name is not prose: no spell-check underlines and no suggestions. It is no account either,
        // so password managers leave this field alone; the password page carries the name for them.
        nameField.edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                                    | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        nameField.edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        nameField.edit.setSaveEnabled(false);
        nameField.edit.setContentDescription(getString(R.string.air_first_name_placeholder));
        nameField.edit.addTextChangedListener(new Watcher(this::updateWaiting));
        nameField.edit.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        nameField.edit.setOnEditorActionListener((v, actionId, event) -> {
            if (AirStepKit.enterArming(actionId, event))
            {
                return true;
            }
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE
                || actionId == EditorInfo.IME_NULL)
            {
                mainTapped();
                return true;
            }
            return false;
        });
        final TextView nameLabel = AirScreenKit.fieldLabel(this, getString(R.string.air_first_name_placeholder),
                                                           nameField.edit);
        // The field says its name to TalkBack itself; the label over it is for the eye.
        nameLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        page.addView(nameLabel, spaced(R.dimen.kq_space_24));
        page.addView(nameField, spaced(R.dimen.kq_space_8));
        nameError = AirScreenKit.note(this, "");
        nameError.setVisibility(View.GONE);
        page.addView(nameError, spaced(R.dimen.kq_space_6));
        nameCheck = OwnNameField.watch(nameField.edit, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean valid)
            {
                updateWaiting();
            }

            @Override
            public void onError(@Nullable final CharSequence error)
            {
                // An empty field is said under Next ("first a name"); the error of a name under its field.
                if (error == null || nameField.text().trim().isEmpty())
                {
                    AirUi.endLine(nameError);
                    nameError.setVisibility(View.GONE);
                }
                else
                {
                    AirUi.sayOnLine(nameError, error, false);
                }
            }
        });
        showPhoto();
        bars[PAGE_NAME] = new AirStepKit.MainBar(page, getString(R.string.air_first_next),
                                                 getResources().getDimensionPixelSize(R.dimen.kq_space_16),
                                                 this::mainTapped);

        // Moving a profile in waits at the foot of the page, under the form, as in the kit.
        final View rest = new View(this);
        final int least = getResources().getDimensionPixelSize(R.dimen.kq_space_24);
        page.addView(rest, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, least, 1f));
        // KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the profiles set aside, each with Open and Delete,
        // over Move a profile: the new profile takes the place of none of them.
        keptRows = new LinearLayout(this);
        keptRows.setOrientation(LinearLayout.VERTICAL);
        page.addView(keptRows, AirScreenKit.matchWidth());
        showKept();
        moveButton = new AirSettingRow(this, getString(R.string.air_first_move_profile), true);
        moveButton.icon(R.drawable.kq_ic_arrow_left_right);
        moveButton.setOnClickListener(v -> pickFile());
        page.addView(AirScreenKit.cardOf(this, moveButton), AirScreenKit.matchWidth());
        moveNote = AirStepKit.fieldNote(this, null);
        page.addView(moveNote, spaced(R.dimen.kq_space_2));
        // KHANDAQ (links, task 11; W3): "Have an invitation link?" under Move a profile, as the kit's start, the words
        // the invitation page names (docs/LINKS.md §9.2). The link waits as pending until the profile is made
        // (AirIdReadyActivity.keepInvitation). As iOS's AirInvitePasteView collapsed (26.12.2026), the link's tap
        // reads nothing: it brings Paste and the line under it, and only Paste's tap reads the clipboard.
        inviteLink = AirScreenKit.linkButton(this, getString(R.string.link_paste_question), R.drawable.kq_ic_link);
        inviteLink.setOnClickListener(v -> openInvitation());
        final LinearLayout.LayoutParams inviteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inviteParams.gravity = Gravity.CENTER_HORIZONTAL;
        inviteParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        page.addView(inviteLink, inviteParams);
        invitePaste = AirScreenKit.softButton(this, getString(R.string.link_paste_button), R.drawable.kq_ic_clipboard,
                                              false);
        invitePaste.setOnClickListener(v -> pasteInvitation());
        invitePaste.setVisibility(View.GONE);
        final LinearLayout.LayoutParams pasteParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pasteParams.gravity = Gravity.CENTER_HORIZONTAL;
        pasteParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        page.addView(invitePaste, pasteParams);
        inviteNote = AirStepKit.fieldNote(this, getString(R.string.air_first_invite_note));
        inviteNote.setVisibility(View.GONE);
        page.addView(inviteNote, spaced(R.dimen.kq_space_6));
        return page;
    }

    /** The rows of the profiles set aside on their card, a space under it; none when none is set aside. */
    private void showKept()
    {
        keptRows.removeAllViews();
        final View[] rows = KeptProfileRows.rows(this, KeptProfiles.list(this), this::showKept);
        if (rows.length == 0)
        {
            return;
        }
        keptRows.addView(AirScreenKit.cardOf(this, rows), AirScreenKit.matchWidth());
        keptRows.addView(new View(this), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, getResources().getDimensionPixelSize(R.dimen.kq_space_12)));
    }

    /**
     * "Have an invitation link?", as iOS's AirInvitePasteView collapsed: Paste and the line under it come, the line
     * saying what to paste, and the focus of TalkBack or of a keyboard goes on to Paste. Nothing is read here.
     */
    private void openInvitation()
    {
        if (invitePaste.getVisibility() == View.VISIBLE)
        {
            return;
        }
        invitePaste.setVisibility(View.VISIBLE);
        AirStepKit.showHint(inviteNote, getString(R.string.air_first_invite_note));
        AirFocusKeep.pass(inviteLink, invitePaste);
    }

    /**
     * Paste under "Have an invitation link?": the first link in the clipboard, read in the tap's handler only, waits
     * as pending and opens once the profile is made. With nothing to paste the line says again what to paste; what
     * is wrong with a pasted text is said on it, as on iOS.
     */
    private void pasteInvitation()
    {
        CharSequence text = null;
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            final ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0)
            {
                text = clip.getItemAt(0).coerceToText(this);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "paste:EE:" + e.getClass().getSimpleName());
        }
        if (text == null || text.toString().trim().isEmpty())
        {
            AirUi.sayOnLine(inviteNote, getString(R.string.air_first_invite_note), false);
            return;
        }
        final KhandaqLink.Result found = AirIdReadyActivity.keepInvitation(this, text,
                                                                           System.currentTimeMillis() / 1000L);
        AirUi.sayOnLine(inviteNote, found.ok ? getString(R.string.air_first_invite_note)
                                             : getString(LinkCardActivity.errorText(found.message())), !found.ok);
    }

    /**
     * What a paste said does not outlive the page on the screen: leaving the screen or the name page, the line goes
     * back to what to paste, and Paste stays for a link copied meanwhile.
     */
    private void endInvitationWords()
    {
        if (inviteNote != null && inviteNote.getVisibility() == View.VISIBLE)
        {
            AirStepKit.showHint(inviteNote, getString(R.string.air_first_invite_note));
        }
    }

    /** KHANDAQ (docs/NAMES.md §3.3): the name as it is kept, normalized; "" while it is empty or breaks a rule. */
    private String cleanName()
    {
        final String valid = OwnNameField.nameToKeep(nameField.text(), false);
        return valid == null ? "" : valid;
    }

    // ---- the photo with the name ----

    /** As on You: without a photo the picker; with one, another one or none. */
    private void offerPhoto()
    {
        if (busy)
        {
            return;
        }
        endPhotoNote();
        if (!AirFirstPhoto.has(this))
        {
            choosePhoto();
            return;
        }
        hideKeyboard();
        final CharSequence[] choices = {getString(R.string.air_you_photo_choose),
                                        getString(R.string.air_you_photo_remove)};
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(this).setItems(choices, (d, which) -> {
            if (which == 0)
            {
                choosePhoto();
            }
            else
            {
                AirFirstPhoto.forget(this);
                showPhoto();
            }
        }).setNegativeButton(R.string.cancel, null).create();
        AirUi.showDialog(this, dialog, false);
    }

    private void choosePhoto()
    {
        if (busy)
        {
            return;
        }
        try
        {
            pickPhoto.launch(ProfileContentFragment.avatar_picker_intent());
        }
        catch (android.content.ActivityNotFoundException e)
        {
            Log.i(TAG, "photo:pick:EE:" + e.getMessage());
            sayPhotoFailure(R.string.profile_avatar_error_generic);
        }
    }

    private void onPhotoPicked(final ActivityResult result)
    {
        final Intent data = result.getData();
        final Uri picked = result.getResultCode() == RESULT_OK && data != null ? data.getData() : null;
        if (picked == null || destroyed)
        {
            return;
        }
        if (!ProfileContentFragment.picked_avatar_is_image(this, picked))
        {
            sayPhotoFailure(R.string.profile_avatar_error_unsupported);
            return;
        }
        final File crop = new File(getCacheDir(), PHOTO_CROP);
        //noinspection ResultOfMethodCallIgnored
        crop.delete();
        try
        {
            cropPhoto.launch(ProfileContentFragment.avatar_crop_intent(this, picked, Uri.fromFile(crop)));
        }
        catch (Exception e)
        {
            Log.i(TAG, "photo:crop:EE:" + e.getMessage());
            sayPhotoFailure(R.string.profile_avatar_error_generic);
        }
    }

    private void onPhotoCropped(final ActivityResult result)
    {
        final File crop = new File(getCacheDir(), PHOTO_CROP);
        if (result.getResultCode() != RESULT_OK)
        {
            //noinspection ResultOfMethodCallIgnored
            crop.delete();
            if (result.getResultCode() == UCrop.RESULT_ERROR && !destroyed)
            {
                Log.i(TAG, "photo:crop failed");
                sayPhotoFailure(R.string.profile_avatar_error_generic);
            }
            return;
        }
        // The crop is read from the file this screen named, whatever the result says.
        final boolean kept = AirFirstPhoto.moveInto(crop, AirFirstPhoto.file(this));
        if (destroyed)
        {
            return;
        }
        if (!kept)
        {
            Log.i(TAG, "photo:not kept");
            sayPhotoFailure(R.string.profile_avatar_error_generic);
        }
        showPhoto();
    }

    /** The tile shows the photo that waits, or offers one; TalkBack hears which. */
    private void showPhoto()
    {
        final Bitmap kept = AirFirstPhoto.preview(this,
                                                  getResources().getDimensionPixelSize(R.dimen.kq_size_avatar_large));
        if (kept == null)
        {
            photoTile.bind(AirTileView.Kind.ADD_PHOTO, "", 0);
            photoTile.photoView().setImageDrawable(null);
        }
        else
        {
            photoTile.bind(AirTileView.Kind.ME, cleanName(), 0);
            photoTile.photoView().setImageBitmap(kept);
            photoTile.showPhoto(true);
        }
        photoButton.setContentDescription(getString(R.string.air_you_photo) + SpokenJoin.of(this).sentences
                                          + getString(kept == null ? R.string.air_first_photo_add
                                                                   : R.string.air_you_photo_hint));
    }

    /** E21: why the photo was not taken, under it in the danger colour. */
    private void sayPhotoFailure(@StringRes final int text)
    {
        AirUi.sayOnLine(photoNote, getString(text), true);
    }

    private void endPhotoNote()
    {
        AirUi.endLine(photoNote);
    }

    // ---- page 2: the password ----

    private View buildPasswordPage()
    {
        final LinearLayout page = pageColumn();
        // KHANDAQ (redesign v2): the kit's page: the lock over the title and the words that a password cannot be
        // recovered, the two fields under their labels, the rule, Create profile, and the way without a password.
        final int hero = getResources().getDimensionPixelSize(R.dimen.kq_size_hero_tile);
        page.addView(AirScreenKit.centred(AirScreenKit.heroTile(this, R.drawable.kq_ic_lock_keyhole, R.color.kq_sunken,
                                                                R.color.kq_accent), hero, hero),
                     AirScreenKit.matchWidth());
        page.addView(AirScreenKit.pageTitle(this, getString(R.string.air_first_password_title)),
                     spaced(R.dimen.kq_space_16));
        page.addView(AirScreenKit.pageBody(this, getString(R.string.air_first_password_body)),
                     spaced(R.dimen.kq_space_8));

        passwordFields = new LinearLayout(this);
        passwordFields.setOrientation(LinearLayout.VERTICAL);
        // The name is the username half of this form, so a password manager saves the two as a pair.
        username = new AirStepKit.UsernameText(this, R.style.TextAppearance_KQ_Label, R.color.kq_ink_2);
        passwordFields.addView(username, AirScreenKit.matchWidth());
        passwordField = new AirStepKit.LineField(this, getString(R.string.air_first_password_placeholder), true);
        repeatField = new AirStepKit.LineField(this, getString(R.string.air_first_repeat_placeholder), true);
        for (final AirStepKit.LineField field : new AirStepKit.LineField[]{passwordField, repeatField})
        {
            field.edit.setAutofillHints(AUTOFILL_HINT_NEW_PASSWORD);
            field.edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
            field.edit.setSaveEnabled(false);
            field.edit.addTextChangedListener(new Watcher(this::passwordChanged));
            field.pageLook(0);
        }
        passwordField.edit.setContentDescription(getString(R.string.air_first_password_placeholder));
        repeatField.edit.setContentDescription(getString(R.string.air_first_repeat_placeholder));
        AirStepKit.chain(passwordField.edit, repeatField.edit, this::mainTapped);
        AirStepKit.chain(repeatField.edit, null, this::mainTapped);
        // The labels are for the eye: each field says its name to TalkBack itself.
        final TextView passwordLabel = AirScreenKit.fieldLabel(this, getString(R.string.air_first_password_placeholder),
                                                               passwordField.edit);
        passwordLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        passwordFields.addView(passwordLabel, spaced(R.dimen.kq_space_16));
        passwordFields.addView(passwordField, spaced(R.dimen.kq_space_8));
        final TextView repeatLabel = AirScreenKit.fieldLabel(this, getString(R.string.air_first_repeat_placeholder),
                                                             repeatField.edit);
        repeatLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        passwordFields.addView(repeatLabel, spaced(R.dimen.kq_space_16));
        passwordFields.addView(repeatField, spaced(R.dimen.kq_space_8));
        passwordNote = AirStepKit.fieldNote(this, getString(R.string.air_first_password_rule));
        passwordHint = new AirStepKit.HintBack(passwordNote, getString(R.string.air_first_password_rule));
        passwordFields.addView(passwordNote, spaced(R.dimen.kq_space_6));
        page.addView(passwordFields, spaced(R.dimen.kq_space_16));

        // What the way chosen means stays in sight over Create profile (DESIGN.md: read before it is chosen).
        modeNote = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        ViewCompat.setAccessibilityLiveRegion(modeNote, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(modeNote);
        page.addView(modeNote, spaced(R.dimen.kq_space_8));
        bars[PAGE_PASSWORD] = new AirStepKit.MainBar(page, getString(R.string.air_first_create),
                                                     getResources().getDimensionPixelSize(R.dimen.kq_space_16),
                                                     this::mainTapped);
        modeLink = AirScreenKit.linkButton(this, getString(R.string.air_first_password_skip), 0);
        modeLink.setOnClickListener(v -> choose(!withPassword));
        page.addView(modeLink, spaced(R.dimen.kq_space_8));
        return page;
    }

    private void choose(final boolean password)
    {
        if (busy)
        {
            return;
        }
        withPassword = password;
        updateChoice(true);
        if (withPassword && TextUtils.isEmpty(passwordField.text()))
        {
            showKeyboard(passwordField.edit);
        }
        else if (!withPassword)
        {
            hideKeyboard();
        }
    }

    private void updateChoice(final boolean animate)
    {
        // The link offers the other way; the note says what the way taken means.
        modeLink.setText(withPassword ? R.string.air_first_password_skip : R.string.air_first_password_set);
        modeNote.setText(withPassword ? R.string.air_first_password_set_detail
                                      : R.string.air_first_password_skip_detail);
        passwordFields.animate().cancel();
        if (!animate || AirUi.reducedMotion())
        {
            passwordFields.setAlpha(1f);
            passwordFields.setVisibility(withPassword ? View.VISIBLE : View.GONE);
        }
        else if (withPassword)
        {
            passwordFields.setAlpha(0f);
            passwordFields.setVisibility(View.VISIBLE);
            passwordFields.animate().alpha(1f).setDuration(AirUi.duration(this, R.integer.kq_dur_state)).start();
        }
        else
        {
            passwordFields.animate().alpha(0f).setDuration(AirUi.duration(this, R.integer.kq_dur_state))
                          .withEndAction(() -> {
                              passwordFields.setVisibility(View.GONE);
                              passwordFields.setAlpha(1f);
                          }).start();
        }
        updateWaiting();
    }

    private void passwordChanged()
    {
        passwordHint.key();
        updateWaiting();
    }

    /**
     * Why the password cannot be taken yet, as AirNewPassword.reason on iOS; null when it can. The
     * text is a resource string, never the password: the name avoids "password" because CodeQL reads
     * a value named so as the secret itself and flags it the moment it reaches a TextView.
     */
    @Nullable
    private String lockPageReason()
    {
        if (!withPassword)
        {
            return null;
        }
        final String first = passwordField.text();
        final String second = repeatField.text();
        if (first.isEmpty())
        {
            return getString(R.string.air_first_password_empty);
        }
        if (first.length() < TRIFAGlobals.LEN_TRIFA_MANUAL_PASSWORD_MIN_LEN)
        {
            return getString(R.string.air_first_password_short);
        }
        if (!SetPasswordActivity.isPasswordValid(first))
        {
            return getString(R.string.air_first_password_weak);
        }
        if (second.isEmpty())
        {
            return getString(R.string.air_first_password_repeat_first);
        }
        if (!TextUtils.equals(first, second))
        {
            return getString(R.string.air_first_password_mismatch);
        }
        return null;
    }

    // ---- moving a profile in ----

    private View buildImportPage()
    {
        final LinearLayout page = pageColumn();
        // What the picked file holds, filled in once it is read (fillImportPage); its actions under it.
        importColumn = pageColumn();
        page.addView(importColumn, AirScreenKit.matchWidth());
        bars[PAGE_IMPORT] = new AirStepKit.MainBar(page, getString(R.string.air_import_confirm),
                                                   getResources().getDimensionPixelSize(R.dimen.kq_space_24),
                                                   this::mainTapped);
        otherFileButton = AirScreenKit.linkButton(this, getString(R.string.air_import_other_file), 0);
        otherFileButton.setOnClickListener(v -> pickFile());
        page.addView(otherFileButton, spaced(R.dimen.kq_space_8));
        otherFileNote = AirStepKit.fieldNote(this, null);
        otherFileNote.setGravity(Gravity.CENTER_HORIZONTAL);
        page.addView(otherFileNote, spaced(R.dimen.kq_space_2));
        return page;
    }

    private void pickFile()
    {
        if (busy || reading)
        {
            return;
        }
        hideKeyboard();
        try
        {
            pickProfile.launch(ToxProfileImportHelper.TOX_IMPORT_MIME_TYPES);
        }
        catch (android.content.ActivityNotFoundException e)
        {
            Log.i(TAG, "pick:EE:" + e.getMessage());
            sayUnderPicker(getString(R.string.air_import_failed_title), true);
        }
    }

    private void onProfilePicked(@Nullable final Uri uri)
    {
        if (uri == null || destroyed)
        {
            return;
        }
        reading = true;
        sayUnderPicker(getString(R.string.air_import_reading), false);
        setPickerEnabled(false);
        final Context app = getApplicationContext();
        new Thread(() -> {
            // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 6.9): an encrypted backup goes the way of Import profile, the same
            // password sheet and staging; the start finishes the restore, and the restored profile is the first one.
            if (ToxProfileImportHelper.isEncryptedBackup(app, uri))
            {
                main.post(() -> {
                    reading = false;
                    if (destroyed)
                    {
                        return;
                    }
                    setPickerEnabled(true);
                    endPickerNote();
                    PasswordBackupHelper.restoreFrom(this, uri, null);
                });
                return;
            }
            final File staging = new File(app.getCacheDir(), IMPORT_STAGING);
            @StringRes int refusal = 0;
            ToxSaveSummary summary = null;
            try
            {
                if (!ToxProfileImportHelper.copyUriToFile(app, uri, staging) || staging.length() > MAX_PROFILE_BYTES)
                {
                    refusal = R.string.air_import_not_profile;
                }
                else if (ToxProfileImportHelper.validateToxSaveFile(staging) == ToxProfileImportHelper.TOXSAVE_ENCRYPTED)
                {
                    refusal = R.string.air_import_encrypted;
                }
                else
                {
                    summary = ToxSaveSummary.read(readAll(staging));
                    if (summary == null)
                    {
                        refusal = R.string.air_import_not_profile;
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "import:read:EE:" + e.getMessage());
                refusal = R.string.air_import_not_profile;
            }
            if (refusal != 0)
            {
                //noinspection ResultOfMethodCallIgnored
                staging.delete();
            }
            final int refused = refusal;
            final ToxSaveSummary found = summary;
            main.post(() -> {
                reading = false;
                if (destroyed)
                {
                    return;
                }
                setPickerEnabled(true);
                if (refused != 0)
                {
                    Log.i(TAG, "import refused");
                    sayUnderPicker(getString(refused), true);
                    return;
                }
                endPickerNote();
                picked = found;
                fillImportPage(found);
                showPage(PAGE_IMPORT, true);
            });
        }).start();
    }

    private static byte[] readAll(final File file) throws IOException
    {
        final byte[] bytes = new byte[(int) file.length()];
        try (FileInputStream in = new FileInputStream(file))
        {
            int at = 0;
            while (at < bytes.length)
            {
                final int read = in.read(bytes, at, bytes.length - at);
                if (read < 0)
                {
                    throw new IOException("file shorter than its length");
                }
                at += read;
            }
        }
        return bytes;
    }

    /**
     * Redesign v2 (the kit's transferPreview): the profile in the file by its tile and name, what to check, its whole
     * ID on one card, and that it opens here by a key kept on this phone; Move the profile and Choose another file
     * follow.
     */
    private void fillImportPage(final ToxSaveSummary summary)
    {
        importColumn.removeAllViews();
        final boolean named = !summary.name.isEmpty();
        if (named)
        {
            final int side = getResources().getDimensionPixelSize(R.dimen.kq_size_signin_portrait);
            final AirTileView portrait = new AirTileView(this);
            portrait.bind(AirTileView.Kind.ME, summary.name, 0);
            portrait.setLargeInitials(getResources().getDimension(R.dimen.kq_text_display));
            portrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            importColumn.addView(AirScreenKit.centred(portrait, side, side), AirScreenKit.matchWidth());
        }
        final TextView name = AirScreenKit.pageTitle(this, named ? summary.name
                                                                 : getString(R.string.air_import_no_name));
        if (!named)
        {
            name.setTextColor(AirUi.color(this, R.color.kq_ink_3));
        }
        name.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        name.setContentDescription(getString(R.string.air_import_name) + SpokenJoin.of(this).label + name.getText());
        importColumn.addView(name, named ? spaced(R.dimen.kq_space_8) : AirScreenKit.matchWidth());
        importColumn.addView(AirScreenKit.pageBody(this, getString(R.string.air_import_preview_body)),
                             spaced(R.dimen.kq_space_8));
        final String id = summary.toxId.substring(0, ToxSaveSummary.ID_HEX_LENGTH);
        importColumn.addView(AirStepKit.idCard(this, getString(R.string.profile_label_myid), id, null),
                             spaced(R.dimen.kq_space_24));

        final TextView keyNote = AirScreenKit.note(this, getString(R.string.air_import_device_key));
        importColumn.addView(keyNote, spaced(R.dimen.kq_space_12));
    }

    /** The words under the button that picked the file: reading it, or why it was refused. */
    private void sayUnderPicker(final CharSequence text, final boolean refused)
    {
        final TextView note = page == PAGE_IMPORT ? otherFileNote : moveNote;
        AirUi.sayOnLine(note, text, refused);
    }

    private void endPickerNote()
    {
        AirStepKit.showHint(moveNote, null);
        AirStepKit.showHint(otherFileNote, null);
    }

    private void setPickerEnabled(final boolean enabled)
    {
        moveButton.setEnabled(enabled);
        moveButton.setAlpha(enabled ? 1f : 0.5f);
        otherFileButton.setEnabled(enabled);
    }

    private void moveProfileIn()
    {
        final ToxSaveSummary summary = picked;
        if (summary == null || busy)
        {
            return;
        }
        setBusy(getString(R.string.air_import_moving));
        final Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            final File staging = new File(app.getCacheDir(), IMPORT_STAGING);
            try
            {
                // The same steps as the import of SetPasswordActivity: the save goes into place as it is
                // and the profile opens with a key kept on this phone.
                HelperGeneric.io_file_copy(staging, ToxProfileImportHelper.savedataDestination(app));
                DbSecretKeyStorage.saveAutoGeneratedKey(app, MainActivity.getSecureRandomString(LEN_TRIFA_AUTOGEN_PASSWORD));
                PreferenceManager.getDefaultSharedPreferences(app).edit().putBoolean("PW_SET_SCREEN_DONE", true).commit();
                DbSecretKeyStorage.setSessionLoggedIn(app, true);
                DbSecretKeyStorage.rememberProfileName(app, summary.name);
                // A photo picked on the first page was for a new profile, not for the one moved in.
                AirFirstPhoto.forget(app);
                ok = true;
            }
            catch (Exception e)
            {
                Log.i(TAG, "import:move:EE:" + e.getMessage());
            }
            finally
            {
                // The copy the system handed over goes; the original file stays where it was.
                //noinspection ResultOfMethodCallIgnored
                staging.delete();
            }
            final boolean moved = ok;
            main.post(() -> {
                if (destroyed)
                {
                    return;
                }
                if (!moved)
                {
                    setBusy(null);
                    picked = null;
                    bars[PAGE_IMPORT].button.setEnabled(false);
                    bars[PAGE_IMPORT].sayFailure(getString(R.string.air_import_failed_title));
                    return;
                }
                openApp();
            });
        }).start();
    }

    // ---- making the profile ----

    private void mainTapped()
    {
        if (busy)
        {
            return;
        }
        if (page == PAGE_NAME)
        {
            if (cleanName().isEmpty())
            {
                if (nameCheck != null)
                {
                    nameCheck.showError();
                }
                updateWaiting();
                return;
            }
            showPage(PAGE_PASSWORD, true);
        }
        else if (page == PAGE_PASSWORD)
        {
            create();
        }
        else
        {
            moveProfileIn();
        }
    }

    private void create()
    {
        final String name = cleanName();
        if (name.isEmpty())
        {
            showPage(PAGE_NAME, true);
            return;
        }
        if (lockPageReason() != null)
        {
            updateWaiting();
            return;
        }
        hideKeyboard();
        final String password = withPassword ? passwordField.text() : null;
        if (!withPassword)
        {
            // Nothing half-typed stays behind for the system to offer to save.
            forgetPasswords();
        }
        setBusy(getString(R.string.air_first_creating));
        final Context app = getApplicationContext();
        new Thread(() -> {
            String hash = null;
            boolean ok = false;
            try
            {
                if (password != null)
                {
                    hash = DbSecretKeyStorage.deriveManualPasswordHash(app, password);
                }
                else
                {
                    // Not a password anyone types: the key the database is encrypted with on this phone.
                    DbSecretKeyStorage.saveAutoGeneratedKey(app, MainActivity.getSecureRandomString(LEN_TRIFA_AUTOGEN_PASSWORD));
                }
                ok = true;
            }
            catch (Exception e)
            {
                Log.i(TAG, "create:EE:" + e.getMessage());
            }
            final boolean made = ok;
            final String key = hash;
            main.post(() -> finishCreate(made, key, name));
        }).start();
    }

    private void finishCreate(final boolean made, @Nullable final String passwordHash, final String name)
    {
        if (destroyed)
        {
            return;
        }
        if (!made)
        {
            setBusy(null);
            if (!withPassword)
            {
                // The key needs the Keystore; a password needs nothing of the phone.
                withPassword = true;
                updateChoice(true);
            }
            AirUi.sayOnLine(passwordNote, getString(R.string.air_first_create_failed), true);
            passwordHint.away();
            return;
        }
        if (passwordHash != null)
        {
            TRIFAGlobals.PREF__DB_secrect_key__user_hash = passwordHash;
            DbSecretKeyStorage.clearAutoGeneratedKey(this);
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        prefs.edit()
             .putString(CreateProfileActivity.PREF_ONBOARDING_DISPLAY_NAME, name)
             // KHANDAQ (testers' ideas, 0.2.67): the photo picked with the name becomes ours once Tox runs with
             // the new profile (AirFirstPhoto.applySoon).
             .putBoolean(AirFirstPhoto.PREF_PENDING, AirFirstPhoto.has(this))
             .putBoolean(PREF_ID_PENDING, true)
             .putBoolean("PW_SET_SCREEN_DONE", true)
             .commit();
        DbSecretKeyStorage.setSessionLoggedIn(this, true);
        DbSecretKeyStorage.rememberProfileName(this, name);
        openApp();
    }

    private void openApp()
    {
        if (withPassword && page == PAGE_PASSWORD)
        {
            // The name and the new password were typed into this form: a password manager may save them.
            final AutofillManager autofill = getSystemService(AutofillManager.class);
            if (autofill != null)
            {
                autofill.commit();
            }
        }
        // KHANDAQ (task 16, stage 2): a profile made or moved in here starts as in the system, before its main screen.
        ProfileAppearance.startNewProfile();
        startActivity(new Intent(this, MainActivity.class));
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void setBusy(@Nullable final CharSequence words)
    {
        busy = words != null;
        bars[page].setBusy(words);
        modeLink.setEnabled(!busy);
        passwordField.edit.setEnabled(!busy);
        repeatField.edit.setEnabled(!busy);
        nameField.edit.setEnabled(!busy);
        photoButton.setEnabled(!busy);
        setPickerEnabled(!busy);
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null)
        {
            actionBar.setDisplayHomeAsUpEnabled(!busy && page != PAGE_NAME);
        }
    }

    private void forgetPasswords()
    {
        passwordField.clear();
        repeatField.clear();
        final AutofillManager autofill = getSystemService(AutofillManager.class);
        if (autofill != null)
        {
            autofill.cancel();
        }
    }

    // ---- the pages ----

    private void showPage(final int target, final boolean animate)
    {
        final int from = page;
        page = target;
        if (from == PAGE_NAME && target != PAGE_NAME)
        {
            endInvitationWords();
        }
        if (from == PAGE_IMPORT && target != PAGE_IMPORT)
        {
            picked = null;
            //noinspection ResultOfMethodCallIgnored
            new File(getCacheDir(), IMPORT_STAGING).delete();
        }
        final View incoming = pages[target];
        final boolean visibleBefore = pages[from].getVisibility() == View.VISIBLE;
        if (animate && visibleBefore && from != target)
        {
            AirStepKit.turn(pages[from], incoming, target > from, null);
        }
        else
        {
            for (final View p : pages)
            {
                p.setVisibility(p == incoming ? View.VISIBLE : View.GONE);
                p.setTranslationX(0f);
                p.setAlpha(1f);
            }
        }
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null)
        {
            actionBar.setDisplayHomeAsUpEnabled(target != PAGE_NAME);
            // KHANDAQ (redesign v2): the bar names what is being done, as the kit's; the page says the step.
            actionBar.setTitle(target == PAGE_NAME ? R.string.air_first_new_profile
                               : target == PAGE_PASSWORD ? R.string.air_first_password_set
                               : R.string.air_import_preview_title);
        }
        progress.setVisibility(target == PAGE_IMPORT ? View.GONE : View.VISIBLE);
        if (target != PAGE_IMPORT)
        {
            progress.show(target + 1, animate);
        }
        // The window says the step; on the file's page the bar asks the question, as the kit's, and the window names
        // what is done.
        final @StringRes int title = target == PAGE_NAME ? R.string.air_first_name_title
                                     : target == PAGE_PASSWORD ? R.string.air_first_password_title
                                     : R.string.air_import_title;
        setTitle(title);
        if (target == PAGE_PASSWORD)
        {
            // A line that says whose password this is; password managers still get the bare name.
            final String name = cleanName();
            username.setUsername(name, getString(R.string.air_first_password_for_profile, name));
        }
        else
        {
            // Leaving the password page another way: nothing typed there is offered for saving.
            forgetPasswords();
        }
        updateWaiting();
        final ViewGroup scroll = findViewById(R.id.air_screen_scroll);
        scroll.scrollTo(0, 0);
        // Redesign v2 (W1): no page raises the keyboard by itself. The name page opens with its whole form in view,
        // the import, sign-in and invitation links under it (the kit's start); a tap on the field brings the keyboard.
        // The password page's choices are read first.
        hideKeyboard();
    }

    private void updateWaiting()
    {
        final AirStepKit.MainBar bar = bars[page];
        if (busy || bar == null)
        {
            return;
        }
        if (page == PAGE_NAME)
        {
            // A name that breaks a rule is said under its field; Next only waits for it.
            bar.setWaiting(nameField.text().trim().isEmpty() ? getString(R.string.air_first_name_first)
                           : cleanName().isEmpty() ? "" : null);
        }
        else if (page == PAGE_PASSWORD)
        {
            bar.setWaiting(lockPageReason());
        }
        else
        {
            bar.setWaiting(null);
            bar.button.setEnabled(picked != null);
        }
    }

    private LinearLayout pageColumn()
    {
        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        return page;
    }

    private LinearLayout.LayoutParams spaced(final int topDimen)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = getResources().getDimensionPixelSize(topDimen);
        return params;
    }

    private void showKeyboard(final EditText field)
    {
        AirStepKit.showKeyboard(field);
    }

    private void hideKeyboard()
    {
        AirStepKit.hideKeyboard(this, column);
    }

    /** A TextWatcher that only cares that the text changed. */
    private static final class Watcher implements TextWatcher
    {
        private final Runnable changed;

        Watcher(final Runnable changed)
        {
            this.changed = changed;
        }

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
            changed.run();
        }
    }
}

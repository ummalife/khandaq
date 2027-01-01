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

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.preference.PreferenceManager;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.Html;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView.OnEditorActionListener;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.text.PrecomputedTextCompat;
import androidx.core.view.MenuProvider;
import androidx.core.widget.TextViewCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import de.hdodenhof.circleimageview.CircleImageView;

import static android.graphics.Color.BLACK;
import static android.graphics.Color.WHITE;
import static com.zoffcc.applications.trifa.HelperFiletransfer.copy_outgoing_file_to_sdcard_dir;
import static com.zoffcc.applications.trifa.HelperGeneric.copy_real_file_to_vfs_file;
import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.del_own_avatar;
import static com.zoffcc.applications.trifa.HelperGeneric.get_network_connections;
import static com.zoffcc.applications.trifa.HelperGeneric.get_vfs_image_filename_own_avatar;
import static com.zoffcc.applications.trifa.HelperGeneric.is_nightmode_active;
import static com.zoffcc.applications.trifa.HelperGeneric.need_rotate_image_to_exif;
import static com.zoffcc.applications.trifa.HelperGeneric.put_vfs_image_on_imageview_real;
import static com.zoffcc.applications.trifa.HelperGeneric.rotate_image_to_exif;
import static com.zoffcc.applications.trifa.HelperGeneric.scale_bitmap_keep_aspect;
import static com.zoffcc.applications.trifa.HelperGeneric.send_avatar_to_all_friends;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.set_new_random_nospam_value;
import static com.zoffcc.applications.trifa.HelperRelay.get_own_relay_pubkey;
import static com.zoffcc.applications.trifa.HelperRelay.have_own_pushurl;
import static com.zoffcc.applications.trifa.HelperRelay.have_own_relay;
import static com.zoffcc.applications.trifa.HelperRelay.own_push_token_load;
import static com.zoffcc.applications.trifa.HelperRelay.push_token_to_push_url;
import static com.zoffcc.applications.trifa.HelperRelay.remove_own_pushurl_in_db;
import static com.zoffcc.applications.trifa.HelperRelay.remove_own_relay_in_db;
import static com.zoffcc.applications.trifa.MainActivity.clipboard;
import static com.zoffcc.applications.trifa.MainActivity.friend_list_fragment;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_get_all_tcp_relays;
import static com.zoffcc.applications.trifa.MainActivity.tox_get_all_udp_connections;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_capabilities;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_name_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_status_message;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_get_status_message_size;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_set_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_set_status_message;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_OWN_AVATAR_DIR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_OWN_AVATAR_DIR_FILENAME_WITH_EXTENSION;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_OWN_AVATAR_DIR_FILE_EXTENSION;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_name;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_status_message;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CAPABILITY_DECODE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CAPABILITY_DECODE_TO_STRING;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NAME_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_STATUS_MESSAGE_LENGTH;

public class ProfileContentFragment extends Fragment
{
    static final String TAG = "trifa.ProfileContent";
    CircleImageView profile_icon = null;
    FloatingActionButton profile_icon_edit = null;
    FloatingActionButton profile_icon_remove = null;
    TextView mytoxid_textview = null;
    TextView my_toxcapabilities_textview = null;
    EditText mynick_edittext = null;
    EditText mystatus_message_edittext = null;
    Button profile_save_button = null;
    Button copy_toxid_button = null;
    Button remove_own_relay_button = null;
    Button remove_own_pushurl_button = null;
    Button load_network_connections_button = null;
    TextView my_relay_toxid_textview = null;
    TextView my_relay_toxid_text = null;
    TextView my_pushurl_textview = null;
    TextView my_pushurl_text = null;
    TextView mytox_network_connections = null;
    static final int MEDIAPICK_ID_002 = 8003;
    static final int PROFILE_FIELD_EDIT_ID = 8005;
    private boolean editingProfileName = false;
    // KHANDAQ (redesign, E17): the You screen over the legacy views; null while the view does not exist.
    @Nullable
    private AirYouScreen you = null;
    // What the note under Log out was written for (a password of the profile, and the format of a lock that is on, -1
    // for none: AppLockHelper.lockFormat), and whether "Password and PIN" was opened since.
    private boolean youPasswordSet = false;
    private int youLockFormat = -1;
    private boolean youSecurityOpened = false;
    /** KHANDAQ (task 20): the state of our node under the name, read as the Network screen reads it. */
    private final Handler youNetworkHandler = new Handler(android.os.Looper.getMainLooper());
    private final Runnable youNetworkPoll = new Runnable()
    {
        @Override
        public void run()
        {
            if (you != null)
            {
                you.bindNetwork(AirNetworkActivity.stateNow());
            }
            youNetworkHandler.postDelayed(this, AirNetworkActivity.POLL_MS);
        }
    };

    static Handler profile_handler_s = null;
    private boolean stop_me_netconn = false;
    private boolean profileDirty = false;

    private final TextWatcher profileFieldWatcher = new TextWatcher()
    {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after)
        {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count)
        {
            profileDirty = true;
        }

        @Override
        public void afterTextChanged(Editable s)
        {
        }
    };

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState)
    {
        return inflater.inflate(R.layout.fragment_profile_content, container, false);
    }

    @Override
    public void onViewCreated(View view, @Nullable Bundle savedInstanceState)
    {
        super.onViewCreated(view, savedInstanceState);
        bindProfileViews(view);
    }

    private void bindProfileViews(View view)
    {
        profile_icon = view.findViewById(R.id.profile_icon);
        profile_icon_edit = view.findViewById(R.id.profile_icon_edit);
        profile_icon_remove = view.findViewById(R.id.profile_icon_remove);
        mytoxid_textview = view.findViewById(R.id.mytoxid_textview);
        mynick_edittext = view.findViewById(R.id.mynick_edittext);
        mystatus_message_edittext = view.findViewById(R.id.mystatus_message_edittext);
        profile_save_button = view.findViewById(R.id.profile_save_button);
        my_toxcapabilities_textview = view.findViewById(R.id.my_toxcapabilities_textview);

        remove_own_relay_button = view.findViewById(R.id.remove_relay_button);
        my_relay_toxid_textview = view.findViewById(R.id.my_relay_toxid_textview);
        my_relay_toxid_text = view.findViewById(R.id.my_relay_toxid_text);
        remove_own_pushurl_button = view.findViewById(R.id.remove_own_pushurl_button);
        my_pushurl_textview = view.findViewById(R.id.my_pushurl_textview);
        my_pushurl_text = view.findViewById(R.id.my_pushurl_text);
        copy_toxid_button = view.findViewById(R.id.copy_toxid_button);

        mytox_network_connections = view.findViewById(R.id.mytox_network_connections);
        load_network_connections_button = view.findViewById(R.id.load_network_connections_button);

        my_toxcapabilities_textview.setText(
                TOX_CAPABILITY_DECODE_TO_STRING(TOX_CAPABILITY_DECODE(tox_self_get_capabilities())));

        load_network_connections_button.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(View v)
            {
                try
                {
                    final Thread t4 = new Thread()
                    {
                        @Override
                        public void run()
                        {
                            try
                            {
                                final String net_conn_text =
                                        "THIS feature is BETA, and does not show all connections yet!!\n\nCurrently conntected TCP Relays:\n(If you are using a Proxy this will show the connections after the Proxy!)\n\n" +
                                        tox_get_all_tcp_relays() + "\nCurrent UDP connections:\n\n" +
                                        tox_get_all_udp_connections() + "\n\nOLD:\n" + get_network_connections();
                                PrecomputedTextCompat.Params tvcp = TextViewCompat.getTextMetricsParams(
                                        mytox_network_connections);
                                PrecomputedTextCompat pText = PrecomputedTextCompat.create(net_conn_text, tvcp);
                                Runnable myRunnable = new Runnable()
                                {
                                    @Override
                                    public void run()
                                    {
                                        try
                                        {
                                            TextViewCompat.setPrecomputedText(mytox_network_connections, pText);
                                        }
                                        catch (Exception e)
                                        {
                                            e.printStackTrace();
                                        }
                                    }
                                };
                                if (main_handler_s != null)
                                {
                                    main_handler_s.post(myRunnable);
                                }
                            }
                            catch (Exception ignored)
                            {
                            }
                        }
                    };
                    t4.start();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        });

        // KHANDAQ (task 20, F2): the antispam changes only by Reset link, which asks first (askNewAntispam); the old
        // debug button that changed it at a tap is gone.

        my_relay_toxid_text.setVisibility(View.GONE);

        if (have_own_relay())
        {
            my_relay_toxid_text.setVisibility(View.VISIBLE);

            remove_own_relay_button.setOnClickListener(new View.OnClickListener()
            {
                @Override
                public void onClick(View v)
                {
                    try
                    {
                        remove_own_relay_in_db();

                        // load all friends into data list ---
                        Log.i(TAG, "onMenuItemClick:6");
                        try
                        {
                            if (friend_list_fragment != null)
                            {
                                // reload friendlist
                                friend_list_fragment.add_all_friends_clear(0);
                            }
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }

                        my_relay_toxid_textview.setVisibility(View.INVISIBLE);
                        remove_own_relay_button.setVisibility(View.INVISIBLE);

                        try
                        {
                            remove_own_relay_button.setVisibility(View.GONE);
                        }
                        catch (Exception e1)
                        {
                        }

                        try
                        {
                            my_relay_toxid_textview.setVisibility(View.GONE);
                        }
                        catch (Exception e1)
                        {
                        }

                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
            });
            my_relay_toxid_textview.setText(get_own_relay_pubkey());
            my_relay_toxid_textview.setVisibility(View.VISIBLE);
        }
        else
        {
            remove_own_relay_button.setVisibility(View.INVISIBLE);
            try
            {
                remove_own_relay_button.setVisibility(View.GONE);
            }
            catch (Exception e1)
            {
            }

            my_relay_toxid_textview.setText("--");
            my_relay_toxid_textview.setVisibility(View.INVISIBLE);
            try
            {
                my_relay_toxid_textview.setVisibility(View.GONE);
            }
            catch (Exception e1)
            {
            }
        }

        remove_own_pushurl_button.setVisibility(View.GONE);
        my_pushurl_textview.setVisibility(View.GONE);
        my_pushurl_text.setVisibility(View.GONE);

        if (have_own_pushurl())
        {
            own_push_token_load();
            remove_own_pushurl_button.setVisibility(View.VISIBLE);

            remove_own_pushurl_button.setOnClickListener(new View.OnClickListener()
            {
                @Override
                public void onClick(View v)
                {
                    try
                    {
                        remove_own_pushurl_in_db();

                        my_pushurl_textview.setVisibility(View.INVISIBLE);
                        remove_own_pushurl_button.setVisibility(View.INVISIBLE);

                        try
                        {
                            remove_own_pushurl_button.setVisibility(View.GONE);
                        }
                        catch (Exception e1)
                        {
                        }

                        try
                        {
                            my_pushurl_textview.setVisibility(View.GONE);
                        }
                        catch (Exception e1)
                        {
                        }

                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
            });

            final String push_url_temp = push_token_to_push_url(TRIFAGlobals.global_notification_token);
            if (push_url_temp != null)
            {
                my_pushurl_textview.setText(push_url_temp);
                my_pushurl_textview.setVisibility(View.VISIBLE);
                my_pushurl_text.setVisibility(View.VISIBLE);
            }
        }

        copy_toxid_button.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(View v)
            {
                try
                {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", MainActivity.get_my_toxid()));
                    Toast.makeText(v.getContext(), getString(R.string.id_copied_to_clipboard), Toast.LENGTH_SHORT).show();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        });

        final Drawable d1 = new IconicsDrawable(requireContext()).icon(GoogleMaterial.Icon.gmd_face).color(
                getResources().getColor(R.color.colorPrimaryDark)).sizeDp(200);
        profile_icon.setImageDrawable(d1);
        update_avatar_remove_button_visibility();

        mytoxid_textview.setText("");
        mynick_edittext.setText(global_my_name);
        mystatus_message_edittext.setText(global_my_status_message);
        mynick_edittext.addTextChangedListener(profileFieldWatcher);
        mystatus_message_edittext.addTextChangedListener(profileFieldWatcher);
        profileDirty = false;

        // KHANDAQ: Имя/Статус are value rows; tapping opens an edit dialog (Figma).
        final android.widget.TextView nameValue = view.findViewById(R.id.profile_name_value);
        final android.widget.TextView statusValue = view.findViewById(R.id.profile_status_value);
        if (nameValue != null)
        {
            nameValue.setText(global_my_name);
        }
        if (statusValue != null)
        {
            statusValue.setText(global_my_status_message);
        }
        final View rowName = view.findViewById(R.id.row_name);
        if (rowName != null)
        {
            rowName.setOnClickListener(v -> openProfileFieldEditor(true));
        }
        final View rowStatus = view.findViewById(R.id.row_status);
        if (rowStatus != null)
        {
            rowStatus.setOnClickListener(v -> openProfileFieldEditor(false));
        }

        // KHANDAQ: "Детали" (Figma) — PIN / смена пароля / удаление профиля.
        final View detailsRow = view.findViewById(R.id.profile_details_row);
        if (detailsRow != null)
        {
            detailsRow.setOnClickListener(v -> startActivity(
                    new Intent(requireContext(), Spaces.secondLive() ? AirLockSettingsActivity.class
                                                                     : ProfileDetailsActivity.class)));
        }

        // KHANDAQ: "Выйти" (Figma) — confirm, then log out and return to the login screen.
        final View logoutRow = view.findViewById(R.id.profile_logout_row);
        if (logoutRow != null)
        {
            logoutRow.setOnClickListener(v -> new ScreenshotGuard.DialogBuilder(requireContext())
                    .setMessage(R.string.profile_logout_confirm)
                    .setPositiveButton(R.string.profile_logout, (d, w) -> performLogout())
                    .setNegativeButton(R.string.cancel, null)
                    .show());
        }

        profile_save_button.setOnClickListener(v -> saveProfileChanges(true));

        final OnEditorActionListener saveOnDoneListener = (v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE)
            {
                saveProfileChanges(true);
                return true;
            }
            return false;
        };
        mystatus_message_edittext.setOnEditorActionListener(saveOnDoneListener);

        profile_icon_edit.setOnClickListener(v -> launchAvatarPicker());

        profile_icon_remove.setOnClickListener(v -> {
            try
            {
                AlertDialog ad = new ScreenshotGuard.DialogBuilder(v.getContext()).
                        setNegativeButton(R.string.MainActivity_no_button, new DialogInterface.OnClickListener()
                        {
                            public void onClick(DialogInterface dialog, int id)
                            {
                            }
                        }).
                        setPositiveButton(R.string.MainActivity_button_ok, new DialogInterface.OnClickListener()
                        {
                            public void onClick(DialogInterface dialog, int id)
                            {
                                removeOwnAvatar();
                            }
                        }).create();
                ad.setTitle(getString(R.string.ProfileActivity_delete_avatar_dialog_title));
                ad.setMessage(getString(R.string.ProfileActivity_delete_avatar_dialog_text));
                ad.setCancelable(false);
                ad.setCanceledOnTouchOutside(false);
                ad.show();
            }
            catch (Exception ignored)
            {
            }
        });
        profile_handler_s = profile_handler;
        configureConsumerProfileUi(view);
        buildYouScreen(view);
        requireActivity().addMenuProvider(youMenu, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    // select new avatar image
    private void launchAvatarPicker()
    {
        final Intent intent = avatar_picker_intent();
        // KHANDAQ (#avatar-pin): the system photo picker is an external app, so it backgrounds us and
        // the app-lock would prompt for the PIN on return from an intentional in-app action. Suppress
        // the lock for exactly this one foreground return (same flag the chat photo/file pickers use;
        // the gate consumes+clears it whether the user picks or cancels). Only here, NOT before the
        // in-app uCrop/field-edit launches, which never background the app.
        AppLockHelper.suppressNextLock();
        startActivityForResult(intent, MEDIAPICK_ID_002);
    }

    /**
     * KHANDAQ (testers' ideas, 0.2.67): the system picker of our photo, images only; the first launch
     * (AirFirstLaunchActivity) opens the same one.
     */
    static Intent avatar_picker_intent()
    {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT)
        {
            // KHANDAQ: EXTRA_MIME_TYPES REQUIRES a String[] — passing a plain String made
            // getStringArrayExtra() return null, so the system picker ignored the filter and
            // showed ALL files (incl. videos). Picking a video then broke the crop/apply flow
            // (bounce to PIN → back to profile, avatar unchanged). Restrict to images only.
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*"});
        }
        return intent;
    }

    private void removeOwnAvatar()
    {
        try
        {
            del_own_avatar();
        }
        catch (Exception ignored)
        {
        }

        try
        {
            del_g_opts("VFS_OWN_AVATAR_FNAME");
            del_g_opts("VFS_OWN_AVATAR_FILE_EXTENSION");
            // KHANDAQ (16.12.2026): the friends online hear it now, as of a new avatar; the others when they come
            // online (HelperGeneric.send_no_avatar_to_friend).
            send_avatar_to_all_friends();
        }
        catch (Exception ignored)
        {
        }

        try
        {
            final Drawable d1 = new IconicsDrawable(requireContext()).icon(GoogleMaterial.Icon.gmd_face).color(
                    getResources().getColor(R.color.colorPrimaryDark)).sizeDp(200);
            profile_icon.setImageDrawable(d1);
            update_avatar_remove_button_visibility();
            MainActivity.update_main_profile_bar();
        }
        catch (Exception ignored)
        {
        }
    }

    // ---- KHANDAQ (redesign, E17): the You screen (AirYouScreen) and what its controls ask for ----

    /** Whether the profile tab is the one shown: the tab hides its fragment, not this one. */
    private boolean youTabShown()
    {
        final Fragment tab = getParentFragment();
        return isAdded() && !isHidden() && (tab == null || !tab.isHidden());
    }

    /**
     * KHANDAQ (task 20): the tab was shown or hidden. Shown: Details closed, the state of our node followed, More in
     * the toolbar; hidden: none of them.
     */
    void onYouTabShown(final boolean shown)
    {
        youNetworkHandler.removeCallbacks(youNetworkPoll);
        if (shown && you != null)
        {
            you.closeDetails();
        }
        if (shown && isResumed())
        {
            youNetworkPoll.run();
        }
        final Activity activity = getActivity();
        if (activity != null)
        {
            activity.invalidateOptionsMenu();
        }
    }

    /**
     * KHANDAQ (task 20, F3): More in the toolbar over My profile, on this tab only: Edit name, Edit status, Change
     * photo, Show QR code and Log out, each also on the screen. The items answer their own taps: the activity takes
     * every other item of the toolbar. KHANDAQ (S2; docs/DESIGN-spaces.md 3.3): no Log out in the second space, as on
     * the screen.
     */
    private final MenuProvider youMenu = new MenuProvider()
    {
        @Override
        public void onCreateMenu(@NonNull final Menu menu, @NonNull final MenuInflater inflater)
        {
            if (!youTabShown() || you == null)
            {
                return;
            }
            final SubMenu more = menu.addSubMenu(Menu.NONE, R.id.air_you_more, Menu.NONE, R.string.air_you_more);
            more.getItem().setIcon(R.drawable.kq_ic_more);
            more.getItem().setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            item(more, R.id.air_you_more_edit_name, R.string.air_you_edit_name, () -> you.editName());
            item(more, R.id.air_you_more_edit_status, R.string.air_you_edit_status, () -> you.editStatus());
            item(more, R.id.air_you_more_change_photo, R.string.air_you_change_photo,
                 () -> youActions.changePhoto(you.hasPhoto()));
            item(more, R.id.air_you_more_show_qr, R.string.profile_show_qr, () -> {
                final String link = OwnLink.of(myIdNow(), global_my_name);
                if (link != null)
                {
                    youActions.showQr(link, global_my_name);
                }
            });
            if (!Spaces.secondLive())
            {
                item(more, R.id.air_you_more_logout, R.string.air_you_logout, youActions::logOut);
            }
        }

        @Override
        public void onPrepareMenu(@NonNull final Menu menu)
        {
            final MenuItem showQr = menu.findItem(R.id.air_you_more_show_qr);
            if (showQr != null)
            {
                // KHANDAQ (task 20, F9): before the ID there is no code to show.
                showQr.setEnabled(you != null && you.idReady());
            }
        }

        @Override
        public boolean onMenuItemSelected(@NonNull final MenuItem menuItem)
        {
            return false;
        }

        private void item(final SubMenu more, final int id, final int title, final Runnable action)
        {
            more.add(Menu.NONE, id, Menu.NONE, title).setOnMenuItemClickListener(item -> {
                if (you != null)
                {
                    action.run();
                }
                return true;
            });
        }
    };

    private void buildYouScreen(final View root)
    {
        final android.widget.LinearLayout column = root.findViewById(R.id.profile_you_column);
        // Not once the fragment has gone: a delete of a profile set aside asks to make the screen again from its sheet.
        if (column == null || !isAdded())
        {
            return;
        }
        column.removeAllViews();
        youPasswordSet = DbSecretKeyStorage.prefersManualPasswordUnlock(requireContext());
        youLockFormat = AppLockHelper.lockFormat(requireContext());
        you = new AirYouScreen(column, youActions, youPasswordSet, youLockFormat);
        you.bindProfile(global_my_name, global_my_status_message);
        // KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the profiles set aside at the foot, each with Open and
        // Delete, the screen made again after a delete (none in the second space: KeptProfiles.list).
        final View[] kept = KeptProfileRows.rows(requireActivity(), KeptProfiles.list(requireContext()),
                                                 () -> buildYouScreen(root));
        if (kept.length > 0)
        {
            AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(requireContext(), kept));
        }
        refreshYouPhoto();
    }

    /** Our photo is read off the main thread (the encrypted file system), then shown on the tile. */
    private void refreshYouPhoto()
    {
        final AirYouScreen screen = you;
        if (screen == null)
        {
            return;
        }
        final Thread reader = new Thread(() -> {
            final ProfileTabAvatarHelper.OwnPhoto own = ProfileTabAvatarHelper.ownPhoto();
            new Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (you == screen && isAdded())
                {
                    screen.bindPhoto(own, global_my_name);
                }
            });
        }, "you-photo");
        reader.start();
    }

    private final AirYouScreen.Actions youActions = new AirYouScreen.Actions()
    {
        @Override
        public void chooseStatus()
        {
            // KHANDAQ (task 19C, CNT-11): Online, Away or Busy, the one chosen checked, as the desktop's Status menu.
            // Redesign v2 (registry C10, 19.12.2026): no mockup, so the kit's sheet of choice rows, as the timer of
            // auto-delete offers its terms: the title, the rows on their plate with the check on the one held, Cancel.
            final Context context = requireContext();
            final AirSheet sheet = AirSheet.create(context, getString(R.string.air_you_own_status), null);
            if (sheet == null)
            {
                return;
            }
            final int held = OwnStatus.chosen();
            final View[] rows = new View[OwnStatus.ALL.length];
            for (int i = 0; i < rows.length; i++)
            {
                final int status = OwnStatus.ALL[i];
                final AirSettingRow row = new AirSettingRow(sheet.context, getString(OwnStatus.words(status)), false)
                        .asChoice();
                row.setChosen(status == held);
                row.setOnClickListener(v -> sheet.dismissThen(() -> {
                    OwnStatus.choose(PreferenceManager.getDefaultSharedPreferences(context), status);
                    if (you != null)
                    {
                        you.bindOwnStatus(OwnStatus.chosen());
                    }
                }));
                rows[i] = row;
            }
            sheet.add(ruledPlate(sheet.context, rows), R.dimen.kq_space_12);
            sheet.cancel(null);
            sheet.show();
        }

        @Override
        public void shareProfile()
        {
            // KHANDAQ (links, task 11): our link, not the bare ID (docs/LINKS.md §5). KHANDAQ (task 46): with the
            // preview of LinkShare, our name and our tile.
            final String link = myIdNow() == null ? null : OwnLink.now();
            final Activity activity = getActivity();
            if (link == null || activity == null)
            {
                return;
            }
            LinkShare.own(activity, link, TRIFAGlobals.global_my_name, getString(R.string.link_share_profile));
        }

        @Override
        public void copyLink()
        {
            copyToClipboard(myIdNow() == null ? null : OwnLink.now(), R.string.link_copy, R.string.link_copied);
        }

        @Override
        public void copyId()
        {
            copyToClipboard(myIdNow(), R.string.profile_label_myid, R.string.air_you_copied);
        }

        @Override
        public void resetLink()
        {
            // KHANDAQ (links, task 11): Reset link is Change antispam, said for what it does to links (§10).
            askNewAntispam(R.string.link_reset_title, R.string.link_reset_message, R.string.link_reset_action,
                           R.string.link_reset_done);
        }

        @Override
        public void changePhoto(final boolean hasPhoto)
        {
            if (!hasPhoto)
            {
                launchAvatarPicker();
                return;
            }
            // KHANDAQ (redesign v2, registry C10, 19.12.2026): no mockup, so the kit's sheet of rows, as Create offers
            // its ways: Choose a photo with the picture's glyph, Remove the photo with the bin in the danger colour.
            final AirSheet sheet = AirSheet.create(requireContext(), getString(R.string.air_you_photo), null);
            if (sheet == null)
            {
                return;
            }
            final AirSettingRow choose = new AirSettingRow(sheet.context, getString(R.string.air_you_photo_choose),
                                                           true).icon(R.drawable.kq_ic_image);
            choose.setOnClickListener(v -> sheet.dismissThen(() -> {
                if (isAdded())
                {
                    launchAvatarPicker();
                }
            }));
            final AirSettingRow remove = new AirSettingRow(sheet.context, getString(R.string.air_you_photo_remove),
                                                           false).icon(R.drawable.kq_ic_trash).danger();
            remove.setOnClickListener(v -> sheet.dismissThen(() -> {
                if (isAdded())
                {
                    removeOwnAvatar();
                }
            }));
            sheet.add(ruledPlate(sheet.context, choose, remove), R.dimen.kq_space_12);
            sheet.cancel(null);
            sheet.show();
        }

        @Override
        public void commitName(final String text)
        {
            // KHANDAQ (docs/NAMES.md §3.3): kept as validate_own_name normalizes it.
            final NameRules.Verdict verdict = NameRules.validateOwnName(text, NameRules.Kind.DISPLAY);
            final String name = verdict.valid ? verdict.normalized : text.trim();
            final String current = global_my_name == null ? "" : global_my_name;
            // A name cannot be emptied: the field takes the name back, as on iOS.
            if (name.isEmpty() || name.equals(current) || !canSaveProfile())
            {
                showSavedProfile();
                return;
            }
            if (!verdict.valid)
            {
                // Not kept: the field keeps what was typed and its error says why.
                if (you != null)
                {
                    you.showNameError();
                }
                return;
            }
            mynick_edittext.setText(name);
            mystatus_message_edittext.setText(global_my_status_message);
            saveProfileChanges(false);
            showSavedProfile();
            announce(R.string.air_you_saved);
        }

        @Override
        public void commitStatus(final String text)
        {
            final String status = text.trim();
            final String current = global_my_status_message == null ? "" : global_my_status_message;
            if (status.equals(current) || !canSaveProfile())
            {
                showSavedProfile();
                return;
            }
            mynick_edittext.setText(global_my_name);
            mystatus_message_edittext.setText(status);
            saveProfileChanges(false);
            showSavedProfile();
            announce(R.string.air_you_saved);
        }

        @Override
        public void openNetwork()
        {
            AirNetworkActivity.open(requireContext());
        }

        @Override
        public void showQr(final String link, @Nullable final String name)
        {
            // KHANDAQ (task 20, D2): the code full screen, the screen at full brightness while it is shown.
            // Redesign v2: the kit's page of the code, with the whole ID, Copy ID, Copy link and Share profile.
            final Activity activity = getActivity();
            final String id = myIdNow();
            if (activity != null && id != null)
            {
                AirQrFullScreen.showOwn(activity, link, name, id);
            }
        }

        @Override
        public void openSecurity()
        {
            youSecurityOpened = true;
            // KHANDAQ (task 18, A9): the second space has no profile password; its PIN is in Settings > Privacy > Lock.
            startActivity(new Intent(requireContext(), Spaces.secondLive() ? AirLockSettingsActivity.class
                                                                           : ProfileDetailsActivity.class));
        }

        @Override
        public void logOut()
        {
            if (Spaces.secondLive())
            {
                // KHANDAQ (task 18, A9; 3.3): leaving the second space is its lock; the main space opens with its PIN.
                SpaceKeeper.close(requireActivity(), true);
                return;
            }
            final boolean passwordSet = DbSecretKeyStorage.prefersManualPasswordUnlock(requireContext());
            final int lockFormat = AppLockHelper.lockFormat(requireContext());
            // E21: asked from below with what logging out means for this profile; redesign v2: the kit's question card.
            AirQuestion.confirm(requireContext(), AirScreenKit.heroDisc(requireContext(), R.drawable.kq_ic_log_out),
                                getString(R.string.air_you_logout_title),
                                getString(AirYouScreen.logoutMeaning(passwordSet, lockFormat)),
                                getString(R.string.air_you_logout), 0, false, () -> performLogout());
        }

        @Override
        public void deleteProfile()
        {
            if (Spaces.secondLive())
            {
                // KHANDAQ (task 18, A9; 13.3): the second space is deleted as a space, its PIN once more.
                AirQuestion.ask(requireContext(), getString(R.string.air_space_delete_question),
                                getString(R.string.air_space_delete_warning), getString(R.string.air_space_delete_verb),
                                true, () -> {
                            final Intent delete = new Intent(requireContext(), PinActivity.class);
                            delete.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_DELETE);
                            startActivity(delete);
                        });
                return;
            }
            // KHANDAQ (docs/NAMES.md §7): the own name through the display path, cleaned.
            final String own = NameRules.sanitizeIncomingName(global_my_name);
            final String name = own.isEmpty() ? getString(R.string.air_you) : own;
            // E21: asked from below, the verb on the button in the danger colour; redesign v2: the kit's question card
            // under our photo, the verb with its bin.
            final AirYouScreen screen = you;
            final View hero = screen != null ? screen.photoHero(name)
                                             : AirScreenKit.heroDisc(requireContext(), R.drawable.kq_ic_trash);
            AirQuestion.confirm(requireContext(), hero, getString(R.string.air_you_delete_title),
                                getString(R.string.air_you_delete_message_format, NameRules.isolate(name)),
                                getString(R.string.air_you_delete_action), R.drawable.kq_ic_trash, true, () -> {
                        final Activity activity = getActivity();
                        if (activity != null)
                        {
                            ProfileDetailsActivity.wipeProfile(activity);
                        }
                    });
        }
    };

    /**
     * The rows of a sheet on their plate with a hairline in the line colour between each two, as the kit's rows (and
     * AutoDeleteWords' terms) have.
     */
    private static View ruledPlate(final Context context, final View... rows)
    {
        final LinearLayout plate = AirScreenKit.plateOf(context, rows);
        final GradientDrawable line = new GradientDrawable();
        line.setColor(AirUi.color(context, R.color.kq_line));
        line.setSize(0, context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_hairline));
        plate.setDividerDrawable(line);
        plate.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        return plate;
    }

    /**
     * A new random antispam after the question. KHANDAQ (task 20, F2): Reset link is the one change of the antispam,
     * and its question names the links, the QR codes and the old ID.
     */
    private void askNewAntispam(final int title, final int message, final int verb, final int done)
    {
        // E21: asked from below, the verb on the button in the danger colour; redesign v2: the kit's question card
        // under the refresh of the link's tile.
        AirQuestion.confirm(requireContext(), AirScreenKit.heroDisc(requireContext(), R.drawable.kq_ic_refresh),
                            getString(title), getString(message), getString(verb), 0, true, () -> {
            if (!is_tox_started || TrifaToxService.manually_logged_out)
            {
                return;
            }
            try
            {
                set_new_random_nospam_value();
            }
            catch (Exception e)
            {
                Log.i(TAG, "antispam:EE:" + e.getMessage());
                return;
            }
            update_toxid_display();
            final View root = getView();
            if (root != null)
            {
                AirToast.show(root, getString(done));
            }
        });
    }

    /** Copies the text with its label, and says so (from Android 13 the system shows its own confirmation). */
    private void copyToClipboard(@Nullable final String text, final int label, final int copied)
    {
        if (text == null || clipboard == null)
        {
            return;
        }
        try
        {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(label), text));
        }
        catch (Exception e)
        {
            Log.i(TAG, "copy:EE:" + e.getMessage());
            return;
        }
        final View root = getView();
        if (root == null)
        {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            AirToast.show(root, getString(copied));
        }
        else
        {
            root.announceForAccessibility(getString(copied));
        }
    }

    /** Tox takes a new name or status only while it runs, and not once a logout has begun. */
    private static boolean canSaveProfile()
    {
        return is_tox_started && !TrifaToxService.manually_logged_out;
    }

    /** The fields show what Tox has: the saved text, or the old one when nothing was saved. */
    private void showSavedProfile()
    {
        if (you != null)
        {
            you.bindProfile(global_my_name, global_my_status_message);
        }
    }

    /**
     * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): "Saved" through the lock's gate (ToastGate.say): a name or a
     * status kept as the field lets go of it can be kept as a lock comes over the screen; it is said once the lock
     * goes, if the screen is on the screen then.
     */
    private void announce(final int words)
    {
        final View root = getView();
        if (root != null)
        {
            ToastGate.say(root, getString(words));
        }
    }

    /** Our Tox ID, or null while Tox is not up (before the start, or during a logout). */
    @Nullable
    static String myIdNow()
    {
        if (!is_tox_started || TrifaToxService.manually_logged_out)
        {
            return null;
        }
        return MainActivity.get_my_toxid();
    }

    @Override
    public void onDestroyView()
    {
        // KHANDAQ (audit #34): the static profile_handler_s holds this non-static Handler (-> Fragment ->
        // Activity/Context), leaking them across logout/re-login and config-change recreation. Drop pending
        // delayed messages and clear the static on teardown.
        try
        {
            if (profile_handler != null) { profile_handler.removeCallbacksAndMessages(null); }
            if (profile_handler_s == profile_handler) { profile_handler_s = null; }
        }
        catch (Throwable ignored)
        {
        }
        youNetworkHandler.removeCallbacks(youNetworkPoll);
        you = null;
        super.onDestroyView();
    }

    private void configureConsumerProfileUi(final View root)
    {
        // Consumer profile: avatar, nick, status, save, QR, Copy ID only.
        // Relay/NOSPAM/capabilities/raw Tox ID/network dump — dev-only via INSANE_TRACE_LOGGING.
        final View advancedSection = root.findViewById(R.id.profile_advanced_section);
        if (advancedSection != null)
        {
            final boolean showAdvanced = BuildConfig.DEBUG && MainActivity.INSANE_TRACE_LOGGING;
            advancedSection.setVisibility(showAdvanced ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onResume()
    {
        super.onResume();
        // What logging out means follows a lock turned on, off or changed, on every return, as it changes in Settings >
        // Privacy > Lock too, and a first password set in "Password and PIN" after it, as before (reading the password
        // can take the key store): the screen is made again for either (AirYouScreen.logoutMeaning).
        final View root = getView();
        if (you != null && root != null
            && (AppLockHelper.lockFormat(requireContext()) != youLockFormat
                || (youSecurityOpened
                    && DbSecretKeyStorage.prefersManualPasswordUnlock(requireContext()) != youPasswordSet)))
        {
            buildYouScreen(root);
        }
        youSecurityOpened = false;
        reloadProfileFromTox();
        if (youTabShown())
        {
            onYouTabShown(true);
        }

        mytox_network_connections.setText("");

        final Thread t1 = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    Thread.sleep(50);
                    android.os.Message msg2 = new android.os.Message();
                    Bundle b2 = new Bundle();
                    msg2.what = 3;
                    msg2.setData(b2);
                    profile_handler_s.sendMessage(msg2);
                }
                catch (Exception ignored)
                {
                }
            }
        };
        t1.start();

        final Thread t2 = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    Thread.sleep(50);
                    android.os.Message msg2 = new android.os.Message();
                    Bundle b2 = new Bundle();
                    msg2.what = 1;
                    msg2.setData(b2);
                    profile_handler_s.sendMessage(msg2);
                }
                catch (Exception ignored)
                {
                }
            }
        };
        t2.start();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PROFILE_FIELD_EDIT_ID && resultCode == Activity.RESULT_OK && data != null)
        {
            final String value = data.getStringExtra(ProfileFieldEditActivity.RESULT_VALUE);
            if (value != null)
            {
                if (editingProfileName)
                {
                    mynick_edittext.setText(value);
                }
                else
                {
                    mystatus_message_edittext.setText(value);
                }
                saveProfileChanges(true);
                refreshProfileValueRows();
            }
            return;
        }
        if (requestCode == MEDIAPICK_ID_002 && resultCode == Activity.RESULT_OK)
        {
            if ((data == null) || (data.getData() == null))
            {
                Log.i(TAG, "profile_avatar:FAIL:step=1");
sayPhotoFailure(R.string.profile_avatar_error_generic);
                return;
            }
            if (!picked_avatar_is_image(requireContext(), data.getData()))
            {
                sayPhotoFailure(R.string.profile_avatar_error_unsupported);
                return;
            }
            // KHANDAQ (#8): let the user crop/zoom (square) before we save the avatar.
            launch_avatar_crop(data.getData());
        }
        else if (requestCode == com.yalantis.ucrop.UCrop.REQUEST_CROP && resultCode == Activity.RESULT_OK)
        {
            final Uri cropped = (data == null) ? null : com.yalantis.ucrop.UCrop.getOutput(data);
            if (cropped == null)
            {
                Log.i(TAG, "profile_avatar:FAIL:step=2");
sayPhotoFailure(R.string.profile_avatar_error_generic);
                return;
            }
            apply_avatar_from_uri(cropped);
        }
    }

    /**
     * KHANDAQ: belt-and-suspenders, a non-image pick is refused (e.g. a video from a picker that ignored the
     * image/* filter). A video URI can't be cropped, which previously bounced the user through the PIN
     * screen back to the profile with the avatar unchanged. False only when the system names another type;
     * the first launch (AirFirstLaunchActivity) asks the same (testers' ideas, 0.2.67).
     */
    static boolean picked_avatar_is_image(final Context context, final Uri picked)
    {
        try
        {
            final String picked_mime = context.getContentResolver().getType(picked);
            if ((picked_mime != null) && !picked_mime.startsWith("image/"))
            {
                Log.i(TAG, "profile_avatar:FAIL:step=1b:not an image mime=" + picked_mime.replaceAll("\\R", "_"));
                return false;
            }
        }
        catch (Exception ignored)
        {
        }
        return true;
    }

    /**
     * KHANDAQ (#8): the uCrop square (1:1) editor for a picked image, writing to {@code dest}; the first
     * launch (AirFirstLaunchActivity) crops with the same one (testers' ideas, 0.2.67).
     */
    static Intent avatar_crop_intent(final Context context, final Uri source, final Uri dest)
    {
        final com.yalantis.ucrop.UCrop.Options crop_options = new com.yalantis.ucrop.UCrop.Options();
        crop_options.setToolbarColor(context.getResources().getColor(R.color.colorPrimaryDark));
        crop_options.setStatusBarColor(context.getResources().getColor(R.color.colorPrimaryDark));
        crop_options.setActiveControlsWidgetColor(AirUi.cropActiveControls(context));
        // The title, X and check of its bar in the ink of media screens: uCrop draws them black without it, which
        // could hardly be read on the dark green above (CropBarInkTest).
        crop_options.setToolbarWidgetColor(AirUi.color(context, R.color.kq_fixed_white));
        // KHANDAQ: route through AvatarCropActivity (uCrop subclass), which keeps the toolbar clear of
        // the status bar on edge-to-edge devices and adds a big confirm button at the bottom.
        final android.content.Intent crop_intent = com.yalantis.ucrop.UCrop.of(source, dest)
                .withAspectRatio(1f, 1f)
                .withMaxResultSize(1024, 1024)
                .withOptions(crop_options)
                .getIntent(context);
        crop_intent.setClass(context, AvatarCropActivity.class);
        return crop_intent;
    }

    /**
     * KHANDAQ (redesign, E21): a photo that could not be set is said under the photo on the You screen,
     * not in a toast; the step that failed stays in the log. The legacy profile view keeps a toast.
     */
    private void sayPhotoFailure(@StringRes final int text)
    {
        if (you != null)
        {
            you.sayPhotoFailure(getString(text));
            return;
        }
        Toast.makeText(requireContext(), getString(text), Toast.LENGTH_SHORT).show();
    }

    // KHANDAQ (#8): launch the uCrop square (1:1) editor for the picked image; result comes back
    // to onActivityResult as UCrop.REQUEST_CROP.
    private void launch_avatar_crop(final Uri source)
    {
        try
        {
            final Uri dest = Uri.fromFile(new java.io.File(requireContext().getCacheDir(),
                    "avatar_crop_" + System.currentTimeMillis() + ".jpg"));
            startActivityForResult(avatar_crop_intent(requireContext(), source, dest),
                                   com.yalantis.ucrop.UCrop.REQUEST_CROP);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "profile_avatar:FAIL:step=3");
sayPhotoFailure(R.string.profile_avatar_error_generic);
        }
    }

    // KHANDAQ (#8): existing avatar save pipeline, now fed the cropped square image uri.
    private void apply_avatar_from_uri(final Uri uri)
    {
        // KHANDAQ (testers' ideas, 0.2.67): the saving is save_own_avatar, shared with the photo chosen on the first
        // launch (AirFirstPhoto); what this screen shows of it follows here.
        final int failure = save_own_avatar(requireContext(), uri);
        if (failure != 0)
        {
            sayPhotoFailure(failure);
            return;
        }
        try
        {
            final String vfs_avatar_path =
                    VFS_PREFIX + VFS_OWN_AVATAR_DIR + "/" + VFS_OWN_AVATAR_DIR_FILENAME_WITH_EXTENSION;
            final Drawable d2 = new IconicsDrawable(requireContext()).icon(GoogleMaterial.Icon.gmd_face).color(
                    getResources().getColor(R.color.colorPrimaryDark)).sizeDp(200);
            put_vfs_image_on_imageview_real(requireContext(), profile_icon, d2, vfs_avatar_path, true, false,
                                            null);

            send_avatar_to_all_friends();
            update_avatar_remove_button_visibility();
            MainActivity.update_main_profile_bar();
            if (you != null)
            {
                you.endPhotoNote();
            }
            Toast.makeText(requireContext(), getString(R.string.profile_avatar_saved_toast), Toast.LENGTH_SHORT).show();
        }
        catch (Throwable e)
        {
            e.printStackTrace();
            Log.i(TAG, "profile_avatar:FAIL:step=9");
            sayPhotoFailure(R.string.profile_avatar_error_generic);
        }
    }

    /**
     * KHANDAQ (testers' ideas, 0.2.67): the save pipeline of apply_avatar_from_uri without the screen: the image at
     * {@code uri} becomes our photo in the file store. 0 when it did, else the words of why not. Needs the profile
     * open (its database and file store); runs on any thread.
     */
    @StringRes
    static int save_own_avatar(final Context context, final Uri uri)
    {
        {
            try
            {
                final String fileName_ = resolve_picked_image_display_name(context, uri);

                long file_size = -1;
                try
                {
                    if ("file".equals(uri.getScheme()))
                    {
                        // uCrop returns a file:// uri in our cacheDir; DocumentFile can't query it
                        // (returns 0) — read the size from the filesystem directly.
                        file_size = new java.io.File(uri.getPath()).length();
                    }
                    else
                    {
                        DocumentFile documentFile = DocumentFile.fromSingleUri(context.getApplicationContext(), uri);
                        if (documentFile != null)
                        {
                            file_size = documentFile.length();
                        }
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                if (file_size > 10 * 1024 * 1024)
                {
                    return R.string.profile_avatar_error_too_large;
                }

                // DocumentFile.length() returns -1 or 0 when it can't query the uri (e.g. file://
                // from uCrop); treat those as "unknown" and validate size after copy instead.
                if ((file_size > 0) && (file_size < 100))
                {
                    Log.i(TAG, "profile_avatar:FAIL:step=4");
                    return R.string.profile_avatar_error_generic;
                }

                MessageListActivity.outgoing_file_wrapped ofw = copy_outgoing_file_to_sdcard_dir(uri.toString(),
                                                                                                 fileName_,
                                                                                                 file_size > 0 ? file_size : 0);
                if (ofw == null)
                {
                    Log.i(TAG, "profile_avatar:FAIL:step=5");
                    return R.string.profile_avatar_error_generic;
                }

                if (ofw.file_size_wrapped < 100)
                {
                    Log.i(TAG, "profile_avatar:FAIL:step=6");
                    return R.string.profile_avatar_error_generic;
                }

                if (ofw.file_size_wrapped > 10 * 1024 * 1024)
                {
                    return R.string.profile_avatar_error_too_large;
                }

                final String local_image_path = ofw.filepath_wrapped + "/" + ofw.filename_wrapped;
                Bitmap b = decode_downsampled_bitmap(local_image_path, 1600);
                if (b == null)
                {
                    try
                    {
                        // KHANDAQ (QA live, F4): the folder of its own the copy lies in goes with it.
                        HelperFiletransfer.delete_outgoing_copy(local_image_path);
                    }
                    catch (Exception ignored)
                    {
                    }
                    return R.string.profile_avatar_error_unsupported;
                }

                Bitmap out;
                if (need_rotate_image_to_exif(b, local_image_path))
                {
                    out = scale_bitmap_keep_aspect(rotate_image_to_exif(b, local_image_path), 640, 640);
                }
                else
                {
                    out = scale_bitmap_keep_aspect(b, 640, 640);
                }

                java.io.File file = new java.io.File(ofw.filepath_wrapped, ofw.filename_wrapped);
                Log.i(TAG, "profile_avatar:1:w x h=" + out.getWidth() + " " + out.getHeight());
                try
                {
                    java.io.FileOutputStream fOut = new java.io.FileOutputStream(file);
                    out.compress(Bitmap.CompressFormat.JPEG, 80, fOut);
                    fOut.flush();
                    fOut.close();
                    b.recycle();
                    out.recycle();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    Log.i(TAG, "profile_avatar:FAIL:step=7");
                    return R.string.profile_avatar_error_generic;
                }

                Log.i(TAG, "select_avatar:p=" + ofw.filepath_wrapped + " f=" + ofw.filename_wrapped);
                copy_real_file_to_vfs_file(ofw.filepath_wrapped, ofw.filename_wrapped, VFS_PREFIX + VFS_OWN_AVATAR_DIR,
                                           VFS_OWN_AVATAR_DIR_FILENAME_WITH_EXTENSION);

                try
                {
                    // KHANDAQ (QA live, F4): the folder of its own the copy lies in goes with it.
                    HelperFiletransfer.delete_outgoing_copy(file.getAbsolutePath());
                }
                catch (Exception ignored)
                {
                }

                final String vfs_avatar_path =
                        VFS_PREFIX + VFS_OWN_AVATAR_DIR + "/" + VFS_OWN_AVATAR_DIR_FILENAME_WITH_EXTENSION;
                info.guardianproject.iocipher.File vfs_avatar = new info.guardianproject.iocipher.File(vfs_avatar_path);
                if ((!vfs_avatar.exists()) || (vfs_avatar.length() < 100))
                {
                    Log.i(TAG, "profile_avatar:FAIL:step=8");
                    return R.string.profile_avatar_error_generic;
                }

                set_g_opts("VFS_OWN_AVATAR_FNAME", vfs_avatar_path);
                set_g_opts("VFS_OWN_AVATAR_FILE_EXTENSION", VFS_OWN_AVATAR_DIR_FILE_EXTENSION);
                return 0;
            }
            // KHANDAQ (#159): Throwable, not Exception — a full-resolution avatar can OOM inside the
            // decode/scale/compress steps, and OutOfMemoryError is an Error. Catching only Exception
            // let it crash the app ("avatar save fails"); now it surfaces the diagnosable (9) toast.
            catch (Throwable e)
            {
                e.printStackTrace();
                Log.i(TAG, "profile_avatar:FAIL:step=9");
                return R.string.profile_avatar_error_generic;
            }
        }
    }

    // KHANDAQ (#159): BitmapFactory.decodeFile allocates the whole full-res bitmap at once and throws
    // OutOfMemoryError (an Error) on large photos / low-RAM devices — a likely cause of avatar-save
    // failures. Read the bounds first, downsample to a sane cap, and treat any decode failure (incl.
    // OOM) as a soft null rather than a crash. The result is later scaled to 640px anyway.
    static Bitmap decode_downsampled_bitmap(final String path, final int maxDim)
    {
        try
        {
            final BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);

            int sample = 1;
            final int w = bounds.outWidth;
            final int h = bounds.outHeight;
            if (w <= 0 || h <= 0)
            {
                // bounds decode failed — fall back to a straight (guarded) decode
                return BitmapFactory.decodeFile(path);
            }
            while ((w / sample) > maxDim || (h / sample) > maxDim)
            {
                sample *= 2;
            }

            final BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        }
        catch (Throwable t)
        {
            // OutOfMemoryError or a corrupt file — retry once at a heavy downsample before giving up.
            try
            {
                final BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = 8;
                return BitmapFactory.decodeFile(path, opts);
            }
            catch (Throwable t2)
            {
                return null;
            }
        }
    }

    private static String resolve_picked_image_display_name(final Context context, final Uri uri)
    {
        String fileName1 = null;

        try
        {
            DocumentFile documentFile = DocumentFile.fromSingleUri(context.getApplicationContext(), uri);
            if (documentFile != null)
            {
                fileName1 = documentFile.getName();
            }

            ContentResolver cr = context.getApplicationContext().getContentResolver();
            Cursor metaCursor = cr.query(uri, null, null, null, null);
            if (metaCursor != null)
            {
                try
                {
                    if (metaCursor.moveToFirst())
                    {
                        int j;
                        for (j = 0; j < metaCursor.getColumnNames().length; j++)
                        {
                            if (metaCursor.getColumnName(j).equals(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
                            {
                                if (metaCursor.getString(j) != null)
                                {
                                    if (metaCursor.getString(j).length() > 0)
                                    {
                                        fileName1 = metaCursor.getString(j);
                                    }
                                }
                            }
                        }
                    }
                }
                finally
                {
                    metaCursor.close();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        if ((fileName1 == null) || (fileName1.length() < 1))
        {
            return "avatar_pick.jpg";
        }

        return fileName1;
    }

    private void update_avatar_remove_button_visibility()
    {
        // KHANDAQ (logout crash fix): a delayed avatar Handler can fire AFTER logout has begun tearing
        // down the IOCipher VFS / this fragment. Bail if the fragment is detached.
        if (profile_icon_remove == null || !isAdded())
        {
            return;
        }
        // Every change of our photo passes here: the You tile follows it.
        refreshYouPhoto();

        try
        {
            String fname = get_vfs_image_filename_own_avatar();
            boolean has_avatar = false;

            if (fname != null)
            {
                info.guardianproject.iocipher.File f1 = new info.guardianproject.iocipher.File(fname);
                has_avatar = f1.exists() && (f1.length() > 0);
            }

            profile_icon_remove.setVisibility(has_avatar ? View.VISIBLE : View.GONE);
        }
        // catch Throwable, not Exception: reading a CLOSED IOCipher/SQLCipher VFS during logout throws
        // a native Error, which catch(Exception) let through → uncaught crash → CrashActivity → the app
        // relaunched into the same profile (the reported "logout/import doesn't work").
        catch (Throwable ignored)
        {
            try { profile_icon_remove.setVisibility(View.GONE); } catch (Throwable ignored2) { }
        }
    }

    static void update_toxid_display_s()
    {
        try
        {
            android.os.Message msg2 = new android.os.Message();
            Bundle b2 = new Bundle();
            msg2.what = 1;
            msg2.setData(b2);
            profile_handler_s.sendMessage(msg2);
        }
        catch (Exception e)
        {
            // e.printStackTrace();
        }
    }

    void update_toxid_display()
    {
        try
        {
            // HINT: https://toktok.ltd/spec.html#messenger -> "Tox ID:"
            // 32 	long term public key
            // 4 	nospam
            // 2 	checksum
            final String my_tox_id_temp = MainActivity.get_my_toxid();
            if (you != null)
            {
                // The You screen shows no QR and no parts until the ID exists, and draws its own code.
                you.bindId(my_tox_id_temp);
            }

            if (my_tox_id_temp == null)
            {
                // KHANDAQ (#245): until Tox is up there is no ID to show. This used to fall back to a
                // hardcoded third-party demo bot's ToxID (TRIfA legacy) and present it as MyID, QR code
                // included — so anyone who copied it handed out the BOT's address instead of their own
                // and could never be added. Show a placeholder and no QR until the real ID exists.
                if (mytoxid_textview != null)
                {
                    mytoxid_textview.setText(R.string.myid_not_ready);
                }
                return;
            }

            // KHANDAQ (task 20): the hidden legacy block no longer gets a QR code of its own on every change of
            // the ID; the You screen draws the only one.
            // KHANDAQ (Figma): MyID = uniform muted monospace (textColor @color/onboarding_desc),
            // no per-segment pkey/nospam/checksum coloring.
            if (mytoxid_textview != null)
            {
                mytoxid_textview.setText(my_tox_id_temp);
            }
        }
        catch (Exception e3)
        {
            e3.printStackTrace();
        }

    }

    void reloadProfileFromTox()
    {
        // KHANDAQ (logout crash fix): is_tox_started is not cleared atomically with tox_kill, so a
        // Fragment onResume firing mid-logout could pass this guard and call tox_self_get_*() on a
        // half-freed tox → native SIGSEGV in tox_lock. manually_logged_out is set at the very start of
        // logout (before the kill), so it closes that window.
        if (!is_tox_started || TrifaToxService.manually_logged_out)
        {
            return;
        }

        try
        {
            if (tox_self_get_name_size() > 0)
            {
                String name = tox_self_get_name();
                if (name != null)
                {
                    global_my_name = name;
                    mynick_edittext.setText(global_my_name);
                }
            }

            if (tox_self_get_status_message_size() > 0)
            {
                String status = tox_self_get_status_message();
                if (status != null)
                {
                    global_my_status_message = status;
                    mystatus_message_edittext.setText(global_my_status_message);
                }
            }
            else
            {
                global_my_status_message = "";
                mystatus_message_edittext.setText("");
            }

            profileDirty = false;
            refreshProfileValueRows();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // KHANDAQ: log out — stop tox, WAIT until it is fully down, then re-arm the re-login tox bring-up
    // and go to the password screen. The wait is the crux: tox teardown (stop_tox_fg → tox_kill) is
    // async, so navigating immediately let the fresh MainActivity re-init tox while the old one was
    // still being killed → native crash; and without giving the start back (ToxStart.stopped) the re-login stayed
    // stuck "connecting". Waiting for is_tox_started==false makes the re-login a clean start.
    private void performLogout()
    {
        final android.app.Activity act = getActivity();
        MainActivity.manually_log_out();
        // KHANDAQ (Password and PIN, 26.12.2026): the lock counts this process as ended, as every other way out ends
        // it: the profile opened again from the sign-in page asks for the PIN, unless its password is typed there.
        AppLockHelper.loggedOut();

        // KHANDAQ (session persistence): logout must STICK across an app close. The foreground
        // service keeps the process (and the mounted VFS) alive, so without a persisted flag the
        // next launch skipped the password screen entirely (tester video). Also drop the in-memory
        // key candidate so resolveDbSecretKey can't silently re-enter.
        DbSecretKeyStorage.setSessionLoggedIn(act, false);
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";

        final Thread t = new Thread()
        {
            @Override
            public void run()
            {
                // wait for the tox iterate thread (incl. tox_kill) to fully finish; ~10s hard cap
                int guard = 0;
                while (is_tox_started && guard < 200)
                {
                    try
                    {
                        Thread.sleep(50);
                    }
                    catch (Exception ignored)
                    {
                    }
                    guard++;
                }

                // tox is down now → let MainActivity.onCreate re-create + re-bootstrap tox on re-login
                ToxStart.stopped();

                if (act != null)
                {
                    // KHANDAQ (logout target, redesign stage 4): the sign-in page in both cases. With a
                    // password it asks for it; without one it shows the profile's name and Log in, and
                    // waits for that tap (the session flag is off), so logging out sticks.
                    final Class<?> target = CheckPasswordActivity.class;
                    act.runOnUiThread(() ->
                    {
                        try
                        {
                            final Intent intent = new Intent(act, target);
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                            act.startActivity(intent);
                        }
                        catch (Exception ignored)
                        {
                        }
                        act.finish();
                    });
                }
            }
        };
        t.start();
    }

    // KHANDAQ: edit Имя/Статус on a full-screen editor (Figma); result is applied via saveProfileChanges().
    private void openProfileFieldEditor(final boolean isName)
    {
        editingProfileName = isName;
        final Intent i = new Intent(requireContext(), ProfileFieldEditActivity.class);
        i.putExtra(ProfileFieldEditActivity.EXTRA_IS_NAME, isName);
        i.putExtra(ProfileFieldEditActivity.EXTRA_VALUE, isName ? global_my_name : global_my_status_message);
        startActivityForResult(i, PROFILE_FIELD_EDIT_ID);
    }

    private void refreshProfileValueRows()
    {
        showSavedProfile();
        final View root = getView();
        if (root == null)
        {
            return;
        }
        final android.widget.TextView nameValue = root.findViewById(R.id.profile_name_value);
        final android.widget.TextView statusValue = root.findViewById(R.id.profile_status_value);
        if (nameValue != null)
        {
            nameValue.setText(global_my_name);
        }
        if (statusValue != null)
        {
            statusValue.setText(global_my_status_message);
        }
    }

    // KHANDAQ (audit #23): truncate to a UTF-8 BYTE budget at a char boundary (never mid-surrogate).
    static String truncateUtf8(String s, int maxBytes)
    {
        if (s == null) { return ""; }
        try
        {
            if (s.getBytes("UTF-8").length <= maxBytes) { return s; }
            int end = s.length();
            while (end > 0 && s.substring(0, end).getBytes("UTF-8").length > maxBytes) { end--; }
            if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) { end--; }
            return s.substring(0, end);
        }
        catch (Exception e)
        {
            return s.substring(0, Math.min(s.length(), maxBytes));
        }
    }

    /**
     * The profile name to Tox, the sign-in page and the groups that follow it. KHANDAQ (docs/NAMES.md §3.3, §3.5): a
     * changed name only when validate_own_name accepts it, normalized; the stored one (a legacy one too) is set again
     * as it is, since nothing changes silently. False when nothing was set. The caller saves the profile.
     */
    static boolean set_own_profile_name(final Context context, @Nullable final String typed)
    {
        String nick = typed == null ? "" : typed.trim();
        if (!is_tox_started || nick.isEmpty())
        {
            return false;
        }
        final String stored = global_my_name == null ? "" : global_my_name.trim();
        if (!nick.equals(stored))
        {
            final String valid = HelperGroup.own_name_to_set(nick);
            if (valid == null)
            {
                return false;
            }
            nick = valid;
        }
        // KHANDAQ (audit #23): TOX_MAX_*_LENGTH are UTF-8 BYTE limits — truncate on bytes, not chars,
        // so an Arabic/Persian name isn't rejected by tox after the local UI already persisted it.
        global_my_name = truncateUtf8(nick, TOX_MAX_NAME_LENGTH);
        tox_self_set_name(global_my_name);
        DbSecretKeyStorage.rememberProfileName(context, global_my_name);
        HelperGroup.sync_self_display_name_to_all_groups(global_my_name);
        OwnNameLegacy.ownNameSaved();
        return true;
    }

    void saveProfileChanges(boolean showToast)
    {
        if (!is_tox_started)
        {
            return;
        }

        try
        {
            if (!set_own_profile_name(requireContext(), mynick_edittext.getText().toString()))
            {
                return;
            }
            global_my_status_message = truncateUtf8(mystatus_message_edittext.getText().toString(),
                    TOX_MAX_STATUS_MESSAGE_LENGTH);
            tox_self_set_status_message(global_my_status_message);
            HelperGeneric.update_savedata_file_wrapper_async();
            MainActivity.update_main_profile_bar();
            profileDirty = false;

            if (showToast)
            {
                hide_soft_keyboard();
                Toast.makeText(requireContext(), getString(R.string.profile_saved_toast), Toast.LENGTH_SHORT).show();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    void hide_soft_keyboard()
    {
        try
        {
            final View focused = requireActivity().getCurrentFocus();
            if (focused != null)
            {
                final InputMethodManager imm = (InputMethodManager) requireActivity().getSystemService(
                        Activity.INPUT_METHOD_SERVICE);
                if (imm != null)
                {
                    imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    @Override
    public void onPause()
    {
        super.onPause();
        youNetworkHandler.removeCallbacks(youNetworkPoll);
        // A name or status being typed is kept when the screen goes, as when its field is left.
        if (you != null)
        {
            you.finishEditing();
        }
        if (profileDirty)
        {
            saveProfileChanges(false);
        }
    }

    static Bitmap encodeAsBitmap(String str) throws WriterException
    {
        BitMatrix result;
        try
        {
            result = new MultiFormatWriter().encode(str, BarcodeFormat.QR_CODE, 200, 200, null);
        }
        catch (IllegalArgumentException iae)
        {
            // Unsupported format
            return null;
        }
        int w = result.getWidth();
        int h = result.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++)
        {
            int offset = y * w;
            for (int x = 0; x < w; x++)
            {
                pixels[offset + x] = result.get(x, y) ? BLACK : WHITE;
            }
        }
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bitmap.setPixels(pixels, 0, 200, 0, 0, w, h);
        return bitmap;
    }

    Handler profile_handler = new Handler()
    {
        @Override
        public void handleMessage(android.os.Message msg)
        {
            super.handleMessage(msg);

            try
            {
                int id = msg.what;

                if (id == 1)
                {
                    update_toxid_display();
                }
                else if (id == 3)
                {
                    // KHANDAQ (logout crash fix): this delayed avatar refresh reads the IOCipher VFS;
                    // if it fires after logout tore the VFS down it throws a native Error. Bail when the
                    // fragment is gone, and catch Throwable so a closed-VFS Error can't crash the app.
                    if (!isAdded())
                    {
                        return;
                    }
                    try
                    {
                        String fname = get_vfs_image_filename_own_avatar();
                        if (fname != null)
                        {
                            final Drawable d1 = new IconicsDrawable(requireContext().getApplicationContext()).icon(
                                    GoogleMaterial.Icon.gmd_face).color(
                                    getResources().getColor(R.color.colorPrimaryDark)).sizeDp(200);
                            put_vfs_image_on_imageview_real(requireContext().getApplicationContext(), profile_icon, d1,
                                                            fname, true,
                                                            false, null);
                        }
                        update_avatar_remove_button_visibility();
                        ProfileTabAvatarHelper.updateAsync();
                    }
                    catch (Throwable e)
                    {
                        e.printStackTrace();
                    }
                }
            }
            // KHANDAQ (logout crash fix): swallow Errors too (closed-VFS native aborts during logout).
            catch (Throwable e)
            {
                e.printStackTrace();
            }
        }
    };

}

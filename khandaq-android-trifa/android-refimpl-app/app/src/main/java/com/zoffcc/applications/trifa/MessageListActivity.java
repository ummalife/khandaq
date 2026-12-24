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

import org.khandaq.messenger.R;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import com.zoffcc.applications.sorm.FriendList;
import com.vanniktech.emoji.EmojiPopup;
import com.vanniktech.emoji.listeners.OnEmojiBackspaceClickListener;
import com.vanniktech.emoji.listeners.OnEmojiPopupDismissListener;
import com.vanniktech.emoji.listeners.OnEmojiPopupShownListener;
import com.vanniktech.emoji.listeners.OnSoftKeyboardCloseListener;
import com.vanniktech.emoji.listeners.OnSoftKeyboardOpenListener;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.Message;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.annotation.Px;
import androidx.annotation.RequiresApi;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.Toolbar;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.content.ContextCompat;
import androidx.documentfile.provider.DocumentFile;

import static android.widget.Toast.LENGTH_LONG;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_aec_active;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_gainprocessing_active;
import static com.zoffcc.applications.nativeaudio.NativeAudio.set_audio_aec_delay;
import static com.zoffcc.applications.trifa.CallingActivity.set_debug_text;
import static com.zoffcc.applications.trifa.CallingActivity.update_top_text_line;
import static com.zoffcc.applications.trifa.HelperFiletransfer.copy_outgoing_file_to_sdcard_dir;
import static com.zoffcc.applications.trifa.HelperFiletransfer.insert_into_filetransfer_db;
import static com.zoffcc.applications.trifa.HelperFiletransfer.queue_and_try_send_outgoing_file;
import static com.zoffcc.applications.trifa.HelperFiletransfer.update_filetransfer_db_full;
import static com.zoffcc.applications.trifa.HelperFriend.get_friend_name_from_pubkey;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online;
import static com.zoffcc.applications.trifa.HelperFriend.is_friend_online_real;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_get_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;
import static com.zoffcc.applications.trifa.HelperGeneric.get_vfs_image_filename_friend_avatar;
import static com.zoffcc.applications.trifa.HelperGeneric.put_vfs_image_on_imageview_real;
import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperGeneric.do_fade_anim_on_fab;
import static com.zoffcc.applications.trifa.HelperGeneric.get_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_uniq_tmp_filename;
import static com.zoffcc.applications.trifa.HelperGeneric.seconds_time_format_or_empty;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.tox_friend_send_message_wrapper;
import static com.zoffcc.applications.trifa.HelperMessage.insert_into_message_db;
import static com.zoffcc.applications.trifa.HelperMessage.update_single_message_from_messge_id;
import static com.zoffcc.applications.trifa.HelperMsgNotification.change_msg_notification;
import static com.zoffcc.applications.trifa.MainActivity.CallingWaitingActivity_ID;
import static com.zoffcc.applications.trifa.MainActivity.launch_outgoing_calling_activity;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_eac_delay_ms;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_incognito_keyboard;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_software_aec;
import static com.zoffcc.applications.trifa.HelperGeneric.clear_audio_play_buffers;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DIR;
import static com.zoffcc.applications.trifa.MainActivity.bootstrap_single;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_activity_s;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.message_list_activity;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages_incoming_file;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages_text_only;
import static com.zoffcc.applications.trifa.MainActivity.tox_self_set_typing;
import static com.zoffcc.applications.trifa.MessageListFragment.search_messages_text;
import static com.zoffcc.applications.trifa.MessageListFragment.show_only_files;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_AUDIO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.GLOBAL_VIDEO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_REMOVE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TEXT_QUOTE_STRING_1;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TEXT_QUOTE_STRING_2;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_FRAME_RATE_INCOMING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VIDEO_FRAME_RATE_OUTGOING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.count_video_frame_received;
import static com.zoffcc.applications.trifa.TRIFAGlobals.count_video_frame_sent;
import static com.zoffcc.applications.trifa.TRIFAGlobals.last_video_frame_received;
import static com.zoffcc.applications.trifa.TRIFAGlobals.last_video_frame_sent;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;
import static com.zoffcc.applications.trifa.TrifaToxService.wakeup_tox_thread;

// import com.vanniktech.emoji.listeners.OnEmojiClickedListener;

/** @noinspection ConstantValue*/
public class MessageListActivity extends KqActivity implements AirSelectBar.Host
{
    private static final String TAG = "trifa.MsgListActivity";
    /** Survives onPause while gallery/preview picker is open (onActivityResult runs before onResume). */
    static String outgoing_attachment_friend_pubkey = null;
    long friendnum = -1;
    long friendnum_prev = -1;
    String friend_pubkey = null;
    static final int MEDIAPICK_ID_001 = 8002;
    // KHANDAQ (#17): camera capture (photo/video) result codes + the URI we hand the camera app.
    static final int CAMERA_PHOTO_ID = 8021;
    static final int CAMERA_VIDEO_ID = 8022;
    // KHANDAQ (Figma): "Файл" attach — pick any document (not just media) and send it.
    static final int FILEPICK_ID = 8023;
    private Uri pending_camera_capture_uri = null;

    private boolean mediaPreviewResultHandled = false;
    /** True while document picker or {@link MediaSendPreviewActivity} owns the foreground. */
    private boolean outgoingMediaPickerActive = false;
    //
    static com.vanniktech.emoji.EmojiEditText ml_new_message = null;
    com.vanniktech.emoji.EmojiPopup emojiPopup = null;
    ImageView insert_emoji = null;
    TextView ml_maintext = null;
    TextView ml_presence_status = null;
    ViewGroup rootView = null;
    //
    static TextView ml_friend_typing = null;
    ImageView ml_icon = null;
    de.hdodenhof.circleimageview.CircleImageView ml_avatar = null;
    ImageView ml_status_icon = null;
    ImageButton ml_phone_icon = null;
    ImageButton ml_video_icon = null;
    ImageButton ml_attach_button_01 = null;
    ImageButton ml_button_recaudio = null;
    /** KHANDAQ (redesign v2, C04): the gesture of the microphone, for the recording bar's Lock. */
    private AirVoiceHold voice_hold = null;
    static ChatVoiceRecordingUiHelper voiceRecordingUiHelper = null;
    static boolean ml_is_recording = false;
    static boolean ml_is_rec_ok = false;
    // KHANDAQ (Khandaq Testers 8249): the note being recorded, which the bar's pause button pauses and resumes.
    static final java.util.concurrent.atomic.AtomicReference<VoiceNoteRecorder> voice_note_recorder =
            new java.util.concurrent.atomic.AtomicReference<>(null);
    // KHANDAQ (UX-1, 02.12.2026): the microphone records by the gesture of AirVoiceHold, the same in a group.
    // Set when the recording ends before its (async) thread has even started: the thread then self-aborts, so
    // a recording ended at once cannot be left running.
    static volatile boolean voice_rec_abort = false;
    static int global_typing = 0;
    Thread typing_flag_thread = null;
    // KHANDAQ (task 28): 4 seconds, as on iOS (AirTypingGate.IDLE_MS); it was 1, and the word blinked at every pause.
    final static long TYPING_FLAG_DEACTIVATE_DELAY_IN_MILLIS = AirTypingGate.IDLE_MS;
    static boolean attachemnt_instead_of_send = true;
    static boolean friend_is_typing = false;
    // KHANDAQ (redesign, stage 2): the header, the tray, the line under the field and the dossier.
    AirChatPanel airPanel = null;
    /** KHANDAQ (redesign, E10): the chat opens with its dossier unfolded (Information in a row's menu). */
    static final String EXTRA_OPEN_DOSSIER = "open_dossier";
    /**
     * KHANDAQ (redesign v2, C07): the chat opens to call the person, as its own call button does (New call of the
     * Calls tab: AirCallsPage). Once, on the first showing: never again on a rebuild or a restore.
     */
    static final String EXTRA_START_CALL = "air_start_call";
    /** The call EXTRA_START_CALL asked for, still to start when the chat shows. */
    private boolean startCallWhenShown = false;
    static ActionMode amode = null;
    static MenuItem amode_save_menu_item = null;
    static MenuItem amode_info_menu_item = null;
    static boolean oncreate_finished = false;
    private boolean pendingCallAfterPermission = false;
    CustomSpinner spinner_filter_msgs = null;
    /** KHANDAQ (redesign v2, C03): the kit's search field in the header (ChatSearchField, in place of SearchView). */
    ChatSearchField messageSearchView = null;
    /** KHANDAQ (MSG-13): the search of the chat, its steps on the bar where the field of the message stands. */
    ChatSearchSession<Message> chatSearch = null;
    /** KHANDAQ (MSG-13): Back closes the search while it is open (ChatSearchBack). */
    androidx.activity.OnBackPressedCallback searchBack = null;
    /** KHANDAQ (MSG-13, C03 Select): what holds the place of the field: a search's steps, Select's bar, neither. */
    @Nullable
    private AirFieldHold fieldHold = null;

    Handler mla_handler = null;
    static Handler mla_handler_s = null;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        oncreate_finished = false;
        HelperGeneric.logI(TAG, "onCreate");
        super.onCreate(savedInstanceState);
        HelperGeneric.logI(TAG, "onCreate:002");

        amode = null;
        amode_save_menu_item = null;
        amode_info_menu_item = null;
        selected_messages.clear();
        selected_messages_text_only.clear();
        selected_messages_incoming_file.clear();

        try
        {
            // reset search and filter flags, sooner
            show_only_files = false;
            search_messages_text = null;
        }
        catch (Exception e)
        {
        }

        mla_handler = new Handler(Looper.getMainLooper())
        {
            @Override
            public void handleMessage(android.os.Message m)
            {
                try
                {
                    switch (m.what)
                    {
                        case 1:
                            stop_self_typing_indicator();
                            break;
                        default:
                            super.handleMessage(m);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    super.handleMessage(m);
                }
            }
        };

        mla_handler_s = mla_handler;

        Intent intent = getIntent();
        friendnum = intent.getLongExtra("friendnum", -1);
        friend_pubkey = intent.getStringExtra("friend_pubkey");
        if (friend_pubkey != null)
        {
            friend_pubkey = friend_pubkey.toUpperCase();
        }
        // HelperGeneric.logI(TAG, "onCreate:003:friendnum=" + friendnum + " friendnum_prev=" + friendnum_prev);
        friendnum_prev = friendnum;
        resolve_friend_for_chat();
        sync_outgoing_attachment_friend_pubkey();

        setContentView(R.layout.activity_message_list);
        ViewUtil.applyImeBottomInsets(this); // KHANDAQ (#1): keep the input bar above the keyboard on edge-to-edge

        message_list_activity = this;

        Toolbar toolbar = (Toolbar) findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        HelperToolbar.enableUpNavigation(this, toolbar);
        // KHANDAQ (MSG-13): Back closes an open search, after the dossier that stands over it, whose callback the panel
        // adds later (ChatSearchBack).
        searchBack = ChatSearchBack.attach(this, () -> (chatSearch != null) && chatSearch.hideList(),
                                           this::closeSearchForTheField);
        // Before the reply bar and the microphone are bound: both take the design's colours from it.
        airPanel = new AirChatPanel(this, friend_pubkey);
        if (intent.getBooleanExtra(EXTRA_OPEN_DOSSIER, false))
        {
            airPanel.openDossierWhenShown();
        }
        // A restore gives the same intent back: the call it asked for is not placed twice.
        startCallWhenShown = (savedInstanceState == null) && intent.getBooleanExtra(EXTRA_START_CALL, false);
        intent.removeExtra(EXTRA_START_CALL);

        rootView = (ViewGroup) findViewById(R.id.emoji_bar);
        ml_new_message = (com.vanniktech.emoji.EmojiEditText) findViewById(R.id.ml_new_message);
        HelperGeneric.apply_chat_input_field_style(ml_new_message);
        ChatReplyPreviewController.bind(this, ml_new_message);
        // KHANDAQ (0.2.60): a photo or a video pasted into the field goes out through the send preview.
        ComposerMediaPaste.attach(ml_new_message, this::sendPickedMediaToPreview);

        messageSearchView = ChatSearchField.bind(findViewById(R.id.search_view_messages));
        messageSearchView.setQueryHint(getString(R.string.messages_search_default_text));
        messageSearchView.setIconifiedByDefault(true);
        // KHANDAQ: search opens from the ⋮ overflow and fills the header; collapsing restores it.
        messageSearchView.setOnCloseListener(() ->
        {
            exitChatSearchMode();
            return false;
        });
        // KHANDAQ (MSG-13; redesign v2, C03 Select): what holds the place of the field, the steps of a search or the bar
        // of the messages picked. The field comes back with it; the line under it is the panel's to give back, which
        // draws it again whenever the chat's state changes (its network, the counter of a long message).
        fieldHold = new AirFieldHold(findViewById(R.id.emoji_bar), findViewById(R.id.air_compose_hint_row),
                                     findViewById(R.id.chat_search_steps),
                                     AirSelectBar.in(findViewById(android.R.id.content), this::selectBarActs), true,
                                     airPanel == null, new FieldPlace());
        // KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md): the search leaves the log whole, brings what it finds to
        // the middle and steps through it on the bar where the field of the message stands (ChatSearchSession).
        chatSearch = new ChatSearchSession<>(new ChatSearchSession.Host<Message>()
        {
            @Override
            public List<Message> messages()
            {
                final MessageListFragment log = MainActivity.message_list_fragment;
                return (log == null) ? new ArrayList<>() : log.search_messages();
            }

            @Override
            public long idOf(final Message m)
            {
                return m.id;
            }

            @Override
            public String sourceOf(final Message m)
            {
                return m.TRIFA_MESSAGE_TYPE + "\n" + m.text + "\n" + m.filename_fullpath;
            }

            @Override
            public String wordsOf(final Message m)
            {
                return ChatSearchWords.of(m);
            }

            // KHANDAQ (inbox #181): who wrote a message found and when, for its row in the list (ChatSearchList).
            @Override
            public String authorOf(final Message m)
            {
                return ours(m) ? "" : String.valueOf(m.tox_friendpubkey);
            }

            @Override
            public ChatSearchSession.Who whoOf(final Message m)
            {
                if (ours(m))
                {
                    return new ChatSearchSession.Who(true, getString(R.string.air_you), AirReactionWho.ownName(), 0,
                                                     null);
                }
                final String key = m.tox_friendpubkey;
                final String name = HelperFriend.get_friend_name_from_pubkey(key);
                return new ChatSearchSession.Who(false, name, name, AirModel.Tone.index(key),
                                                 ChatBubbleUiHelper.peer_avatar_meta(HelperFriend.main_get_friend(key)));
            }

            /** The moment its bubble shows (MessageClock.shownMs). */
            @Override
            public long timeOf(final Message m)
            {
                return AirRepository.shownMs(m);
            }

            /**
             * Ours: sent by us, and every row of Saved Messages (AirForward.show; the list never reads the log's
             * forward lines, which the main thread keeps).
             */
            private boolean ours(final Message m)
            {
                return (m.direction == 1) || FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
            }

            @Override
            public void bringUp(final long id)
            {
                final MessageListFragment log = MainActivity.message_list_fragment;
                if (log != null)
                {
                    log.bring_up_search_match(id);
                }
            }

            @Override
            public void highlight(@Nullable final String query)
            {
                final MessageListFragment log = MainActivity.message_list_fragment;
                if (log != null)
                {
                    log.search_highlight(query);
                }
                else
                {
                    search_messages_text = query;
                }
            }
        }, new Handler(Looper.getMainLooper()), ChatSearchSession.Bar.in(findViewById(android.R.id.content)),
                ChatSearchList.in(findViewById(android.R.id.content), id -> {
                    if (chatSearch != null)
                    {
                        chatSearch.goTo(id);
                    }
                }));

        spinner_filter_msgs = (CustomSpinner) findViewById(R.id.spinner_filter_msgs);
        // KHANDAQ (user request 17.08): attachments split into folders — documents, audio, voice notes.
        ArrayList<String> chat_filter_labels = new ArrayList<>(Arrays.asList(
                getString(R.string.chat_filter_all_messages),
                getString(R.string.chat_filter_files_only),
                getString(R.string.chat_filter_audio_only),
                getString(R.string.chat_filter_voice_only)));
        ArrayAdapter<String> myAdapter = new FilterMsgsSpinnerAdapter(this,
                R.layout.chat_filter_spinner_dropdown_item, chat_filter_labels);

        if (spinner_filter_msgs != null)
        {
            spinner_filter_msgs.setContentDescription(getString(R.string.chat_filter_spinner_description));
            spinner_filter_msgs.setAdapter(myAdapter);
            spinner_filter_msgs.setSelection(0);
            spinner_filter_msgs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener()
            {
                @Override
                public void onItemSelected(AdapterView<?> parentView, View v, int position, long id)
                {
                    try
                    {
                        if (id == 0)
                        {
                            // id: all messages
                            messageSearchView.setQuery("", false);
                            messageSearchView.setIconified(true);
                            show_only_files = false;
                            MessageListFragment.attachment_filter_kind = MessageListFragment.ATTACH_ALL;
                            search_messages_text = null;
                            // KHANDAQ (ANR, 16.12.2026): the log and its "new" flags on the load's worker (read_front).
                            MainActivity.message_list_fragment.update_all_messages_async(false, false, true);
                        }
                        else if ((id == 1) || (id == 2) || (id == 3))
                        {
                            // id 1: documents, 2: audio, 3: voice notes. All three run the existing
                            // "only files" query and then keep the matching kind, so the file bubble,
                            // the document opener and the voice player all stay exactly as they are.
                            messageSearchView.setQuery("", false);
                            messageSearchView.setIconified(true);
                            show_only_files = true;
                            MessageListFragment.attachment_filter_kind =
                                    (id == 1) ? MessageListFragment.ATTACH_FILES
                                              : ((id == 2) ? MessageListFragment.ATTACH_AUDIO
                                                           : MessageListFragment.ATTACH_VOICE);
                            search_messages_text = null;
                            // KHANDAQ (ANR, 16.12.2026): the log and its "new" flags on the load's worker (read_front).
                            MainActivity.message_list_fragment.update_all_messages_async(false, false, true);
                        }
                    }
                    catch (Exception e2)
                    {
                        e2.printStackTrace();
                    }
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent)
                {
                }
            });
        }

        try
        {
            // reset search and filter flags
            messageSearchView.setQuery("", false);
            messageSearchView.setIconified(true);
            show_only_files = false;
            search_messages_text = null;
        }
        catch (Exception e)
        {
        }

        // do NOT pre-focus the input: with SOFT_INPUT_STATE_HIDDEN a tap on an
        // already-focused field is not a focus change and some IMEs never open.
        ChatInputBarHelper.ensureImeOpensOnTap(ml_new_message);
        // KHANDAQ (inbox #20, 27.11): before a draft or a shared text comes in.
        ChatInputBarHelper.keepEmojiCompatToShortTexts(ml_new_message);
        try
        {
            // hide softkeyboard initially
            // since it takes a lot of screen space.
            // KHANDAQ (#1): keep ADJUST_RESIZE here — a bare STATE_HIDDEN resets the adjust bits
            // from the manifest to UNSPECIFIED and the keyboard covers the input bar.
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN |
                                         WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        catch (Exception e)
        {
        }

        insert_emoji = (ImageView) findViewById(R.id.insert_emoji);
        ml_friend_typing = (TextView) findViewById(R.id.ml_friend_typing);
        ml_maintext = (TextView) findViewById(R.id.ml_maintext);
        ml_presence_status = (TextView) findViewById(R.id.ml_presence_status);
        ChatBubbleUiHelper.apply_chat_input_bar_theme(findViewById(R.id.emoji_bar));
        ml_avatar = (de.hdodenhof.circleimageview.CircleImageView) findViewById(R.id.ml_avatar);
        ml_icon = (ImageView) findViewById(R.id.ml_icon);
        ml_status_icon = (ImageView) findViewById(R.id.ml_status_icon);
        ml_phone_icon = (ImageButton) findViewById(R.id.ml_phone_icon);
        ml_video_icon = (ImageButton) findViewById(R.id.ml_video_icon);
        // KHANDAQ (#4): Saved Messages (Избранное) is a self-chat — no call affordance at all. The
        // header phone icon defaults to VISIBLE in the layout and was only hidden by the async
        // presence update, so a call button flashed (and stayed) in Saved. Set the header call
        // icons here, before first draw.
        applyHeaderCallIcons(friend_pubkey);
        apply_chat_header();
        ml_attach_button_01 = (ImageButton) findViewById(R.id.ml_button_01);
        ml_button_recaudio = (ImageButton) findViewById(R.id.ml_button_recaudio);
        ml_button_recaudio.setBackgroundResource(AirChatPanel.MIC_PLATE);
        voiceRecordingUiHelper = ChatVoiceRecordingUiHelper.bind(findViewById(R.id.emoji_bar),
                new ChatVoiceRecordingUiHelper.RecordingActionListener()
                {
                    @Override
                    public void onSend()
                    {
                        ml_is_rec_ok = true;
                        ml_is_recording = false;
                        set_recording_pop_visibilty_s(false);
                    }

                    @Override
                    public void onCancel()
                    {
                        ml_is_rec_ok = false;
                        ml_is_recording = false;
                        set_recording_pop_visibilty_s(false);
                    }

                    @Override
                    public boolean onTogglePause()
                    {
                        // KHANDAQ (Khandaq Testers 8249): shown once the recording is locked, hands-free.
                        final VoiceNoteRecorder recorder = voice_note_recorder.get();
                        return (recorder != null) && ml_is_recording && recorder.togglePause();
                    }

                    @Override
                    public void onLock()
                    {
                        // KHANDAQ (redesign v2, C04): the bar's Lock, the slide up as a button.
                        if (voice_hold != null)
                        {
                            voice_hold.lock(ml_button_recaudio);
                        }
                    }
                });

        ml_is_recording = false;
        ml_is_rec_ok = false;
        ml_icon.setImageResource(R.drawable.circle_red);
        ml_status_icon.setImageResource(R.drawable.circle_green);
        update_friend_presence_status();

        final View profileHeaderTap = findViewById(R.id.ml_header_profile_tap);
        if (profileHeaderTap != null)
        {
            // KHANDAQ (redesign, stage 2): the name opens the dossier over the conversation, as on iOS.
            // FriendInfoActivity stays reachable from the contacts list.
            profileHeaderTap.setOnClickListener(v -> {
                if (airPanel != null && airPanel.hasDossier())
                {
                    airPanel.toggleDossier();
                }
                else if (airPanel == null)
                {
                    open_friend_info_activity();
                }
            });
        }

        messageSearchView.setOnQueryTextListener(new ChatSearchField.QueryListener()
        {
            @Override
            public boolean onQueryTextSubmit(String query)
            {
                // KHANDAQ (MSG-13): the search looks as it does for a change of the query; the log stays whole.
                if (chatSearch != null)
                {
                    chatSearch.ask(query);
                }
                return false;
            }

            @Override
            public boolean onQueryTextChange(String query)
            {
                // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 4): looked for 250 ms after the last change, off the main
                // thread; the log is never cut down to what is found.
                if (chatSearch != null)
                {
                    chatSearch.ask(query);
                }
                return true;
            }
        });

        setUpEmojiPopup();

        // KHANDAQ (redesign v2, C04): the kit's smile inside the field, in the button's tint.
        final Drawable d1 = AirChatPanel.emojiGlyph(this, false);

        insert_emoji.setImageDrawable(d1);
        // insert_emoji.setImageResource(R.drawable.emoji_ios_category_people);

        insert_emoji.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(final View v)
            {
                emojiPopup.toggle();
            }
        });

        // KHANDAQ (18.08): one design across platforms: the attachment menu opens from the button at the start
        // of the input bar, on iOS as here; nothing was removed.
        // KHANDAQ (redesign v2, C04): the kit's paperclip, tinted by the button; the send button is the arrow on the
        // round plate of the action colour (AirChatPanel.SEND_PLATE), and the microphone is the design system's,
        // bare as the paperclip (task 42, AirChatPanel.MIC_PLATE).
        final Drawable add_attachement_icon = ContextCompat.getDrawable(this, R.drawable.kq_ic_paperclip);
        final Drawable send_message_icon = AirChatPanel.sendIcon(this);
        final Drawable mic_icon = AirChatPanel.micIcon(this);

        ml_friend_typing.setText("");
        ChatInputBarHelper.setupAttachButton(ml_attach_button_01, add_attachement_icon, v -> send_attatchment(v));

        if (PREF__use_incognito_keyboard)
        {
            ml_new_message.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        else
        {
            ml_new_message.setImeOptions(EditorInfo.IME_ACTION_SEND);
        }

        // clear input text field
        ml_new_message.setText("");

        // add text change listener to input text field
        ml_new_message.addTextChangedListener(new TextWatcher()
        {
            public void afterTextChanged(Editable s)
            {
                // KHANDAQ (testers' ideas, 0.2.67): with Show that I'm typing off, global_typing never turns
                // to 1, so neither the start nor the end of typing is sent (both stops check it first).
                if (!PrivacyPreference.sendsTyping)
                {
                    return;
                }
                // KHANDAQ (task 28): an emptied field stops at once, as the desktop's does; Saved Messages tell
                // nobody, nor does the edit of a sent message, and a draft or a shared text the app puts in is not
                // typing (AirTypingGate).
                if (!AirTypingGate.announces(PrivacyPreference.sendsTyping,
                                             FavoritesChatHelper.isFavoritesChat(friend_pubkey),
                                             ChatReplyPreviewController.isEditActive(),
                                             ml_new_message.hasFocus(), s))
                {
                    stop_self_typing_indicator();
                    return;
                }
                // TODO bad hack!
                // HelperGeneric.logI(TAG, "TextWatcher:afterTextChanged");
                if (global_typing == 0)
                {
                    global_typing = 1;  // typing = 1

                    Runnable myRunnable = new Runnable()
                    {
                        @Override
                        public void run()
                        {
                            try
                            {
                                tox_self_set_typing(friendnum, global_typing);
                                // HelperGeneric.logI(TAG, "typing:fn#" + friendnum + ":activated");
                            }
                            catch (Exception e)
                            {
                                HelperGeneric.logI(TAG, "typing:fn#" + friendnum + ":EE1" + e.getMessage());
                            }
                        }
                    };

                    if (main_handler_s != null)
                    {
                        main_handler_s.post(myRunnable);
                    }
                }

                try
                {
                    typing_flag_thread.interrupt();
                }
                catch (Exception e)
                {
                    // e.printStackTrace();
                }

                typing_flag_thread = new Thread()
                {
                    @Override
                    public void run()
                    {
                        boolean skip_flag_update = false;
                        try
                        {
                            Thread.sleep(TYPING_FLAG_DEACTIVATE_DELAY_IN_MILLIS); // sleep for n seconds
                        }
                        catch (Exception e)
                        {
                            // e.printStackTrace();
                            // ok, dont update typing flag
                            skip_flag_update = true;
                        }

                        if (global_typing == 1)
                        {
                            if (skip_flag_update == false)
                            {
                                global_typing = 0;  // typing = 0
                                Runnable myRunnable = new Runnable()
                                {
                                    @Override
                                    public void run()
                                    {
                                        try
                                        {
                                            tox_self_set_typing(friendnum, global_typing);
                                            // HelperGeneric.logI(TAG, "typing:fn#" + friendnum + ":DEactivated");
                                        }
                                        catch (Exception e)
                                        {
                                            HelperGeneric.logI(TAG, "typing:fn#" + friendnum + ":EE2" + e.getMessage());
                                        }
                                    }
                                };

                                if (main_handler_s != null)
                                {
                                    main_handler_s.post(myRunnable);
                                }
                            }
                        }
                    }
                };
                typing_flag_thread.start();
                // TODO bad hack! sends way too many "typing" messages --------
            }

            public void beforeTextChanged(CharSequence s, int start, int count, int after)
            {
                // HelperGeneric.logI(TAG,"TextWatcher:beforeTextChanged");
            }

            public void onTextChanged(CharSequence s, int start, int before, int count)
            {
                // HelperGeneric.logI(TAG,"TextWatcher:onTextChanged");
            }
        });

        // fill out input text field with shared text value
        boolean restored_shared_text = false;
        try
        {
            String fillouttext = intent.getStringExtra("fillouttext");
            if ((fillouttext != null) && (fillouttext.length() > 0))
            {
                ml_new_message.setText("");
                ml_new_message.append(fillouttext);
                restored_shared_text = true;
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (inbox #99): the message the draft answers comes back with its words, the bar over the field.
        // Shared text takes the draft's place and its reply's; a reply begun over another chat never stays pending.
        MessageReplyHelper.ReplyMeta draft_reply = null;
        if (!restored_shared_text)
        {
            try
            {
                if ((friend_pubkey != null) && (friend_pubkey.length() > 2))
                {
                    // KHANDAQ (ANR, 16.12.2026): from memory, or read on the drafts' writer while the main thread
                    // waits a moment at most; one read later comes in once it is (take_late_draft).
                    final ChatDraftHelper.Draft kept = ChatDraftHelper.open_friend(friend_pubkey,
                                                                                   this::take_late_draft);
                    if (kept != null)
                    {
                        final String draft = kept.text;
                        if ((draft != null) && (!draft.isEmpty()))
                        {
                            ml_new_message.setText(draft);
                            // KHANDAQ (task 27): the field may keep less of a draft than it held (KhandaqEmojiShown).
                            ml_new_message.setSelection(Math.min(draft.length(), ml_new_message.length()));
                        }
                        draft_reply = kept.reply;
                    }
                }
            }
            catch (Exception ignored)
            {
            }
        }
        try
        {
            ChatReplyPreviewController.restoreReply(this, draft_reply);
        }
        catch (Exception ignored)
        {
        }

        ChatInputBarHelper.bindMicSendTextWatcher(ml_new_message, ml_button_recaudio, mic_icon, send_message_icon);
        // KHANDAQ (task 26): the button shows what it records, the microphone or the camera, from the start.
        CircleButton.show(ml_button_recaudio, mic_icon);

        refresh_chat_header();

        ml_button_recaudio.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {

                if (ChatInputBarHelper.isSendMode((ImageButton) v))
                {
                    return false;
                }

                if (ml_is_rec_ok)
                {
                    return false;
                }

                if (ml_is_recording)
                {
                    return false;
                }

                // Direct/Favorites chat recording needs RECORD_AUDIO too — request it instead of failing silently.
                if (!HelperCall.hasMicrophonePermission(v.getContext()))
                {
                    // E21: refused, the rule stands under the field once the system has answered
                    // (onRequestPermissionsResult); it used to be a toast about calls.
                    HelperCall.requestCallPermissions((Activity) v.getContext(), true);
                    return false;
                }

                // display_toast("LONG", false, 0);
                ChatVoiceSessionHelper.onVoiceRecordingStarting();
                // KHANDAQ (UX-1): an end before the thread begins is this recording's own, not one left over.
                voice_rec_abort = false;
                final Thread ml_rec_audio_thread = new Thread()
                {
                    @Override
                    public void run()
                    {
                        String audio_rec_filename_final = null;
                        // KHANDAQ (Khandaq Testers 8249): a recorder that can pause, in the format voice notes had.
                        final VoiceNoteRecorder mAudioRecorder = new VoiceNoteRecorder();
                        ml_is_recording = true;
                        ml_is_rec_ok = false;
                        final MessageListActivity activity = MainActivity.message_list_activity;

                        set_recording_pop_text_s("0:00");
                        set_recording_pop_visibilty_s(true);

                        try
                        {
                            HelperGeneric.logI(TAG, "onCreate:record_audio:start");
                            if (activity == null)
                            {
                                set_recording_pop_visibilty_s(false);
                                ml_is_recording = false;
                                ml_is_rec_ok = false;
                                return;
                            }
                            activity.resolve_friend_for_chat();
                            final String chatPubkey = activity.get_friend_pubkey();
                            if ((chatPubkey == null) || chatPubkey.isEmpty())
                            {
                                set_recording_pop_visibilty_s(false);
                                ml_is_recording = false;
                                ml_is_rec_ok = false;
                                return;
                            }
                            final String fpubkey = chatPubkey;
                            File rec_dir = new File(SD_CARD_TMP_DIR);
                            if (!rec_dir.exists() && !rec_dir.mkdirs())
                            {
                                rec_dir = v.getContext().getCacheDir();
                            }
                            final String rec_base_dir = rec_dir.getAbsolutePath();
                            String audio_rec_filename = rec_base_dir + "/" + fpubkey + "_" + System.nanoTime();
                            String audio_rec_filename_uniq_part  = get_uniq_tmp_filename(audio_rec_filename ,1000);
                            audio_rec_filename_final = audio_rec_filename + "_" + audio_rec_filename_uniq_part + ".file.m4a";
                            File f = new File(audio_rec_filename_final);
                            boolean file_exists = true;
                            try
                            {
                                file_exists = f.exists();
                            }
                            catch(Exception e)
                            {
                                set_recording_pop_visibilty_s(false);
                                ml_is_recording = false;
                                ml_is_rec_ok = false;
                                return;
                            }

                            long count = 0;
                            while(file_exists)
                            {
                                audio_rec_filename = rec_base_dir + "/" + fpubkey + "_" + System.nanoTime();
                                audio_rec_filename_uniq_part  = get_uniq_tmp_filename(audio_rec_filename ,1000);
                                audio_rec_filename_final = audio_rec_filename + "_" + audio_rec_filename_uniq_part + ".file.m4a";
                                f = new File(audio_rec_filename_final);
                                try
                                {
                                    file_exists = f.exists();
                                }
                                catch(Exception e)
                                {
                                    set_recording_pop_visibilty_s(false);
                                    ml_is_recording = false;
                                    ml_is_rec_ok = false;
                                    return;
                                }

                                try
                                {
                                    Thread.sleep(50);
                                }
                                catch(Exception e)
                                {
                                }
                                count++;

                                if (count > 50)
                                {
                                    // HINT: just in case of an endless loop, we return here
                                    set_recording_pop_visibilty_s(false);
                                    ml_is_recording = false;
                                    ml_is_rec_ok = false;
                                    return;
                                }
                            }

                            File mAudioFile = new File(audio_rec_filename_final);
                            // HelperGeneric.logI(TAG, "onCreate:record_audio:file=" + audio_rec_filename_final);
                            // KHANDAQ: best-out-of-the-box — 1:1 voice notes are 64 kbps AAC (was the library
                            // default), matching the group path; VoiceNoteRecorder keeps that format.
                            // A note before whose thread has not seen its cancel yet gives the microphone up first,
                            // as AudioRecorder, one for the whole app, stopped it.
                            final VoiceNoteRecorder previous_recorder = voice_note_recorder.getAndSet(null);
                            if (previous_recorder != null)
                            {
                                previous_recorder.stop(false);
                            }
                            boolean rec_start_result = mAudioRecorder.start(v.getContext(), mAudioFile);
                            if (!rec_start_result)
                            {
                                // HINT: some problem on starting the recording
                                HelperGeneric.logI(TAG, "onCreate:record_audio:start:failed");
                                set_recording_pop_visibilty_s(false);
                                ml_is_recording = false;
                                ml_is_rec_ok = false;
                                return;
                            }
                            voice_note_recorder.set(mAudioRecorder);

                            while (ml_is_recording && !voice_rec_abort)
                            {
                                try
                                {
                                    Thread.sleep(200);
                                }
                                catch (Exception ignored)
                                {
                                }

                                // A paused note's clock holds still, and so does the timer.
                                set_recording_pop_text_s(seconds_time_format_or_empty(mAudioRecorder.elapsedSeconds()));
                                set_recording_pop_level_s(mAudioRecorder.level());
                            }
                            // KHANDAQ: lifted before the thread started → discard (no send).
                            if (voice_rec_abort)
                            {
                                ml_is_recording = false;
                                ml_is_rec_ok = false;
                            }
                            set_recording_pop_visibilty_s(false);
                            int rec_result = mAudioRecorder.stop(ml_is_rec_ok);
                            HelperGeneric.logI(TAG, "onCreate:record_audio:finished:res=" + rec_result);
                            if (rec_result == -1)
                            {
                                ml_is_rec_ok = false;
                            }
                        }
                        catch(Exception e)
                        {
                            HelperGeneric.logI(TAG, "onCreate:record_audio:EE:" + e.getMessage());
                            e.printStackTrace();
                            ml_is_recording = false;
                            ml_is_rec_ok = false;
                        }
                        // A note an error left running stops here; a stopped one answers at once.
                        mAudioRecorder.stop(false);
                        voice_note_recorder.compareAndSet(mAudioRecorder, null);
                        set_recording_pop_visibilty_s(false);

                        if (ml_is_rec_ok)
                        {
                            HelperGeneric.logI(TAG, "onCreate:record_audio:------ OK ------");
                            HelperGeneric.logI(TAG, "onCreate:record_audio:------ OK ------");
                            HelperGeneric.logI(TAG, "onCreate:record_audio:------ OK ------");

                            if (audio_rec_filename_final != null)
                            {
                                HelperGeneric.logI(TAG, "onCreate:record_audio:add to FT queue ...");
                                File f2 = new File(audio_rec_filename_final);
                                // KHANDAQ (sounds, 29.11): a voice message queued: message_out.
                                if (add_outgoing_file(v.getContext(),
                                        activity != null ? activity.get_current_friendnum() : -1L,
                                        f2.getParent(), f2.getName(), null, f2.length(),
                                        false, true, true) != -1L)
                                {
                                    KhandaqSounds.messageSent();
                                }
                            }
                        }

                        try
                        {
                            if ((audio_rec_filename_final != null) && (audio_rec_filename_final.length() > 10))
                            {
                                new File(audio_rec_filename_final).delete();
                            }
                        }
                        catch (Exception ignored)
                        {
                        }
                        ml_is_rec_ok = false;
                        ml_is_recording = false;
                    }
                };
                ml_rec_audio_thread.start();

                return true;
            }
        });

        ml_button_recaudio.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(final View v)
            {
                if (ml_is_rec_ok)
                {
                    return;
                }

                if (ml_is_recording)
                {
                    ml_is_rec_ok = true;
                    ml_is_recording = false;
                    set_recording_pop_visibilty_s(false);
                    return;
                }

                if (ChatInputBarHelper.isSendMode((ImageButton) v))
                {
                    send_message_onclick(null);
                    return;
                }

                // KHANDAQ (task 26): with the camera on the button, that click starts a circle, locked.
                if (CircleChat.clicked(MessageListActivity.this, circle_host))
                {
                    return;
                }

                // KHANDAQ (UX-1): a click that is no touch, the double tap of TalkBack or the Enter key, is a
                // tap: the recording goes on hands-free and the button of the bar sends it.
                if (v.performLongClick())
                {
                    lock_voice_recording();
                }
            }
        });

        // KHANDAQ (UX-1, 02.12.2026): hold to record and lift to send, a tap to record hands-free, slide toward the
        // start edge to cancel and up to lock, in dp and mirrored in a right-to-left interface, as in a group.
        // KHANDAQ (task 26): a tap switches the button between the microphone and the camera, and a hold records what
        // it shows: the voice note below, or a circle (CircleChat).
        voice_hold = AirVoiceHold.attach(ml_button_recaudio, CircleChat.recorder(this, ml_button_recaudio, mic_icon, new AirVoiceHold.Recorder()
        {
            @Override
            public boolean sendsWords()
            {
                return ChatInputBarHelper.isSendMode(ml_button_recaudio);
            }

            @Override
            public boolean busy()
            {
                return ml_is_recording || ml_is_rec_ok;
            }

            @Override
            public boolean start()
            {
                return ml_button_recaudio.performLongClick();
            }

            @Override
            public void lock()
            {
                lock_voice_recording();
            }

            @Override
            public void send()
            {
                end_voice_recording(true);
            }

            @Override
            public void drop()
            {
                end_voice_recording(false);
            }
        }, circle_host));

        // KHANDAQ (redesign, stage 2): once the activity's own helpers are bound, the panel styles them and
        // reads the first look of the header, the tray and the line under the field.
        if (airPanel != null)
        {
            airPanel.start();
        }
        HelperGeneric.logI(TAG, "onCreate:099");
        oncreate_finished = true;
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the chat's draft read after its open drew (ChatDraftHelper.open_friend). It comes in
     * as at the open while the field is still empty; its reply only while the bar is this screen's with none begun.
     */
    private void take_late_draft(final ChatDraftHelper.Draft kept)
    {
        if (isDestroyed() || (ml_new_message == null) || (ml_new_message.length() > 0))
        {
            return;
        }
        final String draft = kept.text;
        if ((draft != null) && (!draft.isEmpty()))
        {
            ml_new_message.setText(draft);
            ml_new_message.setSelection(Math.min(draft.length(), ml_new_message.length()));
        }
        if ((kept.reply != null) && ChatReplyPreviewController.waitsEmptyFor(ml_new_message))
        {
            ChatReplyPreviewController.restoreReply(this, kept.reply);
        }
    }

    /**
     * KHANDAQ (task 26): a circle goes as a voice note goes (docs/VIDEO-MESSAGES.md sections 3 and 4), under its name
     * with its tag as the file id, which every offer and resend then keeps (MediaAlbumSend.writing).
     */
    final CircleRecorder.Host circle_host = new CircleRecorder.Host()
    {
        @Override
        public void send(final File file, final String name, final String tagHex)
        {
            final MessageListActivity activity = MainActivity.message_list_activity;
            final long friend = (activity != null) ? activity.get_current_friendnum() : -1L;
            final Long row = MediaAlbumSend.writing(new String[]{tagHex, name},
                    () -> add_outgoing_file(MessageListActivity.this, friend, file.getParent(), file.getName(), null,
                                            file.length(), false, true, true));
            if ((row != null) && (row != -1L))
            {
                KhandaqSounds.messageSent();
            }
        }

        @Override
        public void say(final int text)
        {
            runOnUiThread(() -> {
                if (airPanel != null)
                {
                    airPanel.sayAtComposer(getString(text), false);
                }
            });
        }
    };

    @Override
    protected void onPause()
    {
        try
        {
            HelperGeneric.logI(TAG, "is_at_bottom=" + MainActivity.message_list_fragment.is_at_bottom);
        }
        catch (Exception e)
        {
        }

        HelperGeneric.logI(TAG, "onPause");
        super.onPause();
        // KHANDAQ (wave 1, 30.11.2026): the menu of a message goes with its screen.
        AirMessagePopup.dismissShown();
        // KHANDAQ (task 26): a circle that records or waits in its preview goes with the conversation.
        CircleRecorder.leave();
        CirclePlayback.stopAll();
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what plays at the ear pauses as the chat goes.
        EarPlayback.chatHidden(this);

        ChatInputBarHelper.resetMicSendIcon(ml_button_recaudio, AirChatPanel.micIcon(this));
        ml_button_recaudio.setBackgroundResource(AirChatPanel.MIC_PLATE);
        set_recording_pop_visibilty_s(false);
        ml_is_recording = false;
        ml_is_rec_ok = false;

        stop_self_typing_indicator_s();
        friend_is_typing = false;
        if (airPanel != null)
        {
            airPanel.onPause();
        }

        if (emojiPopup != null)
        {
            emojiPopup.dismiss();
        }

        try
        {
            final String pk = get_friend_pubkey();
            if (pk != null)
            {
                ChatDraftHelper.save_friend_draft(pk, ml_new_message.getText().toString());
                // KHANDAQ (inbox #99): and the message the draft answers.
                ChatDraftHelper.save_friend_reply(pk, ChatReplyPreviewController.pendingReplyFor(ml_new_message));
            }
        }
        catch (Exception ignored)
        {
        }

        // ** // MainActivity.message_list_fragment = null;
        if (!outgoingMediaPickerActive)
        {
            message_list_activity = null;
            friendnum = -1;
        }
        else
        {
            sync_outgoing_attachment_friend_pubkey();
        }
    }

    @Override
    public void onUserInteraction()
    {
        super.onUserInteraction();
        // KHANDAQ (01.12.2026, inbox #104): the person is at work in the chat that is back (AirAbsence).
        AirUnreadMark.personAtWork();
    }

    @Override
    public void onWindowFocusChanged(final boolean hasFocus)
    {
        super.onWindowFocusChanged(hasFocus);
        // KHANDAQ (0.2.57): resumed behind the keyguard, the conversation is seen once its window has the focus.
        if (hasFocus && airPanel != null)
        {
            airPanel.onWindowFocused();
        }
    }

    @Override
    protected void onStop()
    {
        super.onStop();
        ChatInputBarHelper.resetMicSendIcon(ml_button_recaudio, AirChatPanel.micIcon(this));
        ml_button_recaudio.setBackgroundResource(AirChatPanel.MIC_PLATE);
        ml_is_recording = false;
        ml_is_rec_ok = false;
    }

    @Override
    protected void onResume()
    {
        HelperGeneric.logI(TAG, "onResume");
        super.onResume();
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note or a circle with sound may go to the earpiece.
        EarPlayback.chatShown(this);

        // HelperGeneric.logI(TAG, "onResume:001:friendnum=" + friendnum);

        if (friendnum == -1)
        {
            friendnum = friendnum_prev;
            // HelperGeneric.logI(TAG, "onResume:001:friendnum(-->friendnum_prev)=" + friendnum);
        }

        if (FavoritesChatHelper.isFavoritesChat(friend_pubkey))
        {
            change_msg_notification(NOTIFICATION_EDIT_ACTION_REMOVE.value, FavoritesChatHelper.CHAT_ID, null, null);
        }
        else if (friendnum >= 0)
        {
            change_msg_notification(NOTIFICATION_EDIT_ACTION_REMOVE.value,
                    tox_friend_get_public_key__wrapper(friendnum), null, null);
        }

        try
        {
            HelperGeneric.logI(TAG, "is_at_bottom=" + MainActivity.message_list_fragment.is_at_bottom);
        }
        catch (Exception e)
        {
        }

        resolve_friend_for_chat();
        sync_outgoing_attachment_friend_pubkey();
        message_list_activity = this;
        apply_chat_header();
        refresh_chat_header();
        if (airPanel != null)
        {
            airPanel.onResume();
        }
        wakeup_tox_thread();
        schedule_delayed_message_refresh();
        startCallIfAsked();
    }

    /**
     * KHANDAQ (redesign v2, C07): the call EXTRA_START_CALL asked for, once the chat shows with its person: the way of
     * its own call button (start_audio_call_to_friend: the permissions, the question for someone offline). Never to
     * Saved Messages.
     */
    private void startCallIfAsked()
    {
        if (!startCallWhenShown)
        {
            return;
        }
        startCallWhenShown = false;
        if ((friendnum < 0) || FavoritesChatHelper.isFavoritesChat(friend_pubkey) || (mla_handler == null))
        {
            return;
        }
        mla_handler.post(() -> {
            if (!isFinishing() && !isDestroyed())
            {
                start_audio_call_to_friend(null);
            }
        });
    }

    /**
     * Gives old messages and file transfers without a sent timestamp the time they were received, once per profile.
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): run at the profile's start on
     * the service's thread (TrifaToxService); it ran in onResume, on the main thread at every open of a chat, where its
     * four reads of g_opts waited for any long write on the database's one connection.
     */
    static void migrate_old_dates_once()
    {
        // ----- convert old messages which did not contain a sent timestamp -----
        try
        {
            boolean need_migrate_old_msg_date = true;

            if (get_g_opts("MIGRATE_OLD_MSG_DATE_done") != null)
            {
                if (get_g_opts("MIGRATE_OLD_MSG_DATE_done").equals("true"))
                {
                    need_migrate_old_msg_date = false;
                }
            }

            if (need_migrate_old_msg_date == true)
            {
                orma.run_multi_sql(
                        "update Message set sent_timestamp_ms=rcvd_timestamp_ms," + "sent_timestamp=rcvd_timestamp" +
                        " where " + " sent_timestamp_ms='0'" + " and sent_timestamp='0'" + " and direction='0'" +
                        " and msg_version='0'");
                HelperGeneric.logI(TAG, "migrate_old_msg_date");

                // now remember that we did that, and don't do it again
                set_g_opts("MIGRATE_OLD_MSG_DATE_done", "true");
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "migrate_old_msg_date:EE:" + e.getMessage());
        }
        // ----- convert old messages which did not contain a sent timestamp -----


        // ----- convert filetransfer messages which did not contain a sent timestamp -----
        try
        {
            boolean need_migrate_old_ft_date = true;

            if (get_g_opts("MIGRATE_OLD_FT_DATE_done") != null)
            {
                if (get_g_opts("MIGRATE_OLD_FT_DATE_done").equals("true"))
                {
                    need_migrate_old_ft_date = false;
                }
            }

            if (need_migrate_old_ft_date == true)
            {
                orma.run_multi_sql(
                        "update Message set sent_timestamp_ms=rcvd_timestamp_ms," + "sent_timestamp=rcvd_timestamp" +
                        " where " + " sent_timestamp_ms='0'" + " and sent_timestamp='0'" + " and direction='0'" +
                        " and TRIFA_MESSAGE_TYPE ='1'");
                HelperGeneric.logI(TAG, "migrate_old_ft_date");

                // now remember that we did that, and don't do it again
                set_g_opts("MIGRATE_OLD_FT_DATE_done", "true");
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "migrate_old_ft_date:EE:" + e.getMessage());
        }
        // ----- convert filetransfer messages which did not contain a sent timestamp -----
    }

    /** Restore chat context before gallery/preview callbacks (onActivityResult runs before onResume). */
    void prepareFriendMediaSendContext()
    {
        if (!FavoritesChatHelper.isFavoritesChat(friend_pubkey) && friendnum < 0 && friendnum_prev >= 0)
        {
            friendnum = friendnum_prev;
        }
        message_list_activity = this;
        sync_outgoing_attachment_friend_pubkey();
        HelperGeneric.logI(TAG, "prepareFriendMediaSendContext:pubkey=" + outgoing_attachment_friend_pubkey
                + " favorites=" + FavoritesChatHelper.isFavoritesChat(outgoing_attachment_friend_pubkey));
    }

    private void sync_outgoing_attachment_friend_pubkey()
    {
        if ((friend_pubkey != null) && (friend_pubkey.length() > 2))
        {
            outgoing_attachment_friend_pubkey = friend_pubkey;
        }
    }

    void resolve_friend_for_chat()
    {
        if (FavoritesChatHelper.isFavoritesChat(friend_pubkey))
        {
            friendnum = -1;
            friendnum_prev = -1;
            return;
        }

        if ((friend_pubkey != null) && (friend_pubkey.length() > 2))
        {
            final long fn = HelperFriend.ensure_friend_in_tox_core(friend_pubkey);
            if (fn >= 0)
            {
                friendnum = fn;
                friendnum_prev = fn;
            }
        }
        else if (friendnum >= 0)
        {
            try
            {
                friend_pubkey = tox_friend_get_public_key__wrapper(friendnum);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    String get_friend_pubkey()
    {
        if ((friend_pubkey != null) && (friend_pubkey.length() > 2))
        {
            return friend_pubkey;
        }
        if (friendnum >= 0)
        {
            try
            {
                return tox_friend_get_public_key__wrapper(friendnum);
            }
            catch (Exception ignored)
            {
            }
        }
        return null;
    }

    static String resolve_outgoing_file_chat_pubkey()
    {
        if (message_list_activity != null)
        {
            final String pk = message_list_activity.get_friend_pubkey();
            if (pk != null && !pk.isEmpty())
            {
                return pk;
            }
        }
        if ((outgoing_attachment_friend_pubkey != null) && (outgoing_attachment_friend_pubkey.length() > 2))
        {
            return outgoing_attachment_friend_pubkey;
        }
        return null;
    }

    private void schedule_delayed_message_refresh()
    {
        if (mla_handler_s == null)
        {
            return;
        }

        final Runnable refresh = () -> {
            try
            {
                if (MainActivity.message_list_fragment != null)
                {
                    resolve_friend_for_chat();
                    if (friendnum >= 0 || FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()))
                    {
                        // KHANDAQ (ANR, 16.12.2026): the log and its "new" flags on the load's worker (read_front); the
                        // flags' write here on the main thread waited 1.6 s for a long write on an emulator.
                        MainActivity.message_list_fragment.update_all_messages_async(false, false, true);
                    }
                }
            }
            catch (Exception ignored)
            {
            }
        };

        mla_handler_s.postDelayed(refresh, 700);
        mla_handler_s.postDelayed(refresh, 2000);
    }

    static void cancelVoiceRecording()
    {
        ml_is_rec_ok = false;
        ml_is_recording = false;
        set_recording_pop_visibilty_s(false);
    }

    static void set_recording_pop_text_s(final String t)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (voiceRecordingUiHelper != null)
                    {
                        voiceRecordingUiHelper.setTimerText(t);
                    }
                }
                catch (Exception e)
                {
                }
            }
        };

        if (mla_handler_s != null)
        {
            mla_handler_s.post(myRunnable);
        }
    }

    /**
     * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): a level of the recorder, read on the timer's tick, for the
     * live wave of the recording bar; NONE (paused, stopped) adds no bar.
     */
    static void set_recording_pop_level_s(final float level)
    {
        final Handler handler = mla_handler_s;
        if (handler != null)
        {
            handler.post(() -> {
                if (voiceRecordingUiHelper != null)
                {
                    voiceRecordingUiHelper.addLevel(level);
                }
            });
        }
    }

    /** KHANDAQ (UX-1): the recording goes on hands-free: the bar shows its pause, and its button sends. */
    static void lock_voice_recording()
    {
        if (voiceRecordingUiHelper != null)
        {
            voiceRecordingUiHelper.setLockedUi(true);
        }
    }

    /**
     * KHANDAQ (UX-1): ends the recording, sent or dropped; one whose thread has not begun yet does not begin, as
     * nothing of it was recorded.
     */
    static void end_voice_recording(final boolean send)
    {
        if (ml_is_recording)
        {
            ml_is_rec_ok = send;
            ml_is_recording = false;
            set_recording_pop_visibilty_s(false);
        }
        else
        {
            voice_rec_abort = true;
        }
    }

    static void set_recording_pop_visibilty_s(final boolean visible)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (voiceRecordingUiHelper != null)
                    {
                        if (visible)
                        {
                            voiceRecordingUiHelper.show();
                        }
                        else
                        {
                            voiceRecordingUiHelper.hide();
                        }
                    }
                }
                catch (Exception e)
                {
                }
            }
        };

        if (mla_handler_s != null)
        {
            mla_handler_s.post(myRunnable);
        }
    }

    static void stop_friend_typing_indicator_s()
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (message_list_activity != null)
                    {
                        message_list_activity.set_friend_typing_indicator(0);
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "friend_typing_cb:EE.b:" + e.getMessage());
                }
            }
        };

        if (mla_handler_s != null)
        {
            mla_handler_s.post(myRunnable);
        }
    }

    static void stop_self_typing_indicator_s()
    {
        try
        {
            // HelperGeneric.logI(TAG, "stop_self_typing_indicator_s");
            android.os.Message m = new android.os.Message();
            m.what = 1;
            mla_handler_s.handleMessage(m);
        }
        catch (Exception e)
        {
            e.getMessage();
        }
    }

    void stop_self_typing_indicator()
    {
        if (global_typing == 1)
        {
            global_typing = 0;  // typing = 0
            try
            {
                // HelperGeneric.logI(TAG, "typing:fn#" + get_current_friendnum() + ":stop_self_typing_indicator");
                tox_self_set_typing(get_current_friendnum(), global_typing);
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "typing:fn#" + get_current_friendnum() + ":EE2.b" + e.getMessage());
            }
        }
    }

    private void setUpEmojiPopup()
    {

        //        .setOnEmojiClickedListener(new OnEmojiClickedListener()
        //        {
        //        @Override
        //        public void onEmojiClicked(@NonNull final Emoji emoji)
        //        {
        //            Log.d(TAG, "Clicked on emoji");
        //        }})

        final EmojiPopup.Builder emojiPopupBuilder = EmojiPopup.Builder.fromRootView(rootView).setOnEmojiBackspaceClickListener(
                new OnEmojiBackspaceClickListener()
                {
                    @Override
                    public void onEmojiBackspaceClick(View v)
                    {

                    }

                }).setOnEmojiPopupShownListener(new OnEmojiPopupShownListener()
        {
            @Override
            public void onEmojiPopupShown()
            {
                final Drawable d1 = AirChatPanel.emojiGlyph(MessageListActivity.this, true);

                insert_emoji.setImageDrawable(d1);
                // insert_emoji.setImageResource(R.drawable.about_icon_email);
            }
        }).setOnSoftKeyboardOpenListener(new OnSoftKeyboardOpenListener()
        {
            @Override
            public void onKeyboardOpen(@Px final int keyBoardHeight)
            {
                // Log.d(TAG, "Opened soft keyboard");
            }
        }).setOnEmojiPopupDismissListener(new OnEmojiPopupDismissListener()
        {
            @Override
            public void onEmojiPopupDismiss()
            {
                final Drawable d1 = AirChatPanel.emojiGlyph(MessageListActivity.this, false);

                insert_emoji.setImageDrawable(d1);
                // insert_emoji.setImageResource(R.drawable.emoji_ios_category_people);
            }
        }).setOnSoftKeyboardCloseListener(new OnSoftKeyboardCloseListener()
        {
            @Override
            public void onKeyboardClose()
            {
                // Log.d(TAG, "Closed soft keyboard");
            }
        });
        emojiPopup = AirUi.emojiPanelColors(this, emojiPopupBuilder).build(ml_new_message);
    }

    long get_current_friendnum()
    {
        return friendnum;
    }

    public void set_friend_status_icon()
    {
        update_friend_presence_status();
    }

    public void update_friend_presence_status()
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                apply_friend_presence_status_ui();
            }
        };
        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    public void set_friend_typing_indicator(final int typing)
    {
        friend_is_typing = (typing == 1);
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                // KHANDAQ (redesign, stage 2): "typing" is a word in the presence line, not animated dots.
                if (airPanel != null)
                {
                    airPanel.onTypingChanged();
                }
                else if (!friend_is_typing)
                {
                    apply_friend_presence_status_ui();
                }
            }
        };
        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    private void apply_friend_presence_status_ui()
    {
        if (airPanel != null)
        {
            // KHANDAQ (task 19A, MSG-22): the panel says it, in the line under the name.
            if (FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()))
            {
                if (ml_phone_icon != null)
                {
                    ml_phone_icon.setVisibility(View.GONE);
                }
                if (ml_video_icon != null)
                {
                    ml_video_icon.setVisibility(View.GONE);
                }
            }
            airPanel.requestUpdate();
            return;
        }
        if (ml_presence_status == null)
        {
            return;
        }
        if (FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()))
        {
            ml_presence_status.setText(getString(R.string.favorites_chat_subtitle));
            ml_presence_status.setVisibility(View.VISIBLE);
            ml_presence_status.setTextColor(ContextCompat.getColor(this, R.color.tg_chat_header_subtitle));
            if (ml_phone_icon != null)
            {
                ml_phone_icon.setVisibility(View.GONE);
            }
            if (ml_video_icon != null)
            {
                ml_video_icon.setVisibility(View.GONE);
            }
            return;
        }
        try
        {
            if (friend_is_typing)
            {
                return;
            }
            final FriendList fl = TrifaToxService.orma.selectFromFriendList().
                    tox_public_key_stringEq(tox_friend_get_public_key__wrapper(friendnum)).
                    toList().get(0);
            final String presence = HelperFriend.format_chat_presence_line(MessageListActivity.this, fl);
            ml_presence_status.setText(presence);
            ml_presence_status.setVisibility(presence.isEmpty() ? View.GONE : View.VISIBLE);
            if (HelperFriend.is_friend_presence_online(fl))
            {
                ml_presence_status.setTextColor(ContextCompat.getColor(this, R.color.tg_chat_header_presence_online));
            }
            else
            {
                ml_presence_status.setTextColor(ContextCompat.getColor(this, R.color.tg_chat_header_subtitle));
            }
        }
        catch (Exception e)
        {
            ml_presence_status.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onDestroy()
    {
        friend_is_typing = false;
        // KHANDAQ (MSG-13): nothing the search asked for runs after the chat.
        if (chatSearch != null)
        {
            chatSearch.close();
        }
        if (airPanel != null)
        {
            airPanel.onDestroy();
        }
        if (this == message_list_activity)
        {
            message_list_activity = null;
        }
        if ((outgoing_attachment_friend_pubkey != null)
                && outgoing_attachment_friend_pubkey.equals(friend_pubkey))
        {
            outgoing_attachment_friend_pubkey = null;
        }
        // KHANDAQ (leak): release the static reply-bar view refs if they still point at this Activity.
        ChatReplyPreviewController.unbind(ml_new_message);
        super.onDestroy();
    }

    void apply_chat_header()
    {
        if (airPanel != null)
        {
            // KHANDAQ (redesign, stage 2): the design's surface, inks and icons instead of the green bar.
            airPanel.styleHeader();
            return;
        }
        ChatBubbleUiHelper.apply_chat_header_theme(
                (Toolbar) findViewById(R.id.toolbar),
                (android.view.View) null,
                findViewById(R.id.ml_header_profile_tap),
                ml_maintext,
                ml_phone_icon,
                ml_video_icon,
                this);
    }

    static void notify_friend_profile_updated(long friendnum)
    {
        try
        {
            if (message_list_activity == null)
            {
                return;
            }

            if (message_list_activity.friendnum != friendnum)
            {
                return;
            }

            message_list_activity.refresh_chat_header();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    void refresh_chat_header()
    {
        resolve_friend_for_chat();
        if (FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()))
        {
            ml_maintext.setText(FavoritesChatHelper.displayName(this));
            apply_chat_header();
            apply_friend_presence_status_ui();
            // KHANDAQ (redesign, stage 2): the panel's tile replaces the round avatar.
            if (ml_avatar != null && airPanel == null)
            {
                ml_avatar.setVisibility(View.VISIBLE);
                FavoritesChatHelper.bindListAvatar(ml_avatar);
            }
            return;
        }

        final long fn = friendnum;
        final String header_pubkey = get_friend_pubkey();
        Thread t = new Thread()
        {
            @Override
            public void run()
            {
                if (fn >= 0)
                {
                    HelperFriend.sync_friend_name_from_tox(fn, main_get_friend(fn));
                }
                final String f_name = (header_pubkey != null) ?
                        HelperFriend.get_friend_name_from_pubkey(header_pubkey) :
                        HelperFriend.get_friend_name_from_num(fn);
                final String friend_pubkey = (header_pubkey != null) ? header_pubkey :
                        tox_friend_get_public_key__wrapper(fn);
                final String friend_pubkey_final = friend_pubkey;

                Runnable myRunnable = new Runnable()
                {
                    @Override
                    public void run()
                    {
                        apply_chat_header();
                        if (airPanel != null)
                        {
                            // KHANDAQ (redesign, stage 2): the panel names the person (a nickname
                            // first, as the list does) and draws the tile in place of the avatar.
                            airPanel.requestUpdate();
                            return;
                        }
                        ml_maintext.setText(f_name);
                        update_friend_presence_status();

                        if (ml_avatar == null)
                        {
                            return;
                        }

                        ml_avatar.setVisibility(View.VISIBLE);
                        // KHANDAQ (#3): header-sized avatar (38dp), NOT the 54dp chat-list size
                        ChatBubbleUiHelper.fill_chat_header_avatar(MessageListActivity.this,
                                friend_pubkey_final, f_name, ml_avatar);
                    }
                };

                if (main_handler_s != null)
                {
                    main_handler_s.post(myRunnable);
                }
            }
        };
        t.start();
    }

    public void set_friend_connection_status_icon()
    {
        update_friend_presence_status();
    }

    public void send_attatchment(View view)
    {
        HelperGeneric.logI(TAG, "send_attatchment:---start");
        stop_self_typing_indicator_s();

        // KHANDAQ (#17 + Figma attachments 2031:13703): teal-circle attachment chips (camera / video /
        // gallery) in a bottom sheet, replacing the plain text-list dialog. Same actions, on-brand look.
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet = AttachSheet.create(this);
        final View content = getLayoutInflater().inflate(R.layout.bottomsheet_attach, null);
        // KHANDAQ (X-1): Camera and Video only where the device has a camera.
        AttachSheet.showCameraWhereThereIsOne(this, content);
        // KHANDAQ (redesign v2, C04): the kit's glyphs in the action colour on the tint, and the close of the title.
        AttachSheet.styleOptions(this, content, sheet);
        content.findViewById(R.id.attach_chip_camera).setOnClickListener(v -> {
            sheet.dismiss();
            open_camera_capture(false);
        });
        content.findViewById(R.id.attach_chip_video).setOnClickListener(v -> {
            sheet.dismiss();
            open_camera_capture(true);
        });
        content.findViewById(R.id.attach_chip_gallery).setOnClickListener(v -> {
            sheet.dismiss();
            open_gallery_picker();
        });
        content.findViewById(R.id.attach_chip_file).setOnClickListener(v -> {
            sheet.dismiss();
            open_file_picker();
        });
        // KHANDAQ (#T2): share current location as a map bubble.
        content.findViewById(R.id.attach_chip_location).setOnClickListener(v -> {
            sheet.dismiss();
            share_current_location();
        });

        // KHANDAQ (Figma attachments 2031:13703; redesign v2, C04, W1 and W2): the row of recent device media above the
        // options, read off the main thread; nothing asks for the photos as the sheet opens, Gallery's own picker
        // needs no permission. KHANDAQ (19.12.2026): without the permission the tile "Show recent photos" stands at
        // the start of the row and asks when tapped (AttachSheet.offerRecent, RecentMediaAccess).
        AttachSheet.offerRecent(this, sheet, content, this::sendPickedMediaToPreview);

        sheet.setContentView(content);
        // KHANDAQ (tester 23.11): whole, not at the peek height, so nothing of it waits below the screen.
        AttachSheet.showWhole(sheet);
    }

    /** KHANDAQ (Figma attach grid): route 1..N picked media Uris into the existing send preview / send flow. */
    private void sendPickedMediaToPreview(final List<Uri> uris)
    {
        if (uris == null || uris.isEmpty())
        {
            return;
        }
        final long fn = get_current_friendnum();
        final Intent picked = new Intent();
        if (uris.size() == 1)
        {
            picked.setData(uris.get(0));
        }
        else
        {
            android.content.ClipData clip = android.content.ClipData.newRawUri("media", uris.get(0));
            for (int i = 1; i < uris.size(); i++)
            {
                clip.addItem(new android.content.ClipData.Item(uris.get(i)));
            }
            picked.setClipData(clip);
        }
        // the pickers reset this flag before launching; the grid path skipped it, so every
        // grid send AFTER the first one in a chat was silently dropped by the REQUEST_PREVIEW
        // double-delivery guard in onActivityResult (tester: «фото из сетки не отправляется»)
        mediaPreviewResultHandled = false;
        if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, picked,
                MediaSendPreviewHelper.TARGET_FRIEND, fn, null, true))
        {
            outgoingMediaPickerActive = true;
        }
        else
        {
            MediaSendPreviewHelper.dispatchAttachments(this, uris,
                    MediaSendPreviewHelper.TARGET_FRIEND, fn, null, true);
        }
    }

    private void open_gallery_picker()
    {
        // KHANDAQ (Figma): clean media picker — modern Photo Picker (no Video/Photos/Audio tabs) on
        // Android 13+, else a media-only document picker. onActivityResult handling is unchanged.
        Intent intent = MediaSendPreviewHelper.buildMediaPickerIntent(this);

        mediaPreviewResultHandled = false;
        outgoingMediaPickerActive = true;
        sync_outgoing_attachment_friend_pubkey();
        startActivityForResult(intent, MEDIAPICK_ID_001);
    }

    // KHANDAQ (Figma): "Файл" — the system document picker for any file type; the resulting Uri goes
    // straight through add_attachment (the same non-media send path a gallery pick falls back to).
    private void open_file_picker()
    {
        final Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        mediaPreviewResultHandled = false;
        outgoingMediaPickerActive = true;
        sync_outgoing_attachment_friend_pubkey();
        try
        {
            startActivityForResult(intent, FILEPICK_ID);
        }
        catch (Exception e)
        {
            outgoingMediaPickerActive = false;
            HelperGeneric.logI(TAG, "open_file_picker:EE:" + e.getMessage());
        }
    }

    private void open_camera_capture(final boolean video)
    {
        try
        {
            final java.io.File dir = new java.io.File(getExternalFilesDir(null), "tmpdir");
            if (!dir.exists())
            {
                dir.mkdirs();
            }

            final String name = (video ? "VID_" : "IMG_") + System.currentTimeMillis() + (video ? ".mp4" : ".jpg");
            final java.io.File outFile = new java.io.File(dir, name);
            final Uri outUri = androidx.core.content.FileProvider.getUriForFile(
                    this, KhandaqProviders.STD_FILE_PROVIDER, outFile);
            pending_camera_capture_uri = outUri;

            final Intent intent = new Intent(video ? MediaStore.ACTION_VIDEO_CAPTURE : MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, outUri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);

            if (intent.resolveActivity(getPackageManager()) == null)
            {
                AirComposerNotice.say(getString(R.string.attach_no_camera), false);
                return;
            }

            sync_outgoing_attachment_friend_pubkey();
            outgoingMediaPickerActive = true;
            startActivityForResult(intent, video ? CAMERA_VIDEO_ID : CAMERA_PHOTO_ID);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "open_camera_capture:EE:" + e.getMessage());
            AirComposerNotice.say(getString(R.string.attach_no_camera), false);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event)
    {
        // KHANDAQ (redesign, stage 2): Esc on a hardware keyboard closes the open dossier first.
        if (airPanel != null && airPanel.handleKey(event))
        {
            return true;
        }
        // Only a physical keyboard's Enter (or the IME's explicit send action) sends, and only from the field; the
        // soft keyboard's Enter falls through to the multi-line field as a line break. On any other view of the chat
        // Enter presses that view (accessibility A-09).
        if (ChatInputBarHelper.sendsFromField(event, getCurrentFocus(), ml_new_message))
        {
            send_message_onclick(null);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    public static void add_quote_message_text(final String quote_text)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (message_list_activity != null)
                    {
                        ChatReplyPreviewController.startReplyToPlainText(message_list_activity, quote_text);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    HelperGeneric.logI(TAG, "add_quote_message_text:EE01:" + e.getMessage());
                }
            }
        };

        if (mla_handler_s != null)
        {
            mla_handler_s.post(myRunnable);
        }
    }

    // KHANDAQ (#T2): fetch the current location once and send it as a "khandaq-location:LAT,LON"
    // message (wire-compatible with iOS). Requests the location permission on first use.
    void share_current_location()
    {
        // KHANDAQ (owner, 28.11): with only the approximate location allowed, the place sent is kilometres off; a share
        // asks once in a run for the exact one (ShareLocationHelper.shouldAskForPrecise), and its answer comes back here.
        if (!ShareLocationHelper.hasPermission(this) || ShareLocationHelper.shouldAskForPrecise(this))
        {
            ShareLocationHelper.requestPermission(this);
            return;
        }
        ShareLocationHelper.fetchOnce(this, new ShareLocationHelper.Callback()
        {
            @Override
            public void onLocation(final double latitude, final double longitude)
            {
                runOnUiThread(() -> {
                    // KHANDAQ (#T2): the fix can arrive up to 15s late — bail if the user already left.
                    if (isFinishing() || isDestroyed())
                    {
                        return;
                    }
                    final String pk = get_friend_pubkey();
                    if (pk != null && !pk.isEmpty())
                    {
                        // rawStandalone=true: never let an active edit/reply draft swallow or decorate the pin.
                        send_text_message(pk, HelperLocationMessage.encode(latitude, longitude), true);
                    }
                });
            }

            @Override
            public void onError(final String reason)
            {
                AirComposerNotice.say(getString(R.string.location_share_failed), true);
            }
        });
    }

    public void send_text_message(final String friend_pubkey, final String message)
    {
        send_text_message(friend_pubkey, message, false);
    }

    // KHANDAQ (#T2): rawStandalone=true sends `message` verbatim as a brand-new message, bypassing
    // edit-mode capture and reply-quote composition. Used for location pins so an active edit/reply
    // draft can't swallow the original message or decorate the "khandaq-location:LAT,LON" payload.
    public void send_text_message(final String friend_pubkey, final String message, final boolean rawStandalone)
    {
        // KHANDAQ (#9): edit mode — the send button SAVES the edit instead of sending a new message
        if (!rawStandalone && ChatReplyPreviewController.isEditActive())
        {
            final String newBody = HelperGeneric.normalize_chat_input_text(message);
            if (newBody == null || newBody.trim().isEmpty())
            {
                // KHANDAQ (task 24): a caption saved empty goes, for both, as Delete takes a text of ours.
                if (ChatReplyPreviewController.isCaptionEditActive())
                {
                    final com.zoffcc.applications.sorm.Message caption = ChatReplyPreviewController.consumeEditDirect();
                    // KHANDAQ (task 27): one of removed emoji alone came into the field empty: saved so, it is
                    // unchanged, never deleted (HelperMessageEdit.emptySaveRemoves).
                    if (caption != null && HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.directEditBody(caption.text)))
                    {
                        HelperMessageEdit.removeDirectCaption(this, caption);
                    }
                    // KHANDAQ (19.12.2026, as iOS): the draft the field held before the edit comes back.
                    ChatReplyPreviewController.giveBackDraft(ml_new_message);
                }
                return;
            }
            // KHANDAQ (owner, 28.11): a reply is corrected too. The words change, the reply header before them stays
            // byte for byte; the limit counts the words, 4096 characters, the header not counted (task 50,
            // docs/LONG-TEXTS.md 6.1). A note whose markup cannot be kept takes the words as its whole text, as before.
            final com.zoffcc.applications.sorm.Message edited = ChatReplyPreviewController.peekEditDirect();
            final String newText = HelperMessageEdit.savedDirectText(friend_pubkey, edited, newBody);
            if ((edited != null) && (newText != null)
                && HelperMessageEdit.isUnchangedBody(HelperMessageEdit.directEditBody(edited.text), newBody))
            {
                // The same words: the edit closes as after a save, and nothing is saved or sent; the draft the field
                // held before the edit comes back (clear).
                ChatReplyPreviewController.clear();
                return;
            }
            // KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md 3.2): Save asks the rule again on the row as it is now and
            // takes its way: a note here, at any length (Khandaq Testers 8253); a text that never left where it
            // waits, within a new message's limit; one that reached them as the packet (isDirectEditTooLong).
            // KHANDAQ (ANR, 16.12.2026): the Save runs on its own thread (HelperMessageEdit.SAVE_THREAD), and its
            // outcome comes here while this edit is open; it waited on the main thread for the queue of waiting texts
            // (AirChatPanel.UNSENT_LOCK) and the database.
            HelperMessageEdit.saveDirectEditLater(this, friend_pubkey, edited, newText, outcome -> {
                if (outcome == HelperMessageEdit.SaveOutcome.TOO_LONG)
                {
                    // KHANDAQ (task 50): by how many characters, as the counter under the field says it; the 1300
                    // bytes the old notice named are a limit of a group's edit now.
                    final AirConversationModel.TextCounter said = AirConversationModel.textCounter(newBody, 0, true);
                    AirComposerNotice.say((said != null) && (said.shows == AirConversationModel.TextCounter.Shows.OVER)
                                          ? getResources().getQuantityString(R.plurals.air_compose_chars_over_edit,
                                                                             said.n, said.n)
                                          : getString(R.string.chat_edit_too_long), false);
                    return; // edit mode stays active so the user can shorten the text
                }
                final com.zoffcc.applications.sorm.Message em = ChatReplyPreviewController.consumeEditDirect();
                if (outcome == HelperMessageEdit.SaveOutcome.SAVED)
                {
                    // KHANDAQ (19.12.2026, as iOS): the draft the field held before the edit comes back.
                    ChatReplyPreviewController.giveBackDraft(ml_new_message);
                }
                else if ((outcome == HelperMessageEdit.SaveOutcome.NO_WAY) && (em != null))
                {
                    // Nothing went, the edit ended: the field keeps the words, to send as a new message.
                    AirComposerNotice.say(getString(HelperMessageEdit.noWayReason(
                            HelperMessageEdit.directEditFacts(em, System.currentTimeMillis()))), false);
                }
                else
                {
                    AirComposerNotice.say(getString(R.string.chat_edit_failed), true);
                }
            });
            return;
        }

        final String body = rawStandalone ? message : HelperGeneric.normalize_chat_input_text(message);
        final String fullText = rawStandalone ? message : ChatReplyPreviewController.composeOutgoingText(body);
        // KHANDAQ (sounds, 29.11): a text or a location sent from the chat: message_out, once for all its parts.
        if ((fullText != null) && !fullText.isEmpty())
        {
            KhandaqSounds.messageSent();
        }
        // KHANDAQ (inbox #45): a location pin is not the field's text: the field keeps what is written in it.
        send_composed_text_message(this, rawStandalone ? null : this, friend_pubkey, body, fullText);
    }

    /**
     * KHANDAQ (0.2.56): the caption of media sent from the preview, once its files are queued
     * (MediaSendPreviewHelper.sendConfirmedMedia). It was composed at Send. It may go long after, with the
     * field of the chat on screen in use again, so nothing of a field is touched. On the main thread.
     */
    static void send_caption_text(final String friend_pubkey, final String body, final String fullText)
    {
        send_caption_text(friend_pubkey, body, fullText, null);
    }

    /**
     * KHANDAQ (owner task 4): an album's caption, with {@code captionId} its tag as its msgV3 id (MediaAlbum), kept by
     * its row and passed again at every resend; it wakes nobody, item 0 of its album did. Null sends a plain caption.
     * KHANDAQ (15.12.2026, inbox #171): so does the line of a forwarded file, with the tag of its line (ForwardLine).
     */
    static void send_caption_text(final String friend_pubkey, final String body, final String fullText,
                                  final String captionId)
    {
        send_composed_text_message(context_s, null, friend_pubkey, body, fullText,
                                   ForwardLine.isChosenTextId(captionId) ? captionId : null);
    }

    /**
     * A text as composed (a reply's header in front), sent to the person or stored as unsent.
     * KHANDAQ (0.2.56): composer is the chat whose field held the text; the field empties once it went, with
     * the draft, the emoji panel and the typing mark. Null for a caption (send_caption_text): no field is
     * touched, and its rows join the list only when the chat on screen is theirs.
     * KHANDAQ (inbox #45): the field gives the text up at once, and its parts are written on
     * DirectTextParts.SENDER. Written here, a text of 191 parts to someone offline kept the main thread about
     * 16 seconds, and Android offered to close the app. What is decided here, on the caller's thread, is
     * cheap: how the text is cut and the times of its parts.
     * KHANDAQ (owner task 4): {@code captionId}, an album caption's tag (send_caption_text), for a text that goes
     * as one message; null for any other.
     */
    private static void send_composed_text_message(final Context c, final MessageListActivity composer,
                                                   final String friend_pubkey, final String body,
                                                   final String fullText, final String captionId)
    {
        if ((fullText == null) || fullText.isEmpty())
        {
            return;
        }
        // KHANDAQ (QA live, F13): a reply's header opens the text. When the text goes as several messages,
        // the header stays in the first one.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 2.1): so do the header lines of a forward; neither counts towards the
        // 4096 characters of a message.
        final int replyHeadChars = (body != null) && (fullText.length() > body.length()) && fullText.endsWith(body)
                                   ? fullText.length() - body.length() : 0;
        final int headChars = (replyHeadChars > 0) ? replyHeadChars : MessageSplitter.forwardHeadChars(fullText);
        final boolean showInList = (composer != null) || is_chat_on_screen(friend_pubkey);
        // The jobs on DirectTextParts.SENDER keep neither the chat nor its field: the field's text came back
        // through give_back_unsent_text, which finds the chat on screen again.
        final Context app = (c != null) ? c.getApplicationContext() : context_s;
        final boolean fromField = composer != null;

        if (FavoritesChatHelper.isFavoritesChat(friend_pubkey))
        {
            // KHANDAQ (#14): Saved Messages are stored locally — no Tox per-message length limit, keep full text.
            final long rowId = FavoritesChatHelper.sendTextMessage(fullText, showInList, captionId);
            if (rowId <= 0)
            {
                AirComposerNotice.say(c.getString(R.string.dm_send_failed_friend), true);
                return;
            }

            if (composer != null)
            {
                HelperGeneric.clear_chat_input_field(ml_new_message);
                ChatDraftHelper.clear_friend_draft(friend_pubkey);
                if (composer.emojiPopup != null)
                {
                    composer.emojiPopup.dismiss();
                }
                stop_self_typing_indicator_s();
            }
            return;
        }

        // KHANDAQ (redesign, stage 2): nothing is refused for being offline. Before Tox runs, the text is
        // stored as unsent (message_id -1) without touching toxcore; the service loop sends it once the
        // node is up, as it does for a friend who is offline, and the tray shows it meanwhile.
        if (!is_tox_started)
        {
            // KHANDAQ (QA live, F13): a text longer than one message waits as several, one row each, as it
            // will go. It was cut to one message here, and its end was lost.
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): each message of up to 4096 characters waits whole for a friend
            // remembered as putting chunks together, else in parts of one Tox message each.
            final List<int[]> parts = MessageSplitter.rowRanges(fullText, headChars, TOX_MSGV3_MAX_MESSAGE_LENGTH,
                                                                DirectTextRoute.friend(friend_pubkey, -1L, false,
                                                                                       0L)::goesWhole);
            if (parts.isEmpty())
            {
                return;
            }
            // KHANDAQ (0.2.56): the parts a second apart, after the text sent to the person before; they go with
            // the whole seconds of these times, which the iPhone sorts by (DirectTextStamps).
            final long first_sent_timestamp = DirectTextStamps.OUTGOING.firstSentTimestamp(friend_pubkey, parts.size(),
                                                                                         System.currentTimeMillis());
            if (composer != null)
            {
                HelperGeneric.clear_chat_input_field(ml_new_message);
                ChatDraftHelper.clear_friend_draft(friend_pubkey);
                if (composer.emojiPopup != null)
                {
                    composer.emojiPopup.dismiss();
                }
            }
            // KHANDAQ (owner task 4): an album's caption keeps its tag while it waits, and wakes nobody.
            final String waitingCaptionId = (parts.size() == 1) ? captionId : null;
            DirectTextParts.SENDER.execute(() -> {
                final int failed = DirectTextParts.writeAll(fullText, parts, first_sent_timestamp,
                                                            (text, sent_timestamp, wakes) ->
                                                                    AirChatPanel.queueUnsentText(friend_pubkey, text,
                                                                                                 sent_timestamp,
                                                                                                 showInList,
                                                                                                 waitingCaptionId) > 0);
                if (failed >= 0)
                {
                    AirComposerNotice.say(app.getString(R.string.dm_send_failed_not_ready), true);
                    if (fromField)
                    {
                        give_back_unsent_text(friend_pubkey, DirectTextParts.unsentRest(fullText, body, parts, failed));
                    }
                }
            });
            return;
        }

        // KHANDAQ (#14): only truncate when the message can't be chunked. A long message to an ONLINE
        // friend is sent in FULL and split into lossless-packet chunks by MessageChunker (reassembled
        // on the other side, same gate as the send path); otherwise fall back to one length-capped Tox
        // message. Long messages used to arrive truncated because they were trimmed here before the
        // chunker ever saw them. Only a friend whose keepalive says it reassembles chunks gets them
        // (MessageChunker.canReassemble): iOS, desktop and older Android builds get the length-capped
        // message, as an offline friend does.
        // KHANDAQ (QA live, F13): to them a longer text now goes as several messages, each one a row of
        // its own, sent as one message always was (MessageSplitter); the length cap lost its end.
        final long chunkFriendNum = tox_friend_by_public_key__wrapper(friend_pubkey);
        final boolean friendOnline = (chunkFriendNum >= 0) &&
                (MainActivity.tox_friend_get_connection_status(chunkFriendNum)
                        != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value);
        // KHANDAQ (0.2.56): a text over what chunks carry (MessageChunker.canCarry) goes in parts too.
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): a text goes as messages of up to 4096 characters, each one row:
        // whole in chunks to that friend, whole and waiting for their keepalive while they are away or for 10 s from
        // their link when they are remembered as putting chunks together, else in parts of one Tox message each.
        final DirectTextRoute.Friend route = DirectTextRoute.friend(friend_pubkey, chunkFriendNum, friendOnline,
                                                                    System.currentTimeMillis());
        final List<int[]> parts = MessageSplitter.rowRanges(fullText, headChars, TOX_MSGV3_MAX_MESSAGE_LENGTH,
                                                            route::goesWhole);
        if (parts.isEmpty())
        {
            return;
        }

        // KHANDAQ (redesign, stage 2): no early return when our own node is offline any more (it was
        // dm_send_precheck_failure_reason). The send below fails with "friend offline", the text is
        // stored as unsent and waits in the tray; the service loop sends it when the link is back.
        wakeup_tox_thread();

        // KHANDAQ (0.2.56): each part a second after the one before, and the text after the last text sent to the
        // person: a part goes stamped with the whole seconds of its sent time, now and when it goes again, and the
        // iPhone sorts by them. Parts a tenth of a second apart shared a stamp and showed in any order there
        // (DirectTextStamps).
        final long first_sent_timestamp = DirectTextStamps.OUTGOING.firstSentTimestamp(friend_pubkey, parts.size(),
                                                                                     System.currentTimeMillis());
        if (composer != null)
        {
            HelperGeneric.clear_chat_input_field(ml_new_message);
            ChatDraftHelper.clear_friend_draft(friend_pubkey);
            if (composer.emojiPopup != null)
            {
                composer.emojiPopup.dismiss();
            }
            stop_self_typing_indicator_s();
        }
        // KHANDAQ (owner task 4): an album's caption goes with its tag when it goes as one message, and wakes nobody.
        final String partCaptionId = (parts.size() == 1) ? captionId : null;
        DirectTextParts.SENDER.execute(() -> {
            // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a file of ours still to be offered
            // waits for the offer, as words for a person who is away wait, and goes right after it (DirectCaptionHold).
            final int held = (partCaptionId == null)
                             ? DirectCaptionHold.writeIfFileWaits(friend_pubkey, fullText, parts, first_sent_timestamp,
                                                                  showInList)
                             : DirectCaptionHold.GOES_NOW;
            if (held != DirectCaptionHold.GOES_NOW)
            {
                if (held >= 0)
                {
                    AirComposerNotice.say(app.getString(R.string.dm_send_failed_not_ready), true);
                    if (fromField)
                    {
                        give_back_unsent_text(friend_pubkey, DirectTextParts.unsentRest(fullText, body, parts, held));
                    }
                }
                return;
            }
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1): while a whole text to the person waits for their keepalive, this
            // one or one written before, the text waits with it and goes after it, so they have them in their order.
            final int waits = DirectTextRoute.writeIfWholeWaits(friend_pubkey, fullText, parts, first_sent_timestamp,
                                                                showInList, partCaptionId);
            if (waits != DirectTextRoute.GOES_NOW)
            {
                if (waits >= 0)
                {
                    AirComposerNotice.say(app.getString(R.string.dm_send_failed_not_ready), true);
                    if (fromField)
                    {
                        give_back_unsent_text(friend_pubkey, DirectTextParts.unsentRest(fullText, body, parts, waits));
                    }
                }
                return;
            }
            // Other refusals than waiting speak up once for all the parts of a text.
            final boolean[] refusal_said = {false};
            final int failed = DirectTextParts.writeAll(fullText, parts, first_sent_timestamp,
                                                        (text, sent_timestamp, wakes) ->
                                                                send_text_part(app, friend_pubkey, text, sent_timestamp,
                                                                               wakes && (partCaptionId == null),
                                                                               showInList, refusal_said,
                                                                               partCaptionId));
            if ((failed >= 0) && fromField)
            {
                give_back_unsent_text(friend_pubkey, DirectTextParts.unsentRest(fullText, body, parts, failed));
            }
        });
    }

    /** As above, for a text with no album caption's tag. */
    private static void send_composed_text_message(final Context c, final MessageListActivity composer,
                                                   final String friend_pubkey, final String body,
                                                   final String fullText)
    {
        send_composed_text_message(c, composer, friend_pubkey, body, fullText, null);
    }

    /**
     * One part of a text, sent to toxcore and written as its row, on DirectTextParts.SENDER. False when the
     * person is not known: the text stops there, and the notice says so.
     * KHANDAQ (0.2.56): a friend who is offline is woken once for the text, by its last part; the other parts
     * start with their wakes spent (MessageSplitter.partWakes).
     */
    private static boolean send_text_part(final Context app, final String friend_pubkey, final String msg,
                                          final long sent_timestamp, final boolean wakes, final boolean showInList,
                                          final boolean[] refusal_said, final String captionId)
    {
        Message m = new Message();
        m.tox_friendpubkey = friend_pubkey;
        m.direction = 1; // msg sent
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.rcvd_timestamp = 0L;
        m.is_new = false; // own messages are always "not new"
        m.sent_timestamp = sent_timestamp;
        m.read = false;
        m.text = msg;
        m.msg_version = 0;
        m.resend_count = 0; // we have tried to resend this message "0" times
        m.sent_push = wakes ? 0 : TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS;
        // KHANDAQ (owner task 4): an album's caption keeps its tag, also when it cannot go now.
        m.msg_idv3_hash = (captionId != null) ? captionId : "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";

        MainActivity.send_message_result result = tox_friend_send_message_wrapper(friend_pubkey, 0, msg,
                                                                                  (m.sent_timestamp / 1000), wakes,
                                                                                  captionId);

        if (result == null)
        {
            AirComposerNotice.say(app.getString(R.string.dm_send_failed_friend), true);
            return false;
        }

        long res = result.msg_num;

        if (HelperFriend.is_dm_message_send_success(res))
        {
            m.resend_count = 1; // we sent the message successfully
            m.message_id = res;
        }
        else
        {
            m.resend_count = 0; // sending was NOT successfull
            m.message_id = -1;
            // KHANDAQ (redesign, stage 2): a message that waits for the person (or for our own link) is
            // not an error: the tray and the hint under the field say it. Other refusals still speak up,
            // once for all the parts of a text.
            if ((res != -3L) && !refusal_said[0] && HelperFriend.is_self_tox_connected_to_dht())
            {
                AirComposerNotice.say(HelperFriend.dm_send_failure_reason(res, friend_pubkey), true);
                refusal_said[0] = true;
            }
        }

        if (result.msg_v2)
        {
            m.msg_version = 1;
        }
        else
        {
            m.msg_version = 0;
        }

        if ((result.msg_hash_hex != null) && (!result.msg_hash_hex.equalsIgnoreCase("")))
        {
            // msgV2 message -----------
            m.msg_id_hash = result.msg_hash_hex;
            // msgV2 message -----------
        }

        if ((result.msg_hash_v3_hex != null) && (!result.msg_hash_v3_hex.equalsIgnoreCase("")))
        {
            // msgV3 message -----------
            m.msg_idv3_hash = result.msg_hash_v3_hex;
            // msgV3 message -----------
        }

        if ((result.raw_message_buf_hex != null) && (!result.raw_message_buf_hex.equalsIgnoreCase("")))
        {
            // save raw message bytes of this v2 msg into the database
            // we need it if we want to resend it later
            m.raw_msgv2_bytes = result.raw_message_buf_hex;
        }

        long row_id = insert_into_message_db(m, showInList);
        m.id = row_id;

        if (wakes && !HelperFriend.is_dm_message_send_success(res))
        {
            // KHANDAQ (NOT-03, docs/WAKE.md section 3): the text waits: the plan wakes them when it should.
            WakeService.get().poke();
        }
        return true;
    }

    /** KHANDAQ (0.2.56): whether this person's chat is the one on screen, its list showing. */
    static boolean is_chat_on_screen(final String friend_pubkey)
    {
        final MessageListActivity chat = message_list_activity;
        return (chat != null) && (friend_pubkey != null) && (MainActivity.message_list_fragment != null)
               && friend_pubkey.equalsIgnoreCase(chat.get_friend_pubkey());
    }

    /**
     * KHANDAQ (QA live, F13): part failed of a text that goes as several messages. The parts before it are
     * in the chat, so the rest comes back instead of the whole text, which would send them twice.
     * KHANDAQ (inbox #45): the field gave the text up at Send, so a refused first part comes back too (its
     * words, without a reply's header). It goes in front of anything written since: into the field when the
     * person's chat is on screen, else into their draft. From the sender thread; the field is touched on the
     * main thread.
     */
    private static void give_back_unsent_text(final String friend_pubkey, final String rest)
    {
        if ((rest == null) || rest.isEmpty())
        {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            if (is_chat_on_screen(friend_pubkey) && (ml_new_message != null))
            {
                final String text = DirectTextParts.inFrontOf(rest, String.valueOf(ml_new_message.getText()));
                ml_new_message.setText(text);
                ml_new_message.setSelection(Math.min(rest.length(), ml_new_message.length()));
            }
            else
            {
                ChatDraftHelper.save_friend_draft(friend_pubkey, DirectTextParts.inFrontOf(
                        rest, ChatDraftHelper.load_friend_draft(friend_pubkey)));
            }
        });
    }

    /* HINT: send a message to a friend */
    synchronized public void send_message_onclick(View view)
    {
        // HelperGeneric.logI(TAG, "send_message_onclick:---start");
        try
        {
            resolve_friend_for_chat();

            final String normalized = HelperGeneric.normalize_chat_input_text(ml_new_message.getText().toString());
            // KHANDAQ (task 24): a caption saved empty goes (send_text_message takes it away, with packet 187 to a
            // person, here only in Saved Messages). An empty field returned before it got there, so the caption stayed
            // and the edit with it (the emulator, 07.12.2026); a group's Send saves the edit first.
            if (normalized.isEmpty() && ChatReplyPreviewController.isCaptionEditActive())
            {
                final String pk = get_friend_pubkey();
                if ((pk != null) && !pk.isEmpty())
                {
                    send_text_message(pk, normalized);
                }
                return;
            }
            if (!normalized.isEmpty())
            {
                final String pk = get_friend_pubkey();
                if ((pk == null) || pk.isEmpty())
                {
                    AirComposerNotice.say(getString(R.string.dm_send_failed_friend), true);
                    return;
                }
                if (FavoritesChatHelper.isFavoritesChat(pk))
                {
                    send_text_message(pk, normalized);
                    return;
                }
                if (friendnum < 0)
                {
                    final long fn = HelperFriend.ensure_friend_in_tox_core(pk);
                    if (fn >= 0)
                    {
                        friendnum = fn;
                        friendnum_prev = fn;
                    }
                }
                send_text_message(pk, normalized);
            }
            else if (friendnum < 0)
            {
                AirComposerNotice.say(getString(R.string.dm_send_failed_friend), true);
            }
            else if (view != null)
            {
                send_attatchment(view);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        // HelperGeneric.logI(TAG,"send_message_onclick:---end");
    }

    static long add_attachment_and_get_message_id(final Context c, final Intent data,
                                                  final long friendnum_local, final boolean activity_friend_num)
    {
        return add_attachment_and_get_message_id(c, data, friendnum_local, activity_friend_num, true);
    }

    static long add_attachment_and_get_message_id(final Context c, final Intent data,
                                                  final long friendnum_local, final boolean activity_friend_num,
                                                  final boolean startTransferImmediately)
    {
        try
        {
            if ((data == null) || (data.getData() == null))
            {
                return -1L;
            }

            String fileName = null;

            try
            {
                DocumentFile documentFile = DocumentFile.fromSingleUri(c, data.getData());
                if (documentFile != null)
                {
                    fileName = documentFile.getName();
                }

                ContentResolver cr = c.getApplicationContext().getContentResolver();
                Cursor metaCursor = cr.query(data.getData(), null, null, null, null);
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
                                            fileName = metaCursor.getString(j);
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

            final String fileName_ = HelperFiletransfer.resolve_attachment_display_name(c, data.getData(), fileName);
            if (fileName_ == null)
            {
                return -1L;
            }

            long friendnum = friendnum_local;
            if (activity_friend_num)
            {
                if (MainActivity.message_list_activity == null)
                {
                    return -1L;
                }
                if (!FavoritesChatHelper.isFavoritesChat(
                        MainActivity.message_list_activity.get_friend_pubkey())
                        && MainActivity.message_list_activity.get_current_friendnum() == -1)
                {
                    return -1L;
                }
                friendnum = MainActivity.message_list_activity.get_current_friendnum();
            }

            return add_outgoing_file(c, friendnum, data.getData().toString(), fileName_, data.getData(), 0, false,
                                     activity_friend_num, false, startTransferImmediately);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_attachment_and_get_message_id:EE:" + e.getMessage());
            return -1L;
        }
    }

    static long add_attachment_from_uri(final Context c, final Uri uri, final long friendnum_local,
                                        final boolean activity_friend_num, final boolean startTransferImmediately)
    {
        if (uri == null)
        {
            return -1L;
        }
        final Intent single = new Intent();
        single.setData(uri);
        single.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return add_attachment_and_get_message_id(c, single, friendnum_local, activity_friend_num,
                startTransferImmediately);
    }

    static void add_attachment(Context c, Intent data, Intent orig_intent, long friendnum_local, boolean activity_friend_num)
    {
        HelperGeneric.logI(TAG, "add_attachment:001");

        // KHANDAQ (10.12.2026): a person chosen outside their conversation (a share, Send in a personal chat of a
        // group's send) whom toxcore does not hold has no friend number, and the file cannot go. It went nowhere
        // without a word, or could go into Saved Messages while that chat stood open behind (add_outgoing_file takes
        // the chat on screen for a send that names no friend). It counts as refused in its Send and is said under the
        // field of the conversation that opens next, in the words of the branch below.
        if (!activity_friend_num && (friendnum_local < 0))
        {
            HelperGeneric.logI(TAG, "add_attachment:no friendnum");
            OutgoingFilePreparation.ACTIVE.refuseFile();
            AirComposerNotice.sayOnReturn(c.getString(R.string.air_file_prepare_failed), true);
            return;
        }

        try
        {
            String fileName = null;

            try
            {
                DocumentFile documentFile = DocumentFile.fromSingleUri(c, data.getData());

                fileName = documentFile.getName();
                // HelperGeneric.logI(TAG, "file_attach_for_send:documentFile:fileName=" + fileName);
                // HelperGeneric.logI(TAG, "file_attach_for_send:documentFile:fileLength=" + documentFile.length());

                ContentResolver cr = c.getApplicationContext().getContentResolver();
                Cursor metaCursor = cr.query(data.getData(), null, null, null, null);
                if (metaCursor != null)
                {
                    try
                    {
                        if (metaCursor.moveToFirst())
                        {
                            String file_path = metaCursor.getString(0);
                            // HelperGeneric.logI(TAG, "file_attach_for_send:metaCursor_path:fp=" + file_path);
                            // HelperGeneric.logI(TAG, "file_attach_for_send:metaCursor_path:column names=" +
                            //            metaCursor.getColumnNames().length);
                            int j;
                            for (j = 0; j < metaCursor.getColumnNames().length; j++)
                            {
                                // HelperGeneric.logI(TAG, "file_attach_for_send:metaCursor_path:column name=" +
                                //           metaCursor.getColumnName(j));
                                // HelperGeneric.logI(TAG,
                                //       "file_attach_for_send:metaCursor_path:column data=" + metaCursor.getString(j));
                                if (metaCursor.getColumnName(j).equals(DocumentsContract.Document.COLUMN_DISPLAY_NAME))
                                {
                                    if (metaCursor.getString(j) != null)
                                    {
                                        if (metaCursor.getString(j).length() > 0)
                                        {
                                            fileName = metaCursor.getString(j);
                                            // HelperGeneric.logI(TAG, "file_attach_for_send:filename new=" + fileName);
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

            // KHANDAQ (owner task 4): an album's item goes with its distinct name and its tagged id (MediaAlbumSend).
            final String fileName_ = MediaAlbumSend.nameFor(
                    data, HelperFiletransfer.resolve_attachment_display_name(c, data.getData(), fileName));
            final String[] album_item = {MediaAlbumSend.itemIdOf(data), null};
            // KHANDAQ (MED-25): a file the person chose goes as a file when the send below runs later (OutgoingMedia).
            final java.util.Set<String> as_files = OutgoingMedia.asFilesNow();

            if (fileName_ != null)
            {
                if (activity_friend_num)
                {
                    if (c instanceof MessageListActivity)
                    {
                        ((MessageListActivity) c).prepareFriendMediaSendContext();
                    }

                    final Runnable dispatchOutgoing = () ->
                    {
                        try
                        {
                            final String chatPubkey = resolve_outgoing_file_chat_pubkey();
                            final boolean favoritesChat = FavoritesChatHelper.isFavoritesChat(chatPubkey);
                            long fn = -1L;
                            if (!favoritesChat)
                            {
                                if (MainActivity.message_list_activity != null)
                                {
                                    fn = MainActivity.message_list_activity.get_current_friendnum();
                                }
                                if (fn < 0)
                                {
                                    HelperGeneric.logI(TAG, "add_outgoing_file:no friendnum pubkey=" + chatPubkey);
                                    // KHANDAQ (10.12.2026): a chat that names no friend of toxcore had the file go
                                    // nowhere without a word, and the caption of its Send go alone, as a text. The
                                    // file counts as one that failed (the caption stays with it), and it is said.
                                    OutgoingFilePreparation.ACTIVE.refuseFile();
                                    AirComposerNotice.say(c.getString(R.string.air_file_prepare_failed), true);
                                    return;
                                }
                            }

                            HelperGeneric.logI(TAG, "add_outgoing_file:dispatch favorites=" + favoritesChat
                                    + " fn=" + fn + " file=" + fileName_);
                            final long send_fn = fn;
                            OutgoingMedia.sendingAsFiles(as_files, () -> MediaAlbumSend.writing(album_item,
                                    () -> add_outgoing_file(c, send_fn, data.getData().toString(), fileName_,
                                                            data.getData(), 0, false, activity_friend_num, false)));
                        }
                        catch (Exception e)
                        {
                            HelperGeneric.logI(TAG, "add_outgoing_file:dispatch:EE:" + e.getMessage());
                        }
                    };

                    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                    {
                        dispatchOutgoing.run();
                    }
                    else if (main_handler_s != null)
                    {
                        main_handler_s.post(dispatchOutgoing);
                    }
                    else
                    {
                        new Thread(dispatchOutgoing).start();
                    }
                }
                else
                {
                    add_outgoing_file(c, friendnum_local, data.getData().toString(), fileName_, data.getData(), 0, false,
                                      activity_friend_num, false);
                }
            }
            else
            {
                HelperGeneric.logI(TAG, "add_attachment:no filename uri="
                        + (data != null && data.getData() != null ? data.getData() : "null"));
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "select_file:22:EE1:" + e.getMessage());
        }
    }

    // KHANDAQ (#12): any picker we launch from the chat (file/camera/gallery/audio) briefly sends
    // us to the background; suppress the app-lock for that single return so it doesn't demand a PIN.
    @Override
    public void startActivityForResult(Intent intent, int requestCode)
    {
        AppLockHelper.suppressNextLock();
        super.startActivityForResult(intent, requestCode);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        HelperGeneric.logI(TAG, "onActivityResult:requestCode=" + requestCode + " resultCode=" + resultCode);

        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == ChatGalleryReturn.REQUEST_CODE)
        {
            on_gallery_result(resultCode, data);
            return;
        }

        if (requestCode == MEDIAPICK_ID_001 || requestCode == MediaSendPreviewHelper.REQUEST_PREVIEW
                || requestCode == CAMERA_PHOTO_ID || requestCode == CAMERA_VIDEO_ID
                || requestCode == FILEPICK_ID)
        {
            outgoingMediaPickerActive = false;
            prepareFriendMediaSendContext();
        }

        // KHANDAQ (#17): a captured photo/video lands at the URI we passed to the camera (data is null
        // for capture intents) — send it through the same media path as a gallery pick.
        // KHANDAQ (testers' ideas, 0.2.67): through the same preview too, with its caption and Send: a shot
        // went the moment the camera closed, so a wrong one could not be held back.
        if ((requestCode == CAMERA_PHOTO_ID || requestCode == CAMERA_VIDEO_ID) && resultCode == Activity.RESULT_OK)
        {
            final Uri captured = pending_camera_capture_uri;
            pending_camera_capture_uri = null;
            if (captured != null)
            {
                sendPickedMediaToPreview(java.util.Collections.singletonList(captured));
            }
            return;
        }

        if (requestCode == CallingWaitingActivity_ID)
        {
            HelperGeneric.logI(TAG, "friend_to_call:CallingWaitingActivity_ID returned");
            if (resultCode == Activity.RESULT_OK)
            {
                HelperGeneric.logI(TAG, "friend_to_call came online, call him now ...");
                try
                {
                    friendnum = tox_friend_by_public_key__wrapper(data.getStringExtra("friendnum_pk"));
                    HelperGeneric.logI(TAG, "friend_to_call:friendnum=" + friendnum + " friendnum_prev=" + friendnum_prev + " pk=" +
                               data.getStringExtra("friendnum_pk"));
                    friendnum_prev = friendnum;
                    start_call_to_friend_real(null);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        else if (requestCode == MEDIAPICK_ID_001 && resultCode == Activity.RESULT_OK)
        {
            if (data == null)
            {
                return;
            }

            final List<Uri> pickedUris = MediaSendPreviewHelper.collectUris(data);
            MediaSendPreviewHelper.persistUriPermissions(this, pickedUris);

            if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, data,
                    MediaSendPreviewHelper.TARGET_FRIEND, friendnum, null, true))
            {
                outgoingMediaPickerActive = true;
                return;
            }

            if (pickedUris.isEmpty())
            {
                add_attachment(this, data, data, -1, true);
                // KHANDAQ (sounds, 29.11): one file sent: message_out (dispatchAttachments plays it for a batch).
                KhandaqSounds.messageSent();
            }
            else
            {
                MediaSendPreviewHelper.dispatchAttachments(this, pickedUris,
                        MediaSendPreviewHelper.TARGET_FRIEND, friendnum, null, true);
            }
        }
        else if (requestCode == FILEPICK_ID && resultCode == Activity.RESULT_OK)
        {
            if (data != null && data.getData() != null)
            {
                MediaSendPreviewHelper.persistUriPermissions(this,
                        java.util.Collections.singletonList(data.getData()));

                // KHANDAQ (#171): an image/video picked via «Файл» goes through the same caption
                // preview as a gallery pick (tester feedback: no way to caption a photo sent as a
                // file). Non-media documents still send as-is — launchPreviewIfNeeded declines them.
                // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): what File picks is a file, sent byte for byte, a
                // photo or a video through the preview too, unless it is edited there.
                if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, data,
                        MediaSendPreviewHelper.TARGET_FRIEND, friendnum, null, true, true))
                {
                    outgoingMediaPickerActive = true;
                    return;
                }

                // KHANDAQ (testers' ideas, 0.2.67): a document is asked about first, with its name and size.
                AirFileSendQuestion.ask(this, data.getData(), () -> {
                    prepareFriendMediaSendContext();
                    // KHANDAQ (MED-25): a document chosen with File goes byte for byte, whatever it holds.
                    OutgoingMedia.sendingAsFiles(java.util.Collections.singleton(data.getData()), () -> {
                        add_attachment(this, data, data, -1, true);
                    });
                    KhandaqSounds.messageSent();
                });
            }
        }
        else if (requestCode == MediaSendPreviewHelper.REQUEST_PREVIEW && resultCode == Activity.RESULT_OK)
        {
            if (mediaPreviewResultHandled)
            {
                return;
            }
            mediaPreviewResultHandled = true;
            MediaSendPreviewHelper.handlePreviewResult(this, data,
                    MediaSendPreviewHelper.TARGET_FRIEND, friendnum, null, true);
        }
    }

    static class outgoing_file_wrapped
    {
        String filepath_wrapped = null;
        String filename_wrapped = null;
        long file_size_wrapped = -1;
    }

    // KHANDAQ (ANR): serial background executor for the outgoing-file VFS copy (a plain java.io copy of
    // up to ~200MB), so sending a large photo/video no longer freezes the UI thread. Single-thread keeps
    // per-send disk ordering and avoids disk thrash on multi-select.
    // KHANDAQ (task 14): the copies into Saved Messages run on it too (SavedMessagesCopy), so a caption that waits
    // for the copies of its send (after_outgoing_file_preparations) comes after its files there as well.
    private static final java.util.concurrent.ExecutorService OUTGOING_COPY_EXEC = SavedMessagesCopy.OUTGOING_COPIES;
    // KHANDAQ (0.2.56): where a copy's progress and end go. All on the main looper: posts there keep their
    // order, which after_outgoing_file_preparations relies on.
    private static final Handler OUTGOING_FILE_MAIN = new Handler(Looper.getMainLooper());

    // KHANDAQ (ANR): shared tail of the small-file send path — build the Filetransfer + Message rows and
    // kick the transfer. MUST run on the main thread (inserts touch the RecyclerView; finish_...enqueue
    // does the native tox_file_send). Called synchronously for real-file sources (voice — the caller
    // deletes the source right after). Returns the new message id.
    private static long finish_outgoing_file_after_copy(final Context c, final long friendnum,
            final outgoing_file_wrapped ofw, final boolean update_message_view,
            final boolean startTransferImmediately)
    {
        final long new_msg_id = insert_outgoing_file_rows(c, friendnum, ofw, update_message_view, false).id;
        finish_outgoing_file_enqueue(new_msg_id, update_message_view, startTransferImmediately);
        return new_msg_id;
    }

    /**
     * The Filetransfer and Message rows of an outgoing file copied into the outgoing folder; the message's id
     * is -1 when its row could not be written.
     * KHANDAQ (0.2.56): preparing, for a copy that is still being written (prepare_outgoing_file).
     */
    private static Message insert_outgoing_file_rows(final Context c, final long friendnum,
                                                     final outgoing_file_wrapped ofw,
                                                     final boolean update_message_view, final boolean preparing)
    {
        Filetransfer f = new Filetransfer();
        f.tox_public_key_string = tox_friend_get_public_key__wrapper(friendnum);
        f.direction = TRIFA_FT_DIRECTION_OUTGOING.value;
        f.file_number = -1; // add later when we actually have the number
        f.kind = TOX_FILE_KIND_DATA.value;
        f.state = TOX_FILE_CONTROL_PAUSE.value;
        f.path_name = ofw.filepath_wrapped;
        f.file_name = ofw.filename_wrapped;
        f.filesize = ofw.file_size_wrapped;
        f.ft_accepted = false;
        f.ft_outgoing_started = false;
        f.current_position = 0;
        f.storage_frame_work = false;

        long ft_id = insert_into_filetransfer_db(f);
        f.id = ft_id;

        // add FT message to UI
        Message m = new Message();

        m.tox_friendpubkey = tox_friend_get_public_key__wrapper(friendnum);
        m.direction = 1; // msg outgoing
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.filetransfer_id = ft_id;
        m.filedb_id = -1;
        m.state = TOX_FILE_CONTROL_PAUSE.value;
        m.ft_accepted = false;
        m.ft_outgoing_started = false;
        m.ft_outgoing_queued = false;
        m.ft_outgoing_preparing = preparing;
        m.filename_fullpath = new java.io.File(ofw.filepath_wrapped + "/" + ofw.filename_wrapped).getAbsolutePath();
        // KHANDAQ (0.2.56): the files of one Send are written one right after the other now, not after their
        // copies; each gets a later sent time than the one before, which keeps their order in the chat and in
        // the transfer queue.
        m.sent_timestamp = preparing ? OutgoingFilePreparation.ACTIVE.sentTimestamp(System.currentTimeMillis())
                                     : System.currentTimeMillis();
        m.text = HelperFiletransfer.buildOutgoingFileMessageText(c, ofw.filename_wrapped, ofw.file_size_wrapped);
        m.storage_frame_work = false;
        m.sent_push = 0;
        album_item_row(m);
        m.is_new = false; // no notification for outgoing filetransfers
        m.filetransfer_kind = TOX_FILE_KIND_DATA.value;
        // KHANDAQ (owner, 28.11): the first file sent with the reply bar open answers what the bar quotes.
        m.reply_header = HelperFileReply.takeForDirectFile(m.tox_friendpubkey);

        long new_msg_id = insert_into_message_db(m, update_message_view);
        m.id = new_msg_id;

        f.message_id = new_msg_id;
        update_filetransfer_db_full(f);
        return m;
    }

    /**
     * KHANDAQ (0.2.56): a picked file whose copy for sending is made in the background. The owner sent a large
     * video from the gallery: for a long time nothing showed, then the message came, because its entry was
     * made only after the copy. Now the entry stands from Send on: its rows are written at once, flagged
     * ft_outgoing_preparing and naming the copy's reserved place (empty until the copy is complete), and the
     * copy runs on OUTGOING_COPY_EXEC with a bar and a Cancel of its own (AirFileEntry). Once the copy is
     * complete the flag goes and the transfer is queued (end_prepared_outgoing_file); no transfer starts from
     * a row that has it (OutgoingFilePreparation.isReadyToOffer). MUST run on the main thread. Returns the new
     * message id, or -1 when nothing was made.
     */
    private static long prepare_outgoing_file(final Context c, final long friendnum, final String filepath,
                                              final String filename, final long file_size,
                                              final boolean update_message_view,
                                              final boolean startTransferImmediately)
    {
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): no room for the copy is said before anything is written.
        if (OutgoingFileLimit.tellIfNoSpace(c, filename, file_size, SD_CARD_FILES_OUTGOING_WRAPPER_DIR, false))
        {
            return -1L;
        }
        final File copy;
        try
        {
            copy = HelperFiletransfer.claim_outgoing_copy(SD_CARD_FILES_OUTGOING_WRAPPER_DIR,
                                                           HelperFiletransfer.outgoing_copy_prefix(filepath),
                                                           filename);
        }
        catch (Exception e)
        {
            // KHANDAQ (task 14): no place for the copy (a full storage, a folder it may not write) is said, as for a
            // group file: the sound of a send had played and nothing came into the chat.
            HelperGeneric.logI(TAG, "prepare_outgoing_file:claim:EE:" + e.getMessage());
            AirComposerNotice.say(c.getString(R.string.air_file_prepare_failed), true);
            return -1L;
        }
        if (copy == null)
        {
            HelperGeneric.logI(TAG, "prepare_outgoing_file:no place for the copy");
            AirComposerNotice.say(c.getString(R.string.air_file_prepare_failed), true);
            return -1L;
        }

        final outgoing_file_wrapped ofw = new outgoing_file_wrapped();
        ofw.filepath_wrapped = copy.getParentFile().getAbsolutePath();
        // The name as made safe for the copy (outgoing_copy_file_name): the copy lies under it and goes out with it.
        ofw.filename_wrapped = copy.getName();
        ofw.file_size_wrapped = file_size;
        final Message m = insert_outgoing_file_rows(c, friendnum, ofw, update_message_view, true);
        if (m.id <= 0L)
        {
            HelperGeneric.logI(TAG, "prepare_outgoing_file:no row");
            HelperFiletransfer.delete_filetransfers_from_id(m.filetransfer_id);
            HelperFiletransfer.delete_outgoing_copy(copy.getAbsolutePath());
            return -1L;
        }

        final OutgoingFilePreparation.Job job = OutgoingFilePreparation.ACTIVE.begin(m.id, file_size);
        final Context app = c.getApplicationContext();
        // KHANDAQ (MED-25, docs/MEDIA-METADATA.md): taken now, on the thread of the send: whether it goes as a file the
        // person chose (OutgoingMedia.sendingAsFiles), and whether it is a circle, whose name stays.
        final OutgoingFilePreparation.Finish finish = OutgoingMedia.finish(
                app, filepath, filename, OutgoingMedia.goesAsFile(filepath),
                VideoMessages.readTag(MediaAlbumSend.writingItemId()) != null);
        OUTGOING_COPY_EXEC.execute(
                () -> copy_prepared_outgoing_file(app, job, filepath, filename, copy, finish, update_message_view,
                                                  startTransferImmediately));
        return m.id;
    }

    /** KHANDAQ (0.2.56): the copy of a prepared outgoing file, on OUTGOING_COPY_EXEC; its end always goes to the main thread. */
    private static void copy_prepared_outgoing_file(final Context app, final OutgoingFilePreparation.Job job,
                                                    final String filepath, final String filename, final File copy,
                                                    final OutgoingFilePreparation.Finish finish,
                                                    final boolean update_message_view,
                                                    final boolean startTransferImmediately)
    {
        OutgoingFilePreparation.Result result =
                new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.FAILED, 0L);
        long tooLarge = -1L;
        boolean empty = false;
        try
        {
            if (job.isCancelled())
            {
                result = new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.CANCELLED, 0L);
            }
            else
            {
                // KHANDAQ (task 14): the bytes are counted, so that a file whose provider gave a size under the cap,
                // or none, and that turns out over it says its size, as a group file does (GroupOutgoingCopy).
                try (GroupOutgoingCopy.CountingInput in = GroupOutgoingCopy.CountingInput.of(
                        HelperFiletransfer.open_outgoing_copy_source(filepath, filename)))
                {
                    if (in != null)
                    {
                        final OutgoingFilePreparation.ProgressThrottle throttle =
                                new OutgoingFilePreparation.ProgressThrottle();
                        result = OutgoingFilePreparation.copy(
                                in, OutgoingFilePreparation.partFileFor(copy, job.messageId), copy,
                                FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL, job, bytes -> {
                                    if (throttle.due(android.os.SystemClock.uptimeMillis()))
                                    {
                                        OUTGOING_FILE_MAIN.post(() -> redraw_prepared_outgoing_file(job.messageId));
                                    }
                                }, finish);
                        if ((result.outcome == OutgoingFilePreparation.Outcome.FAILED)
                            && (in.count > FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL))
                        {
                            tooLarge = in.sizeToEnd(job);
                        }
                        empty = in.ended && (in.count == 0L);
                    }
                }
            }
        }
        catch (Throwable t)
        {
            // Opening the picked file failed, or closing it after the copy: the result says which.
            HelperGeneric.logI(TAG, "copy_prepared_outgoing_file:EE:" + t.getMessage());
        }
        HelperGeneric.logI(TAG, "copy_prepared_outgoing_file:mid=" + job.messageId + " " + result.outcome + " bytes="
                                + result.bytes + " over=" + tooLarge);
        final OutgoingFilePreparation.Result end = result;
        final long tooLargeBytes = tooLarge;
        final boolean emptyFile = empty;
        OUTGOING_FILE_MAIN.post(() -> end_prepared_outgoing_file(app, job, copy, end, filepath, filename,
                                                                 tooLargeBytes, emptyFile, update_message_view,
                                                                 startTransferImmediately));
    }

    /**
     * KHANDAQ (0.2.56): the end of a prepared outgoing file's copy, on the main thread. A complete copy whose
     * entry still waits for it is queued for the transfer. Any other end (Cancel, a failed copy, the entry
     * deleted meanwhile) removes what there is of the copy and the entry; a failed one says so.
     */
    private static void end_prepared_outgoing_file(final Context app, final OutgoingFilePreparation.Job job,
                                                   final File copy, final OutgoingFilePreparation.Result result,
                                                   final String filepath, final String filename,
                                                   final long tooLargeBytes,
                                                   final boolean emptyFile, final boolean update_message_view,
                                                   final boolean startTransferImmediately)
    {
        OutgoingFilePreparation.ACTIVE.end(job.messageId);
        Message m = null;
        try
        {
            final List<Message> rows = orma.selectFromMessage().idEq(job.messageId).toList();
            m = ((rows == null) || rows.isEmpty()) ? null : rows.get(0);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "end_prepared_outgoing_file:read:EE:" + e.getMessage());
        }
        final boolean wanted = (m != null) && m.ft_outgoing_preparing && !job.isCancelled();
        if (wanted && (result.outcome == OutgoingFilePreparation.Outcome.DONE)
            && queue_prepared_outgoing_file(app, m, job, result))
        {
            finish_outgoing_file_enqueue(m.id, update_message_view, startTransferImmediately);
            return;
        }

        HelperFiletransfer.delete_unfinished_outgoing_copy(copy.getAbsolutePath(), job.messageId);
        if ((result.outcome == OutgoingFilePreparation.Outcome.DONE) && (result.file != null)
            && !result.file.equals(copy))
        {
            // KHANDAQ (MED-25): a copy under a media item's name whose row went meanwhile goes with it.
            HelperFiletransfer.delete_outgoing_copy(result.file.getAbsolutePath());
        }
        if (m != null)
        {
            HelperFiletransfer.drop_outgoing_file_rows(m);
        }
        if (wanted && (result.outcome == OutgoingFilePreparation.Outcome.REFUSED))
        {
            // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 6): not to be sent as media: said, and offered as a file.
            OutgoingMedia.offerAsFile(app, filepath, m.tox_friendpubkey, null);
        }
        else if (wanted && (tooLargeBytes > 0L))
        {
            // KHANDAQ (task 14): over the cap after all: its name, its real size and the limit, on the sheet.
            OutgoingFileLimit.tellOne(app, filename, tooLargeBytes, false);
        }
        else if (wanted && emptyFile)
        {
            // Tox cannot send a file of no bytes (a size of 0 is a stream there); its provider gave no size.
            AirComposerNotice.say(app.getString(R.string.chat_file_empty), false);
        }
        else if (wanted)
        {
            AirComposerNotice.say(app.getString(R.string.air_file_prepare_failed), true);
        }
    }

    /**
     * KHANDAQ (0.2.56): the copy is complete: the flag goes, and with it ft_outgoing_queued is set, so the
     * service loop, which picks up file rows by their sent time, takes it as queued from now on. The entry is
     * drawn again with the file. False when the row could not be written.
     */
    private static boolean queue_prepared_outgoing_file(final Context app, final Message m,
                                                        final OutgoingFilePreparation.Job job,
                                                        final OutgoingFilePreparation.Result result)
    {
        try
        {
            final long bytes = result.bytes;
            if (bytes != job.expectedBytes)
            {
                // The provider's size at Send was not what it gave: toxcore is offered what was copied.
                orma.updateFiletransfer().idEq(m.filetransfer_id).filesize(bytes).execute();
            }
            final File file = result.file;
            String path = m.filename_fullpath;
            String text = m.text;
            if ((file != null) && !file.getAbsolutePath().equals(m.filename_fullpath))
            {
                // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 7): a photo or a video goes under a media item's
                // name, not the one it was picked with.
                path = file.getAbsolutePath();
                text = HelperFiletransfer.buildOutgoingFileMessageText(app, file.getName(), bytes);
                orma.updateFiletransfer().idEq(m.filetransfer_id).file_name(file.getName()).execute();
                orma.updateMessage().idEq(m.id).filename_fullpath(path).text(text).execute();
            }
            orma.updateMessage().idEq(m.id).ft_outgoing_preparing(false).ft_outgoing_queued(true).execute();
            // KHANDAQ (QA 20.12.2026, after #1905): before the list is told, so that a row read before (m, preparing at
            // the reserved place) and handed to it late is put right (MessagelistAdapter).
            OutgoingFilePreparation.SETTLED.put(
                    m.id, new OutgoingFilePreparation.DirectSettled(m.filename_fullpath, path, text));
            job.markQueued();
            update_single_message_from_messge_id(m.id, true);
            return true;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "queue_prepared_outgoing_file:EE:" + e.getMessage());
            return false;
        }
    }

    /** KHANDAQ (0.2.56): the entry of a running copy is drawn again: its bar follows the bytes copied. */
    private static void redraw_prepared_outgoing_file(final long messageId)
    {
        final MessageListFragment fragment = MainActivity.message_list_fragment;
        if ((fragment != null) && (fragment.adapter != null))
        {
            fragment.adapter.redraw_progress_only(messageId);
        }
    }

    /**
     * KHANDAQ (0.2.56): runs {@code then} on the main thread once every copy queued so far has ended, with the
     * transfer of each complete one queued. The copies run one after the other and post their end to the
     * main looper; this goes after them on both, and so after their ends.
     */
    static void after_outgoing_file_preparations(final Runnable then)
    {
        OUTGOING_COPY_EXEC.execute(() -> OUTGOING_FILE_MAIN.post(then));
    }

    static long add_outgoing_file(Context c, long friendnum, String filepath, String filename, Uri uri, long file_size_manual, boolean real_file_path, boolean update_message_view, boolean use_file_size_manual)
    {
        return add_outgoing_file(c, friendnum, filepath, filename, uri, file_size_manual, real_file_path,
                update_message_view, use_file_size_manual, true);
    }

    static long add_outgoing_file(Context c, long friendnum, String filepath, String filename, Uri uri, long file_size_manual, boolean real_file_path, boolean update_message_view, boolean use_file_size_manual, final boolean startTransferImmediately)
    {
        // HelperGeneric.logI(TAG, "add_outgoing_file:001");

        // HelperGeneric.logI(TAG,
        //      "add_outgoing_file:filepath=" + filepath + " filename=" + filename + " uri=" + uri.toString() + " uri2=" +
        //      uri);

        long file_size = -1;
        try
        {
            if (use_file_size_manual)
            {
                file_size = file_size_manual;
            }
            else if (uri != null)
            {
                DocumentFile documentFile = DocumentFile.fromSingleUri(c, uri);
                file_size = documentFile.length();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:favorites_size:EE:" + e.getMessage());
        }

        // KHANDAQ (QA 02.10): only a send that names no friend may fall back to the chat on screen.
        // Sharing from the gallery passes the contact picked in the share list; with Favorites left
        // open in the background, the file was quietly saved to Favorites and never sent.
        if ((friendnum < 0) && FavoritesChatHelper.isFavoritesChat(resolve_outgoing_file_chat_pubkey()))
        {
            if (file_size < 1L && uri != null)
            {
                try
                {
                    final DocumentFile documentFile = DocumentFile.fromSingleUri(c, uri);
                    if (documentFile != null)
                    {
                        file_size = documentFile.length();
                    }
                }
                catch (Exception ignored)
                {
                }
            }
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 4): a file the person picked is copied off the main thread
            // (FavoritesChatHelper.sendPickedFile). A file of the app's own, such as a voice note, has no uri and is
            // copied here, as before: it is small, and its caller deletes it once this returns.
            if (uri != null)
            {
                return FavoritesChatHelper.sendPickedFile(c, filepath, filename, file_size, update_message_view);
            }
            return FavoritesChatHelper.sendLocalOutgoingFile(c, filepath, filename, file_size, update_message_view);
        }

        if (friendnum < 0)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:no friendnum");
            // KHANDAQ (10.12.2026): a voice message or a video message recorded in a chat whose contact toxcore does
            // not hold went nowhere without a word, and its recording was deleted. It is said, as a file of the send
            // screen is (add_attachment). No Send of the preview reaches this with no friend: add_attachment and the
            // forward refuse such a file before, so no caption is counted here (a recording runs on a thread of its
            // own, beside whatever Send the main thread may have open).
            AirComposerNotice.say(c.getString(R.string.air_file_prepare_failed), true);
            return -1L;
        }

        file_size = -1;
        try
        {
            if (use_file_size_manual)
            {
                file_size = file_size_manual;
                // HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:file_size=" + file_size);
            }
            else
            {
                DocumentFile documentFile = DocumentFile.fromSingleUri(c, uri);
                String fileName = documentFile.getName();
                // HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:fileName=" + fileName);
                // HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:fileLength=" + documentFile.length());
                file_size = documentFile.length();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:EE003:" + e.getMessage());
            // file length unknown?
            return -1L;
        }

        // KHANDAQ (#crop-send): the in-app photo editor (uCrop) yields a file:// URI, and
        // DocumentFile.fromSingleUri(...).length() returns 0 for file:// (SAF is for content://). Without
        // this the edited photo was wrongly rejected as "empty" in a normal 1:1 chat. Resolve the real
        // size from the filesystem path (copy_outgoing_file uses openInputStream, which handles file://).
        if (file_size < 1L)
        {
            final String fileUriStr = (uri != null) ? uri.toString() : filepath;
            if ((fileUriStr != null) && fileUriStr.startsWith("file:"))
            {
                try
                {
                    final java.io.File f = new java.io.File(android.net.Uri.parse(fileUriStr).getPath());
                    if (f.isFile())
                    {
                        file_size = f.length();
                    }
                }
                catch (Exception ignored)
                {
                }
            }
        }

        if ((file_size < 1L) && (uri != null))
        {
            // KHANDAQ (task 14): a provider that gives no size (a row of the media store its scanner has not finished)
            // is not an empty file: the copy counts it, stops at the cap with its real size, and an empty one is
            // said to be empty at its end (end_prepared_outgoing_file).
            HelperGeneric.logI(TAG, "add_outgoing_file:no size from the provider, the copy counts it");
            return prepare_outgoing_file(c, friendnum, filepath, filename, 0L, update_message_view,
                                         startTransferImmediately);
        }

        if (file_size < 1)
        {
            HelperGeneric.logI(TAG, "file length 0 ?");
            // KHANDAQ: Tox cannot transfer a 0-byte file (size 0 is the special streaming/avatar
            // mode), so empty files were silently dropped. Tell the user instead of doing nothing.
            AirComposerNotice.say(c.getString(R.string.chat_file_empty), false);
            return -1L;
        }

        FileTransferDebug.logUserSelectedFile(
                filepath != null ? filepath + "/" + filename : String.valueOf(uri), file_size);
        FileTransferDebug.logPeerConnectionStatus(friendnum);

        if (file_size > FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL)
        {
            // KHANDAQ (task 14): the name, the size and the limit on a sheet (OutgoingFileLimit), not a grey line.
            OutgoingFileLimit.tellOne(c, filename, file_size, false);
            HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:file_size=File too large");
            return -1L;
        }

        if (uri != null)
        {
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): every picked file, up to the cap of 2 GiB, is copied in
            // chunks with its entry from Send on. A file of exactly 2 GiB reached the storage framework path below,
            // which reads the content uri as a path and cannot resume.
            return prepare_outgoing_file(c, friendnum, filepath, filename, file_size, update_message_view,
                                         startTransferImmediately);
        }

        if (file_size < FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK) // less than xxx Bytes filesize
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:0001");

            // KHANDAQ (ANR): for content-picker media (uri != null) — which can be a ~200MB video — the
            // VFS copy runs on a background thread and the native tox_file_send stays on the main thread
            // (no new tox-iterate race).
            // KHANDAQ (0.2.56): the entry stands from Send on and shows the copy (prepare_outgoing_file); no
            // transfer starts before the copy is complete, by the row's flag, not by its age.
            // Real-file sources (uri == null, e.g. voice notes) stay SYNCHRONOUS: the caller deletes the
            // source file right after this returns, so the copy must read it before we return.
            outgoing_file_wrapped ofw = copy_outgoing_file_to_sdcard_dir(filepath, filename, file_size);
            if (ofw == null)
            {
                HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:ERR:0002");
                return -1L;
            }
            return finish_outgoing_file_after_copy(c, friendnum, ofw, update_message_view,
                    startTransferImmediately);
        }
        else
        {
            // HelperGeneric.logI(TAG, "add_outgoing_file:friendnum(2)=" + friendnum);

            Filetransfer f = new Filetransfer();
            f.tox_public_key_string = tox_friend_get_public_key__wrapper(friendnum);
            f.direction = TRIFA_FT_DIRECTION_OUTGOING.value;
            f.file_number = -1; // add later when we actually have the number
            f.kind = TOX_FILE_KIND_DATA.value;
            f.state = TOX_FILE_CONTROL_PAUSE.value;
            f.path_name = filepath;
            f.file_name = filename;
            f.filesize = file_size;
            f.ft_accepted = false;
            f.ft_outgoing_started = false;
            f.current_position = 0;
            f.storage_frame_work = true;

            // HelperGeneric.logI(TAG, "add_outgoing_file:tox_public_key_string=" + f.tox_public_key_string);

            long ft_id = insert_into_filetransfer_db(f);
            f.id = ft_id;

            // Message m_tmp = orma.selectFromMessage().tox_friendpubkeyEq(tox_friend_get_public_key__wrapper(3)).orderByMessage_idDesc().get(0);
            HelperGeneric.logI(TAG, "add_outgoing_file:MM2MM:2:" + ft_id);

            // ---------- DEBUG ----------
            Filetransfer ft_tmp = orma.selectFromFiletransfer().idEq(ft_id).get(0);
            HelperGeneric.logI(TAG, "add_outgoing_file:MM2MM:4a:" + "fid=" + ft_tmp.id + " mid=" + ft_tmp.message_id);
            // ---------- DEBUG ----------


            // add FT message to UI
            Message m = new Message();

            m.tox_friendpubkey = tox_friend_get_public_key__wrapper(friendnum);
            m.direction = 1; // msg outgoing
            m.TOX_MESSAGE_TYPE = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
            m.filetransfer_id = ft_id;
            m.filedb_id = -1;
            m.state = TOX_FILE_CONTROL_PAUSE.value;
            m.ft_accepted = false;
            m.ft_outgoing_started = false;
            m.ft_outgoing_queued = false;
            m.filename_fullpath = filepath;
            m.sent_timestamp = System.currentTimeMillis();
            m.text = HelperFiletransfer.buildOutgoingFileMessageText(c, filename, file_size);
            m.storage_frame_work = true;
            album_item_row(m);
            m.is_new = false; // no notification for outgoing filetransfers
            m.filetransfer_kind = TOX_FILE_KIND_DATA.value;
            // KHANDAQ (owner, 28.11): the first file sent with the reply bar open answers what the bar quotes.
            m.reply_header = HelperFileReply.takeForDirectFile(m.tox_friendpubkey);

            long new_msg_id = insert_into_message_db(m, update_message_view);
            m.id = new_msg_id;

            // ---------- DEBUG ----------
            HelperGeneric.logI(TAG, "add_outgoing_file:MM2MM:3:" + new_msg_id);
            Message m_tmp = orma.selectFromMessage().idEq(new_msg_id).get(0);
            // HelperGeneric.logI(TAG, "add_outgoing_file:MM2MM:4:" + m.filetransfer_id + "::" + m_tmp);
            // ---------- DEBUG ----------

            f.message_id = new_msg_id;
            // ** // update_filetransfer_db_messageid_from_id(f, ft_id);
            update_filetransfer_db_full(f);

            // ---------- DEBUG ----------
            Filetransfer ft_tmp2 = orma.selectFromFiletransfer().idEq(ft_id).get(0);
            HelperGeneric.logI(TAG, "add_outgoing_file:MM2MM:4b:" + "fid=" + ft_tmp2.id + " mid=" + ft_tmp2.message_id);
            // ---------- DEBUG ----------

            finish_outgoing_file_enqueue(new_msg_id, update_message_view, startTransferImmediately);
            return new_msg_id;
        }
    }

    /**
     * KHANDAQ (owner task 4): the row of an album's item, written now (MediaAlbumSend.writing), takes its tagged id as
     * its Tox file id, which every offer reuses (HelperFiletransfer.start_outgoing_ft); only item 0 wakes the person.
     */
    private static void album_item_row(final Message m)
    {
        final String item_id = MediaAlbumSend.writingItemId();
        if (item_id == null)
        {
            return;
        }
        m.ft_id_anchor_hex = item_id.toUpperCase(java.util.Locale.ROOT);
        if (!MediaAlbumSend.wakes(item_id))
        {
            m.sent_push = TrifaToxService.PUSH_WAKE_MAX_ATTEMPTS;
        }
    }

    private static void finish_outgoing_file_enqueue(final long new_msg_id, final boolean update_message_view,
                                                     final boolean startTransferImmediately)
    {
        if (new_msg_id <= 0L)
        {
            return;
        }
        if (startTransferImmediately)
        {
            queue_and_try_send_outgoing_file(new_msg_id, update_message_view);
            return;
        }
        try
        {
            orma.updateMessage().idEq(new_msg_id).ft_outgoing_queued(true).execute();
            if (update_message_view)
            {
                update_single_message_from_messge_id(new_msg_id, true);
            }
            try
            {
                final Message staged = (Message) orma.selectFromMessage().idEq(new_msg_id).get(0);
                if ((staged != null) && (staged.tox_friendpubkey != null) && (!staged.tox_friendpubkey.isEmpty()))
                {
                    HelperFiletransfer.try_start_next_queued_outgoing_file(staged.tox_friendpubkey);
                }
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "finish_outgoing_file_enqueue:kick:EE:" + e.getMessage());
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "finish_outgoing_file_enqueue:EE:" + e.getMessage());
        }
    }

    void open_friend_info_activity()
    {
        try
        {
            if (friendnum < 0)
            {
                return;
            }

            final Intent intent = new Intent(this, FriendInfoActivity.class);
            intent.putExtra("friendnum", friendnum);
            if (friend_pubkey != null)
            {
                intent.putExtra("friend_pubkey", friend_pubkey);
            }
            startActivity(intent);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // KHANDAQ (redesign, stage 3): the overflow keeps what has no icon in the header: the log filters,
    // and the video call below 400dp, where the header has no room for its icon.
    @Override
    public boolean onCreateOptionsMenu(Menu menu)
    {
        getMenuInflater().inflate(R.menu.menu_chat_header, menu);
        final MenuItem searchItem = menu.findItem(R.id.action_chat_search);
        if (searchItem != null)
        {
            // KHANDAQ (redesign v2, W1): the kit's header is the call and the menu; Search is in the menu.
            searchItem.setVisible(true);
        }
        // KHANDAQ: Saved Messages is a local self-chat; a video call to yourself makes no sense, so hide
        // that overflow item there.
        final MenuItem videoItem = menu.findItem(R.id.action_chat_video);
        if (videoItem != null)
        {
            // KHANDAQ (redesign v2, W1): the video call is in the menu, the call alone in the header.
            videoItem.setVisible(!FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()));
        }
        // KHANDAQ (task 16, stage 3, part 2): a person's own wallpaper; Saved messages draws the wallpaper of every chat.
        final MenuItem wallpaperItem = menu.findItem(R.id.action_chat_wallpaper);
        if (wallpaperItem != null)
        {
            wallpaperItem.setVisible(AirWallpapers.personChat(get_friend_pubkey()) != null);
        }
        return true;
    }

    /** KHANDAQ (sounds v2, 30.11): Mute notifications, with the chat's mute of the moment it opens (rule 11). */
    @Override
    public boolean onPrepareOptionsMenu(Menu menu)
    {
        ChatMuteMenu.refresh(this, menu, ChatMuteStore.Kind.CONTACT, get_friend_pubkey());
        return super.onPrepareOptionsMenu(menu);
    }

    /**
     * KHANDAQ (redesign, stage 3): the call icons of the header. None in Saved messages; the video call
     * only from 400dp up (values-w400dp), below that it is in the overflow.
     */
    private void applyHeaderCallIcons(final String pubkey)
    {
        final boolean saved = FavoritesChatHelper.isFavoritesChat(pubkey);
        if (ml_phone_icon != null)
        {
            ml_phone_icon.setVisibility(saved ? View.GONE : View.VISIBLE);
        }
        if (ml_video_icon != null)
        {
            // KHANDAQ (redesign v2, W1): the kit's header has the call and the menu; the video call is in the menu.
            ml_video_icon.setVisibility(View.GONE);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item)
    {
        final int id = item.getItemId();
        if (id == R.id.action_chat_search)
        {
            enterChatSearchMode();
            return true;
        }
        if (id == R.id.action_chat_video)
        {
            // KHANDAQ (#4): never place a (video) call to Saved Messages, even if the overflow item
            // ever slips through the onCreateOptionsMenu gate (e.g. a menu built before the pubkey).
            if (FavoritesChatHelper.isFavoritesChat(get_friend_pubkey()))
            {
                return true;
            }
            start_call_to_friend(findViewById(R.id.toolbar));
            return true;
        }
        else if (id == R.id.action_chat_filter_all)
        {
            apply_message_filter(MessageListFragment.ATTACH_ALL);
            return true;
        }
        else if (id == R.id.action_chat_filter_files)
        {
            apply_message_filter(MessageListFragment.ATTACH_FILES);
            return true;
        }
        else if (id == R.id.action_chat_filter_audio)
        {
            apply_message_filter(MessageListFragment.ATTACH_AUDIO);
            return true;
        }
        else if (id == R.id.action_chat_filter_voice)
        {
            apply_message_filter(MessageListFragment.ATTACH_VOICE);
            return true;
        }
        else if (id == R.id.action_chat_wallpaper)
        {
            if (airPanel != null)
            {
                airPanel.openWallpaper();
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * Apply one of the four message filters from the overflow menu.
     *
     * Goes straight at the state instead of driving the (hidden) spinner: CustomSpinner only forwards
     * a programmatic setSelection() to its listener when the new position has already been applied,
     * and a GONE spinner is never laid out — so "All messages" silently kept the previous filter.
     */
    private void apply_message_filter(final int kind)
    {
        try
        {
            messageSearchView.setQuery("", false);
            messageSearchView.setIconified(true);
            show_only_files = (kind != MessageListFragment.ATTACH_ALL);
            MessageListFragment.attachment_filter_kind = kind;
            search_messages_text = null;
            // KHANDAQ (ANR, 16.12.2026): the log and its "new" flags on the load's worker (read_front).
            MainActivity.message_list_fragment.update_all_messages_async(false, false, true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7): the gallery of this chat went to one of its messages. A
     * log the files filter cut down shows the whole chat again; the log onResume loads brings the message up (or says
     * it is not on this device). A result of another chat, or none, leaves the conversation as it was.
     */
    private void on_gallery_result(final int resultCode, @Nullable final Intent data)
    {
        final long id = ChatGalleryReturn.messageFor(resultCode, data, get_friend_pubkey(), false);
        if (id == ChatGalleryReturn.NONE)
        {
            return;
        }
        if (MessageListFragment.show_only_files)
        {
            try
            {
                messageSearchView.setQuery("", false);
                messageSearchView.setIconified(true);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            // onActivityResult comes before onResume, which reloads the history without the filter.
            MessageListFragment.show_only_files = false;
            MessageListFragment.attachment_filter_kind = MessageListFragment.ATTACH_ALL;
            MessageListFragment.search_messages_text = null;
        }
        final MessageListFragment log = MainActivity.message_list_fragment;
        if (log != null)
        {
            log.land_gallery_message(id);
        }
    }

    private void enterChatSearchMode()
    {
        if (airPanel != null)
        {
            airPanel.closeDossier(true);
        }
        final View profileTap = findViewById(R.id.ml_header_profile_tap);
        if (profileTap != null)
        {
            profileTap.setVisibility(View.GONE);
        }
        if (ml_phone_icon != null)
        {
            ml_phone_icon.setVisibility(View.GONE);
        }
        if (ml_video_icon != null)
        {
            ml_video_icon.setVisibility(View.GONE);
        }
        if (messageSearchView != null)
        {
            messageSearchView.setVisibility(View.VISIBLE);
            messageSearchView.setIconified(false);
            messageSearchView.requestFocus();
        }
        // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 4): the bar of the steps takes the place of the field.
        searchTakesComposer(true);
        if (chatSearch != null)
        {
            chatSearch.open();
        }
        // KHANDAQ (MSG-13): from now Back closes it (ChatSearchBack).
        if (searchBack != null)
        {
            searchBack.setEnabled(true);
        }
    }

    private void exitChatSearchMode()
    {
        if (searchBack != null)
        {
            searchBack.setEnabled(false);
        }
        if (chatSearch != null)
        {
            chatSearch.close();
        }
        searchTakesComposer(false);
        if (messageSearchView != null)
        {
            messageSearchView.setVisibility(View.GONE);
        }
        final View profileTap = findViewById(R.id.ml_header_profile_tap);
        if (profileTap != null)
        {
            profileTap.setVisibility(View.VISIBLE);
        }
        // KHANDAQ (#4): don't resurrect the call icons in Saved Messages when leaving search.
        applyHeaderCallIcons(get_friend_pubkey());
    }

    /**
     * KHANDAQ (MSG-13): the field of the message and the line under it give their place to the bar of the steps while
     * the search is open, and come back once it closes, as the chat's state is then (AirFieldHold).
     */
    private void searchTakesComposer(final boolean takes)
    {
        if (fieldHold != null)
        {
            fieldHold.search(takes);
        }
    }

    /**
     * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): Select starts or ends (ToolbarActionMode). While it
     * is on, the bar of the messages picked stands in the place of the field, over the steps of an open search, and
     * counts them; the keyboard and the emoji panel go down with the field. Once it ends, the field comes back with
     * its words and the plate of a reply or an edit as they were, the keyboard staying down (AirFieldHold).
     */
    @Override
    public void selectTakesComposer(final boolean takes)
    {
        if (fieldHold != null)
        {
            fieldHold.select(takes);
        }
    }

    /** KHANDAQ (redesign v2, C03 Select): the bar counts the messages picked, as the title of the selection did. */
    @Override
    public void selectionChanged()
    {
        if (fieldHold != null)
        {
            fieldHold.selectionChanged();
        }
    }

    /** KHANDAQ (MSG-13; redesign v2, C03 Select): what this chat does for the place of its field (AirFieldHold). */
    private final class FieldPlace implements AirFieldHold.Chat
    {
        @Override
        public void panelHolds(final boolean held)
        {
            if (airPanel != null)
            {
                airPanel.searchHoldsTheField(held);
            }
        }

        @Override
        public void keyboardDown()
        {
            keyboardDownForSelect();
        }

        @Override
        public int picked()
        {
            return selected_messages.size();
        }

        @Override
        public void endSelect()
        {
            end_selection();
        }

        @Override
        public void closeSearch()
        {
            closeSearchForTheField();
        }
    }

    /**
     * KHANDAQ (redesign v2, C03 Select): Forward, Copy or Delete of the bar in the place of the field, as the same item
     * of the selection bar did: on the selection as it is, Select ending once it is done; a question of Delete let go
     * keeps Select as it is.
     */
    private void selectBarActs(final int itemId)
    {
        ToolbarActionMode.perform(this, itemId, MessageListActivity::end_selection, () -> {
        });
    }

    /** KHANDAQ (redesign v2, C03 Select): Select ends: its bar at the top goes, and the field comes back. */
    static void end_selection()
    {
        final ActionMode mode = amode;
        if (mode != null)
        {
            mode.finish();
        }
    }

    /** KHANDAQ (redesign v2, C03 Select): the keyboard and the emoji panel go down with the field Select takes. */
    private void keyboardDownForSelect()
    {
        if ((emojiPopup != null) && emojiPopup.isShowing())
        {
            emojiPopup.dismiss();
        }
        if (ml_new_message != null)
        {
            AirChatPanel.hideKeyboardFrom(this, ml_new_message);
        }
    }

    /**
     * KHANDAQ (MSG-13, the owner's word of 15.12.2026, as Telegram): Reply or Edit chosen while the search is open
     * closes it as its X on an empty query does, and the field comes back at once with the bar
     * (ChatReplyPreviewController.closeTheSearch).
     */
    private void closeSearchForTheField()
    {
        if (messageSearchView != null)
        {
            messageSearchView.setQuery("", false);
            // Folded, its close listener leaves the search (exitChatSearchMode).
            messageSearchView.setIconified(true);
        }
        if ((fieldHold != null) && fieldHold.searchHolds())
        {
            exitChatSearchMode();
        }
    }

    /** KHANDAQ (MSG-13): the log changed and settled: an open search looks again (MessageListFragment). */
    void chatSearchLogChanged()
    {
        if (chatSearch != null)
        {
            chatSearch.logChanged();
        }
    }

    public void start_audio_call_to_friend(View view)
    {
        HelperGeneric.logI(TAG, "start_call_to_friend_real:audio_only");
        Callstate.audio_call = true;
        set_debug_text("_AUDIO_");
        HelperGeneric.logI(TAG, "toxav_call:Callstate.audio_call = true");
        start_call_to_friend_internal(view);
    }

    public void start_call_to_friend(View view)
    {
        Callstate.audio_call = false;
        set_debug_text("VIDEO");
        start_call_to_friend_internal(view);
    }

    private void start_call_to_friend_internal(View view)
    {
        if (!HelperCall.hasRequiredCallPermissions(this, Callstate.audio_call))
        {
            pendingCallAfterPermission = true;
            HelperCall.requestCallPermissions(this, Callstate.audio_call);
            return;
        }

        pendingCallAfterPermission = false;

        if (is_friend_online_real(friendnum) == 0)
        {
            offer_wait_and_call();
        }
        else
        {
            start_call_to_friend_real(view);
        }
    }

    /**
     * KHANDAQ (redesign, E9): a call to someone offline first says that it will not get through, and
     * whether a wake signal goes to their phone, then offers Wait and call. The wait used to open at
     * once, with a spinner and no word on what the app does.
     */
    private void offer_wait_and_call()
    {
        final String calling_friend_pk = tox_friend_get_public_key__wrapper(friendnum);
        String name = get_friend_name_from_pubkey(calling_friend_pk);
        if ((name == null) || name.trim().isEmpty())
        {
            name = calling_friend_pk == null ? "" : calling_friend_pk.substring(0, Math.min(8, calling_friend_pk.length()));
        }
        final androidx.appcompat.app.AlertDialog dialog = new ScreenshotGuard.DialogBuilder(this)
                .setTitle(getString(R.string.air_call_offline_title_format, NameRules.isolate(AirConversationModel.shortName(name))))
                .setMessage(HelperFriend.can_wake_friend_phone(calling_friend_pk) ? R.string.air_call_offline_push
                                                                                  : R.string.air_call_offline_wait)
                .setPositiveButton(R.string.air_call_wait_action, (d, which) ->
                {
                    final Intent intent = new Intent(context_s, CallingWaitingActivity.class);
                    intent.putExtra("calling_friend_pk", calling_friend_pk);
                    startActivityForResult(intent, CallingWaitingActivity_ID);
                })
                .setNegativeButton(R.string.air_call_cancel, null)
                .create();
        AirUi.showDialog(this, dialog, false);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults)
    {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        // KHANDAQ (task 26): the camera and the microphone of a circle; refused, the words with Open Settings.
        if (CircleChat.onPermissionsResult(this, requestCode))
        {
            return;
        }

        // KHANDAQ (#T2): location permission just granted from the "Геолокация" chip → send it now.
        if (requestCode == ShareLocationHelper.PERMISSION_REQUEST_CODE)
        {
            // KHANDAQ (#T2): accept FINE *or* COARSE ("Approximate", Android 12+). grantResults[0] is
            // always the FINE slot, so an approximate-only grant read as DENIED and silently no-op'd.
            // Re-read the live permission state instead, and surface a toast when truly denied.
            if (ShareLocationHelper.hasPermission(this))
            {
                share_current_location();
            }
            else
            {
                AirComposerNotice.say(getString(R.string.location_share_failed), false);
            }
            return;
        }

        if (requestCode != HelperCall.REQUEST_CALL_PERMISSIONS)
        {
            return;
        }

        if (!pendingCallAfterPermission)
        {
            // Asked for by the voice button, not by a call: refused, the rule stands under the field. The
            // screen is paused while the system asks, so the panel says it, not the static router.
            if (!HelperCall.hasMicrophonePermission(this) && airPanel != null)
            {
                airPanel.sayAtComposer(getString(R.string.air_voice_needs_mic), false);
            }
            return;
        }

        // The permission dialog paused this screen, and onPause forgot the friend; the answer comes before
        // onResume puts it back, so the call went to friend -1 ("Unknown is offline").
        if (friendnum < 0 && friendnum_prev >= 0 && !FavoritesChatHelper.isFavoritesChat(friend_pubkey))
        {
            friendnum = friendnum_prev;
        }

        if (HelperCall.hasRequiredCallPermissions(this, Callstate.audio_call))
        {
            start_call_to_friend_internal(null);
        }
        else
        {
            pendingCallAfterPermission = false;
            // KHANDAQ (redesign, E9): say why the call does not start, with the settings one tap away; a
            // video call without the camera may go with sound alone.
            HelperCall.explainMissingPermission(this, Callstate.audio_call, () ->
            {
                Callstate.audio_call = true;
                start_call_to_friend_internal(null);
            });
        }
    }

    public void start_call_to_friend_real(View view)
    {
        HelperGeneric.logI(TAG, "start_call_to_friend_real");

        if (!is_tox_started)
        {
            HelperGeneric.logI(TAG, "TOX:offline");
            return;
        }

        HelperGeneric.logI(TAG, "start_call_to_friend_real:friendnum=" + friendnum);

        if (is_friend_online(friendnum) == 0)
        {
            HelperGeneric.logI(TAG, "TOX:friend offline");
            try
            {
                AirComposerNotice.say(getString(R.string.friend_not_online), false);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            return;
        }

        final long fn = friendnum;

        // these 2 bitrate values are very strange!! sometimes no video!!
        final int f_audio_enabled = 1;
        final int f_video_enabled = 1;

        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    HelperGeneric.logI(TAG, "CALL:start:(2.0):Callstate.state=" + Callstate.state);

                    if (Callstate.state == 0)
                    {
                        HelperGeneric.logI(TAG, "CALL:start:(2.1):show activity");
                        if (PREF__use_software_aec || !Callstate.audio_call)
                        {
                            set_aec_active(1);
                        }
                        else
                        {
                            set_aec_active(0);
                        }
                        set_gainprocessing_active(1);

                        Callstate.state = 1;
                        Callstate.accepted_call = 1; // we started the call, so it's already accepted on our side
                        Callstate.call_first_video_frame_received = -1;
                        Callstate.call_start_timestamp = -1;
                        HelperGeneric.logI(TAG, "friend_pubkey:set:004");
                        Callstate.friend_pubkey = tox_friend_get_public_key__wrapper(fn);
                        Callstate.camera_opened = Callstate.audio_call;
                        Callstate.audio_speaker = !Callstate.audio_call;
                        Callstate.other_audio_enabled = 1;
                        Callstate.other_video_enabled = 1;
                        Callstate.my_audio_enabled = 1;
                        Callstate.my_video_enabled = 1;
                        MainActivity.set_av_call_status(Callstate.state);
                        clear_audio_play_buffers();
                        try
                        {
                            set_audio_aec_delay(PREF__X_eac_delay_ms);
                        }
                        catch (Exception e)
                        {
                        }
                        Intent intent = new Intent(context_s, CallingActivity.class);
                        Callstate.friend_alias_name = get_friend_name_from_pubkey(Callstate.friend_pubkey);

                        Thread t = new Thread()
                        {
                            @Override
                            public void run()
                            {
                                HelperGeneric.logI(TAG, "wating for camera open");

                                try
                                {
                                    Thread.sleep(20);
                                }
                                catch (Exception e)
                                {
                                    e.printStackTrace();
                                }

                                boolean waiting = true;
                                int i = 0;
                                while (waiting)
                                {
                                    i++;
                                    if (Callstate.camera_opened)
                                    {
                                        HelperGeneric.logI(TAG, "Callstate.camera_opened" + Callstate.camera_opened);
                                        waiting = false;
                                    }

                                    if (i > 80)
                                    {
                                        waiting = false;
                                    }

                                    try
                                    {
                                        Thread.sleep(200); // wait a bit
                                    }
                                    catch (Exception e)
                                    {
                                        e.printStackTrace();
                                    }
                                }
                                try
                                {
                                    CallingActivity.top_text_line_str2 = "0s";
                                    try
                                    {
                                        update_top_text_line();
                                    }
                                    catch (Exception e)
                                    {
                                        // KHANDAQ (27.11): the call screen's text never stops the call itself.
                                        HelperGeneric.logI(TAG, "CALL_OUT:top_text:EE:" + e.getMessage());
                                    }
                                    HelperGeneric.logI(TAG, "CALL_OUT:001:friendnum=" + fn + " f_audio_enabled=" + f_audio_enabled +
                                               " f_video_enabled=" + f_video_enabled);

                                    Callstate.audio_bitrate = GLOBAL_AUDIO_BITRATE;
                                    Callstate.video_bitrate = GLOBAL_VIDEO_BITRATE;
                                    VIDEO_FRAME_RATE_OUTGOING = 0;
                                    last_video_frame_sent = -1;
                                    VIDEO_FRAME_RATE_INCOMING = 0;
                                    last_video_frame_received = -1;
                                    count_video_frame_received = 0;
                                    count_video_frame_sent = 0;

                                    int call_res;
                                    if (Callstate.audio_call)
                                    {
                                        call_res = MainActivity.toxav_call(fn, GLOBAL_AUDIO_BITRATE, 0);
                                        HelperGeneric.logI(TAG, "toxav_call:audio_call:RES=" + call_res);
                                    }
                                    else
                                    {
                                        call_res = MainActivity.toxav_call(fn, GLOBAL_AUDIO_BITRATE,
                                                                           GLOBAL_VIDEO_BITRATE);
                                        HelperGeneric.logI(TAG, "toxav_call:video_call:RES=" + call_res);
                                    }

                                    wakeup_tox_thread();

                                    final String friend_pk = Callstate.friend_pubkey;
                                    if (call_res == 1)
                                    {
                                        // KHANDAQ (NOT-03, docs/WAKE.md W10): their phone is woken once with the
                                        // call preview, though they are online: it may sleep while its link lasts.
                                        WakeService.get().wakeForCall(friend_pk);
                                        // KHANDAQ (redesign, E9): the entry is written as the call ends.
                                        HelperCall.callBegins(friend_pk, false);
                                    }
                                    else
                                    {
                                        HelperCall.logCallEvent(friend_pk, R.string.call_log_failed);
                                        // KHANDAQ (sounds, 29.11): our call failed, so it ends with call_ended.
                                        KhandaqSounds.CALL.failed();
                                        try
                                        {
                                            AirComposerNotice.say(context_s.getString(R.string.call_start_failed), true);
                                        }
                                        catch (Exception e)
                                        {
                                        }
                                    }
                                    HelperGeneric.logI(TAG, "CALL_OUT:002");
                                }
                                catch (Exception e)
                                {
                                    HelperGeneric.logI(TAG, "CALL_OUT:EE1:" + e.getMessage());
                                    e.printStackTrace();
                                }
                            }
                        };
                        t.start();

                        Callstate.other_audio_enabled = f_audio_enabled;
                        Callstate.other_video_enabled = f_video_enabled;
                        Callstate.call_init_timestamp = System.currentTimeMillis();
                        launch_outgoing_calling_activity(MessageListActivity.this, intent);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    HelperGeneric.logI(TAG, "CALL:start:(2):EE:" + e.getMessage());
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    /**
     * Get a file path from a Uri. This will get the the path for Storage Access
     * Framework Documents, as well as the _data field for the MediaStore and
     * other file-based ContentProviders.
     *
     * @param context The context.
     * @param uri     The Uri to query.
     * @author paulburke
     */
    @TargetApi(Build.VERSION_CODES.KITKAT)
    public static String getPath(final Context context, final Uri uri)
    {
        final boolean isKitKat = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT;

        // DocumentProvider
        if (isKitKat && DocumentsContract.isDocumentUri(context, uri))
        {
            HelperGeneric.logI(TAG, "getPath:001:uri=" + uri);

            // ExternalStorageProvider
            if (isExternalStorageDocument(uri))
            {
                HelperGeneric.logI(TAG, "getPath:002");
                final String docId = DocumentsContract.getDocumentId(uri);
                HelperGeneric.logI(TAG, "getPath:003:docId=" + docId);
                final String[] split = docId.split(":");
                HelperGeneric.logI(TAG, "getPath:004:split=" + split[0] + " " + split[1]);
                final String type = split[0];
                HelperGeneric.logI(TAG, "getPath:005:type=" + type);

                if ("primary".equalsIgnoreCase(type))
                {
                    return Environment.getExternalStorageDirectory() + "/" + split[1];
                }
                else
                {
                    // TODO handle non-primary volumes
                    try
                    {
                        String strSDCardPath = System.getenv("SECONDARY_STORAGE");
                        HelperGeneric.logI(TAG, "getPath:SECONDARY_STORAGE=" + strSDCardPath);

                        if ((strSDCardPath == null) || (strSDCardPath.length() == 0))
                        {
                            HelperGeneric.logI(TAG, "getPath:006");
                            strSDCardPath = System.getenv("EXTERNAL_SDCARD_STORAGE");
                            HelperGeneric.logI(TAG, "getPath:EXTERNAL_SDCARD_STORAGE=" + strSDCardPath);
                        }

                        if (strSDCardPath == null)
                        {
                            // ok, last try
                            strSDCardPath = "/storage/" + type;
                            return strSDCardPath + "/" + split[1];
                        }

                        //If may get a full path that is not the right one, even if we don't have the SD Card there.
                        //We just need the "/mnt/extSdCard/" i.e and check if it's writable
                        HelperGeneric.logI(TAG, "getPath:007");
                        if (strSDCardPath != null)
                        {
                            HelperGeneric.logI(TAG, "getPath:008");
                            if (strSDCardPath.contains(":"))
                            {
                                HelperGeneric.logI(TAG, "getPath:009");
                                strSDCardPath = strSDCardPath.substring(0, strSDCardPath.indexOf(":"));
                            }
                            // File externalFilePath = new File(strSDCardPath);
                            HelperGeneric.logI(TAG, "getPath:strSDCardPath=" + strSDCardPath);

                            return strSDCardPath + "/" + split[1];
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        HelperGeneric.logI(TAG, "getPath:EE3:" + e.getMessage());
                    }
                }
            }
            // DownloadsProvider
            else if (isDownloadsDocument(uri))
            {

                final String id = DocumentsContract.getDocumentId(uri);
                final Uri contentUri = ContentUris.withAppendedId(Uri.parse("content://downloads/public_downloads"),
                                                                  Long.valueOf(id));

                return getDataColumn(context, contentUri, null, null);
            }
            // MediaProvider
            else if (isMediaDocument(uri))
            {
                final String docId = DocumentsContract.getDocumentId(uri);
                final String[] split = docId.split(":");
                final String type = split[0];

                Uri contentUri = null;
                if ("image".equals(type))
                {
                    contentUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                }
                else if ("video".equals(type))
                {
                    contentUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                }
                else if ("audio".equals(type))
                {
                    contentUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                }

                final String selection = "_id=?";
                final String[] selectionArgs = new String[]{split[1]};

                return getDataColumn(context, contentUri, selection, selectionArgs);
            }
        }
        // MediaStore (and general)
        else if ("content".equalsIgnoreCase(uri.getScheme()))
        {
            return getDataColumn(context, uri, null, null);
        }
        // File
        else if ("file".equalsIgnoreCase(uri.getScheme()))
        {
            return uri.getPath();
        }

        return null;
    }

    /**
     * Get the value of the data column for this Uri. This is useful for
     * MediaStore Uris, and other file-based ContentProviders.
     *
     * @param context       The context.
     * @param uri           The Uri to query.
     * @param selection     (Optional) Filter used in the query.
     * @param selectionArgs (Optional) Selection arguments used in the query.
     * @return The value of the _data column, which is typically a file path.
     */

    public static String getDataColumn(Context context, Uri uri, String selection, String[] selectionArgs)
    {

        Cursor cursor = null;
        final String column = "_data";
        final String[] projection = {column};

        try
        {
            cursor = context.getContentResolver().query(uri, projection, selection, selectionArgs, null);
            if (cursor != null && cursor.moveToFirst())
            {
                final int column_index = cursor.getColumnIndexOrThrow(column);
                return cursor.getString(column_index);
            }
        }
        finally
        {
            if (cursor != null)
            {
                cursor.close();
            }
        }
        return null;
    }

    /**
     * @param uri The Uri to check.
     * @return Whether the Uri authority is ExternalStorageProvider.
     */
    public static boolean isExternalStorageDocument(Uri uri)
    {
        return "com.android.externalstorage.documents".equals(uri.getAuthority());
    }

    /**
     * @param uri The Uri to check.
     * @return Whether the Uri authority is DownloadsProvider.
     */
    public static boolean isDownloadsDocument(Uri uri)
    {
        return "com.android.providers.downloads.documents".equals(uri.getAuthority());
    }

    /**
     * @param uri The Uri to check.
     * @return Whether the Uri authority is MediaProvider.
     */
    public static boolean isMediaDocument(Uri uri)
    {
        return "com.android.providers.media.documents".equals(uri.getAuthority());
    }

    static boolean onClick_message_helper(final View v, boolean is_selected, final Message message_)
    {
        // KHANDAQ (wave 1, 30.11.2026): whether the row is chosen is the selection's to say, not the row's: the menu of a
        // message (AirMessagePopup) lets its message go without the row being told.
        is_selected = selected_messages.contains(message_.id);
        // KHANDAQ (redesign v2, C03 Select, 20.12.2026): the auto-delete timer's service line is nobody's message:
        // Select never picks it nor counts it (its row has no mark), as iOS leaves it out of editing (canEditRowAt).
        if (!is_selected && AutoDeleteFriend.isLine(message_))
        {
            return false;
        }
        try
        {
            if (is_selected)
            {
                AirBubbles.setChosen(v, false);
                is_selected = false;
                selected_messages.remove(message_.id);
                selected_messages_text_only.remove(message_.id);
                selected_messages_incoming_file.remove(message_.id);
                // KHANDAQ (user video 17.08): "Save" must need something TO save. On de-selecting the
                // last message both sets are empty, and the old test (0 == 0) turned the icon ON one
                // frame before amode.finish() tore the bar down — the user saw Save flash and vanish,
                // and if they caught it mid-fade the export ran against an already-cleared selection.
                if (!selected_messages.isEmpty()
                    && (selected_messages_incoming_file.size() == selected_messages.size()))
                {
                    amode_save_menu_item.setVisible(true);
                }
                else
                {
                    amode_save_menu_item.setVisible(false);
                }

                if (selected_messages.size() == 1)
                {
                    amode_info_menu_item.setVisible(ToolbarActionMode.MESSAGE_INFO);
                }
                else
                {
                    amode_info_menu_item.setVisible(false);
                }

                if (selected_messages.isEmpty())
                {
                    // last item was de-selected
                    amode.finish();
                }
                // KHANDAQ (redesign v2, C03 Select): the bar in the place of the field counts them, as this
                // mode is prepared again below; the bar at the top has no count of its own.
            }
            else
            {
                if (!selected_messages.isEmpty())
                {
                    // KHANDAQ (01.12.2026, #102): its bubble takes the selected fill, its row the check mark.
                    AirBubbles.setChosen(v, true);
                    is_selected = true;
                    selected_messages.add(message_.id);
                    if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                    {
                        selected_messages_text_only.add(message_.id);
                    }
                    else if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                    {
                        // KHANDAQ (#13): voice messages are listen-only — never offer "save" for them.
                        // KHANDAQ (task 14, 03.12.2026): a file of ours is saved as one of theirs is.
                        if (!HelperFiletransfer.isVoiceMessage(message_))
                        {
                            selected_messages_incoming_file.add(message_.id);
                        }
                    }

                    if (selected_messages_incoming_file.size() == selected_messages.size())
                    {
                        amode_save_menu_item.setVisible(true);
                    }
                    else
                    {
                        amode_save_menu_item.setVisible(false);
                    }

                    if (selected_messages.size() == 1)
                    {
                        amode_info_menu_item.setVisible(ToolbarActionMode.MESSAGE_INFO);
                    }
                    else
                    {
                        amode_info_menu_item.setVisible(false);
                    }

                    // KHANDAQ (redesign v2, C03 Select): the bar in the place of the field counts them, as this
                    // mode is prepared again below; the bar at the top has no count of its own.
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        // KHANDAQ (tester): re-prepare the action menu after the selection changes so Reply/Edit
        // visibility (which depend on the current selection) update immediately, not only after the
        // overflow is opened. Skip when the selection just emptied (amode is being finished).
        try
        {
            if (amode != null && !selected_messages.isEmpty())
            {
                amode.invalidate();
            }
        }
        catch (Exception ignored)
        {
        }
        return is_selected;
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the message of this row went at its end: the choice of
     * Select lets it go as a tap lets it go, and its bar counts the rest; the last one gone ends it. On the main thread.
     */
    static void choiceLetsGo(final long rowId)
    {
        if (!selected_messages.remove(rowId))
        {
            return;
        }
        selected_messages_text_only.remove(rowId);
        selected_messages_incoming_file.remove(rowId);
        try
        {
            if (amode == null)
            {
                return;
            }
            if (selected_messages.isEmpty())
            {
                amode.finish();
                return;
            }
            if (amode_save_menu_item != null)
            {
                amode_save_menu_item.setVisible(selected_messages_incoming_file.size() == selected_messages.size());
            }
            if (amode_info_menu_item != null)
            {
                amode_info_menu_item.setVisible(selected_messages.size() == 1 && ToolbarActionMode.MESSAGE_INFO);
            }
            // KHANDAQ (redesign v2, C03 Select): prepared again, this mode has the bar in the place of the field count
            // the rest.
            amode.invalidate();
        }
        catch (Exception e)
        {
            Log.i(TAG, "choiceLetsGo:EE:" + e.getMessage());
        }
    }

    static class long_click_message_return
    {
        boolean is_selected;
        boolean ret_value;
    }

    static long_click_message_return onLongClick_message_helper(Context context, final View v, boolean is_selected, final Message message_)
    {
        long_click_message_return ret = new long_click_message_return();

        try
        {
            // KHANDAQ (wave 1, 30.11.2026): as for a tap, the selection says whether the row is chosen.
            is_selected = selected_messages.contains(message_.id);
            if (is_selected)
            {
                ret.is_selected = true;
            }
            else
            {
                if (selected_messages.isEmpty())
                {
                    try
                    {
                        add_to_selection(message_);
                        ret.is_selected = true;
                        // KHANDAQ (wave 1, 30.11.2026): the message held down opens its menu beside it, as in
                        // Telegram (AirMessagePopup); its Select starts the selection bar. Without a window for the
                        // menu the bar comes at once, as before.
                        if (!AirMessagePopup.openDirect(context, v, message_))
                        {
                            if (AutoDeleteFriend.isLine(message_))
                            {
                                // KHANDAQ (C03 Select, 20.12.2026): a service line has no Select: it lets go of the
                                // choice it joined for its menu, and no bar comes.
                                choiceLetsGo(message_.id);
                                ret.is_selected = false;
                            }
                            else
                            {
                                start_selection(context);
                            }
                        }
                        ret.ret_value = true;
                        return ret;
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        ret.ret_value = true;
        return ret;
    }

    /** The message joins the selection; its row shows it once the bar of the selection is up ({@link #start_selection}). */
    static void add_to_selection(final Message message_)
    {
        selected_messages.add(message_.id);
        if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
        {
            selected_messages_text_only.add(message_.id);
        }
        else if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // KHANDAQ (#13): voice messages are listen-only: never offer "save" for them.
            // KHANDAQ (task 14, 03.12.2026): a file of ours is saved as one of theirs is.
            if (!HelperFiletransfer.isVoiceMessage(message_))
            {
                selected_messages_incoming_file.add(message_.id);
            }
        }
    }

    /**
     * The selection bar over what is selected: the Select of a message's menu, or a long press with no window for the
     * menu. KHANDAQ (wave 1, 30.11.2026): split from the long press.
     */
    static void start_selection(final Context context)
    {
        amode = message_list_activity.startSupportActionMode(new ToolbarActionMode(context));
        amode_save_menu_item = amode.getMenu().findItem(R.id.action_save);
        amode_info_menu_item = amode.getMenu().findItem(R.id.action_info);
        if (selected_messages_incoming_file.size() == selected_messages.size())
        {
            amode_save_menu_item.setVisible(true);
        }
        else
        {
            amode_save_menu_item.setVisible(false);
        }

        if (selected_messages.size() == 1)
        {
            amode_info_menu_item.setVisible(ToolbarActionMode.MESSAGE_INFO);
        }
        else
        {
            amode_info_menu_item.setVisible(false);
        }

        if (amode != null)
        {
            // KHANDAQ (redesign v2, C03 Select): the bar in the place of the field counts the messages picked.
            // KHANDAQ (tester): startSupportActionMode() ran onPrepareActionMode BEFORE the
            // message was added to selected_messages, so canReplyToCurrentSelection() was
            // evaluated on an empty selection and the "Reply" icon stayed hidden until the
            // overflow re-prepared the menu. Re-prepare now that the selection is set.
            amode.invalidate();
            if (MainActivity.message_list_fragment != null && MainActivity.message_list_fragment.adapter != null)
            {
                // KHANDAQ (01.12.2026, #102): the chosen message is drawn so while the bar is up.
                MainActivity.message_list_fragment.adapter.redraw_selection_only();
            }
        }
    }

    /**
     * KHANDAQ (redesign v2, C07): opens the chat with the person to call them (New call of the Calls tab), as its call
     * button does once it shows (EXTRA_START_CALL).
     */
    static void call_friend_from_chat(final Context c, final String friend_pubkey)
    {
        final Intent intent = new Intent(c, MessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("friendnum", tox_friend_by_public_key__wrapper(friend_pubkey));
        intent.putExtra("friend_pubkey", friend_pubkey);
        intent.putExtra(EXTRA_START_CALL, true);
        c.startActivity(intent);
    }

    static void show_messagelist_for_friend(Context c, String friend_pubkey, String fill_out_text)
    {
        Intent intent = new Intent(c, MessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (fill_out_text != null)
        {
            intent.putExtra("fillouttext", fill_out_text);
        }
        intent.putExtra("friendnum", tox_friend_by_public_key__wrapper(friend_pubkey));
        intent.putExtra("friend_pubkey", friend_pubkey);
        c.startActivity(intent);
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        setIntent(intent);
        final String new_friend_pubkey = intent.getStringExtra("friend_pubkey");
        if ((new_friend_pubkey == null) || new_friend_pubkey.equalsIgnoreCase(friend_pubkey))
        {
            if (airPanel != null && intent.getBooleanExtra(EXTRA_OPEN_DOSSIER, false))
            {
                airPanel.openDossierWhenShown();
            }
            // The same person: onResume follows and places the call.
            startCallWhenShown = intent.getBooleanExtra(EXTRA_START_CALL, false);
            intent.removeExtra(EXTRA_START_CALL);
            return;
        }
        try
        {
            if ((friend_pubkey != null) && (ml_new_message != null))
            {
                ChatDraftHelper.save_friend_draft(friend_pubkey, ml_new_message.getText().toString());
                // KHANDAQ (inbox #99): and the message the draft answers.
                ChatDraftHelper.save_friend_reply(friend_pubkey,
                                                  ChatReplyPreviewController.pendingReplyFor(ml_new_message));
            }
        }
        catch (Exception ignored)
        {
        }
        recreate();
    }

    public void scroll_to_bottom(View v)
    {
        // KHANDAQ (owner, 29.11): back to the latest reply a tap on a quote left first, as in Telegram; with none
        // left, to the end of the chat.
        final MessageListFragment shown = MainActivity.message_list_fragment;
        if ((shown != null) && shown.back_to_reply())
        {
            return;
        }
        try
        {
            MainActivity.message_list_fragment.listingsView.scrollToPosition(
                    MainActivity.message_list_fragment.adapter.getItemCount() - 1);
        }
        catch (Exception ignored)
        {
        }

        MessageListFragment.is_at_bottom = true;

        try
        {
            do_fade_anim_on_fab(MainActivity.message_list_fragment.unread_messages_notice_button, false,
                                this.getClass().getName());
            // KHANDAQ (redesign v2): back to its quiet look in the palette in force, not the old literal grey.
            MainActivity.message_list_fragment.tint_jump_button(false);
        }
        catch (Exception ignored)
        {
        }
    }
}

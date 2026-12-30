/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2022 Zoff <zoff@zoff.cc>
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

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.util.Size;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.speech.levelmeter.BarLevelDrawable;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.mikepenz.materialdrawer.AccountHeader;
import com.mikepenz.materialdrawer.AccountHeaderBuilder;
import com.mikepenz.materialdrawer.Drawer;
import com.mikepenz.materialdrawer.DrawerBuilder;
import com.mikepenz.materialdrawer.model.ProfileDrawerItem;
import com.mikepenz.materialdrawer.model.interfaces.IDrawerItem;
import com.mikepenz.materialdrawer.model.interfaces.IProfile;
import com.vanniktech.emoji.EmojiPopup;
import com.vanniktech.emoji.listeners.OnEmojiBackspaceClickListener;
import com.vanniktech.emoji.listeners.OnEmojiPopupDismissListener;
import com.vanniktech.emoji.listeners.OnEmojiPopupShownListener;
import com.vanniktech.emoji.listeners.OnSoftKeyboardCloseListener;
import com.vanniktech.emoji.listeners.OnSoftKeyboardOpenListener;
import com.zoffcc.applications.nativeaudio.NativeAudio;
import com.zoffcc.applications.sorm.GroupMessage;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import static com.zoffcc.applications.nativeaudio.NativeAudio.get_vu_in;
import static com.zoffcc.applications.nativeaudio.NativeAudio.get_vu_out;
import static com.zoffcc.applications.nativeaudio.NativeAudio.na_set_audio_play_volume_percent;
import static com.zoffcc.applications.trifa.AudioReceiver.channels_;
import static com.zoffcc.applications.trifa.AudioReceiver.sampling_rate_;
import static com.zoffcc.applications.trifa.CallingActivity.audio_thread;
import static com.zoffcc.applications.trifa.CameraWrapper.YUV420rotate90;
import static com.zoffcc.applications.trifa.GroupMessageListFragment.group_search_messages_text;
import static com.zoffcc.applications.trifa.HelperFiletransfer.resolve_uri_file_size;
import static com.zoffcc.applications.trifa.HelperFriend.format_group_peer_list_display_name;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.bytebuffer_to_hexstring;
import static com.zoffcc.applications.trifa.HelperGeneric.do_fade_anim_on_fab;
import static com.zoffcc.applications.trifa.HelperGeneric.get_uniq_tmp_filename;
import static com.zoffcc.applications.trifa.HelperGeneric.seconds_time_format_or_empty;
import static com.zoffcc.applications.trifa.HelperGeneric.set_calling_audio_mode;
import static com.zoffcc.applications.trifa.HelperGeneric.update_savedata_file_wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.get_group_peernum_from_peer_pubkey;
import static com.zoffcc.applications.trifa.HelperGroup.insert_into_group_message_db;
import static com.zoffcc.applications.trifa.HelperGroup.ngc_get_index_video_incoming_peer_list;
import static com.zoffcc.applications.trifa.HelperGroup.ngc_purge_video_incoming_peer_list;
import static com.zoffcc.applications.trifa.HelperGroup.ngc_set_video_call_icon;
import static com.zoffcc.applications.trifa.HelperGroup.ngc_update_video_incoming_peer_list;
import static com.zoffcc.applications.trifa.HelperGroup.ngc_update_video_incoming_peer_list_ts;
import static com.zoffcc.applications.trifa.HelperGroup.send_group_file;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_public_key__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.PREF__X_battery_saving_mode;
import static com.zoffcc.applications.trifa.MainActivity.PREF__audio_play_volume_percent;
import static com.zoffcc.applications.trifa.MainActivity.PREF__ngc_video_bitrate;
import static com.zoffcc.applications.trifa.MainActivity.PREF__ngc_video_frame_delta_ms;
import static com.zoffcc.applications.trifa.MainActivity.PREF__ngc_video_max_quantizer;
import static com.zoffcc.applications.trifa.MainActivity.PREF__use_incognito_keyboard;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DIR;
import static com.zoffcc.applications.trifa.MainActivity.audio_out_buffer_mult;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.lookup_peer_listnum_pubkey;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages_incoming_file;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages_text_only;
import static com.zoffcc.applications.trifa.HelperGroup.ensure_group_in_tox;
import static com.zoffcc.applications.trifa.HelperGroup.get_effective_group_title;
import static com.zoffcc.applications.trifa.HelperGroup.group_send_failure_reason;
import static com.zoffcc.applications.trifa.HelperGroup.group_send_precheck_failure_reason;
import static com.zoffcc.applications.trifa.HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED;
import static com.zoffcc.applications.trifa.HelperGroup.should_refresh_group_connect_header;
import static com.zoffcc.applications.trifa.HelperGroup.format_group_list_status_subtitle;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_is_connected;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_offline_peer_count;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_count;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_name;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_savedpeer_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_peer_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_message;
import static com.zoffcc.applications.trifa.MainActivity.toxav_ngc_audio_decode;
import static com.zoffcc.applications.trifa.MainActivity.toxav_ngc_audio_encode;
import static com.zoffcc.applications.trifa.MainActivity.toxav_ngc_video_decode;
import static com.zoffcc.applications.trifa.MainActivity.toxav_ngc_video_encode;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_BYTE_USE_STORAGE_FRAMEWORK;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HIGHER_NGC_VIDEO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.HIGHER_NGC_VIDEO_QUANTIZER;
import static com.zoffcc.applications.trifa.TRIFAGlobals.INTERVAL_UPDATE_NGC_GROUP_ALL_USERS_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOWER_NGC_VIDEO_BITRATE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.LOWER_NGC_VIDEO_QUANTIZER;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NGC_AUDIO_PCM_BUFFER_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NGC_AUDIO_PCM_BUFFER_SAMPLES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NGC_NEW_PEERS_TIMEDELTA_IN_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TEXT_QUOTE_STRING_1;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TEXT_QUOTE_STRING_2;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_for_battery_savings_ts;
import static com.zoffcc.applications.trifa.ToxVars.MAX_GC_PACKET_CHUNK_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_HASH_LENGTH;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILESIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_VIDEO_AND_HEADER_SIZE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;
import static com.zoffcc.applications.trifa.TrifaToxService.wakeup_tox_thread;

public class GroupMessageListActivity extends KqActivity implements AirSelectBar.Host
{
    private static final String TAG = "trifa.GrpMsgLstActivity";
    static String group_id = "-1";
    String group_id_prev = "-1";
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the place of the group this screen shows: the group as
     * before, its feed, General or one topic (ForumTopicPlace). Set before the log's fragment is made; the paths that
     * store a row read it from their threads (shows_every_row_of, ForumTopicScreens.readOnScreen).
     */
    volatile ForumTopicPlace forum_place = ForumTopicPlace.GROUP;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 57 and 58): where the field of the feed keeps its text, for
     * this opening of the feed; null on every other place, whose field keeps it in the draft of its own (chat_id).
     */
    ForumTopicFeedDraft feed_draft = null;
    /** Where the saved state keeps the place, with the group ("saved_group_id"). */
    static final String SAVED_PLACE = "saved_forum_place";
    /** And the message the screen made again brings up ({@link #rebuilt_landing}). */
    static final String SAVED_LANDING = "saved_forum_landing";
    /**
     * KHANDAQ (GRP-16, 12.15; MED-29): the message the log loaded first brings up (ForumTopicScreens.EXTRA_LANDING, or
     * the one the gallery of this conversation went to, on_gallery_result), taken once by the log's fragment
     * ({@link #take_landing}); ChatGalleryReturn.NONE for none.
     */
    private long landing = ChatGalleryReturn.NONE;
    /**
     * KHANDAQ (MED-29, 12.15): the message another place of the group, opened on this screen (onNewIntent), opens at:
     * the saved state carries it to the screen built again for that place, whose landing it is. Not this screen's,
     * which resumes once more before it goes.
     */
    private long rebuilt_landing = ChatGalleryReturn.NONE;
    //
    static com.vanniktech.emoji.EmojiEditText ml_new_group_message = null;
    private GroupMentionInputController groupMentionInputController = null;
    EmojiPopup emojiPopup = null;
    ImageView insert_emoji = null;
    TextView ml_maintext = null;
    /** KHANDAQ (redesign, E13): the header, the line under the field and the read-only bar. */
    AirGroupPanel airPanel = null;
    /** KHANDAQ (inbox #81): the photos of the contacts behind members came in or changed (AirMemberContacts). */
    private final Runnable member_photos_changed = this::redraw_member_photos;
    ViewGroup rootView = null;
    //
    private static Thread NGC_Group_video_check_incoming_thread = null;
    private static boolean NGC_Group_video_check_incoming_thread_running = false;
    static Thread NGC_Group_video_play_thread = null;
    static Thread NGC_Group_audio_record_thread = null;
    private static boolean NGC_Group_video_play_thread_running = false;
    private static boolean NGC_Group_audio_record_thread_running = false;
    // KHANDAQ (security D-6): touched from the NGC video callback thread and the UI thread — a plain
    // HashMap here threw ConcurrentModificationException (DoS) during an active group video session.
    static Map<String, Long> lookup_ngc_incoming_video_peer_list = new java.util.concurrent.ConcurrentHashMap<String, Long>();
    static int ngc_incoming_video_peer_toggle_current_index = 0;
    static int flush_decoder = 0;
    static long last_video_seq_num = -1;
    static BarLevelDrawable ngc_audio_bar_in_v = null;
    static BarLevelDrawable ngc_audio_bar_out_v = null;
    private Runnable pendingNgcPermissionAction = null;
    //
    static GroupGroupAudioService ngc_group_audio_service = null;
    public static String ngc_channelId = "";
    static NotificationChannel ngc_notification_channel_group_audio_play_service = null;
    static NotificationManager ngc_nmn3 = null;
    static BlockingQueue<byte[]> ngc_audio_in_queue = new LinkedBlockingQueue<byte[]>(3 * 5);
    static BlockingQueue<byte[]> ngc_audio_out_queue = new LinkedBlockingQueue<byte[]>(3 * 5);
    //
    static View ngc_video_view_container = null;
    static CustomVideoImageView ngc_video_view = null;
    static CustomVideoImageView ngc_video_own_view = null;
    ImageButton ngc_camera_toggle_button = null;
    ImageButton ngc_camera_next_button = null;
    ImageButton ngc_video_quality_toggle_button = null;
    ImageButton ngc_mute_button = null;
    ImageButton ngc_video_off_button = null;
    static TextView ngc_camera_info_text = null;
    /** KHANDAQ (redesign v2, C07): Stop (your group video), and the faces of the two tiles (AirGroupVideoPanel). */
    ImageButton ngc_stop_video_button = null;
    /** KHANDAQ (redesign v2, C07; W6): Speaker of the group call, the group's sound from the loudspeaker or not. */
    ImageButton ngc_speaker_button = null;
    /** KHANDAQ (redesign v2, C07; W6): the group's live video on the whole screen, the kit's group call. */
    AirGroupCallScreen ngc_call_screen = null;
    /** Back while the call's screen shows gives the chat back, the video going on (as Minimise). */
    private final androidx.activity.OnBackPressedCallback ngc_call_screen_back =
            new androidx.activity.OnBackPressedCallback(false)
            {
                @Override
                public void handleOnBackPressed()
                {
                    minimize_ngc_call_screen();
                }
            };
    AirTileView ngc_video_their_face = null;
    AirTileView ngc_video_own_face = null;
    /** KHANDAQ (GRP-25, rule 34, Q7): the group's face at the call's end, which follows the photo as the other does. */
    AirTileView ngc_call_ended_group_face = null;
    /**
     * KHANDAQ (GRP-25, rule 34, Q7): the key of the photo of the header's read the group's faces of the call show
     * (GroupPhotos.photoKey, "null" for none); null while they show the list's read.
     */
    private String ngc_group_photo_shown = null;
    static final int NGC_FRONT_CAMERA_USED = 1;
    static final int NGC_BACK_CAMERA_USED = 2;
    static int ngc_active_camera_type = NGC_BACK_CAMERA_USED;
    static boolean ngc_audio_mute = true;
    static boolean ngc_video_off = true;
    static final int NGC_VIDEO_ICON_STATE_INACTIVE = 0;
    static final int NGC_VIDEO_ICON_STATE_INCOMING = 1;
    static final int NGC_VIDEO_ICON_STATE_ACTIVE = 2;
    ImageButton ml_button_01 = null;
    ImageButton ml_button_recaudio = null;
    /** KHANDAQ (redesign v2, C04): the gesture of the microphone, for the recording bar's Lock. */
    private AirVoiceHold voice_hold = null;
    static ChatVoiceRecordingUiHelper voiceRecordingUiHelper = null;
    static boolean ml_is_recording = false;
    static boolean ml_is_rec_ok = false;
    // KHANDAQ (UX-1, 02.12.2026): set when the recording ends before its (async) thread has even started: the thread
    // then self-aborts, so a recording ended at once cannot be left running.
    static volatile boolean voice_rec_abort = false;
    // KHANDAQ (Khandaq Testers 8249): the note being recorded, which the bar's pause button pauses and resumes.
    static final java.util.concurrent.atomic.AtomicReference<VoiceNoteRecorder> voice_note_recorder =
            new java.util.concurrent.atomic.AtomicReference<>(null);
    static volatile String ml_voice_recording_temp_path = null;
    static ImageButton ml_video_icon = null;
    /** KHANDAQ (redesign v2, W4): Search, an icon of the header where the kit's has it (searchInHeader). */
    private ImageButton ml_search_icon = null;
    static boolean sending_video_to_group = false;
    static String ngc_video_showing_video_from_peer_pubkey = "-1";
    static long ngc_video_frame_last_incoming_ts = -1L;
    // KHANDAQ (security D-5): cap incoming NGC video processing to ~30 fps. A flooding peer otherwise
    // forces ~0.5 MB of allocations + a UI-thread Runnable per frame → ANR/jank.
    static long ngc_video_frame_last_processed_ts = 0L;
    static final long NGC_VIDEO_MIN_FRAME_INTERVAL_MS = 33L;
    static long ngc_video_packet_last_incoming_ts = -1L;
    static long ngc_audio_packet_last_incoming_ts = -1L;
    static Bitmap ngc_video_frame_image = null;
    /**
     * KHANDAQ (group video frames, 17.12.2026): the pictures of the sender's video and of your camera, drawn on the
     * group video's thread (NgcVideoDrawer); made once, their converters only while the video goes.
     */
    static NgcVideoDrawer ngc_their_drawer = null;
    static NgcVideoDrawer ngc_own_drawer = null;
    static boolean attachemnt_instead_of_send = true;
    static final int MEDIAPICK_ID_001 = 8004;
    // KHANDAQ: group attach now mirrors the 1:1 sheet (camera + media grid).
    static final int CAMERA_PHOTO_ID = 8026;
    static final int CAMERA_VIDEO_ID = 8027;
    // KHANDAQ (Figma): "Файл" attach — pick any document (not just media) and send it.
    static final int FILEPICK_ID = 8028;
    private Uri pending_camera_capture_uri = null;

    private boolean mediaPreviewResultHandled = false;
    static ActionMode amode = null;
    static MenuItem amode_save_menu_item = null;
    static MenuItem amode_info_menu_item = null;
    static boolean oncreate_finished = false;
    /** KHANDAQ (redesign v2, C03): the kit's search field in the header (ChatSearchField, in place of SearchView). */
    ChatSearchField messageSearchView = null;
    /** KHANDAQ (MSG-13): the search of the group, its steps on the bar where the field of the message stands. */
    ChatSearchSession<GroupMessage> chatSearch = null;
    /** KHANDAQ (MSG-13): Back closes the search while it is open (ChatSearchBack). */
    androidx.activity.OnBackPressedCallback searchBack = null;
    /** KHANDAQ (MSG-13, C03 Select): what holds the place of the field: a search's steps, Select's bar, neither. */
    @Nullable
    private AirFieldHold fieldHold = null;
    private static long update_group_all_users_last_trigger_ts = 0;
    //
    static long last_processed_camera_frame = -1;

    private CameraDevice mCameraDevice;
    private CameraCaptureSession mCaptureSession;
    private ImageReader mImageReader;
    private HandlerThread mBackgroundThread;
    private Handler mBackgroundHandler;

    // static byte[] y_buf__ = new byte[240 * 320];
    static byte[] y_buf__ = new byte[480 * 640];
    static byte[] u_buf__ = new byte[(480 / 2) * (640 / 2)];
    static byte[] v_buf__ = new byte[(480 / 2) * (640 / 2)];

    private static final int CAMERAX_NGC_CAPTURE_MAX_IMAGES = 2;
    //


    // main drawer ----------
    Drawer group_message_drawer = null;
    AccountHeader group_message_drawer_header = null;
    ProfileDrawerItem group_message_profile_item = null;
    // long peers_in_list_next_num = 0;
    // main drawer ----------

    Handler group_handler = null;
    static Handler group_handler_s = null;
    private Runnable group_connect_header_refresh_runnable = null;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        oncreate_finished = false;
        HelperGeneric.logI(TAG, "onCreate");
        super.onCreate(savedInstanceState);
        HelperGeneric.logI(TAG, "onCreate:002");
        // KHANDAQ (APP-13 a15): the files of circles that an app the system stopped left in the cache go.
        CircleRecorder.sweep(this);

        // ---------- video stuff ----------
        final int ngc_frame_width_px = 480; // + 32; // 240 + 16;
        final int ngc_frame_height_px = 640; // 320;
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        ngc_video_frame_image = Bitmap.createBitmap(ngc_frame_width_px, ngc_frame_height_px, Bitmap.Config.ARGB_8888);
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        if (ngc_their_drawer == null)
        {
            ngc_their_drawer = new NgcVideoDrawer(this, ngc_frame_width_px, ngc_frame_height_px);
        }
        if (ngc_own_drawer == null)
        {
            ngc_own_drawer = new NgcVideoDrawer(this, ngc_frame_width_px, ngc_frame_height_px);
        }
        sending_video_to_group = false;
        // ---------- video stuff ----------

        amode = null;
        amode_save_menu_item = null;
        amode_info_menu_item = null;
        selected_group_messages.clear();
        selected_group_messages_text_only.clear();
        selected_group_messages_incoming_file.clear();

        try
        {
            // reset search and filter flags, sooner
            group_search_messages_text = null;
            GroupMessageListFragment.group_show_only_files = false;
            GroupMessageListFragment.group_attachment_filter_kind = MessageListFragment.ATTACH_ALL;
        }
        catch (Exception e)
        {
        }

        group_handler = new Handler(getMainLooper());
        group_handler_s = group_handler;

        Intent intent = getIntent();
        group_id = intent.getStringExtra("group_id");
        String place_value = intent.getStringExtra(ForumTopicPlace.EXTRA);
        if (savedInstanceState != null)
        {
            final String saved_group_id = savedInstanceState.getString("saved_group_id");
            if ((saved_group_id != null) && (!saved_group_id.equals("-1")))
            {
                group_id = saved_group_id;
                // KHANDAQ (GRP-16): and the place of it the screen showed.
                place_value = savedInstanceState.getString(SAVED_PLACE);
            }
        }
        // HelperGeneric.logI(TAG, "onCreate:003:conf_id=" + conf_id + " conf_id_prev=" + conf_id_prev);
        group_id_prev = group_id;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the place the intent opens, or the one kept, before the
        // log's fragment is made with the layout below; none opens the feed of a group with topics, every row of it.
        forum_place = ForumTopicPlace.of(place_value, ForumTopicPlaces.knowsTopicsOf(group_id));
        // KHANDAQ (GRP-16, 12.15; MED-29): the message the gallery of the dossier alone went to; built again for another
        // place of the group (onNewIntent), the message that place opens at; none else once the screen is made again,
        // which shows the log where it was.
        landing = (savedInstanceState == null) ? intent.getLongExtra(ForumTopicScreens.EXTRA_LANDING,
                                                                     ChatGalleryReturn.NONE)
                                               : savedInstanceState.getLong(SAVED_LANDING, ChatGalleryReturn.NONE);

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        setContentView(R.layout.activity_group_message_list);
        ViewUtil.applyImeBottomInsets(this); // KHANDAQ (#1): keep the input bar above the keyboard on edge-to-edge
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        MainActivity.group_message_list_activity = this;

        Toolbar toolbar = (Toolbar) findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        // KHANDAQ (MSG-13): Back closes an open search, after the screen of a group call that stands over it, whose
        // callback comes later (ChatSearchBack).
        searchBack = ChatSearchBack.attach(this, () -> (chatSearch != null) && chatSearch.hideList(),
                                           this::closeSearchForTheField);
        // KHANDAQ (redesign, E13): before the reply bar and the microphone are bound, both take the design's
        // colours from it.
        airPanel = new AirGroupPanel(this);
        // KHANDAQ (GRP-16): the header of General or a topic says its title, the group's name under it.
        airPanel.placeTitle = this::place_title;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): a topic closed to us takes nothing of ours: the panel
        // shows its bar in place of the field.
        airPanel.placeClosed = () -> ForumTopicScreens.closedToUs(shown_group_id(), forum_place.topic);
        read_place_title();

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        final Drawable drawer_header_icon = new IconicsDrawable(this).icon(GoogleMaterial.Icon.gmd_group).color(
                getResources().getColor(R.color.md_dark_primary_text)).sizeDp(100);

        group_message_profile_item = new ProfileDrawerItem().withName(
                getString(R.string.group_member_list_title)).withIcon(drawer_header_icon);

        // Create the AccountHeader
        group_message_drawer_header = new AccountHeaderBuilder().withActivity(
                this).withSelectionListEnabledForSingleProfile(false).withTextColor(
                getResources().getColor(R.color.md_dark_primary_text)).withHeaderBackground(
                R.color.colorHeader).withCompactStyle(true).addProfiles(
                group_message_profile_item).withOnAccountHeaderListener(new AccountHeader.OnAccountHeaderListener()
        {
            @Override
            public boolean onProfileChanged(View view, IProfile profile, boolean currentProfile)
            {
                return false;
            }
        }).build();

        //        PrimaryDrawerItem item1 = new PrimaryDrawerItem().withIdentifier(1).
        //                withIdentifier(1L).
        //                withName("User1").
        //                withIcon(GoogleMaterial.Icon.gmd_face);


        // create the drawer and remember the `Drawer` result object
        group_message_drawer = new DrawerBuilder().withActivity(this).withAccountHeader(
                group_message_drawer_header).withInnerShadow(false).withRootView(
                R.id.drawer_container).withShowDrawerOnFirstLaunch(false).withTranslucentStatusBar(
                false).withOnDrawerItemClickListener(new Drawer.OnDrawerItemClickListener()
        {
            @Override
            public boolean onItemClick(View view, int position, IDrawerItem drawerItem)
            {
                HelperGeneric.logI(TAG, "drawer:item=" + position);
                if (position == 1)
                {
                    // profile
                    try
                    {
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                return true;
            }
        }).build();
        DrawerBackHelper.attach(this, group_message_drawer);
        // KHANDAQ (task 19A, APP-09): the old member list of this drawer is no longer filled (the group dossier lists
        // the members and opens their profiles); the drawer stays only as the frame the screen hangs in, closed for
        // good, so no swipe from the edge opens it empty.
        group_message_drawer.getDrawerLayout().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);

        HelperToolbar.enableUpNavigation(this, toolbar);

        try
        {
            final androidx.recyclerview.widget.RecyclerView drawer_list = group_message_drawer.getRecyclerView();
            if (drawer_list != null)
            {
                drawer_list.setVerticalScrollBarEnabled(true);
                drawer_list.setNestedScrollingEnabled(true);
            }
        }
        catch (Exception ignored)
        {
        }

        rootView = (ViewGroup) findViewById(R.id.emoji_bar);
        ml_new_group_message = (com.vanniktech.emoji.EmojiEditText) findViewById(R.id.ml_new_message);
        HelperGeneric.apply_chat_input_field_style(ml_new_group_message);
        ChatReplyPreviewController.bind(this, ml_new_group_message);
        // KHANDAQ (0.2.60): a photo or a video pasted into the field goes out through the send preview.
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG pasted is asked about, as a document picked with File.
        ComposerMediaPaste.attach(ml_new_group_message, new ComposerMediaPaste.Sink()
        {
            @Override
            public void send(final List<Uri> uris)
            {
                sendPickedMediaToGroup(uris);
            }

            @Override
            public void ask(final Uri file, final Runnable next)
            {
                askPastedFile(file, next);
            }
        });
        groupMentionInputController = new GroupMentionInputController();
        groupMentionInputController.bind(this, ml_new_group_message, findViewById(R.id.emoji_bar),
                () -> group_id);
        if (airPanel != null)
        {
            airPanel.onShown = groupMentionInputController::showGroup;
        }

        messageSearchView = ChatSearchField.bind(findViewById(R.id.group_search_view_messages));
        messageSearchView.setQueryHint(getString(R.string.messages_search_default_text));
        // KHANDAQ: hidden until the header's Search icon opens it (enterGroupSearchMode; redesign v2, W4).
        // KHANDAQ (MSG-13): folded by default, as a chat with a person's: its X on an empty query folds it, and the
        // close listener gives the field of the message back (exitGroupSearchMode). Unfolded by default, that X did
        // nothing, and the bar of the steps held the place of the field until the group was left.
        messageSearchView.setIconifiedByDefault(true);
        messageSearchView.setOnCloseListener(() ->
        {
            exitGroupSearchMode();
            return false;
        });
        // KHANDAQ (MSG-13; redesign v2, C03 Select): what holds the place of the field, the steps of a search or the bar
        // of the messages picked. With a panel, the panel gives the field, its line and the bar of a group read only
        // back, as the group's state says then (left, read only or writing): it draws them again whenever that state
        // changes (its network, its members, our rights).
        fieldHold = new AirFieldHold(findViewById(R.id.emoji_bar), findViewById(R.id.air_compose_hint_row),
                                     findViewById(R.id.chat_search_steps),
                                     AirSelectBar.in(findViewById(android.R.id.content), this::selectBarActs),
                                     airPanel == null, airPanel == null, new FieldPlace());
        // KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md): the search leaves the log whole, brings what it finds to
        // the middle and steps through it on the bar where the field of the message stands (ChatSearchSession).
        chatSearch = new ChatSearchSession<>(new ChatSearchSession.Host<GroupMessage>()
        {
            @Override
            public List<GroupMessage> messages()
            {
                final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
                return (log == null) ? new ArrayList<>() : log.search_messages();
            }

            @Override
            public long idOf(final GroupMessage m)
            {
                return m.id;
            }

            @Override
            public String sourceOf(final GroupMessage m)
            {
                return m.TRIFA_MESSAGE_TYPE + "\n" + m.tox_group_peer_pubkey + "\n" + m.text + "\n" + m.file_name + "\n"
                       + m.filename_fullpath;
            }

            @Override
            public String wordsOf(final GroupMessage m)
            {
                return ChatSearchWords.ofGroup(m);
            }

            // KHANDAQ (inbox #181): who wrote a message found and when, for its row in the list (ChatSearchList).
            @Override
            public String authorOf(final GroupMessage m)
            {
                return AirTranscript.ours(m) ? "" : String.valueOf(m.tox_group_peer_pubkey);
            }

            @Override
            public ChatSearchSession.Who whoOf(final GroupMessage m)
            {
                if (AirTranscript.ours(m))
                {
                    return new ChatSearchSession.Who(true, getString(R.string.air_you), AirReactionWho.ownName(), 0,
                                                     null);
                }
                final String key = m.tox_group_peer_pubkey;
                final String name = AirReactionWho.memberName(m.group_identifier, key);
                return new ChatSearchSession.Who(false, name, name, AirModel.Tone.index(key),
                                                 AirMemberContacts.photoOf(m.group_identifier, key));
            }

            /** The moment its bubble shows (MessageClock.shownMs). */
            @Override
            public long timeOf(final GroupMessage m)
            {
                return AirRepository.shownMs(m);
            }

            @Override
            public void bringUp(final long id)
            {
                final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
                if (log != null)
                {
                    log.bring_up_search_match(id);
                }
            }

            @Override
            public void highlight(@Nullable final String query)
            {
                final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
                if (log != null)
                {
                    log.search_highlight(query);
                }
                else
                {
                    group_search_messages_text = query;
                }
            }
        }, new Handler(Looper.getMainLooper()), ChatSearchSession.Bar.in(findViewById(android.R.id.content)),
                ChatSearchList.in(findViewById(android.R.id.content), id -> {
                    if (chatSearch != null)
                    {
                        chatSearch.goTo(id);
                    }
                }));

        try
        {
            // reset search and filter flags
            messageSearchView.setQuery("", false);
            group_search_messages_text = null;
        }
        catch (Exception e)
        {
        }

        // do NOT pre-focus the input: with SOFT_INPUT_STATE_HIDDEN a tap on an
        // already-focused field is not a focus change and some IMEs never open.
        ChatInputBarHelper.ensureImeOpensOnTap(ml_new_group_message);
        // KHANDAQ (inbox #20, 27.11): before a draft or a shared text comes in.
        ChatInputBarHelper.keepEmojiCompatToShortTexts(ml_new_group_message);
        // KHANDAQ (0.2.56): text shared into a group (ShareActivity, show_messagelist_for_id) fills the field
        // as it does in a chat with one person. It was put in the intent and never read, so it was lost.
        boolean restored_shared_text = false;
        try
        {
            final String fillouttext = intent.getStringExtra("fillouttext");
            if ((fillouttext != null) && (fillouttext.length() > 0))
            {
                ml_new_group_message.setText("");
                ml_new_group_message.append(fillouttext);
                restored_shared_text = true;
            }
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (inbox #99): the message the draft answers comes back with its words, the bar over the field.
        // Shared text takes the draft's place and its reply's; a reply begun over another chat never stays pending.
        MessageReplyHelper.ReplyMeta draft_reply = null;
        String opened_draft = null;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): the feed's screen made again while the app runs goes
        // on with its opening, its field holding the draft it saved into last, a topic's too; a shared text opens anew.
        final ForumTopicFeedDraft goes_on = ((forum_place.kind == ForumTopicPlace.Kind.FEED) && !restored_shared_text)
                                            ? ForumTopicFeedDraft.goesOn(shown_group_id(), savedInstanceState) : null;
        try
        {
            if (!restored_shared_text && (group_id != null) && (!group_id.equals("-1")))
            {
                // KHANDAQ (ANR, 16.12.2026): from memory, or read on the drafts' writer while the main thread waits a
                // moment at most; one read later comes in once it is (take_late_draft).
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): the draft of the place on screen (chat_id), or
                // the one that the feed going on holds.
                final ChatDraftHelper.Draft kept = ChatDraftHelper.open_group(
                        (goes_on != null) ? goes_on.holds() : chat_id(), this::take_late_draft);
                if (kept != null)
                {
                    final String draft = kept.text;
                    if ((draft != null) && (!draft.isEmpty()))
                    {
                        ml_new_group_message.setText(draft);
                        // KHANDAQ (task 27): the field may keep less of a draft than it held (KhandaqEmojiShown).
                        ml_new_group_message.setSelection(Math.min(draft.length(), ml_new_group_message.length()));
                    }
                    draft_reply = kept.reply;
                    opened_draft = kept.text;
                }
            }
        }
        catch (Exception ignored)
        {
        }
        if (forum_place.kind == ForumTopicPlace.Kind.FEED)
        {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 58): an opening of the feed starts from General's;
            // one made again goes on (rule 47).
            feed_draft = (goes_on != null) ? goes_on : new ForumTopicFeedDraft(shown_group_id(), opened_draft);
        }
        try
        {
            ChatReplyPreviewController.restoreReply(this, draft_reply);
        }
        catch (Exception ignored)
        {
        }
        try
        {
            // hide softkeyboard initially
            // since it takes a lot of screen space
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        catch (Exception e)
        {
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        insert_emoji = (ImageView) findViewById(R.id.insert_emoji);
        ml_maintext = (TextView) findViewById(R.id.ml_maintext);
        ChatBubbleUiHelper.apply_chat_input_bar_theme(findViewById(R.id.emoji_bar));
        ml_video_icon = (ImageButton) findViewById(R.id.ml_video_icon);
        ml_search_icon = (ImageButton) findViewById(R.id.ml_search_icon);
        if (ml_search_icon != null)
        {
            ml_search_icon.setOnClickListener(v -> enterGroupSearchMode());
        }
        apply_chat_header();
        ngc_video_view_container = findViewById(R.id.ngc_video_view_container);
        ngc_video_view = findViewById(R.id.ngc_video_view);
        ngc_video_own_view = findViewById(R.id.ngc_video_own_view);
        ngc_camera_toggle_button = (ImageButton) findViewById(R.id.ngc_camera_toggle_button);
        ngc_camera_next_button = (ImageButton) findViewById(R.id.ngc_camera_next_button);
        ngc_video_quality_toggle_button = (ImageButton) findViewById(R.id.ngc_video_quality_toggle_button);
        ngc_mute_button = (ImageButton) findViewById(R.id.ngc_mute_button);
        ngc_video_off_button = (ImageButton) findViewById(R.id.ngc_video_off_button);
        ngc_camera_info_text = findViewById(R.id.ngc_camera_info_text);
        ngc_stop_video_button = findViewById(R.id.ngc_stop_video_button);
        ngc_speaker_button = findViewById(R.id.ngc_speaker_button);
        ngc_video_their_face = findViewById(R.id.ngc_video_their_face);
        ngc_video_own_face = findViewById(R.id.ngc_video_own_face);
        ngc_call_ended_group_face = findViewById(R.id.ngc_call_ended_group_face);
        ml_button_01 = (ImageButton) findViewById(R.id.ml_button_01);
        ml_button_recaudio = (ImageButton) findViewById(R.id.ml_button_recaudio);
        ngc_audio_bar_in_v = (BarLevelDrawable) findViewById(R.id.ngc_audio_bar_in_v);
        ngc_audio_bar_out_v = (BarLevelDrawable) findViewById(R.id.ngc_audio_bar_out_v);
        voiceRecordingUiHelper = ChatVoiceRecordingUiHelper.bind(findViewById(R.id.emoji_bar),
                new ChatVoiceRecordingUiHelper.RecordingActionListener()
                {
                    @Override
                    public void onSend()
                    {
                        signal_group_voice_recording_send();
                    }

                    @Override
                    public void onCancel()
                    {
                        signal_group_voice_recording_cancel();
                    }

                    @Override
                    public boolean onTogglePause()
                    {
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

        ngc_camera_info_text.setText("");

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        ngc_nmn3 = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
        {
            // KHANDAQ (testers' ideas, 0.2.67): the channel is named in the four languages and without "Tox"; its
            // description said its id.
            String channelName = getString(R.string.notification_channel_group_video);
            int importance = NotificationManager.IMPORTANCE_DEFAULT;
            ngc_channelId = "trifa_ngc_audio_play";
            ngc_notification_channel_group_audio_play_service = new NotificationChannel(ngc_channelId, channelName,
                                                                                        importance);
            ngc_notification_channel_group_audio_play_service.setDescription(
                    getString(R.string.notification_channel_group_video_desc));
            ngc_notification_channel_group_audio_play_service.setSound(null, null);
            ngc_notification_channel_group_audio_play_service.enableVibration(false);
            ngc_nmn3.createNotificationChannel(ngc_notification_channel_group_audio_play_service);
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // KHANDAQ (redesign v2, C07): the panel's look, the kit's group call (AirGroupVideoPanel): the tiles clipped
        // to their corners, a shade under their names, the faces while nobody sends and while your camera is off,
        // the controls' glyphs and states from the kit's icons (the Iconics glyphs and their green press went).
        AirGroupVideoPanel.styleTiles(findViewById(R.id.ngc_video_their_tile), findViewById(R.id.ngc_video_own_tile),
                                      ngc_camera_info_text, findViewById(R.id.ngc_video_own_name));
        bind_ngc_faces();
        show_ngc_senders_now(0, "");

        // on startup always use back camera
        ngc_active_camera_type = NGC_BACK_CAMERA_USED;
        HelperGeneric.logI(TAG, "ngc_active_camera_type(6)=" + ngc_active_camera_type);

        PREF__ngc_video_bitrate = LOWER_NGC_VIDEO_BITRATE;
        AirGroupVideoPanel.showQuality(ngc_video_quality_toggle_button,
                                       PREF__ngc_video_bitrate != LOWER_NGC_VIDEO_BITRATE);

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // KHANDAQ (redesign v2, C07): the controls act on a click (a tap, TalkBack's double tap, a keyboard's
        // Enter), no longer on a raw touch that TalkBack and a keyboard could not reach.
        ngc_camera_toggle_button.setOnClickListener(v -> ngc_flip_camera());
        ngc_camera_next_button.setOnClickListener(v -> ngc_next_sender());

        // on startup always mute mic
        ngc_audio_mute = true;
        ngc_audio_bar_in_v.setLevel(0);
        AirGroupVideoPanel.showMic(ngc_mute_button, ngc_audio_mute);
        ngc_mute_button.setOnClickListener(v -> ngc_toggle_mic());

        ngc_video_off = true;
        show_ngc_camera();
        ngc_video_off_button.setOnClickListener(v -> ngc_toggle_camera());

        ngc_video_quality_toggle_button.setOnClickListener(v -> ngc_toggle_quality());
        // KHANDAQ (redesign v2, C07; W6): Speaker as on a call (the same routes of the sound); Minimise and Back give
        // the chat back while the video goes on, the chat's video item brings the call again.
        show_ngc_speaker();
        ngc_speaker_button.setOnClickListener(v -> ngc_toggle_speaker());
        // The call is a layer over the whole chat, which stays as it is under it; as the layer goes the chat styles
        // its bars its own way again (AirChatPanel.styleWindow, as AirGroupPanel.start does).
        ngc_call_screen = new AirGroupCallScreen(this, ngc_video_view_container,
                                                 root -> AirChatPanel.styleWindow(this, root));
        findViewById(R.id.ngc_video_minimize_button).setOnClickListener(v -> minimize_ngc_call_screen());
        getOnBackPressedDispatcher().addCallback(this, ngc_call_screen_back);
        // KHANDAQ (redesign v2, C07; W7): the kit's `minimized`: the strip under the header brings the call back; the
        // kit's `ended`: Back to chat gives the chat.
        findViewById(R.id.ngc_call_strip).setOnClickListener(v -> show_ngc_call_screen());
        findViewById(R.id.ngc_call_ended_back).setOnClickListener(v -> hide_ngc_call_screen());
        final View endedOwnFace = findViewById(R.id.ngc_call_ended_own_face);
        if (endedOwnFace.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)
        {
            // The two faces overlap a little, as the kit draws them.
            ((ViewGroup.MarginLayoutParams) endedOwnFace.getLayoutParams()).setMarginStart(
                    -getResources().getDimensionPixelSize(R.dimen.kq_space_8));
        }
        // End: your group video stops, as from its icon in the header, and the call's end shows its length (W7); you
        // stay in the group. Only a stop: it never asks to start.
        ngc_stop_video_button.setOnClickListener(v -> {
            if (sending_video_to_group)
            {
                end_ngc_call(v.getContext());
            }
        });

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        applyGroupSearchIcon();
        applyGroupVideoIcon();
        ngc_video_view_container.setVisibility(View.GONE);

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        final View groupHeaderTap = findViewById(R.id.ml_header_group_info_tap);
        if (groupHeaderTap != null)
        {
            groupHeaderTap.setOnClickListener(v -> open_group_info_activity());
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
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

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        setUpEmojiPopup();

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // KHANDAQ (redesign v2, C04): the kit's smile inside the field, in the button's tint.
        final Drawable d1 = AirChatPanel.emojiGlyph(this, false);

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        insert_emoji.setImageDrawable(d1);

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        insert_emoji.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(final View v)
            {
                emojiPopup.toggle();
            }
        });

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // KHANDAQ (18.08): one design across platforms: the attachment menu opens from the button at the start
        // of the input bar, on iOS as here; nothing was removed.
        // KHANDAQ (redesign v2, C04): the kit's paperclip, tinted by the button; the send button is the arrow on the
        // round plate of the action colour (AirChatPanel.SEND_PLATE), and the microphone is the design system's,
        // bare as the paperclip (task 42, AirChatPanel.MIC_PLATE).
        final Drawable add_attachement_icon = ContextCompat.getDrawable(this, R.drawable.kq_ic_paperclip);
        final Drawable send_message_icon = AirChatPanel.sendIcon(this);
        final Drawable mic_icon = AirChatPanel.micIcon(this);

        ChatInputBarHelper.setupAttachButton(ml_button_01, add_attachement_icon, v -> send_attatchment(v));

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        if (PREF__use_incognito_keyboard)
        {
            ml_new_group_message.setImeOptions(
                    EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        }
        else
        {
            ml_new_group_message.setImeOptions(EditorInfo.IME_ACTION_SEND);
        }

        ChatInputBarHelper.bindMicSendTextWatcher(ml_new_group_message, ml_button_recaudio, mic_icon, send_message_icon);
        // KHANDAQ (task 26): the button shows what it records, the microphone or the camera, from the start.
        CircleButton.show(ml_button_recaudio, mic_icon);
        if (airPanel != null)
        {
            airPanel.start();
            // KHANDAQ (inbox #5, 27.11): the name and the picture at once, not when the first read comes back.
            airPanel.showFirst(group_id);
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        set_peer_count_header();
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        ml_button_recaudio.setOnLongClickListener(new View.OnLongClickListener()
        {
            @Override
            public boolean onLongClick(View v)
            {
                return start_group_voice_message_recording(v);
            }
        });
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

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
                    signal_group_voice_recording_send();
                    return;
                }

                if (ChatInputBarHelper.isSendMode((ImageButton) v))
                {
                    send_message_onclick(null);
                    return;
                }

                // KHANDAQ (task 26): with the camera on the button, that click starts a circle, locked.
                if (CircleChat.clicked(GroupMessageListActivity.this, circle_host))
                {
                    return;
                }

                // KHANDAQ (UX-1): a click that is no touch, the double tap of TalkBack or the Enter key, is a
                // tap: the recording goes on hands-free and the button of the bar sends it.
                if (start_group_voice_message_recording(v))
                {
                    lock_group_voice_recording();
                }
            }
        });

        // KHANDAQ (UX-1, 02.12.2026): the gesture of a person's chat: hold to record and lift to send, a tap to record
        // hands-free as before, slide toward the start edge to cancel and up to lock, in dp and mirrored in a
        // right-to-left interface. A group recorded by a tap only.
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
                // Through the long click, as in a person's chat: the same haptic as the finger goes down.
                return ml_button_recaudio.performLongClick();
            }

            @Override
            public void lock()
            {
                lock_group_voice_recording();
            }

            @Override
            public void send()
            {
                end_group_voice_recording(true);
            }

            @Override
            public void drop()
            {
                end_group_voice_recording(false);
            }
        }, circle_host));

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        HelperGeneric.logI(TAG, "onCreate:099");
        // KHANDAQ (task 19A, APP-09): Information of the group's row in the list.
        open_dossier_if_asked(getIntent());
        oncreate_finished = true;
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the group's draft read after its open drew (ChatDraftHelper.open_group). It comes in
     * as at the open while the field is still empty; its reply only while the bar is this screen's with none begun.
     */
    private void take_late_draft(final ChatDraftHelper.Draft kept)
    {
        if (isDestroyed() || (ml_new_group_message == null) || (ml_new_group_message.length() > 0))
        {
            return;
        }
        final String draft = kept.text;
        if ((draft != null) && (!draft.isEmpty()))
        {
            ml_new_group_message.setText(draft);
            ml_new_group_message.setSelection(Math.min(draft.length(), ml_new_group_message.length()));
        }
        if ((kept.reply != null) && ChatReplyPreviewController.waitsEmptyFor(ml_new_group_message))
        {
            ChatReplyPreviewController.restoreReply(this, kept.reply);
        }
        // KHANDAQ (GRP-16, rule 58): the field of the feed holds General's draft now.
        if (feed_draft != null)
        {
            feed_draft.took();
        }
    }

    /**
     * KHANDAQ (task 19A, APP-09): Information of a group's row opens its conversation with the group dossier over it,
     * as a contact's row opens theirs. Once: a screen built again (a turn of the phone) keeps this intent.
     */
    private void open_dossier_if_asked(@Nullable final Intent intent)
    {
        if ((intent == null) || !intent.getBooleanExtra(MessageListActivity.EXTRA_OPEN_DOSSIER, false))
        {
            return;
        }
        intent.removeExtra(MessageListActivity.EXTRA_OPEN_DOSSIER);
        open_group_info_activity();
    }

    /**
     * KHANDAQ (inbox #81): every member tile this screen shows, with the photo of the contact behind the member now:
     * the authors in the feed and the header. Main thread.
     */
    private void redraw_member_photos()
    {
        redraw_feed_member_photos();
        set_peer_count_header();
    }

    private static void redraw_feed_member_photos()
    {
        final GroupMessageListFragment fragment = MainActivity.group_message_list_fragment;
        if (fragment != null && fragment.adapter != null)
        {
            fragment.adapter.redraw_member_photos();
        }
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 6): what shows of the presence of members changed
     * (AirMemberPresence): the header with the list of "@", and the members' files, say it at once. Any thread.
     */
    void member_presence_changed()
    {
        set_peer_count_header();
        runOnUiThread(() -> {
            final GroupMessageListFragment fragment = MainActivity.group_message_list_fragment;
            if (fragment != null && fragment.adapter != null)
            {
                fragment.adapter.redraw_member_files();
            }
        });
    }

    /**
     * KHANDAQ (task 19A, PWR-02): the header's reads, one at a time and at most one more waiting. Every member who
     * came or went started a read of its own on a new thread, so a group coming online read itself once per member,
     * each read O(members).
     */
    private final CoalescedRead header_reads = new CoalescedRead(this::read_peer_count_header);
    /** KHANDAQ (task 19A, PWR-02): what the header's tick saw, so an unchanged group is not read whole. */
    private final AirGroupPanel.Look header_look = new AirGroupPanel.Look();

    /** Reads the header whole, off the main thread, and draws it. */
    void set_peer_count_header()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        header_reads.request(true);
    }

    /** The tick of the open conversation: the header is read whole only when a cheap look sees a change. */
    private void tick_peer_count_header()
    {
        header_reads.request(false);
    }

    private void read_peer_count_header(final boolean whole)
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        final AirGroupPanel panel = airPanel;
        if (panel != null)
        {
            // KHANDAQ (redesign, E13): the name, "N members, M online", what keeps a message from going
            // and whether this phone may write, read here and drawn in one go.
            final AirGroupPanel.Snapshot snapshot = AirGroupPanel.readIfChanged(
                    header_look, group_id, whole, System.currentTimeMillis());
            if (snapshot != null && main_handler_s != null)
            {
                main_handler_s.post(() -> panel.show(snapshot));
            }
            return;
        }
        final long conference_num = tox_group_by_groupid__wrapper(group_id);
        final String f_name = get_effective_group_title(conference_num, group_id);

        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    final String members_subtitle = format_group_list_status_subtitle(
                            GroupMessageListActivity.this, group_id);
                    if (members_subtitle != null && !members_subtitle.isEmpty())
                    {
                        ml_maintext.setText(f_name + "\n" + members_subtitle);
                    }
                    else if (tox_group_peer_count(conference_num) > -1)
                    {
                        ml_maintext.setText(f_name + "\n" + format_group_list_status_subtitle(
                                GroupMessageListActivity.this, group_id));
                    }
                    else
                    {
                        ml_maintext.setText(f_name);
                    }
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
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    private void start_group_connect_header_refresh()
    {
        stop_group_connect_header_refresh();
        if (group_handler == null)
        {
            return;
        }
        group_connect_header_refresh_runnable = new Runnable()
        {
            @Override
            public void run()
            {
                tick_peer_count_header();
                // KHANDAQ (#246): keep refreshing for as long as this chat is on screen, not only
                // while the group is joining or its mesh is degraded.
                //
                // The header is otherwise purely event-driven — the peer-join callback calls
                // update_group_in_groupmessagelist, which ends at set_peer_count_header. An event
                // that never arrives therefore freezes the count for good: reproduced by SIGSTOPing
                // the peer's process, where toxcore recovered on its own (tox_peers=2, CONNECTED,
                // fanout=1) while the header sat at "1 online" until the chat was re-entered. That
                // is what "only restarting the app fixes it" really was — a stale header, not a
                // broken mesh.
                //
                // Cheap: stop_group_connect_header_refresh runs in onPause, so nothing ticks when
                // the chat is not visible, and a tick reads the group whole only when a few calls into
                // toxcore see a change, or every 30 s (task 19A, AirGroupPanel.Look). The faster cadence
                // is kept for the states that actually change quickly.
                final long delay_ms = should_refresh_group_connect_header(group_id) ? 2000L : 5000L;
                if (group_handler != null)
                {
                    group_handler.postDelayed(this, delay_ms);
                }
            }
        };
        group_handler.postDelayed(group_connect_header_refresh_runnable, 2000L);
    }

    private void stop_group_connect_header_refresh()
    {
        if (group_handler != null && group_connect_header_refresh_runnable != null)
        {
            group_handler.removeCallbacks(group_connect_header_refresh_runnable);
        }
        group_connect_header_refresh_runnable = null;
    }

    @Override
    protected void onPause()
    {
        HelperGeneric.logI(TAG, "onPause");
        super.onPause();
        // KHANDAQ (wave 1, 30.11.2026): the menu of a message goes with its screen.
        AirMessagePopup.dismissShown();
        // KHANDAQ (task 26, APP-13 a15): a circle that records is dropped; its preview waits paused under a screen
        // over the conversation, and goes with the conversation that goes.
        CircleRecorder.away(this);
        CirclePlayback.stopAll();
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): what plays at the ear pauses as the chat goes.
        EarPlayback.chatHidden(this);
        if (groupMentionInputController != null)
        {
            groupMentionInputController.dismiss();
        }
        stop_group_connect_header_refresh();
        AirMemberContacts.removeListener(member_photos_changed);

        ChatInputBarHelper.resetMicSendIcon(ml_button_recaudio, AirChatPanel.micIcon(this));
        stop_group_voice_recording_ui();
        ml_is_recording = false;
        ml_is_rec_ok = false;
        delete_group_voice_recording_temp_file();

        // HINT: here we leave the GroupMessageListActivity
        //       but it could be that we are starting the CallingActivity because there is an icoming call
        //       then this would reset the values for the incoming call :-(
        stop_group_video(this, !Callstate.incoming_one_on_one_call);
        closeCamera();
        MainActivity.group_message_list_activity = null;
        ngc_video_packet_last_incoming_ts = -1;
        NGC_Group_video_check_incoming_thread_running = false;
        try
        {
            NGC_Group_video_check_incoming_thread.interrupt();
        }
        catch (Exception e)
        {
        }
        ngc_purge_video_incoming_peer_list();
        ngc_incoming_video_peer_toggle_current_index = 0;
        flush_decoder = 1;
        try
        {
            if ((group_id != null) && (!group_id.equals("-1")))
            {
                if (feed_draft != null)
                {
                    // KHANDAQ (GRP-16, rules 57 and 58): the feed's into the draft of one place (ForumTopicFeedDraft).
                    feed_draft.save(ml_new_group_message.getText().toString(),
                                    ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));
                }
                else
                {
                    ChatDraftHelper.save_group_draft(chat_id(), ml_new_group_message.getText().toString());
                    // KHANDAQ (inbox #99): and the message the draft answers.
                    ChatDraftHelper.save_group_reply(chat_id(),
                                                     ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));
                }
            }
        }
        catch (Exception ignored)
        {
        }
        // HelperGeneric.logI(TAG, "onPause:001:conf_id=" + conf_id);
        group_id = "-1";
        // HelperGeneric.logI(TAG, "onPause:002:conf_id=" + conf_id);
    }

    @Override
    public void onUserInteraction()
    {
        super.onUserInteraction();
        // KHANDAQ (01.12.2026, inbox #104): the person is at work in the group that is back (AirAbsence).
        AirUnreadMark.personAtWork();
    }

    @Override
    protected void onDestroy()
    {
        // KHANDAQ (APP-13 a15): its circle goes with the conversation, the screen built again too.
        CircleRecorder.gone(this);
        // KHANDAQ (MSG-13): nothing the search asked for runs after the group.
        if (chatSearch != null)
        {
            chatSearch.close();
        }
        // KHANDAQ (leak): release the static reply-bar view refs if they still point at this Activity.
        ChatReplyPreviewController.unbind(ml_new_group_message);
        if (group_handler != null)
        {
            group_handler.removeCallbacks(update_group_all_users_later);
        }
        // KHANDAQ (docs/GROUP-PHOTO.md, redesign v2): no change of a group's photo reaches the closed screen.
        if (airPanel != null)
        {
            airPanel.stop();
        }
        super.onDestroy();
    }

    @Override
    protected void onStop()
    {
        try
        {
            na_set_audio_play_volume_percent(100);
        }
        catch (Exception ee)
        {
            ee.printStackTrace();
        }

        if (emojiPopup != null)
        {
            emojiPopup.dismiss();
        }
        super.onStop();
        ChatInputBarHelper.resetMicSendIcon(ml_button_recaudio, AirChatPanel.micIcon(this));
        ml_is_recording = false;
        ml_is_rec_ok = false;
        delete_group_voice_recording_temp_file();
    }

    void apply_chat_header()
    {
        if (airPanel != null)
        {
            // KHANDAQ (redesign, E13): the design's surface, inks and icons instead of the green bar.
            airPanel.styleHeader();
            return;
        }
        ChatBubbleUiHelper.apply_chat_header_theme(
                (Toolbar) findViewById(R.id.toolbar),
                (android.view.View) null,
                findViewById(R.id.ml_header_group_info_tap),
                ml_maintext,
                null,
                ml_video_icon,
                this);
    }

    @Override
    protected void onResume()
    {
        HelperGeneric.logI(TAG, "onResume");
        super.onResume();
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): a voice note or a circle with sound may go to the earpiece.
        EarPlayback.chatShown(this);
        // KHANDAQ (APP-13 a15): the preview of its circle stays paused; another conversation's circle goes.
        CircleRecorder.back(this);
        apply_chat_header();

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        // reset update trigger timestamp
        update_group_all_users_last_trigger_ts = 0;

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        stop_group_video(this, true);
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        closeCamera();
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        ngc_video_packet_last_incoming_ts = -1;
        ngc_incoming_video_peer_toggle_current_index = 0;
        flush_decoder = 1;
        ngc_purge_video_incoming_peer_list();
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        try
        {
            na_set_audio_play_volume_percent(PREF__audio_play_volume_percent);
            HelperGeneric.logI(TAG, "NGC:PREF__audio_play_volume_percent=" + PREF__audio_play_volume_percent);
        }
        catch (Exception ee)
        {
            ee.printStackTrace();
        }
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        // HelperGeneric.logI(TAG, "onResume:001:conf_id=" + conf_id);

        if (group_id.equals("-1"))
        {
            group_id = group_id_prev;
            // HelperGeneric.logI(TAG, "onResume:001:conf_id=" + conf_id);
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 65): General or a topic takes its own notification
        // away; the feed, and the group as before, the notification of every place of the group.
        HelperMsgNotification.remove_place_notification(group_id, forum_place);
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        MainActivity.group_message_list_activity = this;
        // KHANDAQ (GRP-16, 12.15): a change of the topics held while the screen was away was told to the screen in
        // front alone (ForumTopicScreens.heldChanged): its title is read again as it comes back, not the one its opener
        // gave.
        read_place_title();
        if (airPanel != null)
        {
            // E21: what a viewer or a picker in front could not do, said under the field now it is back.
            AirComposerNotice.deliverOnReturn(airPanel::sayAtComposer);
        }
        wakeup_tox_thread();
        // KHANDAQ: off the UI thread — this path bootstraps DHT nodes with BLOCKING DNS resolves
        // (getaddrinfo) and re-syncs peers to the DB; on a slow resolver it froze onResume for
        // >5s and ANR'd the whole app every time a group chat came back to the foreground.
        final String fg_group_id = group_id;
        new Thread(() -> {
            try
            {
                HelperGroup.on_group_chat_foreground(fg_group_id);
                // KHANDAQ (ANR): ensure_group_in_tox runs a native tox_group_join + a PBKDF2 savedata
                // persist (HelperGroup.ensure_group_in_tox) that froze onResume on every group
                // foreground. Its return is unused here, so it runs on this existing background thread
                // rather than blocking the UI thread.
                ensure_group_in_tox(fg_group_id);
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }, "group-foreground").start();
        set_peer_count_header();
        start_group_connect_header_refresh();
        try
        {
            update_group_all_users();
        }
        catch (Exception e)
        {
        }
        // KHANDAQ (inbox #81): photos that came in while another screen was in front.
        AirMemberContacts.addListener(member_photos_changed);
        redraw_feed_member_photos();

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        NGC_Group_video_check_incoming_thread = new Thread()
        {
            @Override
            public void run()
            {
                HelperGeneric.logI(TAG, "NGC_Group_video_check_incoming_thread:starting ...");
                HelperGeneric.logI(TAG, "NGC_Group_video_check_incoming_thread_running:true:003");
                while (NGC_Group_video_check_incoming_thread_running)
                {
                    try
                    {
                        // HelperGeneric.logI(TAG, "NGC_Group_video_check_incoming_thread:running --=> " + (ngc_video_packet_last_incoming_ts + (2 * 1000)) + " " + System.currentTimeMillis());
                        ngc_update_video_incoming_peer_list_ts();
                        if ((ngc_video_packet_last_incoming_ts + (2 * 1000)) < System.currentTimeMillis())
                        {
                            if (sending_video_to_group)
                            {
                            }
                            else
                            {
                                ngc_set_video_call_icon(NGC_VIDEO_ICON_STATE_INACTIVE);
                            }
                        }
                        else
                        {
                            if (sending_video_to_group)
                            {
                            }
                            else
                            {
                                ngc_set_video_call_icon(NGC_VIDEO_ICON_STATE_INCOMING);
                            }
                        }

                        if (sending_video_to_group)
                        {
                            // KHANDAQ (redesign v2, C07; W6): the name of a member's key, never of "-1" (no one
                            // shown yet, or a key toxcore could not give), which read "Member #-1"; with no key
                            // known there is no name yet. The members with a key count; Next with two.
                            final String shown_key = AirGroupVideoPanel.shownSenderKey(
                                    ngc_video_showing_video_from_peer_pubkey, lookup_ngc_incoming_video_peer_list);
                            String peer_name_txt = "";
                            if (shown_key != null)
                            {
                                peer_name_txt = tox_group_peer_get_name__wrapper(group_id, shown_key);
                                if ((peer_name_txt == null) || (peer_name_txt.equals("")) ||
                                    (peer_name_txt.equals("-1")))
                                {
                                    peer_name_txt = getString(R.string.group_peer_unknown);
                                }
                            }
                            show_ngc_senders(AirGroupVideoPanel.knownSenders(lookup_ngc_incoming_video_peer_list),
                                             peer_name_txt);
                        }

                        try
                        {
                            Thread.sleep(2000);
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }
                }
                HelperGeneric.logI(TAG, "NGC_Group_video_check_incoming_thread:finished");
            }
        };
        NGC_Group_video_check_incoming_thread_running = true;
        NGC_Group_video_check_incoming_thread.start();

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState)
    {
        super.onSaveInstanceState(outState);
        final String id_to_save = group_id.equals("-1") ? group_id_prev : group_id;
        if ((id_to_save != null) && (!id_to_save.equals("-1")))
        {
            outState.putString("saved_group_id", id_to_save);
            // KHANDAQ (GRP-16): and the place of it on screen.
            outState.putString(SAVED_PLACE, forum_place.extra());
            // KHANDAQ (MED-29): and the message another place opened on this screen opens at, once.
            if (rebuilt_landing != ChatGalleryReturn.NONE)
            {
                outState.putLong(SAVED_LANDING, rebuilt_landing);
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): and the opening of the feed, which the screen made
            // again goes on with.
            if (feed_draft != null)
            {
                feed_draft.keep(outState);
            }
        }
    }

    /** KHANDAQ (UX-1): the recording goes on hands-free: the bar shows its pause, and its button sends. */
    static void lock_group_voice_recording()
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
    static void end_group_voice_recording(final boolean send)
    {
        if (!ml_is_recording)
        {
            voice_rec_abort = true;
        }
        else if (send)
        {
            signal_group_voice_recording_send();
        }
        else
        {
            signal_group_voice_recording_cancel();
        }
    }

    static void signal_group_voice_recording_send()
    {
        ml_is_rec_ok = true;
        ml_is_recording = false;
        stop_group_voice_recording_ui();
    }

    static void signal_group_voice_recording_cancel()
    {
        ml_is_rec_ok = false;
        ml_is_recording = false;
        stop_group_voice_recording_ui();
    }

    static void stop_group_voice_recording_ui()
    {
        set_recording_pop_visibilty_s(false);
    }

    static void delete_group_voice_recording_temp_file()
    {
        final String path = ml_voice_recording_temp_path;
        ml_voice_recording_temp_path = null;
        if (path != null)
        {
            try
            {
                new File(path).delete();
            }
            catch (Exception ignored)
            {
            }
        }
    }

    static String resolve_group_id_for_voice_send()
    {
        if ((group_id != null) && (!group_id.equals("-1")))
        {
            return group_id;
        }
        if (MainActivity.group_message_list_activity != null)
        {
            final String prev = MainActivity.group_message_list_activity.group_id_prev;
            if ((prev != null) && (!prev.equals("-1")))
            {
                return prev;
            }
        }
        return "-1";
    }

    /**
     * KHANDAQ (task 26): a circle goes into the group as a voice note goes (docs/VIDEO-MESSAGES.md sections 3 and 4): a
     * v1 group file under its name, its tag the file's id, answering what the bar quotes.
     */
    final CircleRecorder.Host circle_host = new CircleRecorder.Host()
    {
        @Override
        public void send(final File file, final String name, final String tagHex)
        {
            final String groupid = resolve_group_id_for_voice_send();
            if ("-1".equals(groupid))
            {
                return;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): none goes into a topic closed to us.
            if (ForumTopicScreens.closedToUs(groupid, HelperFileReply.topicForGroupSend(groupid)))
            {
                say(R.string.forum_topic_closed);
                return;
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): with the topic it goes into, its tag carrying it.
            final HelperFileReply.SendReply reply = HelperFileReply.forGroupFile(groupid);
            final GroupOutgoingFileHandle handle = MediaAlbumSend.writing(new String[]{tagHex, name},
                    () -> add_outgoing_file(GroupMessageListActivity.this, groupid, file.getParent(), file.getName(),
                                            null, file.length(), false, true, true, true, reply));
            if (handle != null)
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

    static void send_group_voice_recording_file(final Context context, final String audio_rec_filename_final)
    {
        if ((audio_rec_filename_final == null) || (audio_rec_filename_final.length() < 10))
        {
            return;
        }

        final String groupid = resolve_group_id_for_voice_send();
        if (groupid.equals("-1"))
        {
            HelperGeneric.logI(TAG, "send_group_voice_recording_file:no group id");
            return;
        }

        try
        {
            final File f2 = new File(audio_rec_filename_final);
            if (!waitForRecordedAudioFileReady(f2))
            {
                HelperGeneric.logI(TAG, "send_group_voice_recording_file:file not ready");
                AirComposerNotice.say(context.getString(R.string.group_file_prepare_failed), true);
                return;
            }

            HelperGeneric.logI(TAG, "send_group_voice_recording_file:add to FT queue");
            HelperGeneric.logI(TAG, "send_group_voice_recording_file:file_size_in_bytes=" + f2.length());
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): none goes into a topic closed to us.
            if (ForumTopicScreens.closedToUs(groupid, HelperFileReply.topicForGroupSend(groupid)))
            {
                AirComposerNotice.say(context.getString(R.string.forum_topic_closed), false);
                return;
            }
            // KHANDAQ (owner, 28.11): the note answers what the bar quotes; taken now, before its copy is made.
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): with the topic it goes into.
            final HelperFileReply.SendReply reply = HelperFileReply.forGroupFile(groupid);
            final GroupOutgoingFileHandle handle = add_outgoing_file(context, groupid, f2.getParent(), f2.getName(),
                    null, f2.length(), false, true, true, true, reply);
            if (handle == null)
            {
                HelperGeneric.logI(TAG, "send_group_voice_recording_file:add_outgoing_file failed");
            }
            else
            {
                // KHANDAQ (sounds, 29.11): a voice message queued: message_out.
                KhandaqSounds.messageSent();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "send_group_voice_recording_file:EE:" + e.getMessage());
            e.printStackTrace();
        }
    }

    private static boolean waitForRecordedAudioFileReady(final File file)
    {
        if (file == null)
        {
            return false;
        }

        final long deadline = System.currentTimeMillis() + 3000L;
        long lastSize = -1L;
        while (System.currentTimeMillis() < deadline)
        {
            final long size = file.length();
            if ((size > 0L) && (size == lastSize))
            {
                return true;
            }
            lastSize = size;
            try
            {
                Thread.sleep(50L);
            }
            catch (InterruptedException ignored)
            {
                Thread.currentThread().interrupt();
                break;
            }
        }

        return file.isFile() && file.length() > 0L;
    }

    boolean start_group_voice_message_recording(final View v)
    {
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

        if (!HelperCall.hasMicrophonePermission(v.getContext()))
        {
            // E21: refused, the rule stands under the field once the system has answered
            // (onRequestPermissionsResult); it used to be a toast about calls.
            HelperCall.requestCallPermissions((Activity) v.getContext(), true);
            return false;
        }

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
                ml_voice_recording_temp_path = null;

                set_recording_pop_text_s("0:00");
                set_recording_pop_visibilty_s(true);

                try
                {
                    HelperGeneric.logI(TAG, "record_audio:start");
                    File rec_dir = new File(SD_CARD_TMP_DIR);
                    if (!rec_dir.exists() && !rec_dir.mkdirs())
                    {
                        rec_dir = v.getContext().getCacheDir();
                    }
                    final String rec_base_dir = rec_dir.getAbsolutePath();
                    final String file_prefix = resolve_group_id_for_voice_send();
                    String audio_rec_filename = rec_base_dir + "/" + file_prefix + "_" + System.nanoTime();
                    String audio_rec_filename_uniq_part = get_uniq_tmp_filename(audio_rec_filename, 1000);
                    audio_rec_filename_final =
                            audio_rec_filename + "_" + audio_rec_filename_uniq_part + ".file.m4a";
                    File f = new File(audio_rec_filename_final);
                    boolean file_exists = true;
                    try
                    {
                        file_exists = f.exists();
                    }
                    catch (Exception e)
                    {
                        abort_group_voice_recording(false);
                        return;
                    }

                    long count = 0;
                    while (file_exists)
                    {
                        audio_rec_filename = rec_base_dir + "/" + file_prefix + "_" + System.nanoTime();
                        audio_rec_filename_uniq_part = get_uniq_tmp_filename(audio_rec_filename, 1000);
                        audio_rec_filename_final =
                                audio_rec_filename + "_" + audio_rec_filename_uniq_part + ".file.m4a";
                        f = new File(audio_rec_filename_final);
                        try
                        {
                            file_exists = f.exists();
                        }
                        catch (Exception e)
                        {
                            abort_group_voice_recording(false);
                            return;
                        }

                        try
                        {
                            Thread.sleep(50);
                        }
                        catch (Exception ignored)
                        {
                        }
                        count++;

                        if (count > 50)
                        {
                            abort_group_voice_recording(false);
                            return;
                        }
                    }

                    ml_voice_recording_temp_path = audio_rec_filename_final;
                    final File mAudioFile = new File(audio_rec_filename_final);
                    if (!HelperCall.hasMicrophonePermission(v.getContext()))
                    {
                        abort_group_voice_recording(false);
                        return;
                    }

                    // A note before whose thread has not seen its cancel yet gives the microphone up first,
                    // as AudioRecorder, one for the whole app, stopped it.
                    final VoiceNoteRecorder previous_recorder = voice_note_recorder.getAndSet(null);
                    if (previous_recorder != null)
                    {
                        previous_recorder.stop(false);
                    }
                    // KHANDAQ: best-out-of-the-box — voice messages are 64 kbps AAC (was 20 kbps), clearly
                    // clearer for a negligible size increase; VoiceNoteRecorder keeps that format.
                    final boolean rec_start_result = mAudioRecorder.start(v.getContext(), mAudioFile);
                    if (!rec_start_result)
                    {
                        HelperGeneric.logI(TAG, "record_audio:start:failed");
                        abort_group_voice_recording(false);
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

                        if (!HelperCall.hasMicrophonePermission(v.getContext()))
                        {
                            ml_is_rec_ok = false;
                            ml_is_recording = false;
                            break;
                        }

                        // A paused note's clock holds still, and so does the timer.
                        set_recording_pop_text_s(seconds_time_format_or_empty(mAudioRecorder.elapsedSeconds()));
                        set_recording_pop_level_s(mAudioRecorder.level());
                    }
                    // KHANDAQ (UX-1): ended before the thread began, it is dropped: no send.
                    if (voice_rec_abort)
                    {
                        ml_is_recording = false;
                        ml_is_rec_ok = false;
                    }

                    stop_group_voice_recording_ui();
                    final int rec_result = mAudioRecorder.stop(ml_is_rec_ok);
                    HelperGeneric.logI(TAG, "record_audio:finished:res=" + rec_result);
                    if (rec_result == -1)
                    {
                        ml_is_rec_ok = false;
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "record_audio:EE:" + e.getMessage());
                    e.printStackTrace();
                    ml_is_recording = false;
                    ml_is_rec_ok = false;
                }
                // A note an error left running stops here; a stopped one answers at once.
                mAudioRecorder.stop(false);
                voice_note_recorder.compareAndSet(mAudioRecorder, null);

                stop_group_voice_recording_ui();
                final boolean send_recording = ml_is_rec_ok;
                ml_is_recording = false;
                ml_is_rec_ok = false;

                if (send_recording)
                {
                    send_group_voice_recording_file(v.getContext(), audio_rec_filename_final);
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
                ml_voice_recording_temp_path = null;
            }
        };
        ml_rec_audio_thread.start();
        return true;
    }

    static void abort_group_voice_recording(final boolean send)
    {
        ml_is_rec_ok = send;
        ml_is_recording = false;
        stop_group_voice_recording_ui();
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

        if (group_handler_s != null)
        {
            group_handler_s.post(myRunnable);
        }
        else if (MainActivity.group_message_list_activity != null)
        {
            MainActivity.group_message_list_activity.runOnUiThread(myRunnable);
        }
    }

    /**
     * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): a level of the recorder, read on the timer's tick, for the
     * live wave of the recording bar; NONE (paused, stopped) adds no bar.
     */
    static void set_recording_pop_level_s(final float level)
    {
        final Handler handler = group_handler_s;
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

        if (group_handler_s != null)
        {
            group_handler_s.post(myRunnable);
        }
        else if (MainActivity.group_message_list_activity != null)
        {
            MainActivity.group_message_list_activity.runOnUiThread(myRunnable);
        }
    }

    private void setUpEmojiPopup()
    {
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
                final Drawable d1 = AirChatPanel.emojiGlyph(GroupMessageListActivity.this, true);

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
                final Drawable d1 = AirChatPanel.emojiGlyph(GroupMessageListActivity.this, false);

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
        emojiPopup = AirUi.emojiPanelColors(this, emojiPopupBuilder).build(ml_new_group_message);
    }

    String get_current_group_id()
    {
        return group_id;
    }

    /** KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the place of the group this screen shows. */
    ForumTopicPlace get_current_place()
    {
        return forum_place;
    }

    /** KHANDAQ (GRP-16, 12.15): the message the log loaded first brings up, taken once; ChatGalleryReturn.NONE. */
    long take_landing()
    {
        final long taken = landing;
        landing = ChatGalleryReturn.NONE;
        return taken;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): whether this screen, in front, shows every row of the
     * group {@code group}: the group as before, or its feed. A row that comes is then read as it comes, as before;
     * General and a topic read their own rows alone (ForumTopicScreens.readOnScreen).
     */
    boolean shows_every_row_of(@Nullable final String group)
    {
        final String shown = group_id;
        return (group != null) && is_valid_group_id(shown) && shown.equalsIgnoreCase(group)
               && forum_place.showsEveryRow();
    }

    /** The group this screen shows, paused too: onPause puts "-1" in group_id. */
    String shown_group_id()
    {
        return "-1".equals(group_id) ? group_id_prev : group_id;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): the id that the draft, the reply begun and the pins of the
     * place on screen are kept by: a topic's own; the group's for General, the feed and a group without topics, as
     * before.
     */
    String chat_id()
    {
        return forum_place.chatId(shown_group_id());
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the title of the place on screen for its header: General's
     * word, a topic's title as rule 34 shows it; until the group's topics are read, the one its opener showed, else
     * none yet. Null for the group and its feed, whose header says the group's name. Memory only.
     */
    @Nullable
    String place_title()
    {
        final ForumTopicPlace place = forum_place;
        if ((place.kind != ForumTopicPlace.Kind.GENERAL) && (place.kind != ForumTopicPlace.Kind.TOPIC))
        {
            return null;
        }
        final String read = ForumTopicScreens.titleIfRead(this, shown_group_id(), place);
        if (read != null)
        {
            return read;
        }
        final Intent opened = getIntent();
        return ((opened != null) && TextUtils.equals(place.extra(), opened.getStringExtra(ForumTopicPlace.EXTRA)))
               ? opened.getStringExtra(ForumTopicScreens.EXTRA_TITLE) : null;
    }

    /**
     * KHANDAQ (GRP-16): the topics of the group on screen read off the main thread, then the header of a topic and
     * the titles over the runs of the feed say them.
     */
    void read_place_title()
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): General reads them too: a reply that its draft keeps
        // goes into a topic, which may be closed since (ForumTopicScreens.closedToUs reads memory on this thread).
        if (forum_place.kind == ForumTopicPlace.Kind.GROUP)
        {
            return;
        }
        final String group = shown_group_id();
        ForumTopicScreens.READS.execute(() -> {
            ForumTopicScreens.held(group);
            runOnUiThread(() -> {
                if (isDestroyed())
                {
                    return;
                }
                if (airPanel != null)
                {
                    airPanel.placeChanged();
                }
                final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
                if ((log != null) && (log.getActivity() == this))
                {
                    log.topics_read();
                }
            });
        });
    }

    /** KHANDAQ (GRP-16): what is held for the topics of {@code group} changed (ForumTopicScreens.heldChanged). */
    void topics_changed(@Nullable final String group)
    {
        if ((group == null) || group.equalsIgnoreCase(shown_group_id()))
        {
            read_place_title();
        }
    }

    /** Restore chat context before gallery/preview callbacks (onActivityResult runs before onResume). */
    void prepareGroupMediaSendContext()
    {
        if (group_id.equals("-1") && group_id_prev != null && !group_id_prev.equals("-1"))
        {
            group_id = group_id_prev;
        }
        MainActivity.group_message_list_activity = this;
    }

    static boolean is_valid_group_id(final String id)
    {
        return id != null && !id.isEmpty() && !"-1".equals(id);
    }

    static String resolve_group_id_for_outgoing_attachment(final String groupid_local,
                                                           final boolean activity_group_num)
    {
        if (!activity_group_num)
        {
            return is_valid_group_id(groupid_local) ? groupid_local : null;
        }

        if (MainActivity.group_message_list_activity != null)
        {
            String gid = MainActivity.group_message_list_activity.get_current_group_id();
            if (!is_valid_group_id(gid))
            {
                gid = MainActivity.group_message_list_activity.group_id_prev;
            }
            if (is_valid_group_id(gid))
            {
                return gid;
            }
        }

        if (is_valid_group_id(groupid_local))
        {
            return groupid_local;
        }

        return null;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event)
    {
        // Only a physical keyboard's Enter (or the IME's explicit send action) sends, and only from the field; the
        // soft keyboard's Enter falls through to the multi-line field as a line break. On any other view of the chat
        // Enter presses that view (accessibility A-09).
        if (ChatInputBarHelper.sendsFromField(event, getCurrentFocus(), ml_new_group_message))
        {
            send_message_onclick(null);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    public static void add_quote_group_message_text(final String quote_text)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    if (MainActivity.group_message_list_activity != null)
                    {
                        ChatReplyPreviewController.startReplyToPlainText(MainActivity.group_message_list_activity,
                                quote_text);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                    HelperGeneric.logI(TAG, "add_quote_message_text:EE01:" + e.getMessage());
                }
            }
        };

        if (group_handler_s != null)
        {
            group_handler_s.post(myRunnable);
        }
    }

    // KHANDAQ (#T2): fetch the current location once and send it into the group as a
    // "khandaq-location:LAT,LON" message (wire-compatible with iOS + 1:1).
    void share_current_location_group()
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
                    // Restore group_id if onPause (shown while the permission dialog was up) set it to "-1";
                    // otherwise a first-run grant would silently drop the pin.
                    prepareGroupMediaSendContext();
                    final String gid = get_current_group_id();
                    if (gid != null && !gid.equals("-1"))
                    {
                        // KHANDAQ (0.2.56): the pin goes the way a caption does, which records it on this side,
                        // sent or waiting for the group to connect. Its result was dropped: a pin shared into a
                        // group not connected yet was lost, and one sent at once never showed in our own chat.
                        // Off the main thread: a send to a group still connecting waits for it a little.
                        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): into the place on screen, with the
                        // block of its topic; it takes no reply.
                        final String topic = forum_place.sendsInto(null);
                        final String pin = HelperLocationMessage.encode(latitude, longitude);
                        final android.content.Context app = getApplicationContext();
                        // KHANDAQ (sounds, 29.11): a location sent: message_out.
                        KhandaqSounds.messageSent();
                        final Thread send = new Thread(
                                () -> MediaSendPreviewHelper.sendGroupCaption(app, gid, pin, 0L, topic),
                                "grp-location-send");
                        send.setDaemon(true);
                        send.start();
                    }
                    else
                    {
                        AirComposerNotice.say(getString(R.string.location_share_failed), true);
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

    public void send_attatchment(View view)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): no file goes into a topic closed to us, where a reply
        // begun before it closed would take it (HelperFileReply.forGroupFile).
        if (ForumTopicScreens.closedToUs(group_id, forum_place.sendsInto(ChatReplyPreviewController.peekPending())))
        {
            AirComposerNotice.say(getString(R.string.forum_topic_closed), false);
            return;
        }
        // KHANDAQ (Figma attachments 2031:13703): mirror the 1:1 attach sheet — teal camera/video/gallery
        // chips + a grid of recent device media — but route everything to the GROUP send flow.
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet = AttachSheet.create(this);
        final View content = getLayoutInflater().inflate(R.layout.bottomsheet_attach, null);
        // KHANDAQ (X-1): Camera and Video only where the device has a camera.
        AttachSheet.showCameraWhereThereIsOne(this, content);
        // KHANDAQ (redesign v2, C04): the kit's glyphs in the action colour on the tint, and the close of the title.
        AttachSheet.styleOptions(this, content, sheet);
        // KHANDAQ (redesign, E8): the limit stands next to the choice, the same figure as the refusal.
        final TextView attachLimit = content.findViewById(R.id.attach_sheet_limit);
        attachLimit.setText(AirByteSize.groupLimitHint(this));
        attachLimit.setVisibility(View.VISIBLE);
        content.findViewById(R.id.attach_chip_camera).setOnClickListener(v -> {
            sheet.dismiss();
            open_group_camera_capture(false);
        });
        content.findViewById(R.id.attach_chip_video).setOnClickListener(v -> {
            sheet.dismiss();
            open_group_camera_capture(true);
        });
        content.findViewById(R.id.attach_chip_gallery).setOnClickListener(v -> {
            sheet.dismiss();
            open_group_gallery_picker();
        });
        content.findViewById(R.id.attach_chip_file).setOnClickListener(v -> {
            sheet.dismiss();
            open_group_file_picker();
        });
        // KHANDAQ (#T2): share current location into the group as a map bubble.
        content.findViewById(R.id.attach_chip_location).setOnClickListener(v -> {
            sheet.dismiss();
            share_current_location_group();
        });

        // KHANDAQ (redesign v2, C04, W1 and W2): the row of recent device media above the options; nothing asks for the
        // photos as the sheet opens, Gallery's own picker needs no permission. KHANDAQ (19.12.2026): read off the main
        // thread as in a chat with one person, and without the permission the tile "Show recent photos" stands at the
        // start of the row and asks when tapped (AttachSheet.offerRecent, RecentMediaAccess).
        AttachSheet.offerRecent(this, sheet, content, this::sendPickedMediaToGroup);

        sheet.setContentView(content);
        // KHANDAQ (tester 23.11): whole, not at the peek height, so nothing of it waits below the screen.
        AttachSheet.showWhole(sheet);
    }

    private void open_group_gallery_picker()
    {
        // KHANDAQ (Figma): clean media picker — modern Photo Picker (no Video/Photos/Audio tabs) on
        // Android 13+, else a media-only document picker. onActivityResult handling is unchanged.
        Intent intent = MediaSendPreviewHelper.buildMediaPickerIntent(this);
        mediaPreviewResultHandled = false;
        startActivityForResult(intent, MEDIAPICK_ID_001);
    }

    // KHANDAQ (Figma): "Файл" — the system document picker for any file type; the resulting Uri goes
    // straight through add_attachment_ngc (the same non-media send path a gallery pick falls back to).
    private void open_group_file_picker()
    {
        final Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        mediaPreviewResultHandled = false;
        try
        {
            startActivityForResult(intent, FILEPICK_ID);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "open_group_file_picker:EE:" + e.getMessage());
        }
    }

    private void open_group_camera_capture(final boolean video)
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

            final Intent intent = new Intent(video
                    ? android.provider.MediaStore.ACTION_VIDEO_CAPTURE
                    : android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, outUri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            if (intent.resolveActivity(getPackageManager()) == null)
            {
                AirComposerNotice.say(getString(R.string.attach_no_camera), false);
                return;
            }
            mediaPreviewResultHandled = false;
            startActivityForResult(intent, video ? CAMERA_VIDEO_ID : CAMERA_PHOTO_ID);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "open_group_camera_capture:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): as in a conversation (MessageListActivity.askPastedFile), in this
     * group, where a send that takes long asks with its time (GroupLongSend).
     */
    private void askPastedFile(final Uri file, final Runnable next)
    {
        MediaSendPreviewHelper.persistUriPermissions(this, java.util.Collections.singletonList(file));
        final Intent data = new Intent();
        data.setData(file);
        data.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        AirFileSendQuestion.askThen(this, file, group_id, () -> {
            prepareGroupMediaSendContext();
            // KHANDAQ (MED-25): a file goes byte for byte, whatever it holds.
            OutgoingMedia.sendingAsFiles(java.util.Collections.singleton(file), () -> {
                add_attachment_ngc(this, data, data, group_id, true);
            });
            KhandaqSounds.messageSent();
        }, next);
    }

    /** Route 1..N picked media Uris into the existing GROUP send preview / send flow. */
    private void sendPickedMediaToGroup(final java.util.List<Uri> uris)
    {
        if (uris == null || uris.isEmpty())
        {
            return;
        }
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
        mediaPreviewResultHandled = false;
        if (!MediaSendPreviewHelper.launchPreviewIfNeeded(this, picked,
                MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true))
        {
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send that takes over 15 minutes asks first.
            GroupLongSend.sendOrAsk(this, group_id, uris, GroupLongSend.files(this, uris,
                    () -> MediaSendPreviewHelper.dispatchAttachments(this, uris,
                            MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true), null));
        }
    }

    void open_group_info_activity()
    {
        try
        {
            if ((group_id == null) || (group_id.equals("-1")))
            {
                return;
            }

            // KHANDAQ (redesign, stage 3b): the group dossier; the old info screen is its "Group settings".
            AirGroupDossierActivity.open(this, group_id);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    /** What the group dossier asked of this conversation: its Files row, or Leave. */
    private void on_group_dossier_result(final int resultCode, @Nullable final Intent data)
    {
        if (resultCode != RESULT_OK || data == null)
        {
            return;
        }
        final String action = data.getStringExtra(AirGroupDossierActivity.EXTRA_ACTION);
        if (AirGroupDossierActivity.ACTION_LEFT.equals(action))
        {
            finish();
        }
        else if (AirGroupDossierActivity.ACTION_FILES.equals(action))
        {
            // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 10): the group's gallery, opened for a result. The dossier's
            // answer comes before onResume, while group_id says "-1" (onPause): the group is the one the screen keeps.
            ChatGalleryReturn.open(this, shown_group_id(), true);
        }
    }

    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7): the gallery of this group went to one of its messages. A
     * log a filter cut down shows the whole group again; the log onResume loads brings the message up (or says it is
     * not on this device; General and a topic open the place of another, GroupMessageListFragment.land_gallery). A
     * result of another chat, or none, leaves the conversation as it was. The result comes before onResume: group_id
     * says "-1" (onPause), and the log's fragment, paused, is not MainActivity's; the message waits on the screen for
     * the log, which takes it as it resumes ({@link #take_landing}).
     */
    private void on_gallery_result(final int resultCode, @Nullable final Intent data)
    {
        final long id = ChatGalleryReturn.messageFor(resultCode, data, shown_group_id(), true);
        if (id == ChatGalleryReturn.NONE)
        {
            return;
        }
        if (GroupMessageListFragment.group_show_only_files)
        {
            // onActivityResult comes before onResume, which reloads the history without the filter.
            GroupMessageListFragment.group_show_only_files = false;
            GroupMessageListFragment.group_attachment_filter_kind = MessageListFragment.ATTACH_ALL;
            GroupMessageListFragment.group_search_messages_text = null;
        }
        landing = id;
    }

    /**
     * Whether a member's name, tile or mention opens their own page: a member's key, never a service line's; and, by
     * KHANDAQ (GRP-02, docs/GROUP-SETTINGS.md section 7, rule 1), nothing of a group we left, from its chat as from its
     * dossier (it opened the page with Add to contacts, Mute and Hide).
     */
    static boolean opens_group_peer_info(@Nullable final String peer_pubkey, @Nullable final String group_identifier,
                                         final boolean group_left)
    {
        return peer_pubkey != null && group_identifier != null && !group_left
               && !peer_pubkey.equals(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY) && !peer_pubkey.equals("-1");
    }

    public static void open_group_peer_info_activity(final Context context, final String peer_pubkey,
                                                     final String group_identifier)
    {
        try
        {
            if ((context == null) || !opens_group_peer_info(peer_pubkey, group_identifier,
                                                            (group_identifier != null)
                                                            && HelperGroup.is_group_we_left(group_identifier)))
            {
                return;
            }

            final Intent intent = new Intent(context, GroupPeerInfoActivity.class);
            intent.putExtra("peer_pubkey", peer_pubkey);
            intent.putExtra("group_id", group_identifier);
            context.startActivity(intent);
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (0.2.56): the parts of a long group text go one after the other, and so do texts sent in a
     * row, on this one thread: NGC delivers one member's messages in the order they were sent, so the
     * members read them in that order. A thread per text could interleave two texts.
     */
    private static final ExecutorService GROUP_TEXT_SENDER = Executors.newSingleThreadExecutor(runnable ->
    {
        final Thread thread = new Thread(runnable, "grp-txt-send");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * What came of a group text from the field, on the main thread, once its sender is done with it
     * (GroupWholeSend.sendText): its rows are written as its parts came back, a part that went with its id, what waits
     * for the group under PENDING. KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a message whose first part waits waits
     * whole, as one row, and is cut as it goes; the rest of one whose first part went waits part by part. A refusal
     * stopped the text: the parts before it are in the chat, so the field keeps the text from the part refused on
     * (wire from unsent_start), not all of it.
     */
    private void finish_group_text_send(final String send_group_id, final String send_chat_id, final String wire,
                                        final int unsent_start, final long message_id,
                                        @Nullable final ForumTopicFeedDraft send_feed,
                                        @Nullable final MessageReplyHelper.ReplyMeta send_reply)
    {
        if (PREF__X_battery_saving_mode)
        {
            HelperGeneric.logI(TAG, "global_last_activity_for_battery_savings_ts:001:*PING*");
        }
        global_last_activity_for_battery_savings_ts = System.currentTimeMillis();

        if ((message_id != 0L) && (message_id != GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
            && (message_id != GroupWholeSend.LANE_IN_USE))
        {
            AirComposerNotice.say(group_send_failure_reason(message_id), true, AirErrorCode.groupSend(message_id));
            try
            {
                // KHANDAQ (#T5): restore only the VISIBLE text — the first part opens with the raw wire form
                // (reply header + [KQ|m|…] mention block); dumping it back would leak markers into
                // the input field AND the persisted draft.
                final String restored = GroupMentionHelper.cleanForClipboard(wire.substring(unsent_start));
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 57 and 58): one written on the feed goes back to
                // the draft that rule 58 gives it.
                if (send_feed != null)
                {
                    feed_text_back(send_feed, restored, send_reply);
                    return;
                }
                // KHANDAQ (GRP-16, 12.15): into the field only on a screen of the place it was written in: the field
                // is that of the screen made last, which may show another place by now and keep the text as its draft.
                final GroupMessageListActivity field_screen = groupActivityFrom(ml_new_group_message.getContext());
                if ((field_screen != null) && send_chat_id.equals(field_screen.chat_id()))
                {
                    ml_new_group_message.setText(restored);
                    ml_new_group_message.setSelection(Math.min(restored.length(), ml_new_group_message.length()));
                }
                ChatDraftHelper.save_group_draft(send_chat_id, restored);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): a text written on the feed that did not go. A
     * reply to a message of a topic goes back to the draft of that topic with its reply, unless the draft holds a text
     * of the topic's own: then to General's, the feed's own, with its reply; any other text to General's, as before
     * (ForumTopicFeedDraft.refused). It comes into the field only on a screen whose draft took it: the topic's, or
     * General's and the feed's, and its reply over it.
     */
    private static void feed_text_back(final ForumTopicFeedDraft feed, final String text,
                                       @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        final String into = feed.refused(text, reply);
        final GroupMessageListActivity field_screen = groupActivityFrom(ml_new_group_message.getContext());
        if ((field_screen == null) || !into.equalsIgnoreCase(field_screen.chat_id()))
        {
            return;
        }
        ml_new_group_message.setText(text);
        ml_new_group_message.setSelection(Math.min(text.length(), ml_new_group_message.length()));
        if (ForumTopicFeedDraft.answersTopic(reply))
        {
            ChatReplyPreviewController.restoreReply(field_screen, reply);
        }
        if (field_screen.feed_draft != null)
        {
            field_screen.feed_draft.took();
        }
    }

    /** Our row of a text to the group from the field: dated sent_timestamp, with toxcore's id or the PENDING one. */
    private static GroupMessage own_group_text_row(final String group_identifier, final String self_pubkey,
                                                   final int self_role, final String words, final long sent_timestamp,
                                                   final String message_id_tox)
    {
        GroupMessage m = new GroupMessage();
        m.is_new = false; // own messages are always "not new"
        m.tox_group_peer_pubkey = self_pubkey;
        m.direction = 1; // msg sent
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true; // !!!! there is not "read status" with conferences in Tox !!!!
        m.tox_group_peername = null;
        m.private_message = 0;
        m.group_identifier = group_identifier.toLowerCase();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent_timestamp;
        m.rcvd_timestamp = m.sent_timestamp; // since we do not have anything better assume "now"
        m.text = words;
        m.message_id_tox = message_id_tox;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.tox_group_peer_role = self_role;
        return m;
    }

    synchronized public void send_message_onclick(View view)
    {
        // HelperGeneric.logI(TAG,"send_message_onclick:---start");

        // KHANDAQ (#9): edit mode — the send button SAVES the edit instead of sending a new message
        if (ChatReplyPreviewController.isEditActive())
        {
            final String newBody =
                    HelperGeneric.normalize_chat_input_text(ml_new_group_message.getText().toString());
            if (newBody == null || newBody.trim().isEmpty())
            {
                // KHANDAQ (task 24): a caption saved empty goes for everyone, as Delete takes a text of ours.
                if (ChatReplyPreviewController.isCaptionEditActive())
                {
                    final com.zoffcc.applications.sorm.GroupMessage caption =
                            ChatReplyPreviewController.consumeEditGroup();
                    // KHANDAQ (task 27): one of removed emoji alone came into the field empty: saved so, it is
                    // unchanged, never deleted for everyone (HelperMessageEdit.emptySaveRemoves).
                    if (caption != null && HelperMessageEdit.emptySaveRemoves(HelperMessageEdit.groupEditBody(caption.text)))
                    {
                        HelperMessageEdit.removeGroupCaption(this, caption);
                    }
                    // KHANDAQ (19.12.2026, as iOS): the draft the field held before the edit comes back.
                    ChatReplyPreviewController.giveBackDraft(ml_new_group_message);
                }
                return;
            }
            // KHANDAQ (owner, 28.11): replies and messages with mentions are corrected too. The words change, the reply
            // header and the mention block before them stay byte for byte, and the limit counts the whole text.
            final com.zoffcc.applications.sorm.GroupMessage edited = ChatReplyPreviewController.peekEditGroup();
            final String newText = HelperMessageEdit.editedGroupText(edited, newBody);
            if ((edited != null) && (newText != null)
                && HelperMessageEdit.isUnchangedBody(HelperMessageEdit.groupEditBody(edited.text), newBody))
            {
                // The same words: the edit closes as after a save, and nothing is saved or sent; the draft the field
                // held before the edit comes back (clear).
                ChatReplyPreviewController.clear();
                return;
            }
            // KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md 3.2): Save asks the rule again and takes its way: a text
            // still waiting for the group changes between two passes of its queue, one that went goes as the packet.
            // KHANDAQ (ANR, 16.12.2026): the Save runs on its own thread (HelperMessageEdit.SAVE_THREAD), and its
            // outcome comes here while this edit is open; it waited on the main thread for the passes of the group's
            // queue.
            HelperMessageEdit.saveGroupEditLater(this, edited, newText, outcome -> {
                if (outcome == HelperMessageEdit.SaveOutcome.TOO_LONG)
                {
                    AirComposerNotice.say(getString(R.string.chat_edit_too_long), false);
                    return; // edit mode stays active so the user can shorten the text
                }
                final com.zoffcc.applications.sorm.GroupMessage egm = ChatReplyPreviewController.consumeEditGroup();
                if (outcome == HelperMessageEdit.SaveOutcome.SAVED)
                {
                    // KHANDAQ (19.12.2026, as iOS): the draft the field held before the edit comes back.
                    ChatReplyPreviewController.giveBackDraft(ml_new_group_message);
                }
                else if ((outcome == HelperMessageEdit.SaveOutcome.NO_WAY) && (egm != null))
                {
                    // Nothing went, the edit ended: the field keeps the words, to send as a new message.
                    // KHANDAQ (GRP-16, rule 53): a text of a topic closed since the edit began says so.
                    AirComposerNotice.say(getString(ForumTopicScreens.closedToUs(egm.group_identifier, egm.forum_topic)
                                                    ? R.string.forum_topic_closed
                                                    : HelperMessageEdit.noWayReason(HelperMessageEdit.groupEditFacts(
                                                            egm, System.currentTimeMillis()))), false);
                }
                else
                {
                    AirComposerNotice.say(getString(R.string.chat_edit_failed), true);
                }
            });
            return;
        }

        String msg = "";
        try
        {
            wakeup_tox_thread();

            final String normalized = HelperGeneric.normalize_chat_input_text(ml_new_group_message.getText().toString());
            if (normalized.isEmpty())
            {
                if (view != null)
                {
                    send_attatchment(view);
                }
                return;
            }

            // KHANDAQ (redesign, E13): nothing is cut. toxcore refuses a group message over 1372 bytes,
            // KHANDAQ (0.2.56): so a longer text goes as several messages; Send refused it, and a long paste
            // could not go at all.
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): messages of up to 4096 characters, the reply header and
            // the mention block in the first and counted in none, each in parts of up to 1372 bytes cut as 7.2
            // says, as the queue cuts a text that waited (AirGroupModel.textMessages), its parts after their map.
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): the topic it goes into, that of the message its
            // reply answers, else the place's (none for General), read before the reply is taken into the text: its
            // block opens every part, which holds 1348 bytes after it (12.2 rules 2 and 3).
            final String topic = forum_place.sendsInto(ChatReplyPreviewController.peekPending());
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): nothing goes into a topic closed to us, a reply
            // begun before it closed either: Send says so, and the text stays in the field with its reply. With the
            // reply cancelled the text is one of the place on screen. This holds whatever calls Send, Enter too.
            if (ForumTopicScreens.closedToUs(group_id, topic))
            {
                AirComposerNotice.say(getString(R.string.forum_topic_closed), false);
                return;
            }
            final java.util.List<GroupMentionHelper.MentionEntry> mentions =
                    GroupMentionHelper.collectMentionsForOutgoing(normalized, group_id);
            String withMentions = GroupMentionHelper.encodeMentionsBlock(normalized, mentions);
            if (!AirGroupModel.headFits(MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(),
                                                                  withMentions), normalized, topic))
            {
                withMentions = normalized;
            }

            // KHANDAQ (GRP-16, rule 58): the reply it answers, for the draft that a text of the feed may go back to.
            final MessageReplyHelper.ReplyMeta send_reply = ChatReplyPreviewController.peekPending();
            msg = ChatReplyPreviewController.composeOutgoingText(withMentions);

            final String send_block_reason = group_send_precheck_failure_reason(group_id);
            if (send_block_reason != null)
            {
                AirComposerNotice.say(send_block_reason, false);
                return;
            }

            try
            {
                final String self_pubkey = tox_group_self_get_public_key(
                        tox_group_by_groupid__wrapper(group_id)).toUpperCase();
                int self_role = -1;
                try
                {
                    int peer_role_get = tox_group_self_get_role(tox_group_by_groupid__wrapper(group_id));
                    if (peer_role_get >= 0)
                    {
                        self_role = peer_role_get;
                    }

                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                final List<MessageSplitter.GroupCut> messages = AirGroupModel.textMessages(msg, topic);
                final List<int[]> ranges = new ArrayList<>();
                for (final MessageSplitter.GroupCut message : messages)
                {
                    ranges.addAll(message.parts);
                }
                if (!ranges.isEmpty())
                {
                    // Each part is a row of its own, dated when the text was written: its message m t + 16m and the
                    // part k of that message t + 16m + k (GroupWholeSend.dated). The chat sorts by time, and no row
                    // of another text of ours stands among them.
                    final long t = GroupWholeSend.dated(group_id, messages.size());
                    final int row_role = self_role;
                    final String wire = msg;
                    final String send_group_id = group_id;
                    // KHANDAQ (GRP-16): the draft a text that did not go comes back to is its place's.
                    final String send_chat_id = chat_id();
                    // KHANDAQ (GRP-16, rules 57 and 58): and one of the feed's by the opening that wrote it.
                    final ForumTopicFeedDraft send_feed = feed_draft;
                    // KHANDAQ (sounds, 29.11): the text goes: message_out, once for all its parts.
                    KhandaqSounds.messageSent();
                    HelperGeneric.clear_chat_input_field(ml_new_group_message);
                    if (feed_draft != null)
                    {
                        // KHANDAQ (GRP-16, rule 57): the draft that held the text loses it, and General's.
                        feed_draft.sent();
                    }
                    else
                    {
                        ChatDraftHelper.clear_group_draft(chat_id());
                    }
                    if (emojiPopup != null)
                    {
                        emojiPopup.dismiss();
                    }

                    GROUP_TEXT_SENDER.execute(() ->
                    {
                        final long group_num = tox_group_by_groupid__wrapper(send_group_id);
                        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): each message in the group's lane, as one message
                        // of the group or as its parts right after their map, and the members away woken with its
                        // first part; each row written as its part comes back, in the lane (GroupWholeSend.sendText).
                        final GroupWholeSend.Stop stop = GroupWholeSend.sendText(
                                send_group_id, group_num, wire, messages, t,
                                (words, sent_timestamp, message_id_tox) -> own_group_text_row(
                                        send_group_id, self_pubkey, row_role, words, sent_timestamp, message_id_tox),
                                topic);
                        final int unsent_start = (stop.at < ranges.size()) ? ranges.get(stop.at)[0] : wire.length();
                        runOnUiThread(() -> finish_group_text_send(send_group_id, send_chat_id, wire, unsent_start,
                                                                   stop.result, send_feed, send_reply));
                    });
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    static final class GroupOutgoingFileHandle
    {
        final String groupId;
        final String msgIdHash;
        final boolean chunked;

        GroupOutgoingFileHandle(final String groupId, final String msgIdHash, final boolean chunked)
        {
            this.groupId = groupId;
            this.msgIdHash = msgIdHash;
            this.chunked = chunked;
        }
    }

    static GroupOutgoingFileHandle add_attachment_and_get_handle(final Context c, final Intent data,
                                                                 final String groupid_local,
                                                                 final boolean activity_group_num)
    {
        return add_attachment_and_get_handle(c, data, groupid_local, activity_group_num, true, null);
    }

    /** {@code reply}: the reply the send took as it was confirmed, for its first file that writes a row; may be null. */
    static GroupOutgoingFileHandle add_attachment_and_get_handle(final Context c, final Intent data,
                                                                 final String groupid_local,
                                                                 final boolean activity_group_num,
                                                                 final boolean startTransferImmediately,
                                                                 @Nullable final HelperFileReply.SendReply reply)
    {
        try
        {
            if ((data == null) || (data.getData() == null))
            {
                return null;
            }

            final String fileName = HelperFiletransfer.provider_display_name(c, data.getData());

            final String fileName_ = MediaAlbumSend.nameFor(
                    data, HelperFiletransfer.resolve_attachment_display_name(c, data.getData(), fileName));
            if (fileName_ == null)
            {
                return null;
            }

            final String groupid = resolve_group_id_for_outgoing_attachment(groupid_local, activity_group_num);
            if (groupid == null)
            {
                HelperGeneric.logI(TAG, "add_attachment_and_get_handle:no group id local=" + groupid_local
                        + " activityPeer=" + activity_group_num);
                return null;
            }

            return add_outgoing_file(c, groupid, data.getData().toString(), fileName_, data.getData(), 0, false,
                                     activity_group_num, false, startTransferImmediately, reply);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_attachment_and_get_handle:EE:" + e.getMessage());
            return null;
        }
    }

    static GroupOutgoingFileHandle add_attachment_from_uri(final Context c, final Uri uri, final String groupid_local,
                                                           final boolean activity_group_num,
                                                           final boolean startTransferImmediately,
                                                           @Nullable final HelperFileReply.SendReply reply)
    {
        if (uri == null)
        {
            return null;
        }
        final Intent single = new Intent();
        single.setData(uri);
        single.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return add_attachment_and_get_handle(c, single, groupid_local, activity_group_num, startTransferImmediately,
                                             reply);
    }

    /**
     * A file picked or shared, to the group. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): the screen's
     * ({@code activity_group_num}) goes into the place on screen; any other into {@code topic}, the topic chosen for
     * it (null for General).
     */
    static void add_attachment_ngc(Context c, Intent data, Intent orig_intent, String groupid_local,
                                   boolean activity_group_num, @Nullable final String topic)
    {
        HelperGeneric.logI(TAG, "add_attachment:001");

        try
        {
            final String fileName = HelperFiletransfer.provider_display_name(c, data.getData());

            final String fileName_ = HelperFiletransfer.resolve_attachment_display_name(c, data.getData(), fileName);
            // KHANDAQ (MED-25): a file the person chose goes as a file on the threads below too (OutgoingMedia).
            final java.util.Set<String> as_files = OutgoingMedia.asFilesNow();

            if (fileName_ != null)
            {
                if (activity_group_num)
                {
                    HelperGeneric.logI(TAG, "add_outgoing_file:activity_group_num:true");
                    // KHANDAQ (owner, 28.11): the reply is taken as the send is confirmed, on the UI thread, not
                    // after the copy the thread below makes.
                    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): with the topic it goes into.
                    final HelperFileReply.SendReply reply = HelperFileReply.forGroupFile(groupid_local);
                    final Thread t = new Thread()
                    {
                        @Override
                        public void run()
                        {
                            if (groupid_local.equals("-1"))
                            {
                                // ok, we need to wait for onResume to finish and give us the friendnum
                                HelperGeneric.logI(TAG,
                                      "add_outgoing_file:ok, we need to wait for onResume to finish and give us the friendnum");
                                long loop = 0;
                                while (loop < 100)
                                {
                                    loop++;
                                    try
                                    {
                                        Thread.sleep(20);
                                    }
                                    catch (InterruptedException e)
                                    {
                                        e.printStackTrace();
                                    }

                                    if (MainActivity.group_message_list_activity != null)
                                    {
                                        if (!MainActivity.group_message_list_activity.get_current_group_id().equals(
                                                "-1"))
                                        {
                                            // got friendnum
                                            HelperGeneric.logI(TAG, "add_outgoing_file:got groupnum");
                                            break;
                                        }
                                    }
                                }

                                loop = 0;
                                while (loop < 1000)
                                {
                                    loop++;
                                    try
                                    {
                                        Thread.sleep(20);
                                    }
                                    catch (InterruptedException e)
                                    {
                                        e.printStackTrace();
                                    }

                                    if (oncreate_finished)
                                    {
                                        HelperGeneric.logI(TAG, "add_outgoing_file:oncreate_finished");
                                        break;
                                    }
                                }
                            }

                            try
                            {
                                Thread.sleep(50);
                            }
                            catch (InterruptedException e)
                            {
                                e.printStackTrace();
                            }

                            if ((MainActivity.group_message_list_activity == null) ||
                                (MainActivity.group_message_list_activity.get_current_group_id().equals("-1")))
                            {
                                // sorry, still no groupnum
                                HelperGeneric.logI(TAG, "add_outgoing_file:sorry, still no groupnum");
                                return;
                            }
                            HelperGeneric.logI(TAG, "add_outgoing_file:add_outgoing_file:thread_01");
                            final String send_group_id =
                                    MainActivity.group_message_list_activity.get_current_group_id();
                            // KHANDAQ (30.12.2026): add_outgoing_file starts the send itself
                            // (startTransferImmediately); a second start after it sent a file of one packet twice
                            // once the first had gone.
                            OutgoingMedia.sendingAsFiles(as_files, () -> {
                                return add_outgoing_file(c, send_group_id, data.getData().toString(), fileName_,
                                                         data.getData(), 0, false, activity_group_num, false, true,
                                                         reply);
                            });
                        }
                    };
                    t.start();
                }
                else
                {
                    HelperGeneric.logI(TAG, "add_outgoing_file:activity_group_num:FALSE");
                    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): into the topic chosen for it, its id
                    // carrying it (ForumTopicRules.fileIdIn).
                    final HelperFileReply.SendReply into_topic = new HelperFileReply.SendReply(null, topic);
                    final Thread t2 = new Thread()
                    {
                        @Override
                        public void run()
                        {
                            HelperGeneric.logI(TAG, "add_outgoing_file:add_outgoing_file:thread_02");

                            long loop = 0;
                            while (loop < 100)
                            {
                                loop++;
                                try
                                {
                                    Thread.sleep(20);
                                }
                                catch (InterruptedException e)
                                {
                                    e.printStackTrace();
                                }

                                if (MainActivity.group_message_list_activity != null)
                                {
                                    if (!MainActivity.group_message_list_activity.get_current_group_id().equals("-1"))
                                    {
                                        // got friendnum
                                        HelperGeneric.logI(TAG, "add_outgoing_file:got groupnum:02");
                                        break;
                                    }
                                }
                            }

                            loop = 0;
                            while (loop < 1000)
                            {
                                loop++;
                                try
                                {
                                    Thread.sleep(20);
                                }
                                catch (InterruptedException e)
                                {
                                    e.printStackTrace();
                                }

                                if (oncreate_finished)
                                {
                                    HelperGeneric.logI(TAG, "add_outgoing_file:oncreate_finished:02");
                                    break;
                                }
                            }
                            // KHANDAQ (30.12.2026): add_outgoing_file starts the send itself
                            // (startTransferImmediately); a second start after it sent a file of one packet twice
                            // once the first had gone.
                            OutgoingMedia.sendingAsFiles(as_files, () -> {
                                return add_outgoing_file(c, groupid_local, data.getData().toString(), fileName_,
                                                         data.getData(), 0, false, activity_group_num, false, true,
                                                         into_topic);
                            });
                        }
                    };
                    t2.start();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "select_file:22:EE1:" + e.getMessage());
        }
    }

    /** As above; a file that is not the screen's goes into General. */
    static void add_attachment_ngc(Context c, Intent data, Intent orig_intent, String groupid_local,
                                   boolean activity_group_num)
    {
        add_attachment_ngc(c, data, orig_intent, groupid_local, activity_group_num, null);
    }

    /**
     * KHANDAQ (redesign v2, C03 Select, 20.12.2026): a row the log draws as a service line, a text of the app's own key
     * (AirTranscript, entry.system), which nobody wrote. It takes no part in Select, as its row has no mark.
     */
    static boolean isServiceLine(@Nullable final GroupMessage m)
    {
        // KHANDAQ (GRP-16): an event of a topic taken is one too (GroupMessageLayoutHelper.isServiceLine).
        return m != null && m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value
               && (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey) || m.forum_topic_taken);
    }

    static boolean onClick_message_helper(final View v, boolean is_selected, final GroupMessage message_)
    {
        // KHANDAQ (wave 1, 30.11.2026): whether the row is chosen is the selection's to say, not the row's: the menu of a
        // message (AirMessagePopup) lets its message go without the row being told.
        is_selected = selected_group_messages.contains(message_.id);
        // KHANDAQ (redesign v2, C03 Select, 20.12.2026): as with a person, Select never picks a service line nor counts
        // it (its row has no mark).
        if (!is_selected && isServiceLine(message_))
        {
            return false;
        }
        try
        {
            if (is_selected)
            {
                AirBubbles.setChosen(v, false);
                is_selected = false;
                selected_group_messages.remove(message_.id);
                selected_group_messages_text_only.remove(message_.id);
                selected_group_messages_incoming_file.remove(message_.id);
                // KHANDAQ (wave 1, 30.11.2026): no Export in a group: each file has its own on its row, and this one did
                // nothing there (ToolbarActionMode, action_save).
                amode_save_menu_item.setVisible(false);

                if (selected_group_messages.size() == 1)
                {
                    amode_info_menu_item.setVisible(ToolbarActionMode.MESSAGE_INFO);
                }
                else
                {
                    amode_info_menu_item.setVisible(false);
                }

                if (selected_group_messages.isEmpty())
                {
                    // last item was de-selected
                    amode.finish();
                }
                // KHANDAQ (redesign v2, C03 Select): the bar in the place of the field counts them, as this
                // mode is prepared again below; the bar at the top has no count of its own.
            }
            else
            {
                if (!selected_group_messages.isEmpty())
                {
                    // KHANDAQ (01.12.2026, #102): its bubble takes the selected fill, its row the check mark.
                    AirBubbles.setChosen(v, true);
                    is_selected = true;
                    selected_group_messages.add(message_.id);

                    if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                    {
                        selected_group_messages_text_only.add(message_.id);
                    }
                    else if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                    {
                        // KHANDAQ (#13): voice messages are listen-only — never offer "save" for them.
                        if (message_.direction == 0 && !HelperFiletransfer.isVoiceMessagePath(message_.filename_fullpath))
                        {
                            selected_group_messages_incoming_file.add(message_.id);
                        }
                    }

                    // KHANDAQ (wave 1, 30.11.2026): no Export in a group (see above).
                    amode_save_menu_item.setVisible(false);


                    if (selected_group_messages.size() == 1)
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
        // KHANDAQ (tester): re-prepare so Reply/Edit visibility tracks the selection immediately.
        try
        {
            if (amode != null && !selected_group_messages.isEmpty())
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
        if (!selected_group_messages.remove(rowId))
        {
            return;
        }
        selected_group_messages_text_only.remove(rowId);
        selected_group_messages_incoming_file.remove(rowId);
        try
        {
            if (amode == null)
            {
                return;
            }
            if (selected_group_messages.isEmpty())
            {
                amode.finish();
                return;
            }
            if (amode_info_menu_item != null)
            {
                amode_info_menu_item.setVisible(selected_group_messages.size() == 1 && ToolbarActionMode.MESSAGE_INFO);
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

    static GroupMessageListActivity.long_click_message_return onLongClick_message_helper(Context context, final View v, boolean is_selected, final GroupMessage message_)
    {
        GroupMessageListActivity.long_click_message_return ret = new GroupMessageListActivity.long_click_message_return();

        try
        {
            // KHANDAQ (wave 1, 30.11.2026): as for a tap, the selection says whether the row is chosen.
            is_selected = selected_group_messages.contains(message_.id);
            if (is_selected)
            {
                ret.is_selected = true;
            }
            else
            {
                if (selected_group_messages.isEmpty())
                {
                    try
                    {
                        add_to_selection(message_);
                        ret.is_selected = true;
                        // KHANDAQ (wave 1, 30.11.2026): the message held down opens its menu beside it, as in
                        // Telegram (AirMessagePopup); its Select starts the selection bar. Without a window for the
                        // menu the bar comes at once, as before.
                        if (!AirMessagePopup.openGroup(context, v, message_))
                        {
                            if (isServiceLine(message_))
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
    static void add_to_selection(final GroupMessage message_)
    {
        selected_group_messages.add(message_.id);

        if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
        {
            selected_group_messages_text_only.add(message_.id);
        }
        else if (message_.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // KHANDAQ (#13): voice messages are listen-only: never offer "save" for them.
            if (message_.direction == 0 && !HelperFiletransfer.isVoiceMessagePath(message_.filename_fullpath))
            {
                selected_group_messages_incoming_file.add(message_.id);
            }
        }
    }

    /**
     * The selection bar over what is selected: the Select of a message's menu, or a long press with no window for the
     * menu. KHANDAQ (wave 1, 30.11.2026): split from the long press.
     */
    static void start_selection(final Context context)
    {
        amode = MainActivity.group_message_list_activity.startSupportActionMode(new ToolbarActionMode(context));
        amode_save_menu_item = amode.getMenu().findItem(R.id.action_save);
        amode_info_menu_item = amode.getMenu().findItem(R.id.action_info);
        // KHANDAQ (wave 1, 30.11.2026): no Export in a group (onClick_message_helper).
        amode_save_menu_item.setVisible(false);

        if (selected_group_messages.size() == 1)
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
            // KHANDAQ (tester): action mode was started BEFORE the message was added to
            // the selection, so onPrepareActionMode hid "Reply" (empty selection) until
            // the overflow re-prepared it. Re-prepare now that the selection is set.
            amode.invalidate();
            if (MainActivity.group_message_list_fragment != null
                && MainActivity.group_message_list_fragment.adapter != null)
            {
                // KHANDAQ (01.12.2026, #102): the chosen message is drawn so while the bar is up.
                MainActivity.group_message_list_fragment.adapter.redraw_selection_only();
            }
        }
    }

    /** The call that waits for the end of the interval, one for all the calls inside it. */
    private final Runnable update_group_all_users_later = () -> {
        synchronized (GroupMessageListActivity.this)
        {
            update_group_all_users_last_trigger_ts = System.currentTimeMillis();
        }
        update_group_all_users_real();
    };

    /**
     * At most one update per INTERVAL_UPDATE_NGC_GROUP_ALL_USERS_MS; a call inside the interval is answered at its
     * end. KHANDAQ (task 19A, PWR-02): by one waiting call on the main thread's queue; each such call started a
     * sleeping thread of its own, which called this again when it woke, so a burst of names became as many threads.
     */
    synchronized void update_group_all_users()
    {
        final long currentTime = System.currentTimeMillis();
        final long wait_ms = INTERVAL_UPDATE_NGC_GROUP_ALL_USERS_MS - (currentTime - update_group_all_users_last_trigger_ts);
        if ((wait_ms <= 0) || (wait_ms > INTERVAL_UPDATE_NGC_GROUP_ALL_USERS_MS) || (group_handler == null))
        {
            update_group_all_users_last_trigger_ts = currentTime;
            update_group_all_users_real();
            return;
        }
        group_handler.removeCallbacks(update_group_all_users_later);
        group_handler.postDelayed(update_group_all_users_later, wait_ms + 2);
    }

    void update_group_all_users_real()
    {
        try
        {
            set_peer_count_header();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // KHANDAQ (redesign v2, W4): the live video is the header's icon at every width, Search where the kit's header has
    // it (searchInHeader), else in the overflow with the log filters, Wallpaper and Mute notifications.
    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu)
    {
        getMenuInflater().inflate(R.menu.menu_group_chat_header, menu);
        GroupChatOverflow.prepare(menu, !searchInHeader(), true, !HelperGroup.is_group_we_left(group_id));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): the feed of a group with topics turns Show as messages off
        // from its header, back to the list of the topics, which turns it on.
        if (forum_place.kind == ForumTopicPlace.Kind.FEED)
        {
            menu.add(android.view.Menu.NONE, R.id.forum_topic_show_as_messages, android.view.Menu.NONE,
                     R.string.forum_topic_show_as_messages).setCheckable(true).setChecked(true);
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54 and 55): a topic's Rename topic, and Close topic or
        // Reopen topic, while we manage the topics of the group (onPrepareOptionsMenu).
        ForumTopicManage.addTopicItems(menu, forum_place);
        return super.onCreateOptionsMenu(menu);
    }

    /** KHANDAQ (sounds v2, 30.11): Mute notifications, with the group's mute of the moment it opens (rule 11). */
    @Override
    public boolean onPrepareOptionsMenu(android.view.Menu menu)
    {
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rules 2 and 7): a group left has no notifications any more,
        // its mute went with it, as its row's menu and its dossier offer none.
        final ForumTopicPlace place = forum_place;
        if (HelperGroup.is_group_we_left(group_id))
        {
            menu.removeGroup(ChatMuteMenu.GROUP);
        }
        else if (place.kind == ForumTopicPlace.Kind.TOPIC)
        {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 66): a topic's own mute, in place of the
            // group's; General's and the feed's is the group's.
            ChatMuteMenu.refresh(this, menu, ChatMuteStore.Kind.TOPIC, place.chatId(group_id));
        }
        else
        {
            ChatMuteMenu.refresh(this, menu, ChatMuteStore.Kind.GROUP, group_id);
        }
        // KHANDAQ (task 16, stage 3, part 2): a group this device left has no wallpaper of its own any more.
        final android.view.MenuItem wallpaper = menu.findItem(R.id.action_group_wallpaper);
        if (wallpaper != null)
        {
            wallpaper.setVisible(AirWallpapers.groupChat(group_id) != null && !HelperGroup.is_group_we_left(group_id));
        }
        ForumTopicManage.prepareTopicItems(menu, shown_group_id(), forum_place);
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item)
    {
        if (GroupChatOverflow.select(item.getItemId(), overflowHost))
        {
            return true;
        }
        if (ForumTopicManage.selected(this, item.getItemId(), shown_group_id(), forum_place))
        {
            return true;
        }
        if (item.getItemId() == R.id.forum_topic_show_as_messages)
        {
            // KHANDAQ (GRP-16, decision 2): kept for the group on this device; the list takes the place of the feed.
            ForumTopicScreens.setShowsAsMessages(this, shown_group_id(), false);
            ForumTopicScreens.openList(this, shown_group_id());
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** What the items of the overflow do here (GroupChatOverflow). */
    private final GroupChatOverflow.Host overflowHost = new GroupChatOverflow.Host()
    {
        @Override
        public void search()
        {
            enterGroupSearchMode();
        }

        @Override
        public void toggleVideo()
        {
            toggle_group_video(findViewById(R.id.toolbar));
        }

        @Override
        public void filter(final int kind)
        {
            apply_group_message_filter(kind);
        }

        @Override
        public void wallpaper()
        {
            // KHANDAQ (task 16, stage 3, part 2): the screen of the group's own wallpaper, titled with its name.
            final String key = AirWallpapers.groupChat(group_id);
            if (key != null)
            {
                startActivity(AirWallpaperActivity.forChat(GroupMessageListActivity.this, key,
                                                           (airPanel != null) ? airPanel.shownTitle() : null));
            }
        }
    };

    /**
     * KHANDAQ (user request 17.08): the group chat gets the same attachment folders as a 1:1 chat —
     * documents, audio and voice notes listed separately.
     *
     * Search is closed first: in a group the search field is shown by visibility, not just by the
     * field's own folded state, so leaving it open would keep an empty bar over the list.
     */
    private void apply_group_message_filter(final int kind)
    {
        try
        {
            if (messageSearchView != null)
            {
                messageSearchView.setQuery("", false);
            }
            exitGroupSearchMode();

            GroupMessageListFragment.group_show_only_files = (kind != MessageListFragment.ATTACH_ALL);
            GroupMessageListFragment.group_attachment_filter_kind = kind;
            GroupMessageListFragment.group_search_messages_text = null;

            if (MainActivity.group_message_list_fragment != null)
            {
                // KHANDAQ (ANR, 16.12.2026): the log and its "new" flags on the load's worker (read_log), not on the
                // main thread, where a long write of another thread holds the database.
                MainActivity.group_message_list_fragment.update_all_messages_async(false);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    private void enterGroupSearchMode()
    {
        final View infoTap = findViewById(R.id.ml_header_group_info_tap);
        if (infoTap != null)
        {
            infoTap.setVisibility(View.GONE);
        }
        if (ml_search_icon != null)
        {
            ml_search_icon.setVisibility(View.GONE);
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

    private void exitGroupSearchMode()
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
        final View infoTap = findViewById(R.id.ml_header_group_info_tap);
        if (infoTap != null)
        {
            infoTap.setVisibility(View.VISIBLE);
        }
        applyGroupSearchIcon();
        applyGroupVideoIcon();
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
            return selected_group_messages.size();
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
        ToolbarActionMode.perform(this, itemId, GroupMessageListActivity::end_selection, () -> {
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
        if (ml_new_group_message != null)
        {
            AirChatPanel.hideKeyboardFrom(this, ml_new_group_message);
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
            // Folded, its close listener leaves the search (exitGroupSearchMode).
            messageSearchView.setIconified(true);
        }
        if ((fieldHold != null) && fieldHold.searchHolds())
        {
            exitGroupSearchMode();
        }
    }

    /** KHANDAQ (MSG-13): the log changed and settled: an open search looks again (GroupMessageListFragment). */
    void chatSearchLogChanged()
    {
        if (chatSearch != null)
        {
            chatSearch.logChanged();
        }
    }

    /**
     * KHANDAQ (redesign, stage 3): the live video is a header icon from 400dp up (values-w400dp), below that
     * it is in the overflow, as the video call of a conversation with one person.
     */
    /** KHANDAQ (redesign v2, W4): whether Search stands in the header here, as the kit's (GroupChatOverflow). */
    private boolean searchInHeader()
    {
        return GroupChatOverflow.searchInHeader(getResources().getBoolean(R.bool.air_group_search_in_header),
                                                getResources().getConfiguration().fontScale);
    }

    private void applyGroupSearchIcon()
    {
        if (ml_search_icon != null)
        {
            ml_search_icon.setVisibility(searchInHeader() ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * KHANDAQ (redesign v2, W4): a turn of the phone keeps this screen (configChanges) and may change its width: Search
     * takes the header or the menu again, unless the search is open and holds the row.
     */
    @Override
    public void onConfigurationChanged(@NonNull final android.content.res.Configuration newConfig)
    {
        super.onConfigurationChanged(newConfig);
        if ((messageSearchView == null) || (messageSearchView.getVisibility() != View.VISIBLE))
        {
            applyGroupSearchIcon();
        }
        invalidateOptionsMenu();
    }

    private void applyGroupVideoIcon()
    {
        if (ml_video_icon != null)
        {
            ml_video_icon.setVisibility(GroupChatOverflow.videoInHeader(HelperGroup.is_group_we_left(group_id))
                                        ? View.VISIBLE : View.GONE);
        }
    }

    public void openCamera()
    {
        if (!HelperCall.hasCameraPermission(this))
        {
            ensureNgcVideoPermissions(this::openCameraInternal);
            return;
        }

        openCameraInternal();
    }

    private void openCameraInternal()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try
        {
            if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
            String cameraId = manager.getCameraIdList()[0];
            try
            {
                if (ngc_active_camera_type == NGC_FRONT_CAMERA_USED)
                {
                    for (String cameraId_iter : manager.getCameraIdList())
                    {
                        CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId_iter);
                        if (characteristics.get(CameraCharacteristics.LENS_FACING) ==
                            CameraCharacteristics.LENS_FACING_FRONT)
                        {
                            cameraId = cameraId_iter;
                        }
                    }
                }
                else
                {
                    for (String cameraId_iter : manager.getCameraIdList())
                    {
                        CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId_iter);
                        if (characteristics.get(CameraCharacteristics.LENS_FACING) ==
                            CameraCharacteristics.LENS_FACING_BACK)
                        {
                            cameraId = cameraId_iter;
                        }
                    }
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }

            if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] outputSizes = map.getOutputSizes(ImageFormat.YUV_420_888);
            Size selectedSize = chooseOptimalSize(outputSizes);
            if (selectedSize == null)
            {
                // KHANDAQ (group video frames): no size holds the group's 640x480; nothing would be a picture.
                HelperGeneric.logI(TAG, "openCameraInternal:no camera size holds 640x480");
                return;
            }
            mImageReader = ImageReader.newInstance(selectedSize.getWidth(), selectedSize.getHeight(),
                                                   ImageFormat.YUV_420_888, CAMERAX_NGC_CAPTURE_MAX_IMAGES);
            // KHANDAQ (group video frames, 17.12.2026): the frames are copied, turned and drawn on the group video's
            // thread, not on the main one.
            mImageReader.setOnImageAvailableListener(mOnImageAvailableListener, NgcVideoDrawer.handler());
            manager.openCamera(cameraId, mStateCallback, mBackgroundHandler);
            if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        }
        catch (CameraAccessException e)
        {
            e.printStackTrace();
            if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
            if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        }
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    private final CameraDevice.StateCallback mStateCallback = new CameraDevice.StateCallback()
    {
        @Override
        public void onOpened(CameraDevice camera)
        {
            mCameraDevice = camera;
            createCaptureSession();
        }

        @Override
        public void onDisconnected(CameraDevice camera)
        {
            camera.close();
            mCameraDevice = null;
        }

        @Override
        public void onError(CameraDevice camera, int error)
        {
            camera.close();
            mCameraDevice = null;
        }
    };

    private void createCaptureSession()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        try
        {
            Surface surface = mImageReader.getSurface();
            CaptureRequest.Builder captureRequestBuilder = mCameraDevice.createCaptureRequest(
                    CameraDevice.TEMPLATE_PREVIEW);
            captureRequestBuilder.addTarget(surface);
            mCameraDevice.createCaptureSession(Arrays.asList(surface), new CameraCaptureSession.StateCallback()
            {
                @Override
                public void onConfigured(CameraCaptureSession session)
                {
                    mCaptureSession = session;
                    startPreview();
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession session)
                {
                    // Handle configuration failure
                }
            }, mBackgroundHandler);
        }
        catch (CameraAccessException e)
        {
            e.printStackTrace();
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    private void startPreview()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        try
        {
            CaptureRequest.Builder captureRequestBuilder = mCameraDevice.createCaptureRequest(
                    CameraDevice.TEMPLATE_PREVIEW);
            captureRequestBuilder.addTarget(mImageReader.getSurface());
            mCaptureSession.setRepeatingRequest(captureRequestBuilder.build(), null, mBackgroundHandler);
        }
        catch (CameraAccessException e)
        {
            e.printStackTrace();
        }
        catch (Exception e2)
        {
            e2.printStackTrace();
        }

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    /**
     * KHANDAQ (group video frames, 17.12.2026): on the group video's thread. Each frame, at the pace of
     * PREF__ngc_video_frame_delta_ms, is copied by its strides into a tight 640x480 frame (NgcVideoFrames), turned
     * upright, handed to the encoder and drawn as your tile's picture; the main thread only shows the picture. The
     * image is always given back, so the camera never runs out of them.
     */
    private final ImageReader.OnImageAvailableListener mOnImageAvailableListener = new ImageReader.OnImageAvailableListener()
    {
        @Override
        public void onImageAvailable(ImageReader reader)
        {
            Image image = null;
            try
            {
                image = reader.acquireLatestImage();
                if ((image == null) || ngc_video_off)
                {
                    return;
                }
                if ((last_processed_camera_frame != -1) &&
                    ((last_processed_camera_frame + PREF__ngc_video_frame_delta_ms) >= System.currentTimeMillis()))
                {
                    return;
                }
                last_processed_camera_frame = System.currentTimeMillis();

                final Image.Plane[] planes = image.getPlanes();
                final byte[] captured = new byte[NgcVideoFrames.frameBytes(NgcVideoFrames.CAPTURE_WIDTH,
                                                                           NgcVideoFrames.CAPTURE_HEIGHT)];
                if (!NgcVideoFrames.packCamera(planes[0].getBuffer(), planes[0].getRowStride(),
                                               planes[0].getPixelStride(), planes[1].getBuffer(),
                                               planes[1].getRowStride(), planes[1].getPixelStride(),
                                               planes[2].getBuffer(), planes[2].getRowStride(),
                                               planes[2].getPixelStride(), image.getWidth(), image.getHeight(),
                                               captured))
                {
                    return;
                }
                image.close();
                image = null;

                byte[] upright = new byte[captured.length];
                upright = YUV420rotate90(captured, upright, 640, 480);
                if (ngc_active_camera_type == NGC_FRONT_CAMERA_USED)
                {
                    // rotate 180 degrees more
                    byte[] turned = new byte[captured.length];
                    turned = YUV420rotate90(upright, turned, 480, 640);
                    upright = YUV420rotate90(turned, upright, 640, 480);
                }
                final int y_bytes_ = 640 * 480;
                final int uv_bytes_ = (640 / 2) * (480 / 2);
                System.arraycopy(upright, 0, y_buf__, 0, y_bytes_);
                System.arraycopy(upright, y_bytes_, u_buf__, 0, uv_bytes_);
                System.arraycopy(upright, y_bytes_ + uv_bytes_, v_buf__, 0, uv_bytes_);

                final NgcVideoDrawer drawer = ngc_own_drawer;
                final Bitmap picture = (drawer == null) ? null : drawer.draw(upright);
                if ((picture != null) && (main_handler_s != null))
                {
                    main_handler_s.post(() -> {
                        // The camera may have gone off meanwhile: your tile shows your face then.
                        if (!ngc_video_off && (ngc_video_own_view != null))
                        {
                            ngc_video_own_view.setBitmap(picture);
                        }
                    });
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
            finally
            {
                if (image != null)
                {
                    try
                    {
                        image.close();
                    }
                    catch (Exception ignored)
                    {
                    }
                }
            }
        }
    };

    public void closeCamera()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }

        try
        {
            if (mCaptureSession != null)
            {
                mCaptureSession.close();
                mCaptureSession = null;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            if (mCameraDevice != null)
            {
                mCameraDevice.close();
                mCameraDevice = null;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            if (mImageReader != null)
            {
                mImageReader.close();
                mImageReader = null;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        try
        {
            flush_output_image();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    private void flush_output_image()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        try
        {
            ngc_video_view.setBitmap(null);
        }
        catch (Exception e)
        {
        }
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    /**
     * KHANDAQ (group video frames, 17.12.2026): the camera's 640x480, or the smallest size that holds it (its middle
     * is taken); null where none does. It used to take the camera's first size, mostly its largest, of which only
     * the first 640x480 bytes were read: no picture, only stripes.
     */
    @Nullable
    private static Size chooseOptimalSize(@Nullable final Size[] choices)
    {
        if (choices == null)
        {
            return null;
        }
        final int[] widths = new int[choices.length];
        final int[] heights = new int[choices.length];
        for (int i = 0; i < choices.length; i++)
        {
            widths[i] = choices[i].getWidth();
            heights[i] = choices[i].getHeight();
        }
        final int chosen = NgcVideoFrames.captureSizeIndex(widths, heights);
        return (chosen < 0) ? null : choices[chosen];
    }

    synchronized public static void stop_group_video(final Context c, boolean reset_call_values)
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        ngc_video_showing_video_from_peer_pubkey = "-1";
        NGC_Group_video_play_thread_running = false;
        NGC_Group_audio_record_thread_running = false;
        HelperGeneric.logI(TAG, "NGC_Group_video_play_thread_running:false:001");
        ngc_video_view_container.setVisibility(View.GONE);
        sending_video_to_group = false;
        // KHANDAQ (group video frames, 17.12.2026): the pictures' converters go with the video.
        NgcVideoDrawer.releaseLater(ngc_their_drawer);
        NgcVideoDrawer.releaseLater(ngc_own_drawer);
        // KHANDAQ (redesign v2, C07; W6): the chat again, its header, log and composer.
        final GroupMessageListActivity on_screen = MainActivity.group_message_list_activity;
        if ((on_screen != null) && (on_screen.ngc_call_screen != null))
        {
            on_screen.ngc_call_screen.stopped();
            on_screen.hide_ngc_call_screen();
        }

        // ---- stop audio stuff
        try
        {
            GroupGroupAudioService.stop_me(true, reset_call_values);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        // ---- stop audio stuff

        ngc_set_video_call_icon(NGC_VIDEO_ICON_STATE_INACTIVE);
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    public static void play_ngc_incoming_audio_frame(final long group_number, final long peer_id, final byte[] encoded_audio_and_header, long length)
    {
        if (MainActivity.group_message_list_activity == null)
        {
            // NGC group activity not open
            return;
        }

        final long conference_num = tox_group_by_groupid__wrapper(group_id);
        if (conference_num != group_number)
        {
            // wrong NGC group
            return;
        }
        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 6): a member hidden here is not heard
        // or seen in the group's call.
        if (GroupHiddenMembers.isHidden(group_id, tox_group_peer_get_public_key__wrapper(group_number, peer_id)))
        {
            return;
        }

        // HelperGeneric.logI(TAG, "play_ngc_incoming_audio_frame:delta=" + (System.currentTimeMillis() - ngc_audio_packet_last_incoming_ts));
        ngc_audio_packet_last_incoming_ts = System.currentTimeMillis();
        ngc_video_packet_last_incoming_ts = System.currentTimeMillis();

        if ((ngc_video_frame_image != null) && (!ngc_video_frame_image.isRecycled()))
        {
            if (sending_video_to_group == true)
            {
                final String ngc_incoming_audio_from_peer = tox_group_peer_get_public_key__wrapper(group_number,
                                                                                                   peer_id);
                ngc_update_video_incoming_peer_list(ngc_incoming_audio_from_peer);
                if (ngc_video_showing_video_from_peer_pubkey.equals("-1"))
                {
                    ngc_video_showing_video_from_peer_pubkey = ngc_incoming_audio_from_peer;
                }
                else if (!ngc_video_showing_video_from_peer_pubkey.equalsIgnoreCase(ngc_incoming_audio_from_peer))
                {
                    // we are already playing the video/audio of a different peer in the group
                    return;
                }
                // remove header from data (10 bytes)
                final int pcm_encoded_length = (int) (length - 10);
                final byte[] pcm_encoded_buf = new byte[pcm_encoded_length];
                final byte[] pcm_decoded_buf = new byte[20000];
                final int bytes_in_40ms = 1920;
                final byte[] pcm_decoded_buf_delta_1 = new byte[bytes_in_40ms * 2];
                final byte[] pcm_decoded_buf_delta_2 = new byte[bytes_in_40ms * 2];
                final byte[] pcm_decoded_buf_delta_3 = new byte[bytes_in_40ms * 2];
                try
                {
                    System.arraycopy(encoded_audio_and_header, 10, pcm_encoded_buf, 0, pcm_encoded_length);
                    //
                    int decoded_samples = toxav_ngc_audio_decode(pcm_encoded_buf, pcm_encoded_length, pcm_decoded_buf);
                    // HelperGeneric.logI(TAG, "play_ngc_incoming_audio_frame:toxav_ngc_audio_decode:decoded_samples=" + decoded_samples);

                    // put pcm data into a FIFO
                    System.arraycopy(pcm_decoded_buf, 0, pcm_decoded_buf_delta_1, 0, (bytes_in_40ms * 2));
                    ngc_audio_in_queue.offer(pcm_decoded_buf_delta_1);
                    System.arraycopy(pcm_decoded_buf, (bytes_in_40ms * 2), pcm_decoded_buf_delta_2, 0,
                                     (bytes_in_40ms * 2));
                    ngc_audio_in_queue.offer(pcm_decoded_buf_delta_2);
                    System.arraycopy(pcm_decoded_buf, ((bytes_in_40ms * 2) * 2), pcm_decoded_buf_delta_3, 0,
                                     (bytes_in_40ms * 2));
                    ngc_audio_in_queue.offer(pcm_decoded_buf_delta_3);
                    ngc_video_frame_last_incoming_ts = System.currentTimeMillis();
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
    }

    public static void show_ngc_incoming_video_frame_v1(final long group_number, final long peer_id, final byte[] encoded_video_and_header, long length)
    {
        if (MainActivity.group_message_list_activity == null)
        {
            // NGC group activity not open
            return;
        }

        final long conference_num = tox_group_by_groupid__wrapper(group_id);
        if (conference_num != group_number)
        {
            // wrong NGC group
            return;
        }

        // KHANDAQ (security D-5): drop frames that arrive faster than our ~30 fps cap (anti-flood).
        final long now_av_frame = System.currentTimeMillis();
        if ((now_av_frame - ngc_video_frame_last_processed_ts) < NGC_VIDEO_MIN_FRAME_INTERVAL_MS)
        {
            return;
        }
        ngc_video_frame_last_processed_ts = now_av_frame;

        ngc_video_packet_last_incoming_ts = System.currentTimeMillis();

        if ((ngc_video_frame_image != null) && (!ngc_video_frame_image.isRecycled()))
        {
            if (sending_video_to_group == true)
            {
                final String ngc_incoming_video_from_peer = tox_group_peer_get_public_key__wrapper(group_number,
                                                                                                   peer_id);
                ngc_update_video_incoming_peer_list(ngc_incoming_video_from_peer);

                if (ngc_video_showing_video_from_peer_pubkey.equals("-1"))
                {
                    ngc_video_showing_video_from_peer_pubkey = ngc_incoming_video_from_peer;
                }
                else if (!ngc_video_showing_video_from_peer_pubkey.equalsIgnoreCase(ngc_incoming_video_from_peer))
                {
                    // we are already showing the video of a different peer in the group
                    return;
                }

                // remove header from data (11 bytes)
                final int yuv_frame_encoded_bytes = (int) (length - 11);
                if ((yuv_frame_encoded_bytes > 0) && (yuv_frame_encoded_bytes < 40000))
                {
                    // TODO: make faster and better. this is not optimized.
                    final byte[] yuv_frame_encoded_buf = new byte[yuv_frame_encoded_bytes];
                    int w2 = 480 + 32; // 240 + 16; // encoder stride added
                    int h2 = 640; // 320;
                    final int y_bytes2 = w2 * h2;
                    final int u_bytes2 = (w2 * h2) / 4;
                    final int v_bytes2 = (w2 * h2) / 4;
                    final byte[] y_buf2 = new byte[y_bytes2];
                    final byte[] u_buf2 = new byte[u_bytes2];
                    final byte[] v_buf2 = new byte[v_bytes2];
                    int ystride = -1;
                    try
                    {
                        System.arraycopy(encoded_video_and_header, 11, yuv_frame_encoded_buf, 0,
                                         yuv_frame_encoded_bytes);
                        //
                        ystride = toxav_ngc_video_decode(yuv_frame_encoded_buf, yuv_frame_encoded_bytes, w2, h2, y_buf2,
                                                         u_buf2, v_buf2, flush_decoder);
                        //if (ystride != -1)
                        //{
                        //    HelperGeneric.logI(TAG, "toxav_ngc_video_decode:ystride=" + ystride);
                        //}
                        flush_decoder = 0;
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        return;
                    }
                    // KHANDAQ (group video frames, 17.12.2026): drawn on the group video's thread, shown on the main one.
                    show_ngc_decoded_frame(ystride, y_buf2, u_buf2, v_buf2);
                }
            }
        }
    }

    public static void show_ngc_incoming_video_frame_v2(final long group_number, final long peer_id, final byte[] encoded_video_and_header, long length)
    {
        if (MainActivity.group_message_list_activity == null)
        {
            // NGC group activity not open
            return;
        }

        final long conference_num = tox_group_by_groupid__wrapper(group_id);
        if (conference_num != group_number)
        {
            // wrong NGC group
            return;
        }
        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 6): a member hidden here is not heard
        // or seen in the group's call.
        if (GroupHiddenMembers.isHidden(group_id, tox_group_peer_get_public_key__wrapper(group_number, peer_id)))
        {
            return;
        }

        // KHANDAQ (security D-5): drop frames that arrive faster than our ~30 fps cap (anti-flood).
        final long now_av_frame = System.currentTimeMillis();
        if ((now_av_frame - ngc_video_frame_last_processed_ts) < NGC_VIDEO_MIN_FRAME_INTERVAL_MS)
        {
            return;
        }
        ngc_video_frame_last_processed_ts = now_av_frame;

        ngc_video_packet_last_incoming_ts = System.currentTimeMillis();

        if ((ngc_video_frame_image != null) && (!ngc_video_frame_image.isRecycled()))
        {
            if (sending_video_to_group == true)
            {
                final String ngc_incoming_video_from_peer = tox_group_peer_get_public_key__wrapper(group_number,
                                                                                                   peer_id);
                ngc_update_video_incoming_peer_list(ngc_incoming_video_from_peer);

                if (ngc_video_showing_video_from_peer_pubkey.equals("-1"))
                {
                    ngc_video_showing_video_from_peer_pubkey = ngc_incoming_video_from_peer;
                }
                else if (!ngc_video_showing_video_from_peer_pubkey.equalsIgnoreCase(ngc_incoming_video_from_peer))
                {
                    // we are already showing the video of a different peer in the group
                    return;
                }

                // remove header from data (14 bytes)
                final int yuv_frame_encoded_bytes = (int) (length - 14);
                if ((yuv_frame_encoded_bytes > 0) && (yuv_frame_encoded_bytes < 40000))
                {
                    // TODO: make faster and better. this is not optimized.
                    final byte[] yuv_frame_encoded_buf = new byte[yuv_frame_encoded_bytes];
                    int w2 = 480 + 32; // 240 + 16; // encoder stride added
                    int h2 = 640; // 320;
                    final int y_bytes2 = w2 * h2;
                    final int u_bytes2 = (w2 * h2) / 4;
                    final int v_bytes2 = (w2 * h2) / 4;
                    final byte[] y_buf2 = new byte[y_bytes2];
                    final byte[] u_buf2 = new byte[u_bytes2];
                    final byte[] v_buf2 = new byte[v_bytes2];
                    int ystride = -1;
                    final byte[] chkskum = new byte[1];
                    final byte[] low_seqnum = new byte[1];
                    final byte[] high_seqnum = new byte[1];
                    try
                    {
                        System.arraycopy(encoded_video_and_header, 14, yuv_frame_encoded_buf, 0,
                                         yuv_frame_encoded_bytes);

                        System.arraycopy(encoded_video_and_header, 11, low_seqnum, 0, 1);
                        System.arraycopy(encoded_video_and_header, 12, high_seqnum, 0, 1);
                        System.arraycopy(encoded_video_and_header, 13, chkskum, 0, 1);
                        long seqnum = Byte.toUnsignedInt(low_seqnum[0]) + Integer.toUnsignedLong((high_seqnum[0] << 8));
                        if (seqnum != (last_video_seq_num + 1))
                        {
                            //HelperGeneric.logI(TAG, "!!!!!!!seqnumber_missing!!!!! " + seqnum + " -> " + (last_video_seq_num + 1));
                        }
                        last_video_seq_num = seqnum;
                        final long crc_8 = Integer.toUnsignedLong(calc_crc_8(yuv_frame_encoded_buf));
                        if (Byte.toUnsignedInt(chkskum[0]) != crc_8)
                        {
                            //HelperGeneric.logI(TAG, "checksum=" + Byte.toUnsignedInt(chkskum[0])
                            //       + " crc8=" + crc_8 + " seqnum=" + seqnum
                            //       + " yuv_frame_encoded_bytes=" + (yuv_frame_encoded_bytes + 14));
                        }
                        //
                        ystride = toxav_ngc_video_decode(yuv_frame_encoded_buf, yuv_frame_encoded_bytes, w2, h2, y_buf2,
                                                         u_buf2, v_buf2, flush_decoder);
                        //if (ystride != -1)
                        //{
                        //    HelperGeneric.logI(TAG, "toxav_ngc_video_decode:ystride=" + ystride);
                        //}
                        flush_decoder = 0;
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                        return;
                    }
                    // KHANDAQ (group video frames, 17.12.2026): drawn on the group video's thread, shown on the main one.
                    show_ngc_decoded_frame(ystride, y_buf2, u_buf2, v_buf2);
                }
            }
        }
    }

    /**
     * KHANDAQ (group video frames, 17.12.2026): a frame the decoder gave (`ystride` -1: none yet) as the sender's
     * picture. Its planes, rows `ystride` and `ystride / 2` apart (the decoder's, so from the network), are copied
     * into a tight 480x640 frame and drawn on the group video's thread; the main thread only shows the picture, or
     * the spinner while there is none. A stride that does not fit is a frame dropped (security D-4).
     */
    private static void show_ngc_decoded_frame(final int ystride, final byte[] y_buf2, final byte[] u_buf2,
                                               final byte[] v_buf2)
    {
        final Handler main = main_handler_s;
        if (main == null)
        {
            return;
        }
        final byte[] frame = new byte[NgcVideoFrames.frameBytes(480, 640)];
        if ((ystride == -1) || !NgcVideoFrames.packDecoded(y_buf2, u_buf2, v_buf2, ystride, ystride / 2, 480, 640,
                                                           frame))
        {
            main.post(() -> {
                try
                {
                    ngc_video_view.setImageResource(R.drawable.round_loading_animation);
                    if (ystride == -1)
                    {
                        ngc_video_frame_last_incoming_ts = System.currentTimeMillis();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            });
            return;
        }
        NgcVideoDrawer.handler().post(() -> {
            final NgcVideoDrawer drawer = ngc_their_drawer;
            final Bitmap picture = (drawer == null) ? null : drawer.draw(frame);
            main.post(() -> {
                try
                {
                    if (picture != null)
                    {
                        ngc_video_view.setBitmap(picture);
                        ngc_video_frame_last_incoming_ts = System.currentTimeMillis();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            });
        });
    }

    private static int calc_crc_8(byte[] yuv_frame_encoded_buf)
    {
        final int CRC_POLYNOM = 0x9c;
        final int CRC_PRESET = 0xFF;
        int crc_U = CRC_PRESET;
        for (int i = 0; i < yuv_frame_encoded_buf.length; i++)
        {
            crc_U ^= Byte.toUnsignedInt(yuv_frame_encoded_buf[i]);
            for (int j = 0; j < 8; j++)
            {
                if ((crc_U & 0x01) != 0)
                {
                    crc_U = (crc_U >>> 1) ^ CRC_POLYNOM;
                }
                else
                {
                    crc_U = (crc_U >>> 1);
                }
            }
        }
        return crc_U;
    }

    synchronized public static void start_group_video(final Context c)
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        // just in case there is a thread still running
        ngc_video_showing_video_from_peer_pubkey = "-1";
        NGC_Group_video_play_thread_running = false;
        NGC_Group_audio_record_thread_running = false;
        HelperGeneric.logI(TAG, "NGC_Group_video_play_thread_running:false:002");
        ngc_video_view_container.setVisibility(View.VISIBLE);
        // KHANDAQ (redesign v2, C07): the tiles' faces with the names the chat list has now.
        final GroupMessageListActivity shown = MainActivity.group_message_list_activity;
        if (shown != null)
        {
            shown.bind_ngc_faces();
            // KHANDAQ (redesign v2, C07; W6): the kit's group call on the whole screen, its clock from now.
            if (shown.ngc_call_screen != null)
            {
                shown.ngc_call_screen.started();
                shown.show_ngc_call_screen();
            }
        }
        sending_video_to_group = true;
        ngc_set_video_call_icon(NGC_VIDEO_ICON_STATE_ACTIVE);

        // init audio stuff ------
        try
        {
            set_calling_audio_mode();
        }
        catch (Exception ee)
        {
            ee.printStackTrace();
        }

        HelperGeneric.logI(TAG, "group_audio_service:start");
        try
        {
            Intent i = new Intent(c, GroupGroupAudioService.class);
            i.putExtra("group_id", group_id);
            c.startService(i);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "group_audio_service:EE01:" + e.getMessage());
            e.printStackTrace();
        }
        // init audio stuff ------

        NGC_Group_video_play_thread = new Thread()
        {
            @Override
            public void run()
            {
                final int sleep_millis = PREF__ngc_video_frame_delta_ms;
                try
                {
                    this.setName("t_gv_play");
                    android.os.Process.setThreadPriority(Thread.NORM_PRIORITY);
                    android.os.Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
                try
                {
                    Thread.sleep(sleep_millis + 50);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    HelperGeneric.logI(TAG, "NGC_Group_video_play_thread:starting ...");
                    NGC_Group_video_play_thread_running = true;
                    HelperGeneric.logI(TAG, "NGC_Group_video_play_thread_running:true:003");
                    while (NGC_Group_video_play_thread_running)
                    {
                        // HelperGeneric.logI(TAG, "NGC_Group_video_play_thread:running --=>");
                        final int w = 480; // 240;
                        final int h = 640; // 320;
                        final int video_enc_bitrate = PREF__ngc_video_bitrate;
                        final int y_bytes = w * h;
                        final int u_bytes = (w * h) / 4;
                        final int v_bytes = (w * h) / 4;
                        // byte[] y_buf = new byte[y_bytes];
                        byte[] y_buf = y_buf__;
                        byte[] u_buf = u_buf__;
                        byte[] v_buf = v_buf__;
                        byte[] encoded_vframe = new byte[40000];
                        int encoded_bytes = toxav_ngc_video_encode(video_enc_bitrate, PREF__ngc_video_max_quantizer, w,
                                                                   h, y_buf, y_bytes, u_buf, u_bytes, v_buf, v_bytes,
                                                                   encoded_vframe);
                        // HelperGeneric.logI(TAG, "toxav_ngc_video_encode:bytes=" + encoded_bytes + " video_enc_bitrate=" + video_enc_bitrate);

                        if ((encoded_bytes < 1) || (encoded_bytes > TOX_MAX_NGC_VIDEO_AND_HEADER_SIZE))
                        {
                            // some error with encoding
                        }
                        else
                        {
                            final int header_length = 6 + 1 + 1 + 1 + 1 + 1 + 2 + 1;
                            long data_length_ = header_length + encoded_bytes;
                            final int data_length = (int) data_length_;
                            //
                            try
                            {
                                ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);
                                data_buf.rewind();
                                //
                                data_buf.put((byte) 0x66);
                                data_buf.put((byte) 0x77);
                                data_buf.put((byte) 0x88);
                                data_buf.put((byte) 0x11);
                                data_buf.put((byte) 0x34);
                                data_buf.put((byte) 0x35);
                                //
                                data_buf.put((byte) 0x02);
                                //
                                data_buf.put((byte) 0x21);
                                //
                                data_buf.put((byte) w); // width: always 480 --> LOL
                                data_buf.put((byte) h); // height: always 640 --> LOL
                                data_buf.put((byte) 1); // codec: always 1  (1 -> H264)
                                //
                                data_buf.put((byte) 1); // seq num low byte
                                data_buf.put((byte) 0); // seq num high byte
                                data_buf.put((byte) 0); // CRC8 checksum
                                //
                                data_buf.put(encoded_vframe, 0, encoded_bytes); // put encoded video frame into buffer
                                //
                                byte[] data = new byte[data_length];
                                data_buf.rewind();
                                data_buf.get(data);
                                // KHANDAQ (gc IPv6 MTU): lossy only if toxcore sends it in one piece.
                                if (HelperGroup.is_ngc_media_packet_lossy(data_length))
                                {
                                    int result = tox_group_send_custom_packet(tox_group_by_groupid__wrapper(group_id),
                                                                              0, data, data_length);
                                    // HelperGeneric.logI(TAG, "toxav_ngc_video_encode:ls:tox_group_send_custom_packet:result=" + result + " bytes=" + encoded_bytes);
                                }
                                else
                                {
                                    int result = tox_group_send_custom_packet(tox_group_by_groupid__wrapper(group_id),
                                                                              1, data, data_length);
                                    // HelperGeneric.logI(TAG, "toxav_ngc_video_encode:LL:tox_group_send_custom_packet:result=" + result + " bytes=" + encoded_bytes);
                                }
                            }
                            catch (Exception e)
                            {
                                e.printStackTrace();
                            }
                            //
                            if ((ngc_video_frame_last_incoming_ts + (5 * 1000)) < System.currentTimeMillis())
                            {
                                if (ngc_video_frame_last_incoming_ts != -1)
                                {
                                    HelperGeneric.logI(TAG,
                                          "toxav_ngc_video_encode:no incoming video for 5 seconds. resetting video and peer ...");
                                    Runnable myRunnable = new Runnable()
                                    {
                                        @Override
                                        public void run()
                                        {
                                            try
                                            {
                                                ngc_video_view.setImageResource(R.drawable.round_loading_animation);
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
                                ngc_video_frame_last_incoming_ts = -1;
                                ngc_video_showing_video_from_peer_pubkey = "-1";
                            }
                        }
                        //
                        Thread.sleep(sleep_millis); // sleep
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                HelperGeneric.logI(TAG, "NGC_Group_video_play_thread:finished");
            }
        };
        NGC_Group_video_play_thread.start();

        NGC_Group_audio_record_thread = new Thread()
        {
            @Override
            public void run()
            {
                try
                {
                    this.setName("t_ga_rec");
                    android.os.Process.setThreadPriority(Thread.NORM_PRIORITY);
                    android.os.Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:starting ...");
                    NGC_Group_audio_record_thread_running = true;
                    HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:true:003");
                    while (NGC_Group_audio_record_thread_running)
                    {
                        try
                        {
                            if (ngc_audio_mute == true)
                            {
                                try
                                {
                                    ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                    ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                    ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                }
                                catch (Exception e)
                                {
                                }
                                Thread.sleep(120);
                            }
                            else
                            {
                                final int buffers_in_queue = ngc_audio_out_queue.size();
                                // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:buffers_in_queue=" + buffers_in_queue);
                                if (buffers_in_queue > 2)
                                {
                                    final byte[] buf_out_1 = ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                    // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:buf1=" + bytes_to_hex(buf_out_1));
                                    final byte[] buf_out_2 = ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                    // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:buf2=" + bytes_to_hex(buf_out_2));
                                    final byte[] buf_out_3 = ngc_audio_out_queue.poll(1, TimeUnit.MILLISECONDS);
                                    // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:buf3=" + bytes_to_hex(buf_out_3));
                                    if ((buf_out_1 == null) || (buf_out_2 == null) || (buf_out_3 == null))
                                    {
                                        HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:no data in buffers");
                                    }
                                    else if ((buf_out_1.length != NGC_AUDIO_PCM_BUFFER_BYTES) ||
                                             (buf_out_2.length != NGC_AUDIO_PCM_BUFFER_BYTES) ||
                                             (buf_out_3.length != NGC_AUDIO_PCM_BUFFER_BYTES))
                                    {
                                        HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:wrong buffer sizes");
                                    }
                                    else
                                    {
                                        // send ngc audio packet
                                        final byte[] pcm_audio_buffer = new byte[3 *
                                                                                 NGC_AUDIO_PCM_BUFFER_BYTES]; // 3 x 3840 bytes pcm data
                                        final int max_encoded_bytes = (MAX_GC_PACKET_CHUNK_SIZE - 10);
                                        final byte[] encoded_aframe = new byte[max_encoded_bytes];
                                        final int samples_per_120ms = NGC_AUDIO_PCM_BUFFER_SAMPLES;
                                        // copy the 3 pcm buffers into new buffer ---------
                                        System.arraycopy(buf_out_1, 0, pcm_audio_buffer, 0 * NGC_AUDIO_PCM_BUFFER_BYTES,
                                                         NGC_AUDIO_PCM_BUFFER_BYTES);
                                        System.arraycopy(buf_out_2, 0, pcm_audio_buffer, 1 * NGC_AUDIO_PCM_BUFFER_BYTES,
                                                         NGC_AUDIO_PCM_BUFFER_BYTES);
                                        System.arraycopy(buf_out_3, 0, pcm_audio_buffer, 2 * NGC_AUDIO_PCM_BUFFER_BYTES,
                                                         NGC_AUDIO_PCM_BUFFER_BYTES);
                                        // copy the 3 pcm buffers into new buffer ---------
                                        int encoded_bytes = toxav_ngc_audio_encode(pcm_audio_buffer, samples_per_120ms,
                                                                                   encoded_aframe);
                                        if ((encoded_bytes < 1) || (encoded_bytes > max_encoded_bytes))
                                        {
                                            // some error with encoding
                                        }
                                        else
                                        {
                                            // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:encoded bytes=" + encoded_bytes);
                                            final int header_length = 6 + 1 + 1 + 1 + 1;
                                            long data_length_ = header_length + encoded_bytes;
                                            final int data_length = (int) data_length_;
                                            //
                                            try
                                            {
                                                ByteBuffer data_buf = ByteBuffer.allocateDirect(data_length);
                                                data_buf.rewind();
                                                //
                                                data_buf.put((byte) 0x66);
                                                data_buf.put((byte) 0x77);
                                                data_buf.put((byte) 0x88);
                                                data_buf.put((byte) 0x11);
                                                data_buf.put((byte) 0x34);
                                                data_buf.put((byte) 0x35);
                                                //
                                                data_buf.put((byte) 0x01);
                                                //
                                                data_buf.put((byte) 0x31);
                                                //
                                                data_buf.put((byte) 1); // always 1 (for MONO)
                                                data_buf.put((byte) 48); // always 48 (for 48kHz)
                                                //
                                                data_buf.put(encoded_aframe, 0,
                                                             encoded_bytes); // put encoded audio frame into buffer
                                                //
                                                byte[] data = new byte[data_length];
                                                data_buf.rewind();
                                                data_buf.get(data);
                                                // KHANDAQ (gc IPv6 MTU): lossy only if toxcore sends it in one piece.
                                                if (HelperGroup.is_ngc_media_packet_lossy(data_length))
                                                {
                                                    int result = tox_group_send_custom_packet(
                                                            tox_group_by_groupid__wrapper(group_id), 0, data,
                                                            data_length);
                                                    // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:ls:tox_group_send_custom_packet:result=" + result + " bytes=" + encoded_bytes);
                                                }
                                                else
                                                {
                                                    int result = tox_group_send_custom_packet(
                                                            tox_group_by_groupid__wrapper(group_id), 1, data,
                                                            data_length);
                                                    // HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:LL:tox_group_send_custom_packet:result=" + result + " bytes=" + encoded_bytes);
                                                }
                                            }
                                            catch (Exception e)
                                            {
                                                e.printStackTrace();
                                            }
                                            //
                                        }

                                    }
                                }
                                else
                                {
                                    Thread.sleep(60);
                                }
                            }
                        }
                        catch (Exception e)
                        {
                        }
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                HelperGeneric.logI(TAG, "NGC_Group_audio_record_thread:finished");
            }
        };
        NGC_Group_audio_record_thread.start();

        // update every x times per second -----------
        final int update_per_sec = 8;
        final Handler ha2 = new Handler();
        ha2.postDelayed(new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    // HelperGeneric.logI(TAG, "update_call_time -> call");
                    update_call_ngc_audio_bars();
                    if (NGC_Group_audio_record_thread_running)
                    {
                        ha2.postDelayed(this, 1000 / update_per_sec);
                    }
                }
                catch (Exception e)
                {
                }
            }
        }, 1000);
        // update every x times per second -----------

        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    /** Flip: the other camera, opened again unless yours is off. */
    private void ngc_flip_camera()
    {
        try
        {
            if (ngc_active_camera_type == NGC_FRONT_CAMERA_USED)
            {
                ngc_active_camera_type = NGC_BACK_CAMERA_USED;
                HelperGeneric.logI(TAG, "ngc_active_camera_type(8a)=" + ngc_active_camera_type);
            }
            else
            {
                ngc_active_camera_type = NGC_FRONT_CAMERA_USED;
                HelperGeneric.logI(TAG, "ngc_active_camera_type(8b)=" + ngc_active_camera_type);
            }
            closeCamera();

            if (ngc_video_off == false)
            {
                openCamera();
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    /** Next: the next member sending video. */
    private void ngc_next_sender()
    {
        try
        {
            // toggle to next ngc peer with incoming video
            if (ngc_incoming_video_peer_toggle_current_index < 1000)
            {
                ngc_incoming_video_peer_toggle_current_index++;
            }
            else
            {
                ngc_incoming_video_peer_toggle_current_index = 0;
            }
            flush_decoder = 1;
            ngc_video_showing_video_from_peer_pubkey = ngc_get_index_video_incoming_peer_list(
                    ngc_incoming_video_peer_toggle_current_index);
            ngc_video_frame_last_incoming_ts = System.currentTimeMillis();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    /** Microphone: on or off; its recording starts again when it comes on. */
    private void ngc_toggle_mic()
    {
        try
        {
            if (ngc_audio_mute == true)
            {
                ngc_audio_mute = false;
                try
                {
                    if (AudioRecording.stopped)
                    {
                        audio_thread = new AudioRecording();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
            else
            {
                ngc_audio_mute = true;
                ngc_audio_bar_in_v.setLevel(0);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        AirGroupVideoPanel.showMic(ngc_mute_button, ngc_audio_mute);
    }

    /** Camera: on or off; off, the camera closes and your tile shows your face. */
    private void ngc_toggle_camera()
    {
        try
        {
            if (ngc_video_off == true)
            {
                ngc_video_off = false;
                try
                {
                    openCamera();
                }
                catch (Exception e)
                {
                }
            }
            else
            {
                ngc_video_off = true;
                try
                {
                    closeCamera();
                    // clear preview View
                    final Bitmap empty_bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
                    ngc_video_own_view.setBitmap(empty_bitmap);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        show_ngc_camera();
    }

    /** Quality: the higher or the lower bitrate of your video. */
    private void ngc_toggle_quality()
    {
        try
        {
            if (PREF__ngc_video_bitrate == LOWER_NGC_VIDEO_BITRATE)
            {
                PREF__ngc_video_bitrate = HIGHER_NGC_VIDEO_BITRATE;
                PREF__ngc_video_max_quantizer = HIGHER_NGC_VIDEO_QUANTIZER;
                HelperGeneric.logI(TAG, "PREF__ngc_video_bitrate(8a)=" + PREF__ngc_video_bitrate);
            }
            else
            {
                PREF__ngc_video_bitrate = LOWER_NGC_VIDEO_BITRATE;
                PREF__ngc_video_max_quantizer = LOWER_NGC_VIDEO_QUANTIZER;
                HelperGeneric.logI(TAG, "PREF__ngc_video_bitrate(8b)=" + PREF__ngc_video_bitrate);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        AirGroupVideoPanel.showQuality(ngc_video_quality_toggle_button,
                                       PREF__ngc_video_bitrate != LOWER_NGC_VIDEO_BITRATE);
    }

    /** KHANDAQ (redesign v2, C07): the Camera control and your tile: your picture while it is on, your face off. */
    private void show_ngc_camera()
    {
        AirGroupVideoPanel.showCamera(ngc_video_off_button, !ngc_video_off);
        if (ngc_video_own_face != null)
        {
            ngc_video_own_face.setVisibility(ngc_video_off ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * KHANDAQ (redesign v2, C07): the faces of the tiles, the group's on the sender's tile while nobody sends and
     * yours on your tile while your camera is off, from the chat list's snapshot (no read of the database).
     */
    void bind_ngc_faces()
    {
        if ((ngc_video_their_face == null) || (ngc_video_own_face == null))
        {
            return;
        }
        final AirRepository.Data data = AirRepository.snapshot();
        final AirModel.Entry group = data.entry(AirRepository.GROUP_PREFIX + group_id);
        AirGroupVideoPanel.showGroupFace(ngc_video_their_face, group, group_id, data.photos);
        ngc_video_own_face.bind(AirTileView.Kind.ME,
                                data.selfName.isEmpty() ? getString(R.string.air_you) : data.selfName, 0);
        // KHANDAQ (redesign v2, C07; W7): the call's end shows the same two faces.
        final AirTileView endedGroupFace = ngc_call_ended_group_face;
        final AirTileView endedOwnFace = findViewById(R.id.ngc_call_ended_own_face);
        if ((endedGroupFace != null) && (endedOwnFace != null))
        {
            AirGroupVideoPanel.showGroupFace(endedGroupFace, group, group_id, data.photos);
            endedOwnFace.bind(AirTileView.Kind.ME,
                              data.selfName.isEmpty() ? getString(R.string.air_you) : data.selfName, 0);
        }
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34, Q7): the photo of the header's last read over the list's, which
        // is not built again while the list is not on the screen: a photo changed while this chat was open.
        ngc_group_photo_shown = null;
        final AirGroupPanel panel = airPanel;
        final AirGroupPanel.Snapshot read = (panel == null) ? null : panel.shown();
        if (read != null)
        {
            show_ngc_group_photo(read.groupId, read.photo);
        }
    }

    /**
     * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34, Q7; main, 22.12.2026): the photo of the header's read on the
     * group's faces of its call, on the sender's tile and at the call's end: a photo set, changed or removed while the
     * call goes on shows there at once. AirGroupPanel.show hands it over with each read it shows; nothing is read here,
     * and a read with the same photo loads nothing again.
     */
    void show_ngc_group_photo(final String groupId, @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        if ((groupId == null) || !groupId.equalsIgnoreCase(group_id))
        {
            return;
        }
        final String key = String.valueOf(GroupPhotos.photoKey(groupId, photo));
        if (key.equals(ngc_group_photo_shown))
        {
            return;
        }
        ngc_group_photo_shown = key;
        AirGroupVideoPanel.showGroupPhoto(ngc_video_their_face, groupId, photo);
        AirGroupVideoPanel.showGroupPhoto(ngc_call_ended_group_face, groupId, photo);
    }

    /**
     * KHANDAQ (redesign v2, C07): who sends video, from the panel's thread: the name of the one shown under their
     * tile (no longer "streams:N" and the name), Next with two senders or more, the group's face while nobody sends.
     */
    private void show_ngc_senders(final int senders, final String name)
    {
        runOnUiThread(() -> show_ngc_senders_now(senders, name));
    }

    private void show_ngc_senders_now(final int senders, final String name)
    {
        try
        {
            final String shown = AirGroupVideoPanel.senderName(senders, name);
            ngc_camera_info_text.setText(shown);
            ngc_camera_info_text.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
            ngc_camera_next_button.setVisibility(AirGroupVideoPanel.nextShown(senders) ? View.VISIBLE : View.GONE);
            ngc_video_their_face.setVisibility((senders == 0) ? View.VISIBLE : View.GONE);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    public void toggle_group_video(final View view)
    {
        if (sending_video_to_group && (ngc_call_screen != null) && !ngc_call_screen.isShown())
        {
            // KHANDAQ (redesign v2, C07; W6): the video goes on behind the chat; its item brings the call back.
            show_ngc_call_screen();
        }
        else if (sending_video_to_group)
        {
            end_ngc_call(view.getContext());
        }
        else if (HelperGroup.is_group_we_left(group_id))
        {
            // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): nothing goes from a group we left.
            return;
        }
        else
        {
            // KHANDAQ (redesign v2, C07; W6): the question from below, the kit's sheet (AirQuestion), in place of the
            // system's dialog: the same words, the same start; Cancel, Back or a swipe leave everything as it was.
            AirQuestion.ask(view.getContext(), getString(R.string.group_video_join_title),
                            getString(R.string.group_video_join_message), getString(R.string.group_video_join_confirm),
                            false, new Runnable()
            {
                @Override
                public void run()
                {
                    // KHANDAQ: this used to be a bare `view.getContext() instanceof ...` test and
                    // returned silently when it failed. The menu path calls us with the toolbar, whose
                    // context is a theme wrapper, not the Activity — so "start video" did nothing at
                    // all: no video, no permission prompt, no error. Unwrap the wrapper instead.
                    final GroupMessageListActivity activity = groupActivityFrom(view.getContext());

                    if (activity == null)
                    {
                        AirComposerNotice.say(getString(R.string.group_video_join_failed), true);
                        return;
                    }

                    activity.ensureNgcVideoPermissions(new Runnable()
                    {
                        @Override
                        public void run()
                        {
                            ngc_incoming_video_peer_toggle_current_index = 0;
                            flush_decoder = 1;
                            start_group_video(activity);
                        }
                    });
                }
            });
        }
    }

    /** KHANDAQ (redesign v2, C07; W6): the call's screen over the chat, the group's name over its tiles. */
    void show_ngc_call_screen()
    {
        if (ngc_call_screen == null)
        {
            return;
        }
        ngc_call_screen.show(ngc_group_title());
        ngc_call_screen_back.setEnabled(true);
    }

    /** The chat again; the video, if it goes on, goes on behind it. */
    void hide_ngc_call_screen()
    {
        if (ngc_call_screen == null)
        {
            return;
        }
        ngc_call_screen.hide();
        ngc_call_screen_back.setEnabled(false);
    }

    /**
     * KHANDAQ (redesign v2, C07; W7): your End of the group's video: it stops, the camera closes, and the call's end
     * (the kit's `ended`) shows over the chat with the call's length until Back to chat or Back.
     */
    private void end_ngc_call(final Context context)
    {
        final long length = (ngc_call_screen == null) ? 0L : ngc_call_screen.seconds();
        stop_group_video(context, true);
        closeCamera();
        if (ngc_call_screen != null)
        {
            ngc_call_screen.showEnded(ngc_group_title(), length);
            ngc_call_screen_back.setEnabled(ngc_call_screen.isShown());
        }
    }

    /** Minimise (the kit's chevron down) and Back: the chat, the video going on; its item in the header brings it. */
    void minimize_ngc_call_screen()
    {
        hide_ngc_call_screen();
    }

    /** The group's name as the chat list has it, for the call's screen. */
    private String ngc_group_title()
    {
        final AirModel.Entry group = AirRepository.snapshot().entry(AirRepository.GROUP_PREFIX + group_id);
        return (group == null) ? "" : group.title;
    }

    /** KHANDAQ (redesign v2, C07; W6): Speaker, as on a call (CallingActivity): the loudspeaker, or the earpiece. */
    private void ngc_toggle_speaker()
    {
        final AudioManager manager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (manager == null)
        {
            return;
        }
        if (Callstate.audio_speaker)
        {
            HelperGeneric.set_audio_to_ear(manager);
        }
        else
        {
            HelperGeneric.set_audio_to_loudspeaker(manager);
        }
        show_ngc_speaker();
    }

    private void show_ngc_speaker()
    {
        AirGroupVideoPanel.showSpeaker(ngc_speaker_button, Callstate.audio_speaker);
    }

    /**
     * KHANDAQ: a View's context is not always the Activity — anything inflated with its own theme
     * (the toolbar, popup overlays) hands out a ContextThemeWrapper wrapping it. Walk the wrappers
     * down to the Activity instead of testing the outermost one.
     */
    static GroupMessageListActivity groupActivityFrom(android.content.Context c)
    {
        while (c instanceof android.content.ContextWrapper)
        {
            if (c instanceof GroupMessageListActivity)
            {
                return (GroupMessageListActivity) c;
            }

            c = ((android.content.ContextWrapper) c).getBaseContext();
        }

        return null;
    }

    private boolean hasNgcVideoPermissions()
    {
        return HelperCall.hasMicrophonePermission(this) && HelperCall.hasCameraPermission(this);
    }

    private void ensureNgcVideoPermissions(final Runnable onGranted)
    {
        if (hasNgcVideoPermissions())
        {
            if (onGranted != null)
            {
                onGranted.run();
            }

            return;
        }

        pendingNgcPermissionAction = onGranted;
        HelperCall.requestCallPermissions(this, false);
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
            // KHANDAQ (#T2): accept FINE *or* COARSE ("Approximate", Android 12+) — re-read the live
            // permission state instead of trusting grantResults[0] (always the FINE slot).
            if (ShareLocationHelper.hasPermission(this))
            {
                share_current_location_group();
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

        final Runnable action = pendingNgcPermissionAction;
        pendingNgcPermissionAction = null;

        // E21: refused, the rule stands under the group's field instead of in a toast. Nothing waiting
        // means the voice button asked for the microphone alone (start_group_voice_message_recording);
        // before, granting it still toasted that video calls need the camera.
        if (action == null)
        {
            if (!HelperCall.hasMicrophonePermission(this) && airPanel != null)
            {
                airPanel.sayAtComposer(getString(R.string.air_voice_needs_mic), false);
            }
            return;
        }

        if (!hasNgcVideoPermissions())
        {
            if (airPanel != null)
            {
                airPanel.sayAtComposer(getString(R.string.air_group_video_needs_access), false);
            }
            return;
        }

        action.run();
    }

    // KHANDAQ (#12): any picker we launch from the group chat (file/camera/gallery) briefly sends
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
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == AirGroupDossierActivity.REQUEST_CODE)
        {
            on_group_dossier_result(resultCode, data);
            return;
        }
        if (requestCode == ChatGalleryReturn.REQUEST_CODE)
        {
            on_gallery_result(resultCode, data);
            return;
        }

        if ((requestCode == CAMERA_PHOTO_ID || requestCode == CAMERA_VIDEO_ID)
                && resultCode == Activity.RESULT_OK)
        {
            final Uri captured = pending_camera_capture_uri;
            pending_camera_capture_uri = null;
            if (captured != null)
            {
                // KHANDAQ (testers' ideas, 0.2.67): a shot opens the media preview, as a gallery pick does,
                // instead of going the moment the camera closes.
                prepareGroupMediaSendContext();
                sendPickedMediaToGroup(java.util.Collections.singletonList(captured));
            }
        }
        else if (requestCode == MEDIAPICK_ID_001 && resultCode == Activity.RESULT_OK)
        {
            if (data != null)
            {
                prepareGroupMediaSendContext();

                final List<Uri> pickedUris = MediaSendPreviewHelper.collectUris(data);
                MediaSendPreviewHelper.persistUriPermissions(this, pickedUris);

                if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, data,
                        MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true))
                {
                    return;
                }

                if (pickedUris.isEmpty())
                {
                    add_attachment_ngc(this, data, data, group_id, true);
                    // KHANDAQ (sounds, 29.11): one file sent: message_out (dispatchAttachments plays it for a batch).
                    KhandaqSounds.messageSent();
                }
                else
                {
                    // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send that takes over 15 minutes asks first.
                    GroupLongSend.sendOrAsk(this, group_id, pickedUris, GroupLongSend.files(this, pickedUris,
                            () -> MediaSendPreviewHelper.dispatchAttachments(this, pickedUris,
                                    MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true), null));
                }
            }
        }
        else if (requestCode == FILEPICK_ID && resultCode == Activity.RESULT_OK)
        {
            if (data != null && data.getData() != null)
            {
                prepareGroupMediaSendContext();
                MediaSendPreviewHelper.persistUriPermissions(this,
                        java.util.Collections.singletonList(data.getData()));

                // KHANDAQ (#171): an image/video picked via «Файл» goes through the same caption
                // preview as a gallery pick (tester feedback: no way to caption a photo sent as a
                // file). Non-media documents still send as-is — launchPreviewIfNeeded declines them.
                // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): what File picks is a file, sent byte for byte, a
                // photo or a video through the preview too, unless it is edited there.
                if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, data,
                        MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true, true))
                {
                    return;
                }

                // KHANDAQ (testers' ideas, 0.2.67): a document is asked about first, with its name and size.
                AirFileSendQuestion.ask(this, data.getData(), group_id, () -> {
                    prepareGroupMediaSendContext();
                    // KHANDAQ (MED-25): a document chosen with File goes byte for byte, whatever it holds.
                    OutgoingMedia.sendingAsFiles(java.util.Collections.singleton(data.getData()), () -> {
                        add_attachment_ngc(this, data, data, group_id, true);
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
            prepareGroupMediaSendContext();
            MediaSendPreviewHelper.handlePreviewResult(this, data,
                    MediaSendPreviewHelper.TARGET_GROUP, -1, group_id, true);
        }
    }

    static GroupOutgoingFileHandle add_outgoing_file(Context c, String groupid, String filepath, String filename, Uri uri, long file_size_manual, boolean real_file_path, boolean update_message_view, boolean use_file_size_manual)
    {
        return add_outgoing_file(c, groupid, filepath, filename, uri, file_size_manual, real_file_path,
                update_message_view, use_file_size_manual, true, null);
    }

    /**
     * {@code reply}: the reply its send took from the bar as it was confirmed (HelperFileReply.SendReply), null for a
     * send with none; the first file of the send that writes its row takes it.
     */
    static GroupOutgoingFileHandle add_outgoing_file(Context c, String groupid, String filepath, String filename, Uri uri, long file_size_manual, boolean real_file_path, boolean update_message_view, boolean use_file_size_manual, final boolean startTransferImmediately,
                                                     @Nullable final HelperFileReply.SendReply reply)
    {
        long file_size_hint = -1;
        try
        {
            if (use_file_size_manual)
            {
                file_size_hint = file_size_manual;
            }
            else
            {
                file_size_hint = resolve_uri_file_size(c, uri);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:EE003:" + e.getMessage());
        }

        if (file_size_hint > FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL)
        {
            // KHANDAQ (task 14): the name, the size and the limit on a sheet (OutgoingFileLimit), not a grey line.
            OutgoingFileLimit.tellOne(c, filename, file_size_hint, true);
            HelperGeneric.logI(TAG, "add_outgoing_file:documentFile:file_size=File too large");
            return null;
        }
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): no room for the copy is said before anything is written.
        if (OutgoingFileLimit.tellIfNoSpace(c, filename, file_size_hint, MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR,
                                            true))
        {
            return null;
        }

        // KHANDAQ (task 14): the row stands from Send on, as a file to a person does since 0.2.56, and the copy for
        // sending follows it on this thread with a bar and a Cancel (GroupOutgoingCopy). The row was written only
        // once the copy was complete: a video of 150 MB showed nothing in the chat for tens of seconds.
        java.io.File copy = null;
        try
        {
            copy = HelperFiletransfer.claim_outgoing_copy(MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR,
                                                          HelperFiletransfer.outgoing_copy_prefix(filepath), filename);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:claim:EE:" + e.getMessage());
        }
        if (copy == null)
        {
            AirComposerNotice.say(c.getString(R.string.group_file_prepare_failed), true);
            return null;
        }
        // The provider's size until the copy says what it is; unknown is 0.
        final long size_at_send = Math.max(0L, file_size_hint);
        // KHANDAQ (MED-25, docs/MEDIA-METADATA.md): taken now, on the thread of the send: whether it goes as a file the
        // person chose (OutgoingMedia.sendingAsFiles), and whether it is a circle, whose name stays.
        final OutgoingFilePreparation.Finish finish = OutgoingMedia.finish(
                c.getApplicationContext(), filepath, filename, OutgoingMedia.goesAsFile(filepath),
                VideoMessages.readTag(MediaAlbumSend.writingItemId()) != null);

        HelperGeneric.logI(TAG, "add_outgoing_file:001");

        // add FT message to UI
        GroupMessage m = new GroupMessage();
        m.is_new = false; // own messages are always "not new"
        m.tox_group_peer_pubkey = tox_group_self_get_public_key(
                tox_group_by_groupid__wrapper(groupid)).toUpperCase();
        m.direction = 1; // msg sent
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true; // !!!! there is not "read status" with conferences in Tox !!!!
        m.tox_group_peername = null;
        m.private_message = 0;
        m.group_identifier = groupid.toLowerCase();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): dated as a text of one message of ours to the group, with the room
        // of the caption of its batch (GroupWholeSend.datedFile): it stands among no messages of a text, and no text of
        // ours between it and its caption. Its packets say that time in created (LargeFileRules.createdOf).
        m.sent_timestamp = GroupWholeSend.datedFile(groupid);
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = HelperFiletransfer.buildOutgoingFileMessageText(c, copy.getName(), size_at_send);
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        // The copy's reserved place, empty until the copy is complete. The name as made safe for the copy
        // (outgoing_copy_file_name): the copy lies under it and goes out with it.
        m.path_name = copy.getParentFile().getAbsolutePath();
        m.file_name = copy.getName();
        m.filename_fullpath = copy.getAbsolutePath();
        m.storage_frame_work = false;
        m.filesize = size_at_send;

        // KHANDAQ (owner task 4): an album's item takes its tagged id (MediaAlbumSend), any other file a new one.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4 rules 12 and 13): in a topic the id carries it, an album's
        // item and a circle in their tags, any other file as the topic tag (ForumTopicRules.fileIdIn).
        final String topic = (reply == null) ? null : reply.topic;
        final String album_item_id = MediaAlbumSend.writingItemId();
        if (album_item_id != null)
        {
            m.msg_id_hash = ForumTopicRules.fileIdIn(album_item_id, topic).toUpperCase(java.util.Locale.ROOT);
        }
        else
        {
            ByteBuffer hash_bytes = ByteBuffer.allocateDirect(TOX_HASH_LENGTH);
            MainActivity.tox_messagev3_get_new_message_id(hash_bytes);
            m.msg_id_hash = ForumTopicRules.fileIdIn(bytebuffer_to_hexstring(hash_bytes, true), topic);
        }
        m.message_id_tox = "";
        // KHANDAQ (owner, 28.11): the first file sent with the reply bar open answers what the bar quotes. Its send took
        // the reply as it was confirmed: by now the chat may be left or the bar given to a text.
        m.reply_header = (reply == null) ? null : reply.take();
        final long row_id = insert_into_group_message_db(m, true);
        if (row_id <= 0L)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:no row");
            HelperFiletransfer.delete_outgoing_copy(copy.getAbsolutePath());
            AirComposerNotice.say(c.getString(R.string.group_file_prepare_failed), true);
            return null;
        }
        m.id = row_id;
        HelperGeneric.logI(TAG, "add_outgoing_file:090");

        final GroupOutgoingCopy.Ended ended = GroupOutgoingCopy.copy(m, filepath, filename, copy, size_at_send,
                                                                     finish);
        final OutgoingFilePreparation.Result copied = ended.result;
        final boolean row_stands = GroupOutgoingCopy.rowStands(m.id);
        if ((copied.outcome != OutgoingFilePreparation.Outcome.DONE) || !row_stands)
        {
            // Cancelled, deleted meanwhile, or the copy failed (the picked file gone, the storage full, over the cap
            // for a file whose size the provider did not give): its row goes with what there is of the copy.
            GroupOutgoingCopy.drop(m, copy.getAbsolutePath());
            if ((copied.file != null) && !copied.file.equals(copy))
            {
                // KHANDAQ (MED-25): the copy under a media item's name goes too.
                HelperFiletransfer.delete_outgoing_copy(copied.file.getAbsolutePath());
            }
            if (row_stands && (copied.outcome == OutgoingFilePreparation.Outcome.REFUSED))
            {
                // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 6): not to be sent as media: said, offered as a file.
                final String group_id = m.group_identifier;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(
                        () -> OutgoingMedia.offerAsFile(c.getApplicationContext(), filepath, null, group_id));
            }
            else if (row_stands && (ended.tooLargeBytes > 0L))
            {
                OutgoingFileLimit.tellOne(c, filename, ended.tooLargeBytes, true);
            }
            else if (row_stands && ended.empty)
            {
                // KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): an empty file, by its name, on the sheet; it said
                // "Could not prepare file for sending.". The files after it in the same Send go.
                OutgoingFileLimit.tellEmpty(c, filename, true);
            }
            else if (row_stands && (copied.outcome == OutgoingFilePreparation.Outcome.FAILED))
            {
                AirComposerNotice.say(c.getString(R.string.group_file_prepare_failed), true);
            }
            return null;
        }

        final long file_size = copied.bytes;
        if ((copied.file != null) && !copied.file.equals(copy))
        {
            // KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 7): a photo or a video goes under a media item's name.
            GroupOutgoingCopy.renamed(m, copied.file,
                                      HelperFiletransfer.buildOutgoingFileMessageText(c, copied.file.getName(),
                                                                                      file_size));
        }
        GroupOutgoingCopy.complete(m, file_size,
                                   HelperFiletransfer.buildOutgoingFileMessageText(c, m.file_name, file_size));

        if (file_size > TOX_MAX_NGC_FILESIZE)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:chunked:bytes=" + file_size);
        }

        if (startTransferImmediately)
        {
            HelperGeneric.logI(TAG, "add_outgoing_file:091:send_group_file:start");
            HelperGroup.record_ngc_transfer_started(m.group_identifier, m.msg_id_hash);
            send_group_file(m);
            HelperGeneric.logI(TAG, "add_outgoing_file:092:send_group_file:done");
        }

        return new GroupOutgoingFileHandle(groupid.toLowerCase(), m.msg_id_hash,
                NgcGroupFileTransfer.shouldUseChunkedTransfer(file_size));
    }

    static void show_messagelist_for_id(Context c, String id, String fill_out_text)
    {
        show_messagelist_for_id(c, id, fill_out_text, null);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): as above; {@code place}, the place chosen for a group
     * with topics a text or files are shared to, which it opens on, a text under its field; null for none.
     */
    static void show_messagelist_for_id(Context c, String id, String fill_out_text, @Nullable ForumTopicPlace place)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, T4): a group with topics opens on its list, unless Show as
        // messages is on for it; a text shared to it opens General (decision 6), where it goes.
        if ((place == null) && ForumTopicScreens.opensOnList(c, id, fill_out_text))
        {
            ForumTopicScreens.openList(c, id);
            return;
        }
        Intent intent = new Intent(c, GroupMessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (fill_out_text != null)
        {
            intent.putExtra("fillouttext", fill_out_text);
        }
        intent.putExtra("group_id", id);
        intent.putExtra(ForumTopicPlace.EXTRA, ForumTopicScreens.sharedPlace(id, fill_out_text, place));
        c.startActivity(intent);
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        setIntent(intent);
        final String new_group_id = intent.getStringExtra("group_id");
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the screen is paused as an intent comes (group_id is
        // "-1"): the group it shows is the one it keeps. Another place of the group, General or a topic or the feed,
        // builds it again for that place, as another group does; a text shared to it too, as before (onCreate).
        final String shown = shown_group_id();
        final ForumTopicPlace new_place = ForumTopicPlace.of(intent.getStringExtra(ForumTopicPlace.EXTRA),
                                                             ForumTopicPlaces.knowsTopicsOf(
                                                                     (new_group_id == null) ? shown : new_group_id));
        final boolean shared = !TextUtils.isEmpty(intent.getStringExtra("fillouttext"));
        if ((new_group_id == null)
            || (!shared && new_group_id.equalsIgnoreCase(shown) && new_place.equals(forum_place)))
        {
            // KHANDAQ (task 19A, APP-09): Information of this group's row while its conversation is open. Another
            // group's is answered by the screen built again for it (onCreate).
            open_dossier_if_asked(intent);
            return;
        }
        try
        {
            if (is_valid_group_id(shown) && (ml_new_group_message != null))
            {
                if (feed_draft != null)
                {
                    // KHANDAQ (GRP-16, rules 57 and 58): the feed's into the draft of one place (ForumTopicFeedDraft).
                    feed_draft.save(ml_new_group_message.getText().toString(),
                                    ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));
                }
                else
                {
                    ChatDraftHelper.save_group_draft(chat_id(), ml_new_group_message.getText().toString());
                    // KHANDAQ (inbox #99): and the message the draft answers.
                    ChatDraftHelper.save_group_reply(chat_id(),
                                                     ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));
                }
            }
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (GRP-16): what the screen built again keeps (onSaveInstanceState) is what it opens now: it kept the
        // group of before, which opened again in place of the new one.
        group_id_prev = new_group_id;
        forum_place = new_place;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47): a place that an intent builds on this screen is no
        // remake: it opens anew.
        feed_draft = null;
        // KHANDAQ (MED-29, 12.15): and the message the place opens at (ForumTopicScreens.openGalleryMessage).
        rebuilt_landing = intent.getLongExtra(ForumTopicScreens.EXTRA_LANDING, ChatGalleryReturn.NONE);
        recreate();
    }

    public void scroll_to_bottom(View v)
    {
        // KHANDAQ (owner, 29.11): back to the latest reply a tap on a quote left first, as in Telegram; with none
        // left, to the end of the group.
        final GroupMessageListFragment shown = MainActivity.group_message_list_fragment;
        // KHANDAQ (APP-13 a11): TalkBack's focus on the button goes to the reply it brings up (ReplyTargetJump.follow).
        if ((shown != null) && ReplyTargetJump.follow(v, shown::back_to_reply))
        {
            return;
        }
        try
        {
            MainActivity.group_message_list_fragment.listingsView.scrollToPosition(
                    MainActivity.group_message_list_fragment.adapter.getItemCount() - 1);
        }
        catch (Exception ignored)
        {
        }

        GroupMessageListFragment.is_at_bottom = true;

        try
        {
            do_fade_anim_on_fab(MainActivity.group_message_list_fragment.unread_messages_notice_button, false,
                                this.getClass().getName());
        }
        catch (Exception ignored)
        {
        }
    }

    static void init_native_audio_stuff()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        final int sampling_rate = 48000;
        final int channels = 1;
        final int sample_count = NGC_AUDIO_PCM_BUFFER_SAMPLES; // bytes = sample_count * 2

        if (Callstate.call_first_audio_frame_received == -1)
        {
            Callstate.call_first_audio_frame_received = System.currentTimeMillis();
            // HINT: PCM_16 needs 2 bytes per sample per channel
            AudioReceiver.buffer_size = ((int) ((48000 * 2) * 2)) * audio_out_buffer_mult; // TODO: this is really bad
            AudioReceiver.sleep_millis = (int) (((float) sample_count / (float) sampling_rate) * 1000.0f *
                                                0.9f); // TODO: this is bad also
            HelperGeneric.logI(TAG, "init_native_audio_stuff:read:init buffer_size=" + AudioReceiver.buffer_size);
            HelperGeneric.logI(TAG, "init_native_audio_stuff:read:init sleep_millis=" + AudioReceiver.sleep_millis);
        }

        if (sampling_rate_ != sampling_rate)
        {
            sampling_rate_ = sampling_rate;
        }

        if (channels_ != channels)
        {
            channels_ = channels;
        }

        if ((NativeAudio.sampling_rate != (int) sampling_rate_) || (NativeAudio.channel_count != channels_))
        {
            HelperGeneric.logI(TAG, "init_native_audio_stuff:values_changed");
            NativeAudio.sampling_rate = (int) sampling_rate_;
            NativeAudio.channel_count = channels_;
            HelperGeneric.logI(TAG, "init_native_audio_stuff:NativeAudio restart Engine");
            // TODO: locking? or something like that
            NativeAudio.restartNativeAudioPlayEngine((int) sampling_rate_, channels_);
        }
        NativeAudio.n_cur_buf = 0;
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }

    static void update_call_ngc_audio_bars()
    {
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
        try
        {
            Runnable myRunnable = new Runnable()
            {
                @Override
                public void run()
                {
                    try
                    {
                        if (ngc_audio_mute == false)
                        {
                            ngc_audio_bar_in_v.setLevel(get_vu_in() / 90.0f);
                        }
                        ngc_audio_bar_out_v.setLevel(get_vu_out() / 140.0f);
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
        catch (Exception e)
        {
            e.printStackTrace();
        }
        if (com.zoffcc.applications.trifa.MainActivity.INSANE_TRACE_LOGGING) { com.zoffcc.applications.trifa.HelperGeneric.log_source_line(); }
    }
}

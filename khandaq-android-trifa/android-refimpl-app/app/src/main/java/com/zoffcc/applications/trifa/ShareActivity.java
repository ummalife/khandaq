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

import android.app.SearchManager;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import java.util.ArrayList;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import static com.zoffcc.applications.trifa.GroupMessageListActivity.add_attachment_ngc;
import static com.zoffcc.applications.trifa.HelperGeneric.collect_shared_text_from_intent;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.filter_out_non_hex_chars;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_file_sharing_to_trifa_via_intent;
import static com.zoffcc.applications.trifa.MainActivity.SelectFriendSingleActivity_ID;
import static com.zoffcc.applications.trifa.MessageListActivity.add_attachment;
import static com.zoffcc.applications.trifa.ToxVars.TOX_ADDRESS_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_CHAT_ID_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;

public class ShareActivity extends AppCompatActivity
{
    private static final String TAG = "trifa.ShareActivity";

    TextView t1;
    Intent intent;
    String action;
    String type;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_share);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.

        Toolbar toolbar = (Toolbar) findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        HelperToolbar.enableUpNavigation(this, toolbar);

        t1 = (TextView) findViewById(R.id.text1);
        // KHANDAQ (stage 5): what this screen says while the list of chats opens over it, in the app's language.
        t1.setText(R.string.share_choose_target);

        HelperGeneric.logI(TAG, "onCreate");

        intent = getIntent();
        // HelperGeneric.logI(TAG, "onCreate:intent=" + intent);
        action = intent.getAction();
        type = intent.getType();

        if (!PREF__allow_file_sharing_to_trifa_via_intent)
        {
            // The switch is off in Advanced settings: say so instead of a list that never comes.
            t1.setText(R.string.share_turned_off);
            return;
        }

        // KHANDAQ (QA 02.10): a share that arrives before the profile is unlocked (cold start after a
        // reboot or a force-stop) has no database behind it: the target list came up empty, and the
        // Favorites row led to a chat whose send silently did nothing. Start the app the normal way
        // (password screen included) and ask to share again once it is open.
        if ((Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action))
            && (TrifaToxService.orma == null))
        {
            HelperGeneric.logI(TAG, "onCreate:profile not open yet, starting the app first");
            android.widget.Toast.makeText(this, R.string.share_open_app_first, android.widget.Toast.LENGTH_LONG).show();
            final Intent start_app = new Intent(this, StartMainActivityWrapper.class);
            start_app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(start_app);
            finish();
            return;
        }

        try
        {
            if (Intent.ACTION_SEARCH.equals(action))
            {
                String query = intent.getStringExtra(SearchManager.QUERY);
                // HelperGeneric.logI(TAG, "onCreate:query=" + query);
            }
            else if (Intent.ACTION_SEND.equals(action) && type != null)
            {
                if (("text/plain".equals(type)) && (intent.getStringExtra(Intent.EXTRA_TEXT) != null))
                {
                    Intent intent_friend_selection = new Intent(this, FriendSelectSingleActivity.class);
                    intent_friend_selection.putExtra("offline", 1);
                    intent_friend_selection.putExtra("ngc_groups", 1);
                    intent_friend_selection.putExtra("favorites", 1);
                    startActivityForResult(intent_friend_selection, SelectFriendSingleActivity_ID);
                }
                else
                {
                    Intent intent_friend_selection = new Intent(this, FriendSelectSingleActivity.class);
                    intent_friend_selection.putExtra("offline", 1);
                    intent_friend_selection.putExtra("ngc_groups", 1);
                    intent_friend_selection.putExtra("favorites", 1);
                    startActivityForResult(intent_friend_selection, SelectFriendSingleActivity_ID);
                }
            }
            else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null)
            {
                if ("text/plain".equals(type))
                {
                    Intent intent_friend_selection = new Intent(this, FriendSelectSingleActivity.class);
                    intent_friend_selection.putExtra("offline", 1);
                    intent_friend_selection.putExtra("ngc_groups", 1);
                    intent_friend_selection.putExtra("favorites", 1);
                    startActivityForResult(intent_friend_selection, SelectFriendSingleActivity_ID);
                }
                else
                {
                    Intent intent_friend_selection = new Intent(this, FriendSelectSingleActivity.class);
                    intent_friend_selection.putExtra("offline", 1);
                    intent_friend_selection.putExtra("ngc_groups", 1);
                    intent_friend_selection.putExtra("favorites", 1);
                    startActivityForResult(intent_friend_selection, SelectFriendSingleActivity_ID);
                }
            }
            else if (Intent.ACTION_VIEW.equals(action))
            {
                ClipData cdata = intent.getClipData();
                // HelperGeneric.logI(TAG, "onCreate:cdata=" + cdata);
                if (cdata != null)
                {
                    int item_count = cdata.getItemCount();
                    // HelperGeneric.logI(TAG, "onCreate:item_count=" + item_count);
                    // HelperGeneric.logI(TAG, "onCreate:getDescription=" + cdata.getDescription());
                }

                Uri data = intent.getData();
                // HelperGeneric.logI(TAG, "onCreate:data=" + data);
                String dataString = intent.getDataString();
                // HelperGeneric.logI(TAG, "onCreate:dataString=" + dataString);
                String shareWith = dataString.substring(dataString.lastIndexOf('/') + 1);
                // HelperGeneric.logI(TAG, "onCreate:shareWith=" + shareWith);

                // KHANDAQ (testers' ideas, 0.2.67): a tox: link, tox:ID or tox://ID in any case, opens New contact
                // with the ID filled in (ToxLink); it used to be read here and dropped. A 64-character key is a
                // group's: normalize_tox_address took it for an ID first, so Join group was never reached.
                if (ToxLink.isToxLink(dataString))
                {
                    final ToxLink.Parsed link = ToxLink.parse(dataString);
                    if (link.kind == ToxLink.Kind.CONTACT)
                    {
                        t1.setText(getString(R.string.share_id_label) + link.hex);
                        handleToxFriendInvite(link.hex);
                    }
                    else if (link.kind == ToxLink.Kind.GROUP)
                    {
                        handleToxNGCPublicGroupInvite(link.hex);
                    }
                    else
                    {
                        // Nothing in it reads as an ID.
                        HelperGeneric.logI(TAG, "onCreate:tox link without an ID");
                        this.finish();
                    }
                }
                else if (dataString != null)
                {
                    final String groupId = parseKhandaqGroupId(dataString);
                    if (groupId != null)
                    {
                        handleToxNGCPublicGroupInvite(groupId);
                    }
                }
            }
            else
            {
                ClipData cdata = intent.getClipData();
                // HelperGeneric.logI(TAG, "onCreate:cdata=" + cdata);
                if (cdata != null)
                {
                    int item_count = cdata.getItemCount();
                    // HelperGeneric.logI(TAG, "onCreate:item_count=" + item_count);
                    // HelperGeneric.logI(TAG, "onCreate:getDescription=" + cdata.getDescription());
                }

                Uri data = intent.getData();
                // HelperGeneric.logI(TAG, "onCreate:data=" + data);
                String dataString = intent.getDataString();
                // HelperGeneric.logI(TAG, "onCreate:dataString=" + dataString);
                try
                {
                    String shareWith = dataString.substring(dataString.lastIndexOf('/') + 1);
                    // HelperGeneric.logI(TAG, "onCreate:shareWith=" + shareWith);
                }
                catch (Exception e2)
                {
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "onCreate:EE:" + e.getMessage());
        }
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        // HelperGeneric.logI(TAG, "onNewIntent:intent=" + intent);
    }

    public void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        HelperGeneric.logI(TAG, "onActivityResult:intent=" + data);
        if (requestCode == SelectFriendSingleActivity_ID)
        {
            if (resultCode != RESULT_OK)
            {
                // backing out of the target list used to leave this placeholder screen behind
                this.finish();
                return;
            }
            if (resultCode == RESULT_OK)
            {
                try
                {
                    String result_friend_pubkey = data.getData().toString();
                    HelperGeneric.logI(TAG, "onActivityResult:result_friend_pubkey=" + result_friend_pubkey);
                    if (result_friend_pubkey != null)
                    {
                        if (result_friend_pubkey.length() <= 2)
                        {
                            HelperGeneric.logI(TAG, "onActivityResult:result_friend_pubkey.length()=" + result_friend_pubkey.length());
                            return;
                        }

                        int item_type = Integer.parseInt(result_friend_pubkey.substring(0, 1));
                        String item_id = result_friend_pubkey.substring(2);

                        // HelperGeneric.logI(TAG, "type="+ type + " action=" + action + " item_type=" + item_type + " item_id="+item_id.length()+ " "+item_id);
                        // HelperGeneric.logI(TAG, "onActivityResult:intent:" + intent);
                        // HelperGeneric.logI(TAG, "onActivityResult:Intent.EXTRA_TEXT:" + intent.getStringExtra(Intent.EXTRA_TEXT));

                        if ((item_id.length() == TOX_PUBLIC_KEY_SIZE * 2) && (item_type == 0))
                        {
                            if (Intent.ACTION_SEND.equals(action) && type != null)
                            {
                                if (("text/plain".equals(type)) && (intent.getStringExtra(Intent.EXTRA_TEXT) != null))
                                {
                                    HelperGeneric.logI(TAG,"handle:001");
                                    handleSendText(intent, item_id);
                                }
                                else
                                {
                                    HelperGeneric.logI(TAG,"handle:002");
                                    handleSendImage(intent, item_id, 0);
                                }
                                return;
                            }
                            else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null)
                            {
                                if ("text/plain".equals(type))
                                {
                                    handleSendMultipleText(intent, item_id);
                                }
                                else if (type.startsWith("image/"))
                                {
                                    HelperGeneric.logI(TAG,"handle:003");
                                    handleSendMultipleImages(intent, item_id, 0);
                                }
                                else
                                {
                                    HelperGeneric.logI(TAG,"handle:004");
                                    handleSendMultipleImages(intent, item_id, 0);
                                }
                                return;
                            }
                        }
                        else if ((item_type == FriendSelectSingle.TYPE_FAVORITES)
                                 && FavoritesChatHelper.isFavoritesChat(item_id))
                        {
                            if (Intent.ACTION_SEND.equals(action) && type != null)
                            {
                                if (("text/plain".equals(type)) && (intent.getStringExtra(Intent.EXTRA_TEXT) != null))
                                {
                                    handleSendTextToFavorites(intent);
                                }
                                else
                                {
                                    final ArrayList<Uri> single = new ArrayList<>();
                                    final Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                                    if (uri != null)
                                    {
                                        single.add(uri);
                                    }
                                    handleSaveFilesToFavorites(single);
                                }
                                return;
                            }
                            else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null)
                            {
                                if ("text/plain".equals(type))
                                {
                                    handleSendTextToFavorites(intent);
                                }
                                else
                                {
                                    handleSaveFilesToFavorites(intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM));
                                }
                                return;
                            }
                        }
                        else if (item_type == 2)
                        {
                            if (Intent.ACTION_SEND.equals(action) && type != null)
                            {
                                if (("text/plain".equals(type)) && (intent.getStringExtra(Intent.EXTRA_TEXT) != null))
                                {
                                    handleSendTextToGroup(intent, item_id);
                                }
                                else
                                {
                                    HelperGeneric.logI(TAG,"handle:012");
                                    handleSendImage(intent, item_id, 2);
                                }
                                return;
                            }
                            else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null)
                            {
                                if ("text/plain".equals(type))
                                {
                                    handleSendMultipleTextToGroup(intent, item_id);
                                }
                                else if (type.startsWith("image/"))
                                {
                                    HelperGeneric.logI(TAG,"handle:013");
                                    handleSendMultipleImages(intent, item_id, 2);
                                }
                                else
                                {
                                    HelperGeneric.logI(TAG,"handle:014");
                                    handleSendMultipleImages(intent, item_id, 2);
                                }
                                return;
                            }
                        }
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "EE03:"+ e.getMessage());
                    e.printStackTrace();
                }
            }
        }
    }

    /**
     * KHANDAQ (testers' ideas, 0.2.67): New contact with the ID of a tox: link filled in; this only logged the ID
     * before. With the profile not open yet (a cold start: the password or the PIN still to come), the ID waits and
     * the main screen opens New contact with it after the unlock (ToxLink.openPending). The ID is not logged.
     */
    void handleToxFriendInvite(final String friend_address)
    {
        HelperGeneric.logI(TAG, "handleToxFriendInvite");
        if (TrifaToxService.orma == null)
        {
            ToxLink.storePending(friend_address, System.currentTimeMillis());
            final Intent start_app = new Intent(this, StartMainActivityWrapper.class);
            start_app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(start_app);
        }
        else
        {
            ToxLink.openNewContact(this, friend_address);
        }
        // close this share activity
        this.finish();
    }

    void handleToxNGCPublicGroupInvite(final String ngc_group_pubkey)
    {
        try
        {
            HelperGeneric.logI(TAG, "handleToxFriendInvite:ngc_group_pubkey=" + ngc_group_pubkey.substring(0, 5));
        }
        catch(Exception ignored)
        {
        }
        JoinPublicGroupActivity.show_join_public_group_activity(this, ngc_group_pubkey);
        // close this share activity
        this.finish();
    }

    @Nullable
    static String parseKhandaqGroupId(@Nullable String url)
    {
        if (url == null)
        {
            return null;
        }

        final String lower = url.toLowerCase();
        String hexPart = null;

        if (lower.startsWith("khandaq://group/"))
        {
            hexPart = url.substring("khandaq://group/".length());
        }
        else if (lower.startsWith("khandaq:group:"))
        {
            hexPart = url.substring("khandaq:group:".length());
        }

        if (hexPart == null)
        {
            return null;
        }

        final String sanitized = filter_out_non_hex_chars(hexPart);
        if (sanitized.length() == (TOX_GROUP_CHAT_ID_SIZE * 2))
        {
            return sanitized.toUpperCase();
        }

        return null;
    }

    void handleSendText(Intent intent, String friend_pubkey)
    {
        String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (sharedText != null)
        {
            // HelperGeneric.logI(TAG, "handleSendText:sharedText=" + sharedText);
            MessageListActivity.show_messagelist_for_friend(this, friend_pubkey, sharedText);
            // close this share activity
            this.finish();
        }
    }

    void handleSendTextToGroup(Intent intent, String group_id)
    {
        final String sharedText = collect_shared_text_from_intent(intent);
        if (sharedText != null)
        {
            GroupMessageListActivity.show_messagelist_for_id(this, group_id, sharedText);
            this.finish();
        }
    }

    void handleSendMultipleText(Intent intent, String friend_pubkey)
    {
        final String sharedText = collect_shared_text_from_intent(intent);
        if (sharedText != null)
        {
            MessageListActivity.show_messagelist_for_friend(this, friend_pubkey, sharedText);
            this.finish();
        }
    }

    void handleSendMultipleTextToGroup(Intent intent, String group_id)
    {
        final String sharedText = collect_shared_text_from_intent(intent);
        if (sharedText != null)
        {
            GroupMessageListActivity.show_messagelist_for_id(this, group_id, sharedText);
            this.finish();
        }
    }

    // KHANDAQ (QA 02.10): shared text lands in the Favorites input field, like a contact's chat.
    void handleSendTextToFavorites(Intent intent)
    {
        final String sharedText = collect_shared_text_from_intent(intent);
        if (sharedText != null)
        {
            FavoritesChatHelper.openChat(this, sharedText);
            this.finish();
        }
    }

    // KHANDAQ (QA 02.10): shared files are saved straight into Favorites (a local copy, nothing is
    // sent anywhere). The copy runs off the main thread — a long video would otherwise freeze the
    // share screen — and this activity stays alive until it is done, since the read grant on the
    // shared URIs ends with it.
    void handleSaveFilesToFavorites(final ArrayList<Uri> uris)
    {
        final ArrayList<Uri> safeUris = new ArrayList<>();
        if (uris != null)
        {
            for (Uri u : uris)
            {
                // KHANDAQ (audit A27): same rule as the contact and group paths.
                if (!isUnsafeShareUri(u))
                {
                    safeUris.add(u);
                }
            }
        }
        if (safeUris.isEmpty())
        {
            this.finish();
            return;
        }

        t1.setText(R.string.share_saving_to_favorites);
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            int saved = 0;
            for (Uri u : safeUris)
            {
                try
                {
                    final String name = HelperFiletransfer.resolve_attachment_display_name(app, u, null);
                    if ((name != null)
                        && (FavoritesChatHelper.sendLocalOutgoingFile(app, u.toString(), name, -1L, false,
                                                                      false) > 0))
                    {
                        saved++;
                    }
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "handleSaveFilesToFavorites:EE:" + e.getMessage());
                }
            }
            HelperGeneric.logI(TAG, "handleSaveFilesToFavorites:saved=" + saved + " of " + safeUris.size());
            final int saved_final = saved;
            runOnUiThread(() -> {
                // KHANDAQ (sounds, 29.11): the files shared to Saved Messages are one send: message_out, once.
                if (saved_final > 0)
                {
                    KhandaqSounds.messageSent();
                }
                if (saved_final < safeUris.size())
                {
                    // a provider that hides the size, a copy that failed: say so instead of opening
                    // Favorites as if everything had arrived. E21: at the composer of the saved chat that
                    // opens next (one summary; the per-file refusal is off for this path).
                    AirComposerNotice.sayOnReturn(app.getString(R.string.share_favorites_failed,
                            safeUris.size() - saved_final, safeUris.size()), true);
                }
                if (isFinishing() || isDestroyed())
                {
                    return;
                }
                FavoritesChatHelper.openChat(ShareActivity.this);
                ShareActivity.this.finish();
            });
        }, "ShareToFavorites").start();
    }

    // KHANDAQ (audit A27): a malicious app can ACTION_SEND us a URI pointing at OUR OWN private files
    // (a file:// path, or a content:// from our own FileProvider) — we'd then read + attach + exfiltrate
    // it to a chat. Only accept content:// URIs whose authority is NOT ours (i.e. a real foreign share).
    private boolean isUnsafeShareUri(Uri uri)
    {
        if (uri == null) { return true; }
        if (!"content".equalsIgnoreCase(uri.getScheme())) { return true; } // reject file:// and non-content
        final String auth = uri.getAuthority();
        if (auth != null)
        {
            final String pkg = getPackageName();
            if (auth.equals(pkg) || auth.startsWith(pkg + ".") || auth.toLowerCase().contains("khandaq"))
            {
                return true;
            }
        }
        return false;
    }

    void handleSendImage(Intent intent, String id, int type)
    {
        Uri imageUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (imageUri != null && !isUnsafeShareUri(imageUri))
        {
            Intent intent_fixup = new Intent();
            intent_fixup.setData(imageUri);
            if (type == 0)
            {
                // Intent { dat=content://com.android.providers.media.documents/document/image:12345 flg=0x43 }
                add_attachment(this, intent_fixup, intent, tox_friend_by_public_key__wrapper(id), false);
                // KHANDAQ (sounds, 29.11): the shared file goes: message_out.
                KhandaqSounds.messageSent();
                MessageListActivity.show_messagelist_for_friend(this, id, null);
            }
            else if (type == 2)
            {
                add_attachment_ngc(this, intent_fixup, intent, id, false);
                KhandaqSounds.messageSent();
                GroupMessageListActivity.show_messagelist_for_id(this, id, null);
            }
            // close this share activity
            this.finish();
        }
    }

    void handleSendMultipleImages(Intent intent, String id, int type)
    {
        ArrayList<Uri> imageUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        if (imageUris != null)
        {
            // KHANDAQ (audit A27): drop any URI that isn't a foreign content:// share (see isUnsafeShareUri).
            final ArrayList<Uri> safeUris = new ArrayList<>();
            for (Uri u : imageUris)
            {
                if (!isUnsafeShareUri(u)) { safeUris.add(u); }
            }
            imageUris = safeUris;
            if (imageUris.isEmpty()) { this.finish(); return; }
            if (type == 0)
            {
                MediaSendPreviewHelper.dispatchAttachments(this, imageUris,
                        MediaSendPreviewHelper.TARGET_FRIEND,
                        tox_friend_by_public_key__wrapper(id), null, false);
                MessageListActivity.show_messagelist_for_friend(this, id, null);
            }
            else if (type == 2)
            {
                MediaSendPreviewHelper.dispatchAttachments(this, imageUris,
                        MediaSendPreviewHelper.TARGET_GROUP, -1, id, false);
                GroupMessageListActivity.show_messagelist_for_id(this, id, null);
            }
            // close this share activity
            this.finish();
        }
    }
}

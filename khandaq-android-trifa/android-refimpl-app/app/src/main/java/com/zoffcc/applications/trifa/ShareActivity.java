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
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;

import static com.zoffcc.applications.trifa.GroupMessageListActivity.add_attachment_ngc;
import static com.zoffcc.applications.trifa.HelperGeneric.collect_shared_text_from_intent;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.filter_out_non_hex_chars;
import static com.zoffcc.applications.trifa.MainActivity.PREF__allow_file_sharing_to_trifa_via_intent;
import static com.zoffcc.applications.trifa.MessageListActivity.add_attachment;
import static com.zoffcc.applications.trifa.ToxVars.TOX_ADDRESS_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_GROUP_CHAT_ID_SIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;

public class ShareActivity extends KqActivity
{
    private static final String TAG = "trifa.ShareActivity";

    TextView t1;
    Intent intent;
    String action;
    String type;
    /** Target lists opened and not answered yet: a newer share can open one while an older one closes. */
    private int targetListsOpen = 0;
    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the chat the photos and videos of a share go to once the preview
     * opened for them answers: its id, as the list of chats gave it, and its kind (0 a person, 2 a group); null while
     * no preview is open.
     */
    @Nullable
    private String previewChatId = null;
    private int previewChatType = 0;
    /** KHANDAQ (GRP-16): the place chosen for the group that preview answers for (previewChatId); null for none. */
    @Nullable
    private ForumTopicPlace previewPlace = null;
    /** KHANDAQ (SYS-01): the opening of the files of the share to one chat (holdThen) while it runs, else null. */
    @Nullable
    private SharedSources.Preparation preparing = null;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): the place chosen for the one group with topics a text
     * or files are shared to, which opens with them; null for none.
     */
    @Nullable
    private ForumTopicPlace sharePlace = null;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): the send to several chats and the sheet Forward of what
     * came of it, over this screen until that sheet is closed, kept when the screen is made anew.
     */
    private final ShareTold told = new ShareTold(this, new ShareTold.Screen()
    {
        @Override
        public void list()
        {
            handleShare(getIntent());
        }

        @Override
        public void tell(final String words, final Runnable closed)
        {
            AirForwardPicker.tellHeld(ShareActivity.this, words, closed);
        }

        @Override
        public void close()
        {
            finishUnlessNewerShare();
        }
    });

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
        told.takeUp(savedInstanceState);
    }

    /**
     * KHANDAQ (links, task 11): what a share asks, from onCreate and onNewIntent alike. This activity is singleTask:
     * a second share while it was open came to an empty onNewIntent and was dropped. Links (VIEW) no longer come
     * here: LinkActivity takes them, whether sharing to the app is on or off.
     */
    private void handleShare(final Intent incoming)
    {
        // KHANDAQ (SYS-01): the files of the share before it, still being opened, go nowhere.
        stopPreparing();
        intent = incoming;
        sharePlace = null;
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
            else if ((Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) && type != null)
            {
                // Text or files, one or several: the same list of chats to send them to.
                // KHANDAQ (inbox #122, DESIGN-forward-multi.md section 7): the picker of a forward, with its search, its
                // order and several chats at once; the groups left are not in it (they were, in the old list).
                final Intent shared = intent;
                targetListsOpen++;
                AirForwardPicker.pick(this, getString(R.string.share_choose_target), null, (chats, comment) -> {
                    targetListsOpen = Math.max(0, targetListsOpen - 1);
                    shareTo(shared, chats, comment);
                }, () -> {
                    // Backing out of the list used to leave this placeholder screen behind. KHANDAQ (links, task 11):
                    // not when a newer share opened its own list meanwhile.
                    targetListsOpen = Math.max(0, targetListsOpen - 1);
                    if (targetListsOpen == 0)
                    {
                        this.finish();
                    }
                });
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
        setIntent(intent);
        // KHANDAQ (links, task 11): the new share replaces the one this screen was open for.
        handleShare(intent);
    }

    public void onActivityResult(int requestCode, int resultCode, Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        HelperGeneric.logI(TAG, "onActivityResult:intent=" + data);
        if (requestCode == MediaSendPreviewHelper.REQUEST_PREVIEW)
        {
            onPreviewResult(resultCode, data);
            return;
        }
    }

    /**
     * KHANDAQ (inbox #122, DESIGN-forward-multi.md section 7): what was shared goes to the chats chosen. One chat and
     * no comment: as before, a text into its field, files through the preview or at once, Saved Messages its own way.
     * Several, or a comment written: the person pressed Send, so the text, or the files copied into the app once while
     * this screen may still read them, go to each chat as a forward sends them, the comment first.
     */
    private void shareTo(final Intent shared, final List<AirForwardTargets.Chat> chats, final String comment)
    {
        if (chats.isEmpty())
        {
            finishUnlessNewerShare();
            return;
        }
        intent = shared;
        action = shared.getAction();
        type = shared.getType();
        final ArrayList<Uri> uris = sharedStreams(shared);
        // KHANDAQ (SYS-01): to a person or a group, the files of a share are held open until they are copied
        // (holdThen); more than are held at once (SharedSources.MAX_HELD) go as to several chats, copied while this
        // screen stays. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): to a group with topics as to any
        // group, into the place chosen for it, which opens: a text under its field, files through the preview of one
        // chat or after the question of a long send.
        if ((chats.size() == 1) && ((comment == null) || comment.trim().isEmpty())
            && ((chats.get(0).kind == AirForwardTargets.Kind.SAVED) || "text/plain".equals(type)
                || (uris.size() <= SharedSources.MAX_HELD)))
        {
            final AirForwardTargets.Chat chat = chats.get(0);
            switch (chat.kind)
            {
                case SAVED:
                    deliverTo(FriendSelectSingle.TYPE_FAVORITES, FavoritesChatHelper.CHAT_ID);
                    break;
                case GROUP:
                    sharePlace = chat.place;
                    deliverTo(2, chat.id.substring(AirRepository.GROUP_PREFIX.length()));
                    break;
                case PERSON:
                default:
                    deliverTo(0, chat.id.substring(AirRepository.FRIEND_PREFIX.length()));
                    break;
            }
            return;
        }
        final String text = collect_shared_text_from_intent(shared);
        final boolean words = "text/plain".equals(type) && (text != null);
        if (words)
        {
            final List<AirForwardSend.Ready> ready = Collections.singletonList(
                    AirForwardSend.Ready.text(AirForwardTargets.Fact.Kind.TEXT, text, text));
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): the topics chosen, read off the main thread first
            // (AirForwardSend.closedPlaces). A chat that opens opens from this screen, which closes then; it stays
            // under the sheet Forward until that is closed (ShareTold, the screen standing then).
            final android.content.Context app = getApplicationContext();
            final String mark = told.reads();
            final Thread read = new Thread(() -> {
                final Set<String> closed = AirForwardSend.closedPlaces(chats);
                runOnUiThread(() -> ShareTold.landed(mark, app, (where, done) -> AirForwardSend.sendReady(
                        where, ready, chats, comment, closed, done)));
            }, "khandaq-share-words");
            read.setDaemon(true);
            read.start();
            return;
        }
        final ArrayList<Uri> safe = new ArrayList<>();
        for (final Uri uri : uris)
        {
            // KHANDAQ (audit A27): same rule as the contact and group paths.
            if (!isUnsafeShareUri(uri))
            {
                safe.add(uri);
            }
        }
        if (safe.isEmpty())
        {
            finishUnlessNewerShare();
            return;
        }
        // This screen stays until the copies are made: the read grant on the shared uris ends with it.
        final android.content.Context app = getApplicationContext();
        final String mark = told.reads();
        final Thread copy = new Thread(() -> {
            final List<AirForwardSend.Ready> ready = AirForwardSend.sharedFiles(app, safe);
            int copied = 0;
            for (final AirForwardSend.Ready one : ready)
            {
                copied += one.files.size();
            }
            final boolean someLost = copied < safe.size();
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): the topics chosen, read here, once the files are
            // copied (AirForwardSend.closedPlaces).
            final Set<String> closed = AirForwardSend.closedPlaces(chats);
            runOnUiThread(() -> {
                ShareTold.landed(mark, app, ready.isEmpty() ? null : (where, done) -> AirForwardSend.sendReady(
                        where, ready, chats, comment, closed, done));
                if (someLost)
                {
                    AirComposerNotice.say(app.getString(R.string.air_file_prepare_failed), true);
                }
            });
        }, "khandaq-share-copy");
        copy.setDaemon(true);
        copy.start();
    }

    /**
     * The files a share hands over, as it names them: several for SEND_MULTIPLE, else at most one; none when its
     * extras cannot be read.
     */
    private static ArrayList<Uri> sharedStreams(final Intent shared)
    {
        final ArrayList<Uri> uris = new ArrayList<>();
        try
        {
            if (Intent.ACTION_SEND_MULTIPLE.equals(shared.getAction()))
            {
                final ArrayList<Uri> many = shared.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (many != null)
                {
                    uris.addAll(many);
                }
            }
            else
            {
                final Uri one = shared.getParcelableExtra(Intent.EXTRA_STREAM);
                if (one != null)
                {
                    uris.add(one);
                }
            }
        }
        catch (RuntimeException e)
        {
            HelperGeneric.logI(TAG, "sharedStreams:EE:" + e.getMessage());
        }
        return uris;
    }

    /** What was shared, to the one chat chosen: {@code item_type} 0 a person, 2 a group, Saved Messages. */
    private void deliverTo(final int item_type, final String item_id)
    {
        try
        {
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
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "EE03:" + e.getMessage());
            e.printStackTrace();
        }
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

        if (hexPart != null)
        {
            final String sanitized = filter_out_non_hex_chars(hexPart);
            if (sanitized.length() == (TOX_GROUP_CHAT_ID_SIZE * 2))
            {
                return sanitized.toUpperCase();
            }
        }

        // KHANDAQ (task 46): a group's link of today (https://khandaq.org/g#..., khandaq://g/...) reads as its key too,
        // wherever the text holds it (docs/LINKS.md section 6).
        return KhandaqLink.groupKeyIn(url);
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
            GroupMessageListActivity.show_messagelist_for_id(this, group_id, sharedText, sharePlace);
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
            GroupMessageListActivity.show_messagelist_for_id(this, group_id, sharedText, sharePlace);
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
        // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): the place chosen for the group, as this share chose
        // it, whatever share comes next.
        final ForumTopicPlace place = sharePlace;
        Uri imageUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (imageUri != null && !isUnsafeShareUri(imageUri))
        {
            // KHANDAQ (task 14): a file over the limit is refused here, where its chat was chosen, with its size and
            // the limit; this screen stays. It used to play the sound of a send and open the chat, which said nothing.
            final boolean group = (type == 2);
            final long size = HelperFiletransfer.resolve_uri_file_size(this, imageUri);
            if (((type == 0) || group) && OutgoingFileLimit.tooLarge(size, group))
            {
                OutgoingFileLimit.tellOne(this, HelperFiletransfer.resolve_attachment_display_name(this, imageUri, null),
                                          size, group);
                return;
            }
            Intent intent_fixup = new Intent();
            intent_fixup.setData(imageUri);
            // KHANDAQ (SYS-01): opened first, while this screen may read it (holdThen).
            final List<Uri> one = Collections.singletonList(imageUri);
            if (type == 0)
            {
                holdThen(one, id, null, held -> {
                    if (!held.uris.isEmpty())
                    {
                        // Intent { dat=content://com.android.providers.media.documents/document/image:12345 flg=0x43 }
                        add_attachment(this, intent_fixup, intent, tox_friend_by_public_key__wrapper(id), false);
                        // KHANDAQ (sounds, 29.11): the shared file goes: message_out.
                        KhandaqSounds.messageSent();
                    }
                    MessageListActivity.show_messagelist_for_friend(this, id, null);
                    // close this share activity
                    this.finish();
                });
            }
            else if (type == 2)
            {
                holdThen(one, id, place, held -> {
                    if (held.uris.isEmpty())
                    {
                        openChosen(id, type, place);
                        this.finish();
                        return;
                    }
                    if (closedSince(id, place, held))
                    {
                        this.finish();
                        return;
                    }
                    // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a file that takes more than 15 minutes asks
                    // first (task 24, D2), and this screen waits for the answer. KHANDAQ (GRP-16): into the place
                    // chosen for the group, which opens.
                    GroupLongSend.sendOrAsk(this, id, one, closingIfLeft(held, GroupLongSend.files(this, one, () -> {
                        add_attachment_ngc(this, intent_fixup, intent, id, false, topicOf(place));
                        KhandaqSounds.messageSent();
                        GroupMessageListActivity.show_messagelist_for_id(this, id, null, place);
                    }, this::finish)));
                });
            }
        }
    }

    void handleSendMultipleImages(Intent intent, String id, int type)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): the place chosen for the group, as this share chose
        // it, whatever share comes next.
        final ForumTopicPlace place = sharePlace;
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
            // KHANDAQ (task 14, DESIGN-media-albums.md 1.1): photos and videos go through the preview, as from the
            // attach sheet: the counter, the order, one caption and "Group", and from there as one album. Anything
            // else among them (a document) goes as before, each a file of its own.
            if (openPreview(imageUris, id, type, place))
            {
                return;
            }
            // KHANDAQ (SYS-01): opened first, while this screen may read them (holdThen).
            holdThen(imageUris, id, place, held -> sendShared(held, id, type, place));
        }
    }

    /**
     * The files of a share opened for one chat (holdThen), each a file of its own: to it, and it opens. KHANDAQ
     * (GRP-16): to a group, into the place chosen for it, {@code place}, which opens; null for none.
     */
    private void sendShared(final SharedSources.Prepared held, final String id, final int type,
                            @Nullable final ForumTopicPlace place)
    {
        final List<Uri> imageUris = held.uris;
        if (type == 0)
        {
            MediaSendPreviewHelper.dispatchAttachments(this, imageUris,
                    MediaSendPreviewHelper.TARGET_FRIEND,
                    tox_friend_by_public_key__wrapper(id), null, false);
            MessageListActivity.show_messagelist_for_friend(this, id, null);
        }
        else if (type == 2)
        {
            if (closedSince(id, place, held))
            {
                this.finish();
                return;
            }
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send that takes more than 15 minutes asks first
            // (task 24, D2), and this screen waits for the answer.
            final List<Uri> shared = imageUris;
            GroupLongSend.sendOrAsk(this, id, shared, closingIfLeft(held, GroupLongSend.files(this, shared, () -> {
                MediaSendPreviewHelper.dispatchAttachments(this, shared,
                        MediaSendPreviewHelper.TARGET_GROUP, -1, id, false, null, topicOf(place));
                GroupMessageListActivity.show_messagelist_for_id(this, id, null, place);
            }, this::finish)));
            return;
        }
        // close this share activity
        this.finish();
    }

    /**
     * KHANDAQ (task 14): opens the preview for the photos and videos shared; false when they are not all such. KHANDAQ
     * (GRP-16): {@code place}, the place chosen for the group, is kept for the answer of the preview.
     */
    private boolean openPreview(final List<Uri> uris, final String id, final int type,
                                @Nullable final ForumTopicPlace place)
    {
        if (!MediaSendPreviewHelper.allPreviewableMedia(this, uris))
        {
            return false;
        }
        final Intent shared = new Intent();
        MediaSendPreviewHelper.grantUriReadPermissions(shared, this, uris);
        final boolean group = (type == 2);
        previewChatId = id;
        previewChatType = type;
        previewPlace = place;
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): with the topic of the send, for the room of its
        // caption.
        if (MediaSendPreviewHelper.launchPreviewIfNeeded(this, shared,
                group ? MediaSendPreviewHelper.TARGET_GROUP : MediaSendPreviewHelper.TARGET_FRIEND,
                group ? -1 : tox_friend_by_public_key__wrapper(id), group ? id : null, false, false,
                topicOf(place)))
        {
            return true;
        }
        previewChatId = null;
        previewPlace = null;
        return false;
    }

    /**
     * KHANDAQ (task 14): Send of the preview sends what it holds to the chat chosen, as the chat does with its own
     * preview, and opens that chat; Back leaves the share with nothing sent.
     */
    private void onPreviewResult(final int resultCode, final Intent data)
    {
        final String id = previewChatId;
        final int type = previewChatType;
        final ForumTopicPlace place = previewPlace;
        // Taken once: a result delivered twice sends nothing twice.
        previewPlace = null;
        previewChatId = null;
        if ((id != null) && (resultCode == RESULT_OK))
        {
            // KHANDAQ (SYS-01): what the preview holds, the files shared and those it added, opened first (holdThen).
            final ArrayList<Uri> uris = (data == null) ? null
                                        : data.getParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST);
            if ((uris != null) && !uris.isEmpty())
            {
                holdThen(uris, id, place, held -> sendPreviewed(id, type, place, data, held));
                return;
            }
        }
        finishUnlessNewerShare();
    }

    /**
     * KHANDAQ (task 14): what the preview held, opened (holdThen), to the chat chosen, which opens. KHANDAQ (GRP-16):
     * to a group, into the place chosen for it, {@code place}, which opens; null for none.
     */
    private void sendPreviewed(final String id, final int type, @Nullable final ForumTopicPlace place,
                               final Intent data, final SharedSources.Prepared held)
    {
        if (held.uris.isEmpty())
        {
            openChosen(id, type, place);
            finishUnlessNewerShare();
            return;
        }
        // Those that could not be opened do not go (SharedSources.prepare said so).
        data.putParcelableArrayListExtra(MediaSendPreviewHelper.EXTRA_URI_LIST, new ArrayList<>(held.uris));
        try
        {
            if (type == 2)
            {
                if (closedSince(id, place, held))
                {
                    finishUnlessNewerShare();
                    return;
                }
                // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send that takes more than 15 minutes asks
                // first (task 24, D2), and this screen waits for the answer before it goes; Cancel closes the files
                // held for it.
                MediaSendPreviewHelper.handlePreviewResult(this, data, MediaSendPreviewHelper.TARGET_GROUP, -1,
                                                           id, false, topicOf(place),
                                                           () -> GroupMessageListActivity.show_messagelist_for_id(
                                                                   this, id, null, place),
                                                           held::release, this::finishUnlessNewerShare);
                return;
            }
            else
            {
                MediaSendPreviewHelper.handlePreviewResult(this, data, MediaSendPreviewHelper.TARGET_FRIEND,
                                                           tox_friend_by_public_key__wrapper(id), null, false);
                MessageListActivity.show_messagelist_for_friend(this, id, null);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "onPreviewResult:EE:" + e.getMessage());
        }
        finishUnlessNewerShare();
    }

    /**
     * KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md section 7.1): the files of a share to one person or group are
     * opened before they go, while this screen holds the right to read them, which ends with it: their copies for
     * sending came later, on the threads that stage them once the chat is open, and the provider refused them. This
     * screen says it prepares them meanwhile; {@code send} gets those opened, in their order. One that could not be
     * opened, or not within SharedSources.OPEN_TIMEOUT_MS, does not go, and the chat that opens says so. When this
     * screen closes first, or a newer share comes, nothing goes, and what was opened is closed. KHANDAQ (GRP-16,
     * docs/DESIGN-group-topics.md rule 60): {@code place}, the place chosen for the group {@code id}, null for none
     * and for a person: whether its topic is closed to us is read as they are opened, off the main thread
     * (closedRead), for closedSince.
     */
    private void holdThen(final List<Uri> uris, final String id, @Nullable final ForumTopicPlace place,
                          final SharedSources.Sending send)
    {
        stopPreparing();
        t1.setText(R.string.air_file_preparing);
        preparing = SharedSources.prepare(this, uris, SharedSources.OPEN_TIMEOUT_MS,
                                          getString(R.string.air_file_prepare_failed), closedRead(id, place), held -> {
                    preparing = null;
                    try
                    {
                        send.send(held);
                    }
                    catch (Exception e)
                    {
                        // As deliverTo, which ran the send before: said in the log, and this screen does not stay.
                        HelperGeneric.logI(TAG, "holdThen:EE:" + e.getMessage());
                        finishUnlessNewerShare();
                    }
                });
    }

    private void stopPreparing()
    {
        if (preparing != null)
        {
            preparing.cancel();
            preparing = null;
        }
    }

    /** KHANDAQ (SYS-01): a send left at its question (Cancel) closes the files held for it. */
    private static GroupLongSend.Sends closingIfLeft(final SharedSources.Prepared held, final GroupLongSend.Sends sends)
    {
        return new GroupLongSend.Sends()
        {
            private boolean went = false;

            @Override
            public void toGroup()
            {
                went = true;
                sends.toGroup();
            }

            @Override
            public void toPerson(final String publicKey, final long friendNumber)
            {
                went = true;
                sends.toPerson(publicKey, friendNumber);
            }

            @Override
            public void done()
            {
                if (!went)
                {
                    held.release();
                }
                sends.done();
            }
        };
    }

    /**
     * The chat chosen opens, with nothing sent: it says why (SharedSources.prepare). KHANDAQ (GRP-16): a group on the
     * place chosen for it, {@code place}; null for none.
     */
    private void openChosen(final String id, final int type, @Nullable final ForumTopicPlace place)
    {
        if (type == 2)
        {
            GroupMessageListActivity.show_messagelist_for_id(this, id, null, place);
        }
        else
        {
            MessageListActivity.show_messagelist_for_friend(this, id, null);
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60, docs/DESIGN-forward-multi.md section 8): files shared
     * into a topic closed to us since it was chosen take nothing, as a forward into it: the files held for them are
     * closed, and the place opens with "The topic is closed" under its field. As their preparation read it off the
     * main thread while they were opened (holdThen): the main thread holds nothing of a group whose topics changed
     * while its screen was closed. False for General, a group without topics and a topic open to us, where they go.
     */
    private boolean closedSince(final String id, @Nullable final ForumTopicPlace place,
                                final SharedSources.Prepared held)
    {
        if (!held.placeClosed)
        {
            return false;
        }
        held.release();
        AirComposerNotice.sayOnReturn(getString(R.string.forum_topic_closed), false);
        GroupMessageListActivity.show_messagelist_for_id(this, id, null, place);
        return true;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2 and 12.4): the topic that files shared into
     * {@code place} go into, as a forward's (AirForwardTargets.Chat.topic); null for General and for none.
     */
    @Nullable
    static String topicOf(@Nullable final ForumTopicPlace place)
    {
        return (place == null) ? null : place.topic;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): the read of whether the topic of {@code place} in the
     * group {@code id} is closed to us, for off the main thread as the files go (SharedSources.prepare), as the screen
     * of a topic reads it (ForumTopicScreens.readClosedToUs); null for General, a group without topics and a person.
     */
    @Nullable
    static BooleanSupplier closedRead(@Nullable final String id, @Nullable final ForumTopicPlace place)
    {
        final String topic = topicOf(place);
        if ((id == null) || !ForumTopicRules.isTopicId(topic))
        {
            return null;
        }
        return () -> ForumTopicScreens.readClosedToUs(id, topic);
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        told.save(outState);
    }

    @Override
    protected void onDestroy()
    {
        // KHANDAQ (SYS-01): closed while its files were being opened: nothing goes, and they are closed.
        stopPreparing();
        told.gone();
        super.onDestroy();
    }

    /** Not when a newer share opened its own list meanwhile (singleTask closed the preview for it). */
    private void finishUnlessNewerShare()
    {
        if (targetListsOpen == 0)
        {
            this.finish();
        }
    }
}

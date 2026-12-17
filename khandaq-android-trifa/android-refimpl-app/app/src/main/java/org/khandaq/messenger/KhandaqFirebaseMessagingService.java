package org.khandaq.messenger;

import android.content.Intent;
import android.util.Log;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import com.zoffcc.applications.trifa.HelperRelay;

import androidx.annotation.NonNull;

/** Receives FCM wake pushes and forwards token updates to TRIfA core. */
public class KhandaqFirebaseMessagingService extends FirebaseMessagingService {
    private static final String TAG = "KhandaqFCM";

    /**
     * KHANDAQ (SEC-05; DESIGN-spaces.md 9.2, 10): a notification message that comes while the main space is at Off
     * (kept by FCM while the phone was offline, or before the token's deletion went) goes no further: the SDK would
     * draw "Khandaq", "New message" by itself. Notification delegation is off at Off, so it comes here.
     */
    @Override
    public void handleIntent(@NonNull Intent intent) {
        if (com.zoffcc.applications.trifa.PushOff.dropsWake(this, intent)) {
            Log.i(TAG, "a notification message at Off dropped");
            return;
        }
        super.handleIntent(intent);
    }

    @Override
    public void onNewToken(@NonNull String token) {
        HelperRelay.apply_notification_token_auto(token);
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage message) {
        // KHANDAQ (re-audit 2026-08-22, K-01): a registration challenge, not a wake.
        //
        // This is the proof that makes per-contact capabilities safe to register: the relay pushes a
        // nonce to the FCM token and only the device that owns that token receives it. It is
        // data-only and must stay invisible — no broadcast, no service wake-up, nothing on screen.
        // A device that lit up "New message" because it registered a capability would have turned a
        // security fix into a support ticket.
        final java.util.Map<String, String> data = message.getData();
        if (com.zoffcc.applications.trifa.SpaceNotifications.secondSpaceRuns()) {
            // KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 10, F2): the running toxcore is the second space's.
            // KHANDAQ (SEC-05, R2 A6): a registration challenge goes to the second space's own request, if one waits
            // for it (its route id, its contacts' capabilities); one nobody waits for is dropped.
            if (data != null && data.containsKey("khandaq_reg_nonce")) {
                com.zoffcc.applications.trifa.KhandaqPushCapability.onRegistrationNonce(
                        data.get("khandaq_reg_cid"), data.get("khandaq_reg_nonce"));
                return;
            }
            // KHANDAQ (SEC-05, R2 A6; docs/WAKE.md 2.1 P9): a preview the second space's M opens shows by its own
            // level; any other wake is placed by the levels of both spaces.
            if (data != null && com.zoffcc.applications.trifa.PushPreviewReceiver.onWake(this, data)) {
                return;
            }
            com.zoffcc.applications.trifa.SpaceNotifications.wakeWithoutPreview(this,
                    message.getNotification() == null);
            return;
        }
        if (data != null && data.containsKey("khandaq_reg_nonce")) {
            Log.i(TAG, "push capability challenge received");
            com.zoffcc.applications.trifa.KhandaqPushCapability.onRegistrationNonce(
                    data.get("khandaq_reg_cid"), data.get("khandaq_reg_nonce"));
            return;
        }

        Log.i(TAG, "wake push received");
        // KHANDAQ (0.2.64): a wake that carries a preview shows it on the chat's notification and nudges Tox, and the
        // relay's silent repeat of one only nudges. Anything it cannot read goes on as every wake went before.
        if (data != null && com.zoffcc.applications.trifa.PushPreviewReceiver.onWake(this, data)) {
            return;
        }
        // KHANDAQ (0.2.56): a data-only wake reaches this in the background too; see WakePush for what it does.
        // A notification message reaches it only in the foreground and wakes Tox, as before.
        com.zoffcc.applications.trifa.WakePush.onWake(this, message.getNotification() == null);
    }
}

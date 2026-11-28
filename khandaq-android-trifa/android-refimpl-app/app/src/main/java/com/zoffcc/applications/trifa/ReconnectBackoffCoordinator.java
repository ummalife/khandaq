package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsLog.log;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_self_connection_status;
import static com.zoffcc.applications.trifa.TrifaToxService.on_network_reconnect_attempt;

/**
 * Exponential backoff with jitter for DHT rebootstrap (1s, 2s, 4s … max 30s).
 * Urgent network-change events fire immediately (debounce handled upstream).
 */
final class ReconnectBackoffCoordinator
{
    private static final String TAG = "trifa.ReconnectBackoff";
    private static final long BASE_DELAY_MS = 1000L;
    private static final long MAX_DELAY_MS = 30_000L;
    private static final int MAX_ATTEMPTS = 12;

    enum Reason
    {
        NETWORK_CHANGE,
        OFFLINE_PERIODIC,
        BACKGROUND_WAKE,
        MANUAL
    }

    private static ReconnectBackoffCoordinator instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random jitter = new Random();
    private final AtomicInteger attempt = new AtomicInteger(0);
    private Runnable pending;
    private long lastSuccessMs = 0L;

    static ReconnectBackoffCoordinator get()
    {
        if (instance == null)
        {
            instance = new ReconnectBackoffCoordinator();
        }
        return instance;
    }

    void onConnectionRestored()
    {
        handler.post(() -> {
            if (attempt.get() > 0)
            {
                log("reconnect_ok", "attempts_reset=" + attempt.get());
            }
            attempt.set(0);
            lastSuccessMs = SystemClock.elapsedRealtime();
            cancelPending();
            DeliveryRestoreCoordinator.onConnectionRestored();
        });
    }

    void scheduleReconnect(final Reason reason, final boolean urgent)
    {
        handler.post(() -> {
            // KHANDAQ (RU 2026-11): the offline timer asks again every 15 s or so, and an attempt already waiting keeps
            // its time. Putting it off each time starved every attempt due later than 15 s, so retries stopped about
            // a minute after the network was lost.
            if (!urgent && pending != null)
            {
                log("reconnect_kept", "reason=" + reason + " attempt=" + attempt.get());
                return;
            }
            scheduleReconnectOnHandler(reason, urgent);
        });
    }

    private void scheduleReconnectOnHandler(final Reason reason, final boolean urgent)
    {
        cancelPending();

        if (urgent)
        {
            attempt.set(0);
        }

        final int currentAttempt = attempt.get();
        final long delayMs = urgent ? 0L : computeDelayMs(currentAttempt);

        log("reconnect_scheduled",
                "reason=" + reason + " urgent=" + urgent + " attempt=" + currentAttempt + " delayMs=" + delayMs);

        pending = () -> executeReconnect(reason, currentAttempt);
        if (delayMs <= 0L)
        {
            handler.post(pending);
        }
        else
        {
            handler.postDelayed(pending, delayMs);
        }
    }

    private void executeReconnect(final Reason reason, final int currentAttempt)
    {
        pending = null;

        log("reconnect_attempt", "reason=" + reason + " attempt=" + currentAttempt);
        try
        {
            on_network_reconnect_attempt(reason, currentAttempt);
        }
        catch (Exception e)
        {
            log("reconnect_error", e.getMessage());
        }

        schedulePostReconnectCheck(reason);
    }

    private void schedulePostReconnectCheck(final Reason reason)
    {
        handler.postDelayed(() -> {
            if (TRIFAGlobals.global_self_connection_status == ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value)
            {
                log("reconnect_still_offline", "reason=" + reason);
                scheduleRetryIfStillOffline(reason);
            }
        }, 4_000L);
    }

    void scheduleRetryIfStillOffline(final Reason reason)
    {
        handler.post(() -> {
            final int next = attempt.incrementAndGet();
            if (next >= MAX_ATTEMPTS)
            {
                log("reconnect_give_up", "max_attempts=" + MAX_ATTEMPTS);
                return;
            }
            final long delayMs = computeDelayMs(next);
            log("reconnect_retry_scheduled", "nextAttempt=" + next + " delayMs=" + delayMs);
            scheduleReconnectOnHandler(reason, false);
        });
    }

    private void cancelPending()
    {
        if (pending != null)
        {
            handler.removeCallbacks(pending);
            pending = null;
        }
    }

    static long computeDelayMs(final int attemptIndex)
    {
        final long exp = BASE_DELAY_MS * (1L << Math.min(attemptIndex, 5));
        final long capped = Math.min(exp, MAX_DELAY_MS);
        // KHANDAQ (RU 2026-11, docs/NETWORK.md rule 4): ±30 % jitter on the timing of every pass.
        return BootstrapPlanner.jitter(capped, ThreadLocalRandom.current().nextDouble());
    }

    int getAttempt()
    {
        return attempt.get();
    }

    long getLastSuccessMs()
    {
        return lastSuccessMs;
    }
}

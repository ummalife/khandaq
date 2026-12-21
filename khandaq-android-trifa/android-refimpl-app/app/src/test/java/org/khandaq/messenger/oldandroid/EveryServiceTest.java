package org.khandaq.messenger.oldandroid;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageManager;

import org.junit.Test;
import org.robolectric.Robolectric;

import java.util.Map;
import java.util.TreeMap;

/** KHANDAQ (21.12.2026): the services, the receivers and the content providers of the manifest, made and called. */
public class EveryServiceTest extends OnOldAndroid
{
    private interface Step
    {
        void run() throws Exception;
    }

    private static void tries(final Map<String, Throwable> failed, final String name, final Step step)
    {
        try
        {
            step.run();
            idle(0);
        }
        catch (Throwable t)
        {
            failed.put(name, t);
        }
    }

    @Test
    public void every_service_receiver_and_provider_starts() throws Exception
    {
        start("ru", "ru-RU,en-US");
        final Map<String, Throwable> failed = new TreeMap<>();
        for (final ComponentInfo info : ours(PackageManager.GET_SERVICES))
        {
            tries(failed, info.name, () -> {
                final Class<? extends Service> type = Class.forName(info.name).asSubclass(Service.class);
                final Intent intent = new Intent(app(), type);
                Robolectric.buildService(type, intent).create().get().onStartCommand(intent, 0, 1);
            });
        }
        for (final ComponentInfo info : ours(PackageManager.GET_RECEIVERS))
        {
            for (final Intent intent : new Intent[]{new Intent(), new Intent(Intent.ACTION_BOOT_COMPLETED),
                                                    new Intent(Intent.ACTION_MY_PACKAGE_REPLACED)})
            {
                tries(failed, info.name + " " + intent.getAction(), () -> Class.forName(info.name)
                        .asSubclass(BroadcastReceiver.class).getDeclaredConstructor().newInstance()
                        .onReceive(app(), intent));
            }
        }
        for (final ComponentInfo info : ours(PackageManager.GET_PROVIDERS))
        {
            tries(failed, info.name, () -> Robolectric.buildContentProvider(
                    Class.forName(info.name).asSubclass(ContentProvider.class)).create());
        }
        none(failed);
    }
}

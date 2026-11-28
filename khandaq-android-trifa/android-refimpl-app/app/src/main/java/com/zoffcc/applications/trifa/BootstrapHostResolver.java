package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * KHANDAQ (RU 2026-11, docs/NETWORK.md rule 8): a bootstrap node given by name (the user's own node, or a row of a
 * node list fetched by hand) is looked up here, on a thread of its own. toxcore would resolve a name with a blocking
 * getaddrinfo in whichever thread hands it over, the tox thread included. A pass takes the addresses known so far and
 * asks for the rest, which a later pass uses; it never waits.
 */
final class BootstrapHostResolver
{
    /** How long found addresses are used before the name is looked up again. */
    static final long FRESH_MS = 30L * 60L * 1000L;
    /** How long after a lookup that found nothing the name is looked up again. */
    static final long RETRY_MS = 60L * 1000L;

    interface Lookup
    {
        /** The addresses of a name, as IP literals; blocks. */
        List<String> resolve(String host) throws Exception;
    }

    private static final class Entry
    {
        List<String> addresses = Collections.emptyList();
        long askedAtMs;
        boolean asked;
        boolean pending;
    }

    private final Executor executor;
    private final Map<String, Entry> entries = new HashMap<>();

    BootstrapHostResolver(final Executor executor)
    {
        this.executor = executor;
    }

    /**
     * The IP literals of {@code host}: itself when it is one, otherwise what the last lookup found, empty until one
     * did. A name not yet looked up, or due again, goes to the executor. Never blocks.
     *
     * @param lookup how to look names up now; null when names must not be looked up at all (the user's own proxy
     *               would see them leave by DNS), and only addresses found earlier are used
     */
    synchronized List<String> addresses(final String host, final Lookup lookup, final long nowMs)
    {
        if (host == null || host.trim().isEmpty())
        {
            return Collections.emptyList();
        }
        if (BootstrapPlanner.isIpLiteral(host))
        {
            return Collections.singletonList(BootstrapPlanner.canonicalIp(host));
        }
        final String name = host.trim().toLowerCase(Locale.ROOT);
        if (!BootstrapHostValidator.isValidHost(name))
        {
            return Collections.emptyList();
        }
        Entry e = entries.get(name);
        if (e == null)
        {
            e = new Entry();
            entries.put(name, e);
        }
        final long wait = e.addresses.isEmpty() ? RETRY_MS : FRESH_MS;
        if (lookup != null && !e.pending && (!e.asked || nowMs - e.askedAtMs >= wait))
        {
            e.asked = true;
            e.askedAtMs = nowMs;
            e.pending = true;
            final Entry entry = e;
            try
            {
                executor.execute(() -> finish(entry, lookup, name));
            }
            catch (RuntimeException rejected)
            {
                entry.pending = false;
            }
        }
        return e.addresses;
    }

    private void finish(final Entry entry, final Lookup lookup, final String name)
    {
        final List<String> found = new ArrayList<>();
        try
        {
            final List<String> answer = lookup.resolve(name);
            for (final String ip : answer == null ? Collections.<String>emptyList() : answer)
            {
                final String literal = BootstrapPlanner.canonicalIp(ip);
                if (BootstrapPlanner.isIpLiteral(literal) && !found.contains(literal))
                {
                    found.add(literal);
                }
            }
        }
        catch (Throwable ignored)
        {
            // Nothing found: the addresses known before stay, and RETRY_MS or FRESH_MS asks again. Errors as well: one
            // let through would leave the name pending for good, never asked again, and end the lookup thread.
        }
        synchronized (this)
        {
            if (!found.isEmpty())
            {
                entry.addresses = Collections.unmodifiableList(found);
            }
            entry.pending = false;
        }
    }
}

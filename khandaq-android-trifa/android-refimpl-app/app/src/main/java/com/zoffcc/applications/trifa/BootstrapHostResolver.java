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
 * asks for the rest, which a later pass uses; it never waits. A lookup that found nothing is not kept: the next pass
 * asks again. Another network forgets every result ({@link #forget}).
 */
final class BootstrapHostResolver
{
    /** How long found addresses are used before the name is looked up again. */
    static final long FRESH_MS = 30L * 60L * 1000L;

    interface Lookup
    {
        /** The addresses of a name, as IP literals; blocks. */
        List<String> resolve(String host) throws Exception;
    }

    private static final class Entry
    {
        /** What the last lookup that found any found; empty until one did. */
        List<String> addresses = Collections.emptyList();
        long askedAtMs;
        /** The last lookup found nothing: the next pass asks again, and uses what one found before meanwhile. */
        boolean failed;
        /** A lookup is out: no other is asked for the name until it finishes, across a forget() too. */
        boolean pending;
    }

    private final Executor executor;
    private final Map<String, Entry> entries = new HashMap<>();
    /** Rises with every forget(): what a lookup asked before it finds is dropped. */
    private long generation;

    BootstrapHostResolver(final Executor executor)
    {
        this.executor = executor;
    }

    /**
     * The IP literals of {@code host}: itself when it is one, otherwise what the last lookup that found any found,
     * empty until one did. A name with nothing found, one whose last lookup found nothing, and one due again go to the
     * executor. Never blocks.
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
        if (lookup != null && !e.pending && (e.addresses.isEmpty() || e.failed || nowMs - e.askedAtMs >= FRESH_MS))
        {
            e.askedAtMs = nowMs;
            e.pending = true;
            final Entry entry = e;
            final long asked = generation;
            try
            {
                executor.execute(() -> finish(entry, lookup, name, asked));
            }
            catch (RuntimeException rejected)
            {
                entry.pending = false;
            }
        }
        return e.addresses;
    }

    /**
     * KHANDAQ (task 45, docs/NETWORK.md rules 57 and 58): where the lookup of {@code host} stands, for the state of a
     * node of the person's own; asks nothing. An IP literal is found. A name whose last lookup found nothing is not
     * found, a new lookup of it out or not; one with addresses found is found; one never looked up, or forgotten with
     * another network, is being looked up.
     */
    synchronized OwnBootstrapNodes.Lookup lookupOf(final String host)
    {
        if (host != null && BootstrapPlanner.isIpLiteral(host))
        {
            return OwnBootstrapNodes.Lookup.FOUND;
        }
        final Entry e = host == null ? null : entries.get(host.trim().toLowerCase(Locale.ROOT));
        if (e == null)
        {
            return OwnBootstrapNodes.Lookup.PENDING;
        }
        if (e.failed)
        {
            return OwnBootstrapNodes.Lookup.NOT_FOUND;
        }
        return e.addresses.isEmpty() ? OwnBootstrapNodes.Lookup.PENDING : OwnBootstrapNodes.Lookup.FOUND;
    }

    /** KHANDAQ (task 45, rule 59): what was found for {@code host} so far, asking nothing; empty for none. */
    synchronized List<String> known(final String host)
    {
        if (host == null)
        {
            return Collections.emptyList();
        }
        final Entry e = entries.get(host.trim().toLowerCase(Locale.ROOT));
        return e == null ? Collections.<String>emptyList() : e.addresses;
    }

    private void finish(final Entry entry, final Lookup lookup, final String name, final long asked)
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
            // Nothing found: the addresses known before stay, and the next pass asks again. Errors as well: one let
            // through would leave the name pending for good, never asked again, and end the lookup thread.
        }
        synchronized (this)
        {
            entry.pending = false;
            if (asked != generation)
            {
                // Asked on a network forgotten since: the next pass asks again.
                return;
            }
            if (!found.isEmpty())
            {
                entry.addresses = Collections.unmodifiableList(found);
            }
            entry.failed = found.isEmpty();
        }
    }

    /**
     * Rule 8: another network forgets every result, and the next pass looks each name up again: what the old
     * network's resolver answered need not hold on this one. A lookup still out stays the only one for its name, and
     * what it finds is dropped: a network that flaps every few seconds would otherwise queue one more lookup per name
     * per flap on the single lookup thread.
     */
    synchronized void forget()
    {
        generation++;
        for (final Entry e : entries.values())
        {
            e.addresses = Collections.emptyList();
            e.failed = false;
        }
    }
}

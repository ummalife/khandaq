package com.zoffcc.applications.trifa;

/** KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): the check of a return of battery saving. Not yet. */
final class ReturnCheck
{
    static final ReturnCheck SHARED = new ReturnCheck();

    void returned(final boolean selfOnline, final long nowMs)
    {
    }

    void socketsRead()
    {
    }

    void friendLinkUp()
    {
    }

    void ownNodeSaid(final int status)
    {
    }

    boolean selfChecking(final long nowMs)
    {
        return false;
    }

    AirModel.NetworkState ownNode(final AirModel.NetworkState actual, final long nowMs)
    {
        return actual;
    }

    boolean takeEnd(final long nowMs)
    {
        return false;
    }
}

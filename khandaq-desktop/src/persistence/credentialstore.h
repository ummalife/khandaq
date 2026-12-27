/*
    Copyright © 2026 Khandaq contributors

    This file is part of Khandaq, a Qt-based graphical interface for Tox.
*/

#pragma once

#include <QString>

#include <functional>

class CredentialStore
{
public:
    static bool isSupported();
    static bool save(const QString& profile, const QString& password);
    static bool load(const QString& profile, QString& password);
    static bool remove(const QString& profile);

    /**
     * KHANDAQ (27.12.2026): what the store asks of the system, for a test to stand in for it. Only
     * the tests set one; no file of the app calls setSystemForTests (test_credentialstore reads
     * the sources of the app for a call).
     */
    struct System
    {
        std::function<bool(const QString& profile, const QString& password)> save;
        std::function<bool(const QString& profile, QString& password)> load;
        std::function<bool(const QString& profile)> remove;
    };
    /** A test's own system in place of the computer's; nullptr gives the computer's back. */
    static void setSystemForTests(const System* standIn);
};

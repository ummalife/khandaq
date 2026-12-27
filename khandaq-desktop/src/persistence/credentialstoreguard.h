/*
    Copyright © 2026 Khandaq contributors

    This file is part of Khandaq, a Qt-based graphical interface for Tox.
*/

#pragma once

/**
 * KHANDAQ (27.12.2026): the tests never reach the password store of the computer they run on (the
 * keychain of macOS, the credentials of Windows). Every test of ctest is built with
 * test/common/systemstoreguard.cpp, which turns the guard on before main; under it CredentialStore
 * asks no system and keeps nothing. No file of the app turns it on (test_credentialstore reads the
 * sources of the app for a call).
 */
namespace CredentialStoreGuard {
void refuseSystem(bool refused);
bool refusesSystem();
} // namespace CredentialStoreGuard

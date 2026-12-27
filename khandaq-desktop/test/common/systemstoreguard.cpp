/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/persistence/credentialstoreguard.h"

/**
 * KHANDAQ (27.12.2026): every test of ctest is built with this file (auto_test in
 * cmake/Testing.cmake), and it turns the guard on before main: no test reaches the password store
 * of the computer it runs on. The app is never built with it.
 */
namespace {
struct GuardOn
{
    GuardOn()
    {
        CredentialStoreGuard::refuseSystem(true);
    }
};

const GuardOn guardOn;
} // namespace

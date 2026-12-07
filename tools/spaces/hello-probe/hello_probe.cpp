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

/*
 * KHANDAQ (task 18, D5; docs/DESIGN-spaces.md 5.1, 9.1, O3): does the MinGW build of the desktop reach Windows Hello?
 *
 * The plan for the lock: a key of the person in NCrypt's Microsoft Passport Key Storage Provider (Windows Hello), RSA,
 * that decrypts only after Hello asks the person; a random 32-byte secret is encrypted with its public key, which
 * needs no Hello, and kept; Hello decrypts it to open the main space. Khandaq never sees biometric data: the system
 * answers by releasing the secret, or not.
 *
 * This probe walks that path once, step by step, and writes what each step gave to hello_probe_report.txt beside it
 * and to the console:
 *   1. the provider opens;
 *   2. a key of its own is made, under a name of each form, until one is taken, with the console window as Hello's
 *      owner;
 *   3. whether the key lives in hardware (a TPM) or in software;
 *   4. 32 random bytes encrypted with the public key (no Hello);
 *   5. decrypted with the key: Windows Hello asks the person; the bytes come back the same;
 *   6. the key deleted, unless --keep.
 * It touches no other key of the provider, sends nothing anywhere and keeps nothing but the report.
 *
 * Built on the Windows builder image, the MinGW cross compiler the desktop uses:
 *   x86_64-w64-mingw32-g++ -std=c++11 -O2 -static -municode -Wall -Wextra hello_probe.cpp \
 *       -o hello_probe.exe -lbcrypt -lncrypt -ladvapi32
 * (bcrypt first: MinGW's ncrypt import library names BCryptGenRandom too, which bcrypt.dll exports.)
 * Run on a Windows 10 or 11 PC where Windows Hello is set up (a PIN, a face or a fingerprint), from a console:
 *   hello_probe.exe
 * It ends with 0 when Windows Hello released the secret, 1 when the provider did not open, 2 when no key could be
 * made, 3 when the secret did not come back.
 */

#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0A00
#endif

#include <windows.h>

#include <bcrypt.h>
#include <ncrypt.h>
#include <sddl.h>

#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <cwchar>
#include <string>
#include <vector>

// Not in the MinGW headers of the builder image.
#ifndef MS_NGC_KEY_STORAGE_PROVIDER
#define MS_NGC_KEY_STORAGE_PROVIDER L"Microsoft Passport Key Storage Provider"
#endif
#ifndef NCRYPT_USE_CONTEXT_PROPERTY
#define NCRYPT_USE_CONTEXT_PROPERTY L"Use Context"
#endif
#ifndef NCRYPT_WINDOW_HANDLE_PROPERTY
#define NCRYPT_WINDOW_HANDLE_PROPERTY L"HWND Handle"
#endif
#ifndef NCRYPT_IMPL_HARDWARE_FLAG
#define NCRYPT_IMPL_HARDWARE_FLAG 0x00000001
#endif
#ifndef NCRYPT_IMPL_SOFTWARE_FLAG
#define NCRYPT_IMPL_SOFTWARE_FLAG 0x00000002
#endif
#ifndef NCRYPT_PAD_OAEP_FLAG
#define NCRYPT_PAD_OAEP_FLAG 0x00000004
#endif

namespace {
FILE* report = nullptr;

void say(const char* format, ...)
{
    char line[1024];
    va_list args;
    va_start(args, format);
    std::vsnprintf(line, sizeof(line), format, args);
    va_end(args);
    std::fputs(line, stdout);
    std::fputc('\n', stdout);
    if (report) {
        std::fputs(line, report);
        std::fputc('\n', report);
        std::fflush(report);
    }
}

/** A status of NCrypt or BCrypt, said with its number. */
void step(const char* what, long status)
{
    say("%-46s %s (0x%08lX)", what, status == 0 ? "ok" : "FAILED", static_cast<unsigned long>(status));
}

/** The string SID of the user who runs the probe; empty when Windows does not say. */
std::wstring userSid()
{
    HANDLE token = nullptr;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &token)) {
        return std::wstring();
    }
    DWORD size = 0;
    GetTokenInformation(token, TokenUser, nullptr, 0, &size);
    std::vector<unsigned char> buffer(size);
    std::wstring sid;
    if (size != 0 && GetTokenInformation(token, TokenUser, buffer.data(), size, &size)) {
        const TOKEN_USER* const user = reinterpret_cast<const TOKEN_USER*>(buffer.data());
        LPWSTR text = nullptr;
        if (ConvertSidToStringSidW(user->User.Sid, &text)) {
            sid = text;
            LocalFree(text);
        }
    }
    CloseHandle(token);
    return sid;
}

/** A new key under name with Hello's owner and words set, finalized; null when the provider refuses. */
NCRYPT_KEY_HANDLE makeKey(NCRYPT_PROV_HANDLE provider, const std::wstring& name, const char* label)
{
    NCRYPT_KEY_HANDLE key = 0;
    SECURITY_STATUS status =
        NCryptCreatePersistedKey(provider, &key, BCRYPT_RSA_ALGORITHM, name.c_str(), 0, NCRYPT_OVERWRITE_KEY_FLAG);
    say("2. making a key named %s", label);
    step("   NCryptCreatePersistedKey", status);
    if (status != ERROR_SUCCESS) {
        return 0;
    }
    DWORD length = 2048;
    step("   length 2048", NCryptSetProperty(key, NCRYPT_LENGTH_PROPERTY, reinterpret_cast<PBYTE>(&length),
                                             sizeof(length), 0));
    DWORD usage = NCRYPT_ALLOW_DECRYPT_FLAG | NCRYPT_ALLOW_SIGNING_FLAG;
    step("   decrypt and sign", NCryptSetProperty(key, NCRYPT_KEY_USAGE_PROPERTY, reinterpret_cast<PBYTE>(&usage),
                                                   sizeof(usage), 0));
    HWND owner = GetConsoleWindow();
    step("   Hello's window", NCryptSetProperty(key, NCRYPT_WINDOW_HANDLE_PROPERTY, reinterpret_cast<PBYTE>(&owner),
                                                 sizeof(owner), 0));
    const wchar_t context[] = L"Khandaq: a probe of Windows Hello for the lock";
    step("   Hello's words", NCryptSetProperty(key, NCRYPT_USE_CONTEXT_PROPERTY,
                                                reinterpret_cast<PBYTE>(const_cast<wchar_t*>(context)),
                                                sizeof(context), 0));
    status = NCryptFinalizeKey(key, 0);
    step("   NCryptFinalizeKey (Windows Hello may ask)", status);
    if (status != ERROR_SUCCESS) {
        NCryptDeleteKey(key, 0);
        return 0;
    }
    return key;
}
} // namespace

int wmain(int argc, wchar_t** argv)
{
    bool keep = false;
    for (int i = 1; i < argc; ++i) {
        if (std::wcscmp(argv[i], L"--keep") == 0) {
            keep = true;
        }
    }
    report = std::fopen("hello_probe_report.txt", "w");
    say("Khandaq hello_probe, task 18 D5");

    NCRYPT_PROV_HANDLE provider = 0;
    SECURITY_STATUS status = NCryptOpenStorageProvider(&provider, MS_NGC_KEY_STORAGE_PROVIDER, 0);
    step("1. Microsoft Passport Key Storage Provider", status);
    if (status != ERROR_SUCCESS) {
        say("Result: the provider of Windows Hello did not open: no Windows Hello for this build here.");
        if (report) {
            std::fclose(report);
        }
        return 1;
    }

    // The two forms a name of the provider may take: the one KeyCredentialManager uses, <SID>//<what>/<realm>/<name>,
    // and a plain one.
    const std::wstring sid = userSid();
    say("   the user's SID was %s", sid.empty() ? "not read" : "read");
    NCRYPT_KEY_HANDLE key = 0;
    if (!sid.empty()) {
        key = makeKey(provider, sid + L"//khandaq.org/lock/hello-probe", "<SID>//khandaq.org/lock/hello-probe");
    }
    if (!key) {
        key = makeKey(provider, L"khandaq-lock-hello-probe", "khandaq-lock-hello-probe");
    }
    if (!key) {
        say("Result: no key of Windows Hello could be made: no Windows Hello for this build here.");
        NCryptFreeObject(provider);
        if (report) {
            std::fclose(report);
        }
        return 2;
    }

    // The key's own answer first, the provider's when the key gives none.
    DWORD implementation = 0;
    DWORD read = 0;
    status = NCryptGetProperty(key, NCRYPT_IMPL_TYPE_PROPERTY, reinterpret_cast<PBYTE>(&implementation),
                               sizeof(implementation), &read, 0);
    step("3. where the key lives", status);
    if (status != ERROR_SUCCESS) {
        status = NCryptGetProperty(provider, NCRYPT_IMPL_TYPE_PROPERTY, reinterpret_cast<PBYTE>(&implementation),
                                   sizeof(implementation), &read, 0);
        step("3. where the provider keeps keys", status);
    }
    if (status == ERROR_SUCCESS) {
        say("   hardware (TPM): %s, software: %s", (implementation & NCRYPT_IMPL_HARDWARE_FLAG) ? "yes" : "no",
            (implementation & NCRYPT_IMPL_SOFTWARE_FLAG) ? "yes" : "no");
    }

    // 4. The secret, encrypted with the public key alone.
    unsigned char secret[32];
    step("4. 32 random bytes", BCryptGenRandom(nullptr, secret, sizeof(secret), BCRYPT_USE_SYSTEM_PREFERRED_RNG));
    BCRYPT_OAEP_PADDING_INFO padding = {BCRYPT_SHA256_ALGORITHM, nullptr, 0};
    DWORD sealedSize = 0;
    status = NCryptEncrypt(key, secret, sizeof(secret), &padding, nullptr, 0, &sealedSize, NCRYPT_PAD_OAEP_FLAG);
    std::vector<unsigned char> sealed(sealedSize);
    if (status == ERROR_SUCCESS) {
        status = NCryptEncrypt(key, secret, sizeof(secret), &padding, sealed.data(), sealedSize, &sealedSize,
                               NCRYPT_PAD_OAEP_FLAG);
    }
    step("4. encrypted with the public key (no Hello)", status);

    // 5. Decrypted with the key: Windows Hello asks.
    bool same = false;
    if (status == ERROR_SUCCESS) {
        say("5. Windows Hello should ask now");
        std::vector<unsigned char> opened(sizeof(secret) + 64);
        DWORD openedSize = 0;
        status = NCryptDecrypt(key, sealed.data(), sealedSize, &padding, opened.data(),
                               static_cast<DWORD>(opened.size()), &openedSize, NCRYPT_PAD_OAEP_FLAG);
        step("5. decrypted by the key (Windows Hello)", status);
        same = status == ERROR_SUCCESS && openedSize == sizeof(secret)
               && std::memcmp(opened.data(), secret, sizeof(secret)) == 0;
        SecureZeroMemory(opened.data(), opened.size());
        say("   the same 32 bytes came back: %s", same ? "yes" : "no");
    }
    SecureZeroMemory(secret, sizeof(secret));

    if (keep) {
        say("6. the key is kept (--keep)");
        NCryptFreeObject(key);
    } else {
        step("6. the key deleted", NCryptDeleteKey(key, 0));
    }
    NCryptFreeObject(provider);
    say(same ? "Result: Windows Hello released the secret: the build reaches it."
             : "Result: the key was made, and Windows Hello did not release the secret.");
    if (report) {
        std::fclose(report);
    }
    return same ? 0 : 3;
}

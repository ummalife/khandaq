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

#pragma once

#include <QByteArray>
#include <QString>

#include <array>
#include <cstddef>
#include <cstdint>

/**
 * KHANDAQ (task 18, D1): the lock vault of docs/DESIGN-spaces.md section 5, ported from
 * tools/spaces/spaces_reference.py and held to tools/spaces/spaces_vectors.json. The vault is one
 * file of a fixed size with two unlock slots and two recovery slots; a PIN or a password opens at
 * most one of them, and every attempt does the same work. Nothing here draws or stores a screen:
 * the lock screen, the wrong tries and the triggers come in steps of their own.
 *
 * Secrets in memory (the typed input once normalized, X, Y and the slot keys) are wiped with
 * sodium_memzero as soon as an attempt no longer needs them. C++11, as the rest of the desktop: a
 * function that may give nothing returns false and leaves its out-parameter as it was.
 */
namespace LockVault {

constexpr int headerSize = 40;
constexpr int slotSize = 104;
constexpr int slotPlainSize = 64;
constexpr int vaultSize = headerSize + 4 * slotSize;
constexpr int saltSize = 16;
constexpr int spaceIdSize = 16;
constexpr int keySize = 32;
constexpr int nonceSize = 24;
constexpr int recoveryKeySize = 16;
constexpr int recoveryTextChars = 28;

/** The Argon2id cost a new vault takes, and the floor a slow device may go down to (5.2). */
constexpr std::uint32_t defaultPasses = 3;
constexpr std::uint32_t defaultMemoryKib = 64 * 1024;
constexpr std::uint32_t floorPasses = 2;
constexpr std::uint32_t floorMemoryKib = 19 * 1024;

/** What the vault's binding byte says (5.3, 5.4). The desktop makes None or Windows. */
enum class Binding : std::uint8_t
{
    None = 0,
    Android = 1,
    Apple = 2,
    Windows = 3,
};

/** One format per device: a PIN of 4 or 6 digits, or a password (format 0). */
enum class Format : std::uint8_t
{
    Password = 0,
    Four = 4,
    Six = 6,
};

/** The two kinds of slots. */
enum class SlotKind
{
    Unlock,
    Recovery,
};

using Key = std::array<unsigned char, keySize>;

/** A key that wipes itself when it goes. */
class SecretKey
{
public:
    SecretKey();
    ~SecretKey();
    SecretKey(const SecretKey&) = delete;
    SecretKey& operator=(const SecretKey&) = delete;
    SecretKey(SecretKey&& other) noexcept;
    SecretKey& operator=(SecretKey&& other) noexcept;

    unsigned char* data();
    const unsigned char* data() const;
    QByteArray toByteArray() const;
    static SecretKey fromBytes(const QByteArray& bytes);

private:
    Key bytes;
};

// ---- input (5.2) ----

/** The ASCII digit a key stands for in a PIN (ASCII, Arabic-Indic, Extended Arabic-Indic or fullwidth), or 0. */
char digitOf(char16_t code);

/** A PIN as the vault reads it: exactly length ASCII digits (Arabic-Indic, Extended Arabic-Indic
 * and fullwidth digits read as theirs); false for anything else. length is 4 or 6. */
bool normalizePin(const QString& typed, int length, QByteArray& pin);

/** A password as the KDF reads it: NFC, then UTF-8, nothing trimmed. */
QByteArray normalizePassword(const QString& typed);

/** What the KDF reads for what was typed, in the vault's format; false for a PIN that is not one. */
bool normalizeInput(const QString& typed, Format format, QByteArray& input);

/** Why a PIN is refused when it is set (7.2); every reason shows the same words to the person. */
enum class WeakReason
{
    None,
    Repeated,
    Run,
    Alternating,
    RepeatedHalf,
    Common,
};

/** pin: a normalized PIN of 4 or 6 ASCII digits. */
WeakReason weakReason(const QByteArray& pin);

// ---- primitives ----

/** False when libsodium cannot start; nothing in the vault works then. */
bool ready();

/** X = Argon2id v1.3 (password, salt, t, m KiB, p = 1, 32 bytes); false when libsodium refuses. */
bool argon2id(const QByteArray& password, const QByteArray& salt, std::uint32_t passes, std::uint32_t memoryKib,
              SecretKey& x);

/** RFC 5869 with SHA-256: length bytes (at most 255 blocks) from ikm, salt and info; an empty salt is
 * 32 zero bytes. Empty for a length out of range. */
QByteArray hkdfSha256(const QByteArray& ikm, const QByteArray& salt, const QByteArray& info, int length);

/** The lock's HKDF (5.5): an empty salt and 32 bytes out. */
SecretKey hkdfSha256(const unsigned char* ikm, std::size_t ikmSize, const QByteArray& info);

/** HMAC-SHA-256 of message under key: the Windows binding (5.3), Y = HMAC(pepper, X). */
SecretKey hmacSha256(const QByteArray& key, const unsigned char* message, std::size_t messageSize);

/** XChaCha20-Poly1305 (IETF): ciphertext and its 16-byte tag. */
QByteArray seal(const unsigned char* key, const QByteArray& nonce, const QByteArray& plain,
                const QByteArray& associated);

/** The plain text; false when the tag does not hold. */
bool open(const unsigned char* key, const QByteArray& nonce, const QByteArray& sealed, const QByteArray& associated,
          QByteArray& plain);

/** Random bytes from libsodium. */
QByteArray randomBytes(int size);

// ---- the binding of this computer (5.1, 5.3) ----

/** The binding a vault made on this computer takes: Windows (DPAPI) on Windows, None elsewhere. */
Binding localBinding();

/**
 * The 32-byte pepper of the Windows binding, kept in the file at path protected by DPAPI for this
 * user, read. False when there is no file, when DPAPI does not give it back (another computer or
 * account, a password reset by an administrator), and on other systems. KHANDAQ (DESIGN-spaces.md
 * 5.5): never made here: a pepper made beside a vault there is would only turn its PIN wrong.
 */
bool windowsPepper(const QString& path, QByteArray& pepper);

/**
 * A new pepper of the Windows binding, protected by DPAPI and written at path in place of any
 * there; false on other systems, or when DPAPI or the file fails. Only for a vault made anew
 * (LockSetup::make), which no PIN of an older one opens.
 */
bool newWindowsPepper(const QString& path, QByteArray& pepper);

// ---- the vault (5.4, 5.5) ----

struct Header
{
    std::uint32_t passes = defaultPasses;
    std::uint32_t memoryKib = defaultMemoryKib;
    QByteArray salt;
    Binding binding = Binding::None;
    Format format = Format::Six;
};

/** The 40 bytes of a header. */
QByteArray headerBytes(const Header& header);

/** The header of a vault this version reads; false for any other file. */
bool readHeader(const QByteArray& vault, Header& header);

/** What a slot holds: the space, its kind (1 main, 2 second), its level and its SK. */
struct SlotContents
{
    std::uint8_t kind = 1;
    std::uint8_t level = 1;
    QByteArray spaceId;
    SecretKey sk;
};

/** A slot that opened: its index (0 main, 1 second) and what it holds. */
struct Opened
{
    int slot = 0;
    SlotContents contents;
};

/** The key of an unlock slot from Y (5.5). */
SecretKey unlockKey(const SecretKey& y, int index);

/** The key of a recovery slot from a recovery key (5.5). */
SecretKey recoverySlotKey(const QByteArray& recoveryKey, int index);

/** A sealed slot of 104 bytes: the nonce, then the slot's contents under key. */
QByteArray sealSlot(const QByteArray& header, SlotKind kind, int index, const SecretKey& key, const QByteArray& nonce,
                    const SlotContents& contents);

/** The slot as it opens under key; false when it does not. A slot opens only with the kind of its
 * index. */
bool openSlot(const QByteArray& vault, SlotKind kind, int index, const SecretKey& key, SlotContents& contents);

/** Y from X by the vault's binding: X itself for None, HMAC(pepper, X) for Windows; false for a
 * binding this computer does not have. */
bool bind(const SecretKey& x, Binding binding, const QByteArray& pepper, SecretKey& y);

/** Both unlock slots tried with Y, in their order, whatever the first gives (5.5). */
bool unlockWithY(const QByteArray& vault, const SecretKey& y, Opened& opened);

/**
 * An attempt with what was typed: normalized by the vault's format, Argon2id, the binding (pepper
 * for Windows), then both unlock slots. False for a wrong input and for a vault this version does
 * not read; the work up to the answer is the same for every input of the format.
 */
bool unlock(const QByteArray& vault, const QString& typed, Opened& opened, const QByteArray& pepper = QByteArray());

/** Both recovery slots tried with a recovery key, without Argon2id and without binding. */
bool unlockWithRecovery(const QByteArray& vault, const QByteArray& recoveryKey, Opened& opened);

/** Why a PIN may not be set for a slot: weak, or it opens the other slot. */
enum class SetRefusal
{
    None,
    Weak,
    OpensOther,
};

/** Whether typed may become the PIN or password of slotIndex in this vault. */
SetRefusal setRefusal(const QByteArray& vault, const QString& typed, int slotIndex,
                      const QByteArray& pepper = QByteArray());

/**
 * A whole vault from its header and four slots of 104 bytes each, in the order unlock 0, unlock 1,
 * recovery 0, recovery 1. A slot that holds nothing is 104 random bytes, drawn anew whenever
 * another slot is written (randomBytes(slotSize)).
 */
QByteArray buildVault(const QByteArray& header, const QByteArray& unlock0, const QByteArray& unlock1,
                      const QByteArray& recovery0, const QByteArray& recovery1);

// ---- key.bin (5.4) ----

/** KHQSKEY1, the nonce, then the profile secret under SK with the space id in the associated data. */
QByteArray sealProfileSecret(const SecretKey& sk, const QByteArray& spaceId, const QByteArray& nonce,
                             const QByteArray& secret);

/** The profile secret; false for a file that is not one or a wrong SK. */
bool openProfileSecret(const SecretKey& sk, const QByteArray& spaceId, const QByteArray& file, QByteArray& secret);

// ---- the recovery key as text (11) ----

/** 16 bytes and a check byte as seven groups of four Crockford base32 characters joined by "-". */
QString recoveryText(const QByteArray& key);

enum class RecoveryProblem
{
    None,
    Length,
    Character,
    Check,
};

/** A recovery key read from what was typed: case, spaces and "-" ignored, O read as 0, I and L as 1,
 * the digits of 5.2 as ASCII digits. */
bool readRecovery(const QString& typed, QByteArray& key, RecoveryProblem* problem = nullptr);

} // namespace LockVault

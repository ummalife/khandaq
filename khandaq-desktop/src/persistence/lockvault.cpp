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

#include "lockvault.h"

#include <QFile>
#include <QSaveFile>
#include <QSet>

#include <sodium.h>

#include <cstring>
#include <utility>

#ifdef Q_OS_WIN
#include <windows.h>
// After windows.h, which it needs.
#include <dpapi.h>
#endif

namespace LockVault {

namespace {

const QByteArray magic = QByteArrayLiteral("KHQLOCK1");
const QByteArray keyMagic = QByteArrayLiteral("KHQSKEY1");
const QByteArray unlockInfo = QByteArrayLiteral("khandaq lock unlock v1");
const QByteArray recoveryInfo = QByteArrayLiteral("khandaq lock recovery v1");
constexpr std::uint8_t vaultVersion = 1;
constexpr std::uint8_t kdfArgon2id = 1;
constexpr std::uint8_t kindMain = 1;
constexpr std::uint8_t kindSecond = 2;
constexpr int tagSize = crypto_aead_xchacha20poly1305_ietf_ABYTES;
constexpr int pepperSize = 32;
const char crockford[] = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

/** The digit blocks a PIN may be typed in, beside ASCII (5.2). */
constexpr char16_t digitZeros[] = {0x0660, 0x06F0, 0xFF10};

/** The ASCII digit of a character a PIN takes, or 0. */
char asciiDigit(char16_t code)
{
    if (code >= u'0' && code <= u'9') {
        return static_cast<char>(code);
    }
    for (const char16_t zero : digitZeros) {
        if (code >= zero && code <= zero + 9) {
            return static_cast<char>('0' + (code - zero));
        }
    }
    return 0;
}

/** Overwrites the bytes of a QByteArray this code owns, before it goes. */
void wipe(QByteArray& bytes)
{
    if (!bytes.isEmpty()) {
        sodium_memzero(bytes.data(), static_cast<std::size_t>(bytes.size()));
    }
    bytes.clear();
}

std::uint32_t readBigEndian(const QByteArray& bytes, int at)
{
    return (static_cast<std::uint32_t>(static_cast<unsigned char>(bytes.at(at))) << 24)
           | (static_cast<std::uint32_t>(static_cast<unsigned char>(bytes.at(at + 1))) << 16)
           | (static_cast<std::uint32_t>(static_cast<unsigned char>(bytes.at(at + 2))) << 8)
           | static_cast<std::uint32_t>(static_cast<unsigned char>(bytes.at(at + 3)));
}

void appendBigEndian(QByteArray& bytes, std::uint32_t value)
{
    bytes.append(static_cast<char>((value >> 24) & 0xFF));
    bytes.append(static_cast<char>((value >> 16) & 0xFF));
    bytes.append(static_cast<char>((value >> 8) & 0xFF));
    bytes.append(static_cast<char>(value & 0xFF));
}

int slotOffset(SlotKind kind, int index)
{
    return headerSize + slotSize * ((kind == SlotKind::Unlock ? 0 : 2) + index);
}

QByteArray slotAssociated(const QByteArray& header, SlotKind kind, int index)
{
    QByteArray associated = header.left(headerSize);
    associated.append(kind == SlotKind::Unlock ? 'u' : 'r');
    associated.append(static_cast<char>(index));
    return associated;
}

/** The answer of an attempt once both slots were tried: the main slot first, then the second. */
bool firstOf(bool mainOpened, SlotContents& main, bool secondOpened, SlotContents& second, Opened& opened)
{
    if (mainOpened) {
        opened.slot = 0;
        opened.contents = std::move(main);
        return true;
    }
    if (secondOpened) {
        opened.slot = 1;
        opened.contents = std::move(second);
        return true;
    }
    return false;
}

std::uint8_t recoveryCheck(const QByteArray& key)
{
    unsigned char digest[crypto_hash_sha256_BYTES];
    crypto_hash_sha256(digest, reinterpret_cast<const unsigned char*>(key.constData()),
                       static_cast<unsigned long long>(key.size()));
    return digest[0];
}

} // namespace

// ---- SecretKey ----

SecretKey::SecretKey()
    : bytes{}
{}

SecretKey::~SecretKey()
{
    sodium_memzero(bytes.data(), bytes.size());
}

SecretKey::SecretKey(SecretKey&& other) noexcept
    : bytes(other.bytes)
{
    sodium_memzero(other.bytes.data(), other.bytes.size());
}

SecretKey& SecretKey::operator=(SecretKey&& other) noexcept
{
    if (this != &other) {
        bytes = other.bytes;
        sodium_memzero(other.bytes.data(), other.bytes.size());
    }
    return *this;
}

unsigned char* SecretKey::data()
{
    return bytes.data();
}

const unsigned char* SecretKey::data() const
{
    return bytes.data();
}

QByteArray SecretKey::toByteArray() const
{
    return QByteArray(reinterpret_cast<const char*>(bytes.data()), static_cast<int>(bytes.size()));
}

SecretKey SecretKey::fromBytes(const QByteArray& source)
{
    SecretKey key;
    if (source.size() == keySize) {
        std::memcpy(key.bytes.data(), source.constData(), key.bytes.size());
    }
    return key;
}

// ---- input ----

char digitOf(char16_t code)
{
    return asciiDigit(code);
}

bool normalizePin(const QString& typed, int length, QByteArray& pin)
{
    if (length != 4 && length != 6) {
        return false;
    }
    QByteArray digits;
    for (const QChar ch : typed) {
        const char digit = asciiDigit(ch.unicode());
        if (digit == 0) {
            wipe(digits);
            return false;
        }
        digits.append(digit);
    }
    if (digits.size() != length) {
        wipe(digits);
        return false;
    }
    pin = digits;
    wipe(digits);
    return true;
}

QByteArray normalizePassword(const QString& typed)
{
    return typed.normalized(QString::NormalizationForm_C).toUtf8();
}

bool normalizeInput(const QString& typed, Format format, QByteArray& input)
{
    if (format == Format::Password) {
        input = normalizePassword(typed);
        return true;
    }
    return normalizePin(typed, static_cast<int>(format), input);
}

WeakReason weakReason(const QByteArray& pin)
{
    static const QSet<QByteArray> common{"1004",   "2000",   "2001",   "1122",   "2580",   "0852",  "1313",
                                         "159753", "147258", "258369", "147852", "123321", "112233"};
    const int size = pin.size();
    bool repeated = true;
    bool up = true;
    bool down = true;
    for (int i = 1; i < size; ++i) {
        const int step = pin.at(i) - pin.at(i - 1);
        repeated = repeated && step == 0;
        up = up && step == 1;
        down = down && step == -1;
    }
    if (repeated) {
        return WeakReason::Repeated;
    }
    if (up || down) {
        return WeakReason::Run;
    }
    bool alternating = true;
    for (int i = 2; i < size; ++i) {
        alternating = alternating && pin.at(i) == pin.at(i - 2);
    }
    if (alternating) {
        return WeakReason::Alternating;
    }
    if (size == 6 && pin.left(3) == pin.mid(3)) {
        return WeakReason::RepeatedHalf;
    }
    if (common.contains(pin)) {
        return WeakReason::Common;
    }
    return WeakReason::None;
}

// ---- primitives ----

bool ready()
{
    static const bool started = sodium_init() >= 0;
    return started;
}

bool argon2id(const QByteArray& password, const QByteArray& salt, std::uint32_t passes, std::uint32_t memoryKib,
              SecretKey& x)
{
    if (!ready() || salt.size() != saltSize || passes < 1) {
        return false;
    }
    SecretKey made;
    const int failed = crypto_pwhash(made.data(), keySize, password.constData(),
                                     static_cast<unsigned long long>(password.size()),
                                     reinterpret_cast<const unsigned char*>(salt.constData()), passes,
                                     static_cast<std::size_t>(memoryKib) * 1024, crypto_pwhash_ALG_ARGON2ID13);
    if (failed != 0) {
        return false;
    }
    x = std::move(made);
    return true;
}

SecretKey hmacSha256(const QByteArray& key, const unsigned char* message, std::size_t messageSize)
{
    ready();
    SecretKey mac;
    crypto_auth_hmacsha256_state state;
    crypto_auth_hmacsha256_init(&state, reinterpret_cast<const unsigned char*>(key.constData()),
                                static_cast<std::size_t>(key.size()));
    crypto_auth_hmacsha256_update(&state, message, messageSize);
    crypto_auth_hmacsha256_final(&state, mac.data());
    sodium_memzero(&state, sizeof state);
    return mac;
}

QByteArray hkdfSha256(const QByteArray& ikm, const QByteArray& salt, const QByteArray& info, int length)
{
    if (length < 0 || length > 255 * keySize) {
        return {};
    }
    // Extract: the salt is the key of the HMAC, the IKM its message; an empty salt is HashLen zero
    // bytes (RFC 5869 section 2.2).
    const QByteArray extractKey = salt.isEmpty() ? QByteArray(keySize, '\0') : salt;
    const SecretKey prk = hmacSha256(extractKey, reinterpret_cast<const unsigned char*>(ikm.constData()),
                                     static_cast<std::size_t>(ikm.size()));
    QByteArray prkBytes = prk.toByteArray();
    // Expand: T(i) = HMAC(PRK, T(i - 1) | info | i).
    QByteArray out;
    QByteArray block;
    for (int counter = 1; out.size() < length; ++counter) {
        QByteArray message = block + info;
        message.append(static_cast<char>(counter));
        wipe(block);
        block = hmacSha256(prkBytes, reinterpret_cast<const unsigned char*>(message.constData()),
                           static_cast<std::size_t>(message.size()))
                    .toByteArray();
        wipe(message);
        out.append(block);
    }
    wipe(block);
    wipe(prkBytes);
    out.truncate(length);
    return out;
}

SecretKey hkdfSha256(const unsigned char* ikm, std::size_t ikmSize, const QByteArray& info)
{
    QByteArray ikmBytes(reinterpret_cast<const char*>(ikm), static_cast<int>(ikmSize));
    QByteArray okm = hkdfSha256(ikmBytes, QByteArray(), info, keySize);
    const SecretKey key = SecretKey::fromBytes(okm);
    wipe(ikmBytes);
    wipe(okm);
    SecretKey out;
    std::memcpy(out.data(), key.data(), keySize);
    return out;
}

QByteArray seal(const unsigned char* key, const QByteArray& nonce, const QByteArray& plain,
                const QByteArray& associated)
{
    if (!ready() || nonce.size() != nonceSize) {
        return {};
    }
    QByteArray sealed(plain.size() + tagSize, '\0');
    unsigned long long sealedSize = 0;
    crypto_aead_xchacha20poly1305_ietf_encrypt(
        reinterpret_cast<unsigned char*>(sealed.data()), &sealedSize,
        reinterpret_cast<const unsigned char*>(plain.constData()), static_cast<unsigned long long>(plain.size()),
        reinterpret_cast<const unsigned char*>(associated.constData()),
        static_cast<unsigned long long>(associated.size()), nullptr,
        reinterpret_cast<const unsigned char*>(nonce.constData()), key);
    sealed.resize(static_cast<int>(sealedSize));
    return sealed;
}

bool open(const unsigned char* key, const QByteArray& nonce, const QByteArray& sealed, const QByteArray& associated,
          QByteArray& plain)
{
    if (!ready() || nonce.size() != nonceSize || sealed.size() < tagSize) {
        return false;
    }
    QByteArray opened(sealed.size() - tagSize, '\0');
    unsigned long long plainSize = 0;
    const int failed = crypto_aead_xchacha20poly1305_ietf_decrypt(
        reinterpret_cast<unsigned char*>(opened.data()), &plainSize, nullptr,
        reinterpret_cast<const unsigned char*>(sealed.constData()), static_cast<unsigned long long>(sealed.size()),
        reinterpret_cast<const unsigned char*>(associated.constData()),
        static_cast<unsigned long long>(associated.size()), reinterpret_cast<const unsigned char*>(nonce.constData()),
        key);
    if (failed != 0) {
        wipe(opened);
        return false;
    }
    opened.resize(static_cast<int>(plainSize));
    plain = opened;
    wipe(opened);
    return true;
}

QByteArray randomBytes(int size)
{
    ready();
    QByteArray bytes(size, '\0');
    randombytes_buf(bytes.data(), static_cast<std::size_t>(size));
    return bytes;
}

// ---- the binding of this computer ----

Binding localBinding()
{
#ifdef Q_OS_WIN
    return Binding::Windows;
#else
    return Binding::None;
#endif
}

bool windowsPepper(const QString& path, QByteArray& pepper)
{
#ifdef Q_OS_WIN
    QFile stored(path);
    if (!stored.open(QIODevice::ReadOnly)) {
        return false;
    }
    QByteArray protectedBytes = stored.readAll();
    DATA_BLOB in{static_cast<DWORD>(protectedBytes.size()), reinterpret_cast<BYTE*>(protectedBytes.data())};
    DATA_BLOB out{0, nullptr};
    if (!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) {
        return false;
    }
    const bool whole = out.cbData == static_cast<DWORD>(pepperSize);
    if (whole) {
        pepper = QByteArray(reinterpret_cast<const char*>(out.pbData), static_cast<int>(out.cbData));
    }
    SecureZeroMemory(out.pbData, out.cbData);
    LocalFree(out.pbData);
    return whole;
#else
    Q_UNUSED(path)
    Q_UNUSED(pepper)
    return false;
#endif
}

bool newWindowsPepper(const QString& path, QByteArray& pepper)
{
#ifdef Q_OS_WIN
    QByteArray made = randomBytes(pepperSize);
    DATA_BLOB in{static_cast<DWORD>(made.size()), reinterpret_cast<BYTE*>(made.data())};
    DATA_BLOB out{0, nullptr};
    if (!CryptProtectData(&in, nullptr, nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) {
        wipe(made);
        return false;
    }
    QSaveFile file(path);
    const bool written = file.open(QIODevice::WriteOnly)
                         && file.write(reinterpret_cast<const char*>(out.pbData), static_cast<qint64>(out.cbData))
                                == static_cast<qint64>(out.cbData)
                         && file.commit();
    LocalFree(out.pbData);
    if (!written) {
        wipe(made);
        return false;
    }
    pepper = made;
    wipe(made);
    return true;
#else
    Q_UNUSED(path)
    Q_UNUSED(pepper)
    return false;
#endif
}

// ---- the vault ----

QByteArray headerBytes(const Header& header)
{
    if (header.salt.size() != saltSize) {
        return {};
    }
    QByteArray bytes = magic;
    bytes.append(static_cast<char>(vaultVersion));
    bytes.append(static_cast<char>(kdfArgon2id));
    appendBigEndian(bytes, header.passes);
    appendBigEndian(bytes, header.memoryKib);
    bytes.append(header.salt);
    bytes.append(static_cast<char>(header.binding));
    bytes.append(static_cast<char>(header.format));
    bytes.append(QByteArray(4, '\0'));
    return bytes;
}

bool readHeader(const QByteArray& vault, Header& header)
{
    if (vault.size() != vaultSize || !vault.startsWith(magic) || static_cast<std::uint8_t>(vault.at(8)) != vaultVersion
        || static_cast<std::uint8_t>(vault.at(9)) != kdfArgon2id) {
        return false;
    }
    const std::uint8_t format = static_cast<std::uint8_t>(vault.at(35));
    if ((format != 0 && format != 4 && format != 6) || vault.mid(36, 4) != QByteArray(4, '\0')) {
        return false;
    }
    Header read;
    read.passes = readBigEndian(vault, 10);
    read.memoryKib = readBigEndian(vault, 14);
    if (read.passes < 1 || read.memoryKib < 8) {
        return false;
    }
    read.salt = vault.mid(18, saltSize);
    read.binding = static_cast<Binding>(static_cast<std::uint8_t>(vault.at(34)));
    read.format = static_cast<Format>(format);
    header = read;
    return true;
}

SecretKey unlockKey(const SecretKey& y, int index)
{
    QByteArray info = unlockInfo;
    info.append(static_cast<char>(index));
    return hkdfSha256(y.data(), keySize, info);
}

SecretKey recoverySlotKey(const QByteArray& recoveryKey, int index)
{
    QByteArray info = recoveryInfo;
    info.append(static_cast<char>(index));
    return hkdfSha256(reinterpret_cast<const unsigned char*>(recoveryKey.constData()),
                      static_cast<std::size_t>(recoveryKey.size()), info);
}

QByteArray sealSlot(const QByteArray& header, SlotKind kind, int index, const SecretKey& key, const QByteArray& nonce,
                    const SlotContents& contents)
{
    if (header.size() < headerSize || nonce.size() != nonceSize || contents.spaceId.size() != spaceIdSize) {
        return {};
    }
    QByteArray plain;
    plain.append(static_cast<char>(contents.kind));
    plain.append(static_cast<char>(contents.level));
    plain.append(QByteArray(2, '\0'));
    plain.append(contents.spaceId);
    plain.append(contents.sk.toByteArray());
    plain.append(QByteArray(12, '\0'));
    QByteArray slot = nonce + seal(key.data(), nonce, plain, slotAssociated(header, kind, index));
    wipe(plain);
    return slot.size() == slotSize ? slot : QByteArray();
}

bool openSlot(const QByteArray& vault, SlotKind kind, int index, const SecretKey& key, SlotContents& contents)
{
    if (vault.size() != vaultSize || index < 0 || index > 1) {
        return false;
    }
    const QByteArray slot = vault.mid(slotOffset(kind, index), slotSize);
    QByteArray bytes;
    if (!open(key.data(), slot.left(nonceSize), slot.mid(nonceSize), slotAssociated(vault, kind, index), bytes)) {
        return false;
    }
    if (bytes.size() != slotPlainSize) {
        wipe(bytes);
        return false;
    }
    const std::uint8_t kindByte = static_cast<std::uint8_t>(bytes.at(0));
    const std::uint8_t level = static_cast<std::uint8_t>(bytes.at(1));
    const bool wellFormed = (level == 1 || level == 2)
                            && bytes.mid(2, 2) == QByteArray(2, '\0') && bytes.mid(52) == QByteArray(12, '\0')
                            // The slot of the main space holds the main space, and the other the second.
                            && kindByte == (index == 0 ? kindMain : kindSecond);
    if (wellFormed) {
        contents.kind = kindByte;
        contents.level = level;
        contents.spaceId = bytes.mid(4, spaceIdSize);
        QByteArray sk = bytes.mid(20, keySize);
        contents.sk = SecretKey::fromBytes(sk);
        wipe(sk);
    }
    wipe(bytes);
    return wellFormed;
}

bool bind(const SecretKey& x, Binding binding, const QByteArray& pepper, SecretKey& y)
{
    switch (binding) {
    case Binding::None:
        std::memcpy(y.data(), x.data(), keySize);
        return true;
    case Binding::Windows:
        if (pepper.size() != pepperSize) {
            return false;
        }
        y = hmacSha256(pepper, x.data(), keySize);
        return true;
    case Binding::Android:
    case Binding::Apple:
        break;
    }
    return false;
}

bool unlockWithY(const QByteArray& vault, const SecretKey& y, Opened& opened)
{
    const SecretKey k0 = unlockKey(y, 0);
    const SecretKey k1 = unlockKey(y, 1);
    // Always both, in this order.
    SlotContents main;
    SlotContents second;
    const bool mainOpened = openSlot(vault, SlotKind::Unlock, 0, k0, main);
    const bool secondOpened = openSlot(vault, SlotKind::Unlock, 1, k1, second);
    return firstOf(mainOpened, main, secondOpened, second, opened);
}

bool unlock(const QByteArray& vault, const QString& typed, Opened& opened, const QByteArray& pepper)
{
    Header header;
    if (!readHeader(vault, header)) {
        return false;
    }
    QByteArray input;
    if (!normalizeInput(typed, header.format, input)) {
        return false;
    }
    SecretKey x;
    const bool derived = argon2id(input, header.salt, header.passes, header.memoryKib, x);
    wipe(input);
    SecretKey y;
    if (!derived || !bind(x, header.binding, pepper, y)) {
        return false;
    }
    return unlockWithY(vault, y, opened);
}

bool unlockWithRecovery(const QByteArray& vault, const QByteArray& recoveryKey, Opened& opened)
{
    Header header;
    if (!readHeader(vault, header) || recoveryKey.size() != recoveryKeySize) {
        return false;
    }
    const SecretKey r0 = recoverySlotKey(recoveryKey, 0);
    const SecretKey r1 = recoverySlotKey(recoveryKey, 1);
    SlotContents main;
    SlotContents second;
    const bool mainOpened = openSlot(vault, SlotKind::Recovery, 0, r0, main);
    const bool secondOpened = openSlot(vault, SlotKind::Recovery, 1, r1, second);
    return firstOf(mainOpened, main, secondOpened, second, opened);
}

SetRefusal setRefusal(const QByteArray& vault, const QString& typed, int slotIndex, const QByteArray& pepper)
{
    Header header;
    if (!readHeader(vault, header)) {
        return SetRefusal::Weak;
    }
    if (header.format != Format::Password) {
        QByteArray pin;
        if (!normalizeInput(typed, header.format, pin)) {
            return SetRefusal::Weak;
        }
        const WeakReason reason = weakReason(pin);
        wipe(pin);
        if (reason != WeakReason::None) {
            return SetRefusal::Weak;
        }
    }
    Opened opened;
    if (unlock(vault, typed, opened, pepper) && opened.slot != slotIndex) {
        return SetRefusal::OpensOther;
    }
    return SetRefusal::None;
}

QByteArray buildVault(const QByteArray& header, const QByteArray& unlock0, const QByteArray& unlock1,
                      const QByteArray& recovery0, const QByteArray& recovery1)
{
    if (header.size() != headerSize || unlock0.size() != slotSize || unlock1.size() != slotSize
        || recovery0.size() != slotSize || recovery1.size() != slotSize) {
        return {};
    }
    return header + unlock0 + unlock1 + recovery0 + recovery1;
}

// ---- key.bin ----

QByteArray sealProfileSecret(const SecretKey& sk, const QByteArray& spaceId, const QByteArray& nonce,
                             const QByteArray& secret)
{
    if (nonce.size() != nonceSize) {
        return {};
    }
    return keyMagic + nonce + seal(sk.data(), nonce, secret, keyMagic + spaceId);
}

bool openProfileSecret(const SecretKey& sk, const QByteArray& spaceId, const QByteArray& file, QByteArray& secret)
{
    if (!file.startsWith(keyMagic) || file.size() < keyMagic.size() + nonceSize + tagSize) {
        return false;
    }
    return open(sk.data(), file.mid(keyMagic.size(), nonceSize), file.mid(keyMagic.size() + nonceSize),
                keyMagic + spaceId, secret);
}

// ---- the recovery key as text ----

QString recoveryText(const QByteArray& key)
{
    if (key.size() != recoveryKeySize) {
        return {};
    }
    // 16 bytes and their check byte, then four zero bits: 140 bits, 28 characters of 5 bits.
    QByteArray data = key;
    data.append(static_cast<char>(recoveryCheck(key)));
    QString text;
    int bit = 0;
    for (int i = 0; i < recoveryTextChars; ++i) {
        int value = 0;
        for (int b = 0; b < 5; ++b, ++bit) {
            const int byte = bit / 8;
            const int on = byte < data.size() ? (static_cast<unsigned char>(data.at(byte)) >> (7 - bit % 8)) & 1 : 0;
            value = (value << 1) | on;
        }
        if (i > 0 && i % 4 == 0) {
            text.append(QLatin1Char('-'));
        }
        text.append(QLatin1Char(crockford[value]));
    }
    wipe(data);
    return text;
}

bool readRecovery(const QString& typed, QByteArray& key, RecoveryProblem* problem)
{
    const auto refuse = [problem](RecoveryProblem why) -> bool {
        if (problem) {
            *problem = why;
        }
        return false;
    };
    QByteArray chars;
    for (const QChar ch : typed) {
        if (ch == QLatin1Char('-') || ch.isSpace()) {
            continue;
        }
        const char digit = asciiDigit(ch.unicode());
        if (digit != 0) {
            chars.append(digit);
            continue;
        }
        if (ch.unicode() > 0x7F) {
            return refuse(RecoveryProblem::Character);
        }
        char upper = static_cast<char>(ch.toUpper().unicode());
        if (upper == 'O') {
            upper = '0';
        } else if (upper == 'I' || upper == 'L') {
            upper = '1';
        }
        if (upper == '\0' || std::strchr(crockford, upper) == nullptr) {
            return refuse(RecoveryProblem::Character);
        }
        chars.append(upper);
    }
    if (chars.size() != recoveryTextChars) {
        return refuse(RecoveryProblem::Length);
    }
    // 140 bits: the key, its check byte and four zero bits.
    QByteArray data(recoveryKeySize + 1, '\0');
    int bit = 0;
    bool tailZero = true;
    for (const char ch : chars) {
        const int value = static_cast<int>(std::strchr(crockford, ch) - crockford);
        for (int b = 4; b >= 0; --b, ++bit) {
            const int on = (value >> b) & 1;
            const int byte = bit / 8;
            if (byte < data.size()) {
                data[byte] = static_cast<char>(static_cast<unsigned char>(data.at(byte)) | (on << (7 - bit % 8)));
            } else if (on) {
                tailZero = false;
            }
        }
    }
    const QByteArray read = data.left(recoveryKeySize);
    if (!tailZero || recoveryCheck(read) != static_cast<std::uint8_t>(data.at(recoveryKeySize))) {
        return refuse(RecoveryProblem::Check);
    }
    if (problem) {
        *problem = RecoveryProblem::None;
    }
    key = read;
    return true;
}

} // namespace LockVault

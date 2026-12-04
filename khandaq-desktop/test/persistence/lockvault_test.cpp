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

#include "src/model/air/airstart.h"
#include "src/persistence/lockvault.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

/**
 * KHANDAQ (task 18, D1): the lock vault against tools/spaces/spaces_vectors.json, the cases every
 * client reads (docs/DESIGN-spaces.md section 15).
 */
namespace {
using namespace LockVault;

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_SPACES_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

QJsonArray group(const char* name)
{
    return vectors().value(QLatin1String(name)).toArray();
}

QJsonObject vault(const QString& name)
{
    return vectors().value(QStringLiteral("vaults")).toObject().value(name).toObject();
}

QString weakName(WeakReason reason)
{
    switch (reason) {
    case WeakReason::None:
        return {};
    case WeakReason::Repeated:
        return QStringLiteral("repeated");
    case WeakReason::Run:
        return QStringLiteral("run");
    case WeakReason::Alternating:
        return QStringLiteral("alternating");
    case WeakReason::RepeatedHalf:
        return QStringLiteral("repeated_half");
    case WeakReason::Common:
        return QStringLiteral("common");
    }
    return QStringLiteral("?");
}

QString passwordName(Air::NewPasswordProblem problem)
{
    switch (problem) {
    case Air::NewPasswordProblem::None:
        return {};
    case Air::NewPasswordProblem::Empty:
        return QStringLiteral("empty");
    case Air::NewPasswordProblem::Short:
        return QStringLiteral("short");
    case Air::NewPasswordProblem::Weak:
        return QStringLiteral("weak");
    case Air::NewPasswordProblem::RepeatFirst:
    case Air::NewPasswordProblem::Mismatch:
        break;
    }
    return QStringLiteral("?");
}

QString recoveryName(RecoveryProblem problem)
{
    switch (problem) {
    case RecoveryProblem::None:
        return {};
    case RecoveryProblem::Length:
        return QStringLiteral("length");
    case RecoveryProblem::Character:
        return QStringLiteral("character");
    case RecoveryProblem::Check:
        return QStringLiteral("check");
    }
    return QStringLiteral("?");
}

/** The slot an attempt opened as the vectors write it: its index, or -1 for none. */
int slotOf(bool opened, const Opened& what)
{
    return opened ? what.slot : -1;
}

int unlockSlot(const QByteArray& vault, const QString& typed)
{
    Opened opened;
    const bool done = unlock(vault, typed, opened);
    return slotOf(done, opened);
}

int expectedSlot(const QJsonValue& value)
{
    return value.isNull() ? -1 : value.toInt();
}

/** What the vectors say the slot holds. */
void compareSpace(const Opened& opened, const QJsonObject& vaultEntry)
{
    const QJsonObject space =
        vaultEntry.value(QStringLiteral("spaces")).toObject().value(QString::number(opened.slot)).toObject();
    QCOMPARE(static_cast<int>(opened.contents.kind), space.value(QStringLiteral("kind")).toInt());
    QCOMPARE(static_cast<int>(opened.contents.level), space.value(QStringLiteral("level")).toInt());
    QCOMPARE(opened.contents.spaceId.toHex(), space.value(QStringLiteral("space")).toString().toLatin1());
    QCOMPARE(opened.contents.sk.toByteArray().toHex(), space.value(QStringLiteral("sk")).toString().toLatin1());
}
} // namespace

class TestLockVault : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void pinsAreReadInEveryDigitBlockAndNothingElse();
    void passwordsAreReadAsNfcAndKeepTheDesktopRule();
    void weakPinsAreRefused();
    void argon2idGivesTheKeysOfTheVectors();
    void hkdfGivesTheSlotKeysOfTheVectors();
    void hkdfKeepsToRfc5869();
    void xchachaSealsAndOpensAsTheVectors();
    void theWindowsBindingIsHmacOfThePepperAndOthersOpenNothing();
    void theVaultsOfTheVectorsAreRead();
    void anAttemptOpensTheSlotOfItsSpaceOrNone();
    void aPinIsRefusedWhenWeakOrWhenItOpensTheOtherSlot();
    void aTamperedVaultOpensNothing();
    void recoveryKeysAreWrittenAndReadAsTheVectors();
    void aRecoveryKeyOpensItsRecoverySlot();
    void keyBinIsSealedAndOpenedAsTheVectors();
    void aVaultMadeHereOpensWithItsPinsOnly();
    void theMainSlotAnswersFirstAndASlotHoldsOnlyTheKindOfItsPlace();
};

void TestLockVault::initTestCase()
{
    QVERIFY(ready());
    QCOMPARE(vectors().value(QStringLiteral("contract")).toInt(), 1);
}

void TestLockVault::pinsAreReadInEveryDigitBlockAndNothingElse()
{
    const QJsonArray cases = group("normalize");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString typed = one.value(QStringLiteral("typed")).toString();
        QByteArray pin;
        const bool read = normalizePin(typed, one.value(QStringLiteral("length")).toInt(), pin);
        const QJsonValue expected = one.value(QStringLiteral("pin"));
        if (expected.isNull()) {
            QVERIFY2(!read, qPrintable(typed));
        } else {
            QVERIFY2(read, qPrintable(typed));
            QCOMPARE(pin, expected.toString().toLatin1());
        }
    }
}

void TestLockVault::passwordsAreReadAsNfcAndKeepTheDesktopRule()
{
    const QJsonArray cases = group("passwords");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString typed = one.value(QStringLiteral("typed")).toString();
        QCOMPARE(normalizePassword(typed).toHex(), one.value(QStringLiteral("utf8")).toString().toLatin1());
        QCOMPARE(passwordName(Air::newPasswordProblem(typed, typed)),
                 one.value(QStringLiteral("problem")).toString());
    }
}

void TestLockVault::weakPinsAreRefused()
{
    const QJsonArray cases = group("weak");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QByteArray pin = one.value(QStringLiteral("pin")).toString().toLatin1();
        const WeakReason reason = weakReason(pin);
        QCOMPARE(weakName(reason), one.value(QStringLiteral("reason")).toString());
        QCOMPARE(reason != WeakReason::None, one.value(QStringLiteral("refused")).toBool());
    }
}

void TestLockVault::argon2idGivesTheKeysOfTheVectors()
{
    const QJsonArray cases = group("kdf");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QCOMPARE(one.value(QStringLiteral("p")).toInt(), 1);
        QCOMPARE(one.value(QStringLiteral("length")).toInt(), keySize);
        SecretKey x;
        QVERIFY(argon2id(hex(one.value(QStringLiteral("password"))), hex(one.value(QStringLiteral("salt"))),
                         static_cast<std::uint32_t>(one.value(QStringLiteral("t")).toInt()),
                         static_cast<std::uint32_t>(one.value(QStringLiteral("m")).toInt()), x));
        QCOMPARE(x.toByteArray().toHex(), one.value(QStringLiteral("x")).toString().toLatin1());
    }
}

void TestLockVault::hkdfGivesTheSlotKeysOfTheVectors()
{
    const QJsonArray cases = group("hkdf");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QByteArray ikm = hex(one.value(QStringLiteral("ikm")));
        const QByteArray okm = one.value(QStringLiteral("okm")).toString().toLatin1();
        const SecretKey out = hkdfSha256(reinterpret_cast<const unsigned char*>(ikm.constData()),
                                         static_cast<std::size_t>(ikm.size()), hex(one.value(QStringLiteral("info"))));
        // The RFC case gives 42 bytes; the lock reads the first 32.
        QCOMPARE(out.toByteArray().toHex(), okm.left(2 * keySize));
        const QString label = one.value(QStringLiteral("label")).toString();
        const int index = one.value(QStringLiteral("index")).toInt();
        if (label == QLatin1String("unlock")) {
            QCOMPARE(unlockKey(SecretKey::fromBytes(ikm), index).toByteArray().toHex(), okm);
        } else if (label == QLatin1String("recovery")) {
            QCOMPARE(recoverySlotKey(ikm, index).toByteArray().toHex(), okm);
        }
    }
}

/** RFC 5869 appendix A, cases 1 to 3 (SHA-256): the OKM byte for byte, salts and lengths of their own. */
void TestLockVault::hkdfKeepsToRfc5869()
{
    QByteArray salt1;
    for (int i = 0x00; i <= 0x0c; ++i) {
        salt1.append(static_cast<char>(i));
    }
    QByteArray info1;
    for (int i = 0xf0; i <= 0xf9; ++i) {
        info1.append(static_cast<char>(i));
    }
    QCOMPARE(hkdfSha256(QByteArray(22, '\x0b'), salt1, info1, 42).toHex(),
             QByteArrayLiteral("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"));

    QByteArray ikm2;
    QByteArray salt2;
    QByteArray info2;
    for (int i = 0; i < 80; ++i) {
        ikm2.append(static_cast<char>(i));
        salt2.append(static_cast<char>(0x60 + i));
        info2.append(static_cast<char>(0xb0 + i));
    }
    QCOMPARE(hkdfSha256(ikm2, salt2, info2, 82).toHex(),
             QByteArrayLiteral("b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c"
                               "65e590e09da3275600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87"));

    QCOMPARE(hkdfSha256(QByteArray(22, '\x0b'), QByteArray(), QByteArray(), 42).toHex(),
             QByteArrayLiteral("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"));

    QVERIFY(hkdfSha256(QByteArray(22, '\x0b'), QByteArray(), QByteArray(), 255 * keySize + 1).isEmpty());
}

void TestLockVault::xchachaSealsAndOpensAsTheVectors()
{
    const QJsonArray cases = group("aead");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QByteArray key = hex(one.value(QStringLiteral("key")));
        const QByteArray nonce = hex(one.value(QStringLiteral("nonce")));
        const QByteArray plain = hex(one.value(QStringLiteral("plain")));
        const QByteArray associated = hex(one.value(QStringLiteral("associated")));
        const QByteArray sealed = seal(reinterpret_cast<const unsigned char*>(key.constData()), nonce, plain, associated);
        QCOMPARE(sealed.toHex(), one.value(QStringLiteral("sealed")).toString().toLatin1());
        QByteArray opened;
        QVERIFY(open(reinterpret_cast<const unsigned char*>(key.constData()), nonce, sealed, associated, opened));
        QCOMPARE(opened, plain);
        QByteArray wrong;
        QVERIFY(!open(reinterpret_cast<const unsigned char*>(key.constData()), nonce, sealed, associated + "x", wrong));
    }
}

void TestLockVault::theWindowsBindingIsHmacOfThePepperAndOthersOpenNothing()
{
    // RFC 4231, test case 1.
    const QByteArray rfcKey(20, '\x0b');
    const QByteArray rfcData = QByteArrayLiteral("Hi There");
    QCOMPARE(hmacSha256(rfcKey, reinterpret_cast<const unsigned char*>(rfcData.constData()),
                        static_cast<std::size_t>(rfcData.size()))
                 .toByteArray()
                 .toHex(),
             QByteArrayLiteral("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"));

    const SecretKey x = SecretKey::fromBytes(QByteArray(keySize, '\x42'));
    const QByteArray pepper(32, '\x07');
    SecretKey windows;
    QVERIFY(bind(x, Binding::Windows, pepper, windows));
    QCOMPARE(windows.toByteArray(), hmacSha256(pepper, x.data(), keySize).toByteArray());
    QVERIFY(windows.toByteArray() != x.toByteArray());
    SecretKey unused;
    QVERIFY(!bind(x, Binding::Windows, QByteArray(), unused));
    SecretKey none;
    QVERIFY(bind(x, Binding::None, QByteArray(), none));
    QCOMPARE(none.toByteArray(), x.toByteArray());
    QVERIFY(!bind(x, Binding::Android, pepper, unused));
    QVERIFY(!bind(x, Binding::Apple, pepper, unused));
#ifndef Q_OS_WIN
    QVERIFY(localBinding() == Binding::None);
    QByteArray noPepper;
    QVERIFY(!windowsPepper(QStringLiteral("lock.pepper"), noPepper));
#endif
}

void TestLockVault::theVaultsOfTheVectorsAreRead()
{
    const QJsonObject vaults = vectors().value(QStringLiteral("vaults")).toObject();
    QVERIFY(!vaults.isEmpty());
    for (const QString& name : vaults.keys()) {
        const QJsonObject one = vaults.value(name).toObject();
        const QByteArray bytes = hex(one.value(QStringLiteral("bytes")));
        QCOMPARE(bytes.size(), vaultSize);
        Header header;
        QVERIFY2(readHeader(bytes, header), qPrintable(name));
        QCOMPARE(static_cast<int>(header.passes), one.value(QStringLiteral("t")).toInt());
        QCOMPARE(static_cast<int>(header.memoryKib), one.value(QStringLiteral("m")).toInt());
        QCOMPARE(static_cast<int>(header.format), one.value(QStringLiteral("format")).toInt());
        QVERIFY(header.binding == Binding::None);
        QCOMPARE(headerBytes(header), bytes.left(headerSize));
        Header shorter;
        QVERIFY(!readHeader(bytes.left(vaultSize - 1), shorter));
    }
}

void TestLockVault::anAttemptOpensTheSlotOfItsSpaceOrNone()
{
    const QJsonArray cases = group("unlock");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject entry = vault(one.value(QStringLiteral("vault")).toString());
        const QString typed = one.value(QStringLiteral("typed")).toString();
        Opened opened;
        const bool done = unlock(hex(entry.value(QStringLiteral("bytes"))), typed, opened);
        QCOMPARE(slotOf(done, opened), expectedSlot(one.value(QStringLiteral("slot"))));
        if (done) {
            compareSpace(opened, entry);
        }
    }
}

void TestLockVault::aPinIsRefusedWhenWeakOrWhenItOpensTheOtherSlot()
{
    const QJsonArray cases = group("set_pin");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject entry = vault(one.value(QStringLiteral("vault")).toString());
        const SetRefusal refusal = setRefusal(hex(entry.value(QStringLiteral("bytes"))),
                                              one.value(QStringLiteral("typed")).toString(),
                                              one.value(QStringLiteral("slot")).toInt());
        const QString reason = one.value(QStringLiteral("reason")).toString();
        QCOMPARE(refusal == SetRefusal::Weak, reason == QLatin1String("weak"));
        QCOMPARE(refusal == SetRefusal::OpensOther, reason == QLatin1String("opens_other"));
        QCOMPARE(refusal != SetRefusal::None, one.value(QStringLiteral("refused")).toBool());
    }
}

void TestLockVault::aTamperedVaultOpensNothing()
{
    const QJsonArray cases = group("tampered");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QByteArray bytes = hex(vault(one.value(QStringLiteral("vault")).toString()).value(QStringLiteral("bytes")));
        const QString typed = one.value(QStringLiteral("typed")).toString();
        QVERIFY(unlockSlot(bytes, typed) >= 0);
        bytes[one.value(QStringLiteral("offset")).toInt()] = static_cast<char>(one.value(QStringLiteral("value")).toInt());
        QVERIFY2(unlockSlot(bytes, typed) == expectedSlot(one.value(QStringLiteral("slot"))),
                 qPrintable(one.value(QStringLiteral("why")).toString()));
    }
}

void TestLockVault::recoveryKeysAreWrittenAndReadAsTheVectors()
{
    const QJsonArray cases = group("recovery_key");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QCOMPARE(recoveryText(hex(one.value(QStringLiteral("key")))), one.value(QStringLiteral("text")).toString());
        for (const QJsonValue& readValue : one.value(QStringLiteral("reads")).toArray()) {
            const QJsonObject read = readValue.toObject();
            const QString typed = read.value(QStringLiteral("typed")).toString();
            RecoveryProblem problem = RecoveryProblem::None;
            QByteArray key;
            const bool got = readRecovery(typed, key, &problem);
            QCOMPARE(recoveryName(problem), read.value(QStringLiteral("why")).toString());
            const QJsonValue expected = read.value(QStringLiteral("key"));
            if (expected.isNull()) {
                QVERIFY2(!got, qPrintable(typed));
            } else {
                QVERIFY2(got, qPrintable(typed));
                QCOMPARE(key.toHex(), expected.toString().toLatin1());
            }
        }
    }
}

void TestLockVault::aRecoveryKeyOpensItsRecoverySlot()
{
    const QJsonArray cases = group("recovery_unlock");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject entry = vault(one.value(QStringLiteral("vault")).toString());
        QByteArray key;
        QVERIFY(readRecovery(one.value(QStringLiteral("text")).toString(), key));
        Opened opened;
        const bool done = unlockWithRecovery(hex(entry.value(QStringLiteral("bytes"))), key, opened);
        QCOMPARE(slotOf(done, opened), expectedSlot(one.value(QStringLiteral("slot"))));
        if (done) {
            compareSpace(opened, entry);
        }
    }
}

void TestLockVault::keyBinIsSealedAndOpenedAsTheVectors()
{
    const QJsonArray cases = group("key_bin");
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const SecretKey sk = SecretKey::fromBytes(hex(one.value(QStringLiteral("sk"))));
        const QByteArray space = hex(one.value(QStringLiteral("space")));
        const QByteArray secret = hex(one.value(QStringLiteral("secret")));
        const QByteArray file =
            sealProfileSecret(sk, space, hex(one.value(QStringLiteral("nonce"))), secret);
        QCOMPARE(file.toHex(), one.value(QStringLiteral("file")).toString().toLatin1());
        QByteArray opened;
        QVERIFY(openProfileSecret(sk, space, file, opened));
        QCOMPARE(opened, secret);
        QByteArray otherSpace = space;
        otherSpace[0] = static_cast<char>(otherSpace.at(0) ^ 1);
        QByteArray wrong;
        QVERIFY(!openProfileSecret(sk, otherSpace, file, wrong));
    }
}

void TestLockVault::aVaultMadeHereOpensWithItsPinsOnly()
{
    Header header;
    header.passes = 1;
    header.memoryKib = 1024;
    header.salt = randomBytes(saltSize);
    header.format = Format::Six;
    const QByteArray head = headerBytes(header);
    QCOMPARE(head.size(), headerSize);

    const auto slotFor = [&head, &header](int index, const QString& pin, std::uint8_t kind,
                                          std::uint8_t level) -> QByteArray {
        QByteArray input;
        SecretKey x;
        SecretKey y;
        if (!normalizePin(pin, 6, input) || !argon2id(input, header.salt, header.passes, header.memoryKib, x)
            || !bind(x, Binding::None, QByteArray(), y)) {
            return QByteArray();
        }
        SlotContents contents;
        contents.kind = kind;
        contents.level = level;
        contents.spaceId = kind == 1 ? QByteArray(spaceIdSize, '\0') : randomBytes(spaceIdSize);
        contents.sk = SecretKey::fromBytes(randomBytes(keySize));
        return sealSlot(head, SlotKind::Unlock, index, unlockKey(y, index), randomBytes(nonceSize), contents);
    };
    const QByteArray main = slotFor(0, QStringLiteral("482915"), 1, 1);
    const QByteArray second = slotFor(1, QStringLiteral("730264"), 2, 2);
    QCOMPARE(main.size(), slotSize);
    const QByteArray filler = randomBytes(slotSize);

    // Only the main space: the second unlock slot holds random bytes.
    QByteArray made = buildVault(head, main, filler, randomBytes(slotSize), randomBytes(slotSize));
    QCOMPARE(made.size(), vaultSize);
    QCOMPARE(unlockSlot(made, QStringLiteral("482915")), 0);
    QCOMPARE(unlockSlot(made, QStringLiteral("730264")), -1);

    // Both: each PIN opens its own slot; a PIN of the other format opens nothing.
    made = buildVault(head, main, second, randomBytes(slotSize), randomBytes(slotSize));
    QCOMPARE(unlockSlot(made, QStringLiteral("482915")), 0);
    QCOMPARE(unlockSlot(made, QStringLiteral("730264")), 1);
    QCOMPARE(unlockSlot(made, QStringLiteral("4829")), -1);
    // A slot moved to the other place opens nothing: its associated data names its place.
    const QByteArray swapped = buildVault(head, second, main, randomBytes(slotSize), randomBytes(slotSize));
    QCOMPARE(unlockSlot(swapped, QStringLiteral("482915")), -1);
    QCOMPARE(unlockSlot(swapped, QStringLiteral("730264")), -1);
    QVERIFY(buildVault(head, main, second, filler, filler.left(slotSize - 1)).isEmpty());
}

/**
 * 5.5: "result = a, else b". Two slots that one input opens never come from setRefusal, but a vault
 * that holds them answers with the main slot. And a slot holds the kind of its place: the main
 * space in slot 0, the second in slot 1, whatever else would open.
 */
void TestLockVault::theMainSlotAnswersFirstAndASlotHoldsOnlyTheKindOfItsPlace()
{
    Header header;
    header.passes = 1;
    header.memoryKib = 1024;
    header.salt = randomBytes(saltSize);
    header.format = Format::Four;
    const QByteArray head = headerBytes(header);
    QByteArray input;
    SecretKey x;
    SecretKey y;
    QVERIFY(normalizePin(QStringLiteral("6047"), 4, input));
    QVERIFY(argon2id(input, header.salt, header.passes, header.memoryKib, x));
    QVERIFY(bind(x, Binding::None, QByteArray(), y));

    const auto slot = [&head, &y](int index, std::uint8_t kind) -> QByteArray {
        SlotContents contents;
        contents.kind = kind;
        contents.level = 2;
        contents.spaceId = randomBytes(spaceIdSize);
        contents.sk = SecretKey::fromBytes(randomBytes(keySize));
        return sealSlot(head, SlotKind::Unlock, index, unlockKey(y, index), randomBytes(nonceSize), contents);
    };
    const QByteArray recovery0 = randomBytes(slotSize);
    const QByteArray recovery1 = randomBytes(slotSize);

    const QByteArray both = buildVault(head, slot(0, 1), slot(1, 2), recovery0, recovery1);
    QCOMPARE(unlockSlot(both, QStringLiteral("6047")), 0);

    // The second space's kind in the main slot, and the main space's in the second: neither opens.
    QCOMPARE(unlockSlot(buildVault(head, slot(0, 2), randomBytes(slotSize), recovery0, recovery1),
                        QStringLiteral("6047")),
             -1);
    QCOMPARE(unlockSlot(buildVault(head, randomBytes(slotSize), slot(1, 1), recovery0, recovery1),
                        QStringLiteral("6047")),
             -1);
}

QTEST_GUILESS_MAIN(TestLockVault)
#include "lockvault_test.moc"

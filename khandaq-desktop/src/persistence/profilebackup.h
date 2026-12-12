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

#include "src/persistence/lockvault.h"

#include <QByteArray>
#include <QJsonObject>
#include <QString>

#include <cstdint>

class QIODevice;

/**
 * KHANDAQ (PRF-02, 12.12.2026): the encrypted backup of a whole profile, version 2 of the .kbk file
 * (docs/PROFILE-BACKUP.md), ported from tools/profile-backup/profile_backup.py and held to its vectors
 * (tools/profile-backup/profile_backup_vectors.json). The file: a header of 64 bytes, then the content sealed in
 * chunks of 64 KiB by XChaCha20-Poly1305 under a key that Argon2id and HKDF-SHA256 make from the password, the
 * lock's primitives (LockVault). The content: sections one after another, each read here by every rule of
 * sections 2.5 and 4 of the contract; what a section holds goes to a ContentVisitor, which the restore stages and
 * the tests compare with the vectors.
 *
 * Everything is read and written as a stream: no more than a chunk of the content is held here. Nothing here logs:
 * a refusal says its code and, for tests and support, the step (detail), never a key, a name or a path.
 */
namespace ProfileBackup {

// ---- the file (2.1 to 2.4) ----

/** "KHQBK1\n", the first 7 bytes of every backup, then the version. */
QByteArray magic();
constexpr int magicSize = 7;
constexpr int schemeV1 = 1;
constexpr int schemeV2 = 2;
constexpr int headerSize = 64;
constexpr int saltSize = 16;
constexpr int prefixSize = 16;
constexpr int checkSize = 16;
constexpr int chunkSize = 65536;
constexpr int tagSize = 16;
/** A chunk's flag and the length of its plain text. */
constexpr int chunkHeadSize = 5;
/** What a writer takes (the lock vault's cost, docs/DESIGN-spaces.md 5.2) and what a reader opens. */
constexpr std::uint32_t writePasses = 3;
constexpr std::uint32_t writeMemoryKib = 64 * 1024;
constexpr std::uint32_t leastPasses = 1;
constexpr std::uint32_t mostPasses = 10;
constexpr std::uint32_t leastMemoryKib = 8;
constexpr std::uint32_t mostMemoryKib = 256 * 1024;
/** The suffix of a backup, without its dot. */
constexpr char suffix[] = "kbk";

/** Why a file is not restored (section 9). */
namespace Code {
constexpr char notBackup[] = "not_backup";
constexpr char androidV1[] = "android_v1";
constexpr char newer[] = "newer";
constexpr char wrongPassword[] = "wrong_password";
constexpr char damaged[] = "damaged";
/** Not the file's fault: the person stopped it, or this computer could not write what it read. */
constexpr char cancelled[] = "cancelled";
constexpr char notWritten[] = "not_written";
/** Not enough free space for the restore, said before anything is read. */
constexpr char space[] = "space";
} // namespace Code

struct Refusal
{
    /** One of Code; empty while nothing refused. */
    QString code;
    /** The step that refused it: for tests and support, never the screen and never anything of the person. */
    QString detail;

    bool refused() const;
};

/** What Import profile does with a file, from its first bytes alone (kindOfFile in the vectors). */
enum class FileKind
{
    Backup,
    Save,
    EncryptedSave,
    Unknown,
};
FileKind kindOfFile(const QByteArray& head);

/** The version byte of a backup; -1 for bytes that do not begin as one. */
int schemeOf(const QByteArray& head);

struct Header
{
    std::uint32_t passes = writePasses;
    std::uint32_t memoryKib = writeMemoryKib;
    QByteArray salt;
    QByteArray prefix;
    QByteArray check;
    /** The 64 bytes as they are in the file: part of the associated data of every chunk. */
    QByteArray bytes;
};

/** The 64 bytes of a version 2 header. */
QByteArray headerBytes(std::uint32_t passes, std::uint32_t memoryKib, const QByteArray& salt,
                       const QByteArray& prefix, const QByteArray& check);

/**
 * The header of a version 2 file, before any password: not_backup for bytes that are no backup, android_v1 for
 * version 1, newer for a version above 2, damaged for a header cut short or a cost out of range (2.2).
 */
bool readHeader(const QByteArray& data, Header* header, Refusal* refusal);

/** The key of the chunks and the check of the password (2.3). */
struct Keys
{
    LockVault::SecretKey data;
    QByteArray check;
};

/** The keys from X, the Argon2id output: HKDF-SHA256 with an empty salt under the two labels. */
bool keysOf(const QByteArray& x, Keys* keys);

/** X = Argon2id v1.3 of the password in NFC UTF-8, then keysOf. False when libsodium refuses. */
bool deriveKeys(const QString& password, const QByteArray& salt, std::uint32_t passes, std::uint32_t memoryKib,
                Keys* keys);

/** The nonce of chunk index: the prefix, then the index as 8 bytes big endian. */
QByteArray chunkNonce(const QByteArray& prefix, quint64 index);

/**
 * Writes a version 2 file into a device as its content comes: the header, then a chunk each time 64 KiB of content
 * are there, and the last chunk at finish(). A content whose length is a multiple of 64 KiB ends with an empty last
 * chunk, and an empty content is one. The plain text held is wiped as it goes.
 */
class FileWriter
{
public:
    explicit FileWriter(QIODevice* out);
    ~FileWriter();
    FileWriter(const FileWriter&) = delete;
    FileWriter& operator=(const FileWriter&) = delete;

    /** Makes the keys from the password (Argon2id) and writes the header. */
    bool start(const QString& password, const QByteArray& salt, const QByteArray& prefix,
               std::uint32_t passes = writePasses, std::uint32_t memoryKib = writeMemoryKib);
    /** The same with X already made (tests: the vectors give it). */
    bool startWithX(const QByteArray& x, const QByteArray& salt, const QByteArray& prefix, std::uint32_t passes,
                    std::uint32_t memoryKib);
    bool write(const QByteArray& content);
    bool write(const char* data, qint64 size);
    /** The last chunk; false when it, or anything before it, could not be written. */
    bool finish();
    /** Bytes of the file written so far. */
    qint64 fileBytes() const;
    /** Bytes of content taken so far. */
    qint64 contentBytes() const;

private:
    bool begin(const QByteArray& salt, const QByteArray& prefix, std::uint32_t passes, std::uint32_t memoryKib);
    bool seal(bool last);

    QIODevice* const out;
    Keys keys;
    QByteArray head;
    QByteArray prefix;
    QByteArray buffer;
    quint64 index = 0;
    qint64 written = 0;
    qint64 taken = 0;
    bool started = false;
    bool finished = false;
    bool failed = false;
};

/**
 * Reads a version 2 file from a device as a stream: the header (readHeader), the password (unlock), then the
 * content in the order it was written, opening a chunk at a time. Every rule of 2.4 holds: a chunk that does not
 * open, a flag or a length out of their rules, a file cut before its last chunk or with a byte after it is damaged.
 */
class FileReader
{
public:
    explicit FileReader(QIODevice* in);
    ~FileReader();
    FileReader(const FileReader&) = delete;
    FileReader& operator=(const FileReader&) = delete;

    bool readHeader(Refusal* refusal);
    const Header& header() const;
    /** Argon2id on the password and the check compared in constant time: wrong_password when it differs. */
    bool unlock(const QString& password, Refusal* refusal);
    bool unlockWithX(const QByteArray& x, Refusal* refusal);
    /** Exactly size bytes of content; damaged when the content ends sooner. */
    bool read(char* data, qint64 size, Refusal* refusal);
    bool read(QByteArray* data, qint64 size, Refusal* refusal);
    /** Skips size bytes of content. */
    bool skip(qint64 size, Refusal* refusal);
    /**
     * Whether the content has ended: the last chunk is read and nothing of it is left. Once it has, any byte of the
     * file after the last chunk is damaged.
     */
    bool atEnd(bool* end, Refusal* refusal);
    /** Bytes of the file read so far: for a bar. */
    qint64 fileBytesRead() const;

private:
    bool unlockWithKeys(Refusal* refusal);
    bool nextChunk(Refusal* refusal);
    bool take(char* data, qint64 size);

    QIODevice* const in;
    Header head;
    Keys keys;
    QByteArray plain;
    int at = 0;
    quint64 index = 0;
    qint64 consumed = 0;
    bool headerRead = false;
    bool unlocked = false;
    bool lastSeen = false;
};

// ---- the content (2.5, 4) ----

enum class Kind : std::uint8_t
{
    Meta = 1,
    Identity = 2,
    Profile = 3,
    Avatar = 4,
    Appearance = 5,
    ChatLooks = 6,
    ChatPicture = 7,
    Chat = 8,
    File = 9,
};
constexpr int sectionHeadSize = 10;
/** Bit 0 of a section's flags: a reader that does not know its kind refuses the file as newer. */
constexpr std::uint8_t neededFlag = 0x01;
/** The largest body read of a kind, before it is read (2.5); a chat and a file have none. */
qint64 sectionMax(int kind);
constexpr int lineMax = 256 * 1024;
constexpr int jsonDepthMax = 16;
constexpr qint64 safeInteger = (qint64{1} << 53) - 1;
constexpr int nameMaxBytes = 255;
constexpr int textMaxBytes = 64 * 1024;
constexpr int avatarMaxBytes = 1024 * 1024;
constexpr int blockedMax = 10000;
constexpr int chatLooksMax = 10000;
constexpr int hiddenMax = 10000;
constexpr int reactionsMax = 64;
constexpr int actorsMax = 1000;
constexpr int emojiMaxBytes = 32;
constexpr int soundMaxBytes = 64;
constexpr char format[] = "khandaq-backup";
/** A plain Tox save begins so: four zero bytes and its cookie (4.2). */
QByteArray saveHeader();
/** "png" or "jpeg" by the first bytes; empty for anything else (profile_backup.picture_kind). */
QString pictureKind(const QByteArray& data);
/** A key by its hash (4.7, reactions): the first 16 bytes of SHA-256 over the key in upper case, upper case hex. */
QString hashedKey(const QString& key);

/** The head of a section: its kind, its flags and the length of its body (u64, big endian). */
QByteArray sectionHead(int kind, quint64 length, bool needed = false);
/**
 * JSON as a backup writes it: compact, the keys of an object in the order QJsonObject keeps (sorted), numbers that
 * are whole as integers, strings in UTF-8 with what JSON must escape escaped. Every reader takes it; it is not the
 * reference's byte for byte (whose keys come in the order it gave them), which no reader needs.
 */
QByteArray jsonBytes(const QJsonValue& value);

/**
 * What a restore is given of a content as it reads it, section by section, every rule checked before (section 2.5,
 * 4): the JSON objects already reduced to what this version knows, as the reference's read_* functions give them.
 * A method returns false to stop: the reading ends then, refused with what the visitor put in stop (a code of its
 * own, or damaged when it finds what the rules here cannot see: a save toxcore does not load).
 */
class ContentVisitor
{
public:
    virtual ~ContentVisitor();
    virtual bool meta(const QJsonObject& meta);
    virtual bool identity(const QByteArray& save);
    virtual bool profile(const QJsonObject& profile);
    /** The person's picture and its kind, "png" or "jpeg". */
    virtual bool avatar(const QByteArray& picture, const QString& kind);
    /** The bytes of a .khandaq-appearance file: read as Import appearance reads one. */
    virtual bool appearance(const QByteArray& file);
    /** "chats" of the section: each key a chat's, each value as stored, for Air::Wallpaper::read. */
    virtual bool chatLooks(const QJsonObject& chats);
    virtual bool chatPicture(const QString& key, const QByteArray& jpeg);
    virtual bool chatHeader(const QJsonObject& header);
    virtual bool message(const QJsonObject& message);
    /** The chat's section ended; skipped lines were of a kind a newer version writes. */
    virtual bool chatEnd(int skipped);
    virtual bool fileStart(const QString& sha256, qint64 size);
    virtual bool fileData(const char* data, int size);
    /** The file's bytes hashed to its name. */
    virtual bool fileEnd();
    /** A section of a kind this version does not know, not needed: skipped. */
    virtual void unknownSection(int kind);
    /** After each section, and inside a long one: the bytes of the file read so far. */
    virtual bool progress(qint64 fileBytesRead);

    Refusal stop;
};

/**
 * Reads the content of an unlocked file to its end by every rule of the contract, handing each section to visitor
 * in its order, and checks at the end that the file ends right after its last chunk and that the counts of meta are
 * those of the content. A refusal of the content (newer, damaged) or the visitor's stop gives false.
 */
bool readContent(FileReader& reader, ContentVisitor& visitor, Refusal* refusal);

/** The counts of meta (4.1) as a restore checks them. */
struct Counts
{
    qint64 chats = 0;
    qint64 messages = 0;
    qint64 files = 0;
    qint64 fileBytes = 0;
};

/** The body of meta. */
QByteArray metaBody(qint64 madeMs, const QString& client, const QString& app, const QString& name,
                    const Counts& counts);

} // namespace ProfileBackup

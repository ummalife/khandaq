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

#include "airreplyheads.h"

#include "src/model/air/airmedia.h"
#include "src/model/names/namerules.h"

#include <QChar>
#include <QSet>
#include <QStringList>

#include <algorithm>

namespace {
using Air::QuotedAuthor;
using Air::ReplyMeta;
using Air::ReplyNear;

/** What the clients up to 0.2.98 wrote in place of a name they did not have: en, ru, ar, zh. */
const QStringList& unknownWords()
{
    static const QStringList words = {
        QStringLiteral("Unknown"),
        QStringLiteral("\u041d\u0435\u0438\u0437\u0432\u0435\u0441\u0442\u043d\u043e"),
        QStringLiteral("\u063a\u064a\u0631 \u0645\u0639\u0631\u0648\u0641"),
        QStringLiteral("\u672a\u77e5"),
    };
    return words;
}

/**
 * What a client shows in place of the name of whoever uses it, as names are compared by their look
 * (NAMES.md §5.5): en, ru, ar, zh.
 */
const QSet<QString>& selfWords()
{
    static const QSet<QString> looks = [] {
        const QStringList words = {
            QStringLiteral("You"),
            QStringLiteral("\u0412\u044b"),
            QStringLiteral("\u0623\u0646\u062a"),
            QStringLiteral("\u4f60"),
        };
        QSet<QString> made;
        for (const QString& word : words) {
            made.insert(Names::sharedNameKey(word));
        }
        return made;
    }();
    return looks;
}

/**
 * What the clients write for a photo, a video, a sound, a voice message and a file: en, ru, ar, zh.
 */
const QSet<QString>& fileLabels()
{
    static const QSet<QString> labels = {
        QStringLiteral("Photo"),
        QStringLiteral("Video"),
        QStringLiteral("Audio"),
        QStringLiteral("Voice message"),
        QStringLiteral("File"),
        QStringLiteral("\u0424\u043e\u0442\u043e"),
        QStringLiteral("\u0412\u0438\u0434\u0435\u043e"),
        QStringLiteral("\u0410\u0443\u0434\u0438\u043e"),
        QStringLiteral("\u0413\u043e\u043b\u043e\u0441\u043e\u0432\u043e\u0435 "
                       "\u0441\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435"),
        QStringLiteral("\u0424\u0430\u0439\u043b"),
        QStringLiteral("\u0635\u0648\u0631\u0629"),
        QStringLiteral("\u0641\u064a\u062f\u064a\u0648"),
        QStringLiteral("\u0635\u0648\u062a"),
        QStringLiteral("\u0631\u0633\u0627\u0644\u0629 \u0635\u0648\u062a\u064a\u0629"),
        QStringLiteral("\u0645\u0644\u0641"),
        QStringLiteral("\u7167\u7247"),
        QStringLiteral("\u89c6\u9891"),
        QStringLiteral("\u97f3\u9891"),
        QStringLiteral("\u8bed\u97f3\u6d88\u606f"),
        QStringLiteral("\u6587\u4ef6"),
    };
    return labels;
}

/**
 * The label of an album in one language: how it opens, what it holds ("#" for a number), and what
 * joins the two.
 */
struct AlbumLabel
{
    QString opens;
    QStringList photos;
    QString joins;
    QStringList videos;

    bool says(const QString& words) const
    {
        if (!words.startsWith(opens)) {
            return false;
        }
        const QString holds = words.mid(opens.size());
        const int joint = holds.indexOf(joins);
        return photos.contains(holds) || videos.contains(holds)
               || (joint >= 0 && photos.contains(holds.left(joint))
                   && videos.contains(holds.mid(joint + joins.size())));
    }
};

const QVector<AlbumLabel>& albumLabels()
{
    static const QVector<AlbumLabel> labels = {
        {QStringLiteral("Album: "),
         {QStringLiteral("# photo"), QStringLiteral("# photos")},
         QStringLiteral(", "),
         {QStringLiteral("# video"), QStringLiteral("# videos")}},
        {QStringLiteral("\u0410\u043b\u044c\u0431\u043e\u043c: "), // ru
         {QStringLiteral("# \u0444\u043e\u0442\u043e")},
         QStringLiteral(", "),
         {QStringLiteral("# \u0432\u0438\u0434\u0435\u043e")}},
        {QStringLiteral("\u0623\u0644\u0628\u0648\u0645: "), // ar
         {QStringLiteral("# \u0635\u0648\u0631\u0629"),
          QStringLiteral("\u0635\u0648\u0631\u0629 \u0648\u0627\u062d\u062f\u0629"),
          QStringLiteral("\u0635\u0648\u0631\u062a\u0627\u0646"),
          QStringLiteral("# \u0635\u0648\u0631")},
         QStringLiteral("\u060c "),
         {QStringLiteral("# \u0641\u064a\u062f\u064a\u0648"),
          QStringLiteral("\u0641\u064a\u062f\u064a\u0648 \u0648\u0627\u062d\u062f"),
          QStringLiteral("\u0641\u064a\u062f\u064a\u0648\u0647\u0627\u0646"),
          QStringLiteral("# \u0641\u064a\u062f\u064a\u0648\u0647\u0627\u062a")}},
        {QStringLiteral("\u76f8\u518c\uff1a"), // zh
         {QStringLiteral("# \u5f20\u7167\u7247")},
         QStringLiteral("\uff0c"),
         {QStringLiteral("# \u4e2a\u89c6\u9891")}},
    };
    return labels;
}

/** words with each run of digits, of any writing system, as one "#". */
QString withNumbersHidden(const QString& words)
{
    QString out;
    bool inNumber = false;
    for (const uint codePoint : words.toUcs4()) {
        const bool digit = QChar::category(codePoint) == QChar::Number_DecimalDigit;
        if (!digit) {
            out.append(QString::fromUcs4(&codePoint, 1));
        } else if (!inNumber) {
            out.append(QLatin1Char('#'));
        }
        inNumber = digit;
    }
    return out;
}

/** Whether the words are what a client quotes this file by when it shows no caption. */
bool isNamedBy(const ReplyNear& row, const QString& quoted)
{
    return row.file
           && (Air::quoteSays(quoted, row.fileName) || Air::isFileLabel(quoted)
               || (row.ofAlbum && Air::isAlbumLabel(quoted)));
}

/**
 * The message of that while that head quotes; null for none, for one whose author nobody confirmed,
 * and for a private one, which is not quoted to the group.
 */
const ReplyNear* targetOf(const QVector<ReplyNear>& nearby, const ReplyMeta& head)
{
    QVector<Air::ReplyRow> rows;
    rows.reserve(nearby.size());
    for (const ReplyNear& one : nearby) {
        rows.append(one.row);
    }
    const int found = Air::findReplyTarget(rows, head);
    const ReplyNear* const row = found < 0 ? nullptr : &nearby.at(found);
    return row && row->confirmed && row->toAll ? row : nullptr;
}

/**
 * Whether a head with our key is of a message of ours for certain: it is named by more than its
 * time, by its id in a reply of ours (an id in another is of the device of its author), by its
 * words or, being a file, by its name or a label of a file, in any of the languages. KHANDAQ (B1,
 * docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10): or it was edited since, its words or a
 * picture's caption: only its author edits it.
 */
bool quotesOurs(const QVector<ReplyNear>& nearby, const ReplyMeta& head, bool ourReply)
{
    const ReplyNear* const row = targetOf(nearby, head);
    if (!row || !row->ours) {
        return false;
    }
    return (ourReply && head.localId > 0 && head.localId == row->row.localId)
           || Air::quoteSays(head.words, row->row.words) || isNamedBy(*row, head.words)
           || row->row.wordsEdited;
}

/**
 * The message that a head without an author quotes: it says the words, and nobody else said them to
 * all then; null for none.
 */
const ReplyNear* quotedHere(const QVector<ReplyNear>& nearby, const ReplyMeta& head)
{
    const ReplyNear* const row = targetOf(nearby, head);
    if (!row || !Air::quoteSays(head.words, row->row.words)) {
        return nullptr;
    }
    const bool others =
        std::any_of(nearby.cbegin(), nearby.cend(), [row, &head](const ReplyNear& other) {
            return other.toAll && Air::quoteSays(head.words, other.row.words)
                   && other.authorKey.compare(row->authorKey, Qt::CaseInsensitive) != 0;
        });
    return others ? nullptr : row;
}

QuotedAuthor us()
{
    return QuotedAuthor(QuotedAuthor::Kind::Us, QString(), Air::youTone);
}
} // namespace

namespace Air {

bool isUnknownWord(const QString& name)
{
    const QString clean = Names::sanitizeIncomingName(name);
    const QStringList& words = unknownWords();
    return std::any_of(words.cbegin(), words.cend(), [&clean](const QString& word) {
        return word.compare(clean, Qt::CaseInsensitive) == 0;
    });
}

bool isSelfWord(const QString& name)
{
    return selfWords().contains(Names::sharedNameKey(Names::sanitizeIncomingName(name)));
}

QString carriedName(const QString& name)
{
    return isUnknownWord(name) || isSelfWord(name) ? QString() : Names::cleanIncomingName(name);
}

ReplyMeta sentHead(const ReplyMeta& kept, bool ours)
{
    ReplyMeta sent = kept;
    if (isUnknownWord(kept.authorName) && !ours) {
        sent.authorKey.clear();
    }
    sent.authorName = carriedName(kept.authorName);
    return sent;
}

QString quotedName(const QString& shown, const QString& alias, const QString& key,
                   const QString& label)
{
    const QString name = Names::withoutKeySuffix(shown, key);
    const bool given = !alias.isEmpty() && name == Names::sanitizeIncomingName(alias);
    return isSelfWord(name) && !given ? label : shown;
}

bool isEndOfKey(const QString& end, const QString& key)
{
    return !end.isEmpty()
           && (end == keyTail(key) || end.compare(key, Qt::CaseInsensitive) == 0);
}

bool isFileLabel(const QString& words)
{
    return fileLabels().contains(replyOneLine(words));
}

bool isAlbumLabel(const QString& words)
{
    const QString said = withNumbersHidden(replyOneLine(words));
    const QVector<AlbumLabel>& labels = albumLabels();
    return std::any_of(labels.cbegin(), labels.cend(),
                       [&said](const AlbumLabel& label) { return label.says(said); });
}

QuotedAuthor::QuotedAuthor(Kind kind_, const QString& name_, int tone_)
    : kind{kind_}
    , name{name_}
    , tone{tone_}
{
}

bool QuotedAuthor::operator==(const QuotedAuthor& other) const
{
    return kind == other.kind && name == other.name && tone == other.tone;
}

bool QuotedAuthor::operator!=(const QuotedAuthor& other) const
{
    return !(*this == other);
}

QuotedAuthor quotedAuthor(const ReplyMeta& head, const ReplyChat& chat, bool ourReply)
{
    using Kind = QuotedAuthor::Kind;
    if (isUnknownWord(head.authorName)) {
        return QuotedAuthor();
    }
    const QString tail = head.authorKey.trimmed().toUpper();
    if (tail.isEmpty() && Names::sanitizeIncomingName(head.authorName).isEmpty()) {
        const QVector<ReplyNear> nearby = chat.nearby();
        const ReplyNear* const row = quotedHere(nearby, head);
        if (!row) {
            return QuotedAuthor(Kind::Unconfirmed);
        }
        return row->ours ? us() : QuotedAuthor(Kind::Person, row->name, toneIndex(row->authorKey));
    }
    if (!tail.isEmpty() && chat.isOurs(tail)) {
        if (quotesOurs(chat.nearby(), head, ourReply)) {
            return us();
        }
    } else if (!tail.isEmpty()) {
        const QuotedAuthor person = chat.personOf(tail);
        if (person.kind == Kind::Person) {
            return person;
        }
    }
    // The chat knows no more of the author than the name that came.
    const QString name = carriedName(head.authorName);
    return QuotedAuthor(name.isEmpty() ? Kind::Unknown : Kind::Header, name);
}

QString quotedWordsNow(const ReplyMeta& head, const QVector<ReplyNear>& nearby,
                       const std::function<bool(qint64 fromMs, qint64 toMs)>& deletedWithin)
{
    if (head.timeMs <= 0) {
        return QString();
    }
    const ReplyNear* const row = targetOf(nearby, head);
    if (!row || isNamedBy(*row, head.words)) {
        return QString();
    }
    if (row->row.words.isEmpty()) {
        // A picture that shows no caption now, whose caption was saved empty.
        const bool gone = row->ofAlbum ? row->albumHasCaption
                                       : deletedWithin(row->timeMs, row->timeMs + captionWindowMs);
        return !row->pictureLabel.isEmpty() && gone ? row->pictureLabel : QString();
    }
    return row->row.wordsEdited && !quoteSays(head.words, row->row.words) ? row->row.words
                                                                          : QString();
}

} // namespace Air

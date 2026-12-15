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

#include "airpreferences.h"

#include <QDir>
#include <QFileInfo>
#include <QLocale>

namespace Air {

AttachmentMode attachmentMode(bool autoSave, qint64 maxSize)
{
    if (!autoSave) {
        return AttachmentMode::Never;
    }
    return maxSize > 0 ? AttachmentMode::Small : AttachmentMode::Always;
}

AttachmentRule attachmentRule(AttachmentMode mode, qint64 previousMaxSize)
{
    AttachmentRule rule;
    switch (mode) {
    case AttachmentMode::Always:
        rule.autoSave = true;
        rule.maxSize = 0;
        break;
    case AttachmentMode::Small:
        rule.autoSave = true;
        rule.maxSize = previousMaxSize > 0 ? previousMaxSize : smallAttachmentDefault;
        break;
    case AttachmentMode::Never:
        // The limit stays for the day Small is chosen again.
        rule.autoSave = false;
        rule.maxSize = previousMaxSize > 0 ? previousMaxSize : 0;
        break;
    }
    return rule;
}

AttachmentRule attachmentRuleAtUpdate(bool autoSave, qint64 maxSize)
{
    AttachmentRule rule;
    rule.autoSave = true;
    // Always takes every file already; any other choice takes them up to the default at least.
    rule.maxSize = autoSave && maxSize <= 0 ? 0 : qMax(maxSize, smallAttachmentDefault);
    return rule;
}

QString autoAcceptFolder(const QString& contactFolder, bool autoSave, const QString& globalFolder,
                         const QString& downloads, qint64 maxSize, qint64 fileSize)
{
    if (maxSize > 0 && fileSize > maxSize) {
        return QString();
    }
    if (!contactFolder.isEmpty()) {
        return contactFolder;
    }
    if (!autoSave) {
        return QString();
    }
    return globalFolder.isEmpty() ? downloads : globalFolder;
}

QString saveQuestionFolder(const QString& globalFolder, const QString& downloads,
                           const QString& home,
                           const std::function<bool(const QString&)>& isFolder)
{
    if (!globalFolder.isEmpty() && isFolder(globalFolder)) {
        return globalFolder;
    }
    if (!downloads.isEmpty() && isFolder(downloads)) {
        return downloads;
    }
    return home;
}

QString saveQuestionPath(const QString& folder, const QString& fileName)
{
    const QString name = QFileInfo(fileName).fileName();
    if (name.isEmpty() || name == QLatin1String(".") || name == QLatin1String("..")) {
        return folder;
    }
    return QDir(folder).filePath(name);
}

QString folderLabel(const QString& folder, const QString& downloads, const QString& downloadsName,
                    const QString& home, bool tildeForHome)
{
    const QString chosen = QDir::cleanPath(folder);
    if (folder.isEmpty() || chosen == QDir::cleanPath(downloads)) {
        return downloadsName;
    }
    const QString base = home.isEmpty() ? QString() : QDir::cleanPath(home);
    QString shown = chosen;
    if (tildeForHome && !base.isEmpty() && base != QLatin1String("/")
        && (chosen == base || chosen.startsWith(base + QLatin1Char('/')))) {
        shown = QLatin1Char('~') + chosen.mid(base.length());
    }
    return QDir::toNativeSeparators(shown);
}

QStringList hiddenKeys(const QStringList& stored)
{
    QStringList keys;
    for (const QString& entry : stored) {
        const QString key = entry.trimmed().toUpper();
        if (!key.isEmpty() && !keys.contains(key)) {
            keys.append(key);
        }
    }
    return keys;
}

QStringList withoutHiddenKey(const QStringList& stored, const QString& key)
{
    const QString wanted = key.trimmed().toUpper();
    QStringList kept;
    for (const QString& entry : stored) {
        if (entry.trimmed().toUpper() != wanted) {
            kept.append(entry);
        }
    }
    return kept;
}

namespace {
/**
 * Whether a tag, lowercase with "-", begins with one of the space-separated prefixes of the
 * generated list: is one, or is one followed by "-" and more subtags ("pa-arab-pk" begins with
 * "pa-arab", "pa-arabic" does not).
 */
bool beginsWithOneOf(const QString& tag, const char* prefixes)
{
    for (const char* start = prefixes; *start != '\0';) {
        const char* end = start;
        while (*end != '\0' && *end != ' ') {
            ++end;
        }
        const int length = static_cast<int>(end - start);
        if (length > 0 && tag.startsWith(QLatin1String(start, length))
            && (tag.size() == length || tag.at(length) == QLatin1Char('-'))) {
            return true;
        }
        start = *end == ' ' ? end + 1 : end;
    }
    return false;
}
} // namespace

const AirLanguageList::Language* listedLanguage(const QString& tag)
{
    // KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): the rule of the system's language over the
    // tags of the generated list, not the first subtag: "pa-IN" (Gurmukhi) is not pa_PK, Punjabi in
    // Shahmukhi; "ku-Arab-IQ" (Windows' Central Kurdish) is not ku, Kurmanji. "ru-RU", "zh-Hant-TW",
    // "pt_BR" and the desktop's own codes (zh_CN, pa_PK) read as before.
    const QString wanted = tag.trimmed().toLower().replace(QLatin1Char('_'), QLatin1Char('-'));
    if (wanted.isEmpty()) {
        return nullptr;
    }
    for (const AirLanguageList::Language& entry : AirLanguageList::LANGUAGES) {
        if (beginsWithOneOf(wanted, entry.systemTags)
            && !beginsWithOneOf(wanted, entry.notSystemTags)) {
            return &entry;
        }
    }
    return nullptr;
}

QString tokenLanguage(const QString& locale)
{
    const AirLanguageList::Language* const language = listedLanguage(locale);
    return language ? QString::fromLatin1(language->code).section(QLatin1Char('_'), 0, 0)
                    : QString();
}

QStringList interfaceLanguages()
{
    // KHANDAQ (task 25, batch 0): offered.json through the generated list; the translations the
    // build carries come from the same file (translations/languages.cmake). The other translations
    // of qTox stay in the repository unbuilt.
    QStringList offered;
    for (const char* const code : AirLanguageList::OFFERED) {
        offered.append(QString::fromLatin1(code));
    }
    return offered;
}

QString languageInEffect(const QString& choice, const QStringList& systemLanguages)
{
    return languageInEffect(choice, systemLanguages, interfaceLanguages());
}

QString languageInEffect(const QString& choice, const QStringList& systemLanguages,
                         const QStringList& offered)
{
    if (offered.contains(choice)) {
        return choice;
    }
    for (const QString& tag : systemLanguages) {
        // Every Chinese reads the Chinese of the translation, as on the phones; Portuguese of
        // Portugal reads the Brazilian one of the set. A tag names one language of the set at
        // most (gen_language_lists.py refuses tags that name two).
        const AirLanguageList::Language* const language = listedLanguage(tag);
        if (language && offered.contains(QLatin1String(language->code))) {
            return QString::fromLatin1(language->code);
        }
    }
    return QStringLiteral("en");
}

bool followsSystemLanguage(const QString& choice)
{
    return !interfaceLanguages().contains(choice);
}

QString languageName(const QString& locale)
{
    // KHANDAQ (task 25, batch 0): the names the site gives the languages of the set. Qt names some
    // in English (en as "American English") or with a country nobody chose (es as "español de
    // España"); a language outside the set, never offered, is named as Qt names it.
    if (const AirLanguageList::Language* const language = listedLanguage(locale)) {
        return QString::fromUtf16(language->native);
    }
    const QString name = QLocale(locale).nativeLanguageName();
    if (name.isEmpty()) {
        return locale;
    }
    // A language names itself with a capital where its script has one ("Deutsch", not "deutsch").
    return QLocale(locale).toUpper(name.left(1)) + name.mid(1);
}

QString wireLanguage(const QString& language)
{
    const QString base =
        language.section(QLatin1Char('-'), 0, 0).section(QLatin1Char('_'), 0, 0).toLower();
    for (const char* const read : {"en", "ru", "ar", "zh"}) {
        if (base == QLatin1String(read)) {
            return base;
        }
    }
    return QStringLiteral("en");
}

bool rightToLeft(const QString& locale, const QString& translatedDirection)
{
    if (const AirLanguageList::Language* const language = listedLanguage(locale)) {
        return language->rightToLeft;
    }
    return translatedDirection == QLatin1String("RTL");
}

} // namespace Air

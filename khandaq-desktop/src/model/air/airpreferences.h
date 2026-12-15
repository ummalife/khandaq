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

#include "src/model/air/airlanguagelist.h"

#include <QString>
#include <QStringList>

#include <functional>

// ---- Settings (E18): the rules behind the choices the settings page offers ----------------------

namespace Air {

/** Download attachments, as three choices (DESIGN.md, "Settings on the phone"). */
enum class AttachmentMode
{
    /** Every file a contact sends is saved by itself. */
    Always,
    /** Files up to a size are saved by themselves; bigger ones wait for Accept. */
    Small,
    /** Every file waits for Accept in the chat. */
    Never,
};

/** Bytes in a megabyte: sizes count in thousands, as on the phones. */
constexpr qint64 bytesPerMegabyte = 1000 * 1000;
/**
 * The size Small starts from when no limit was set before, and the limit of a new installation:
 * 200 MB, the most the phones fetch by themselves (0.2.57).
 */
constexpr qint64 smallAttachmentDefault = 200 * bytesPerMegabyte;
/** The largest limit the field takes, in megabytes. */
constexpr int smallAttachmentMaxMegabytes = 4000;
/** The smallest limit the field takes, in megabytes. */
constexpr int smallAttachmentMinMegabytes = 1;
/**
 * KHANDAQ (SET-10, docs/LARGE-FILES.md section 2, vectors downloadChoice): a computer's choices from least to most,
 * Never, Small files, Always, as the settings page shows them (K5).
 */
constexpr AttachmentMode attachmentModesInOrder[] = {AttachmentMode::Never, AttachmentMode::Small,
                                                     AttachmentMode::Always};
/**
 * Whether a new installation saves the files contacts send by itself: yes, up to
 * smallAttachmentDefault (Small, 200 MB); a bigger one waits for Accept in the chat. The owner
 * chose "every file waits for Accept" on 2026-11-13 and reversed it on 2026-11-16: files download
 * by themselves by default on every platform, and the person can switch it off in the settings.
 * Settings reads this only when it holds no choice yet, so a profile that already chose keeps its
 * choice, apart from the one raise of attachmentRuleAtUpdate.
 */
constexpr bool autoSaveDefault = true;

/** The settings behind a choice: whether files are saved by themselves, and up to what size. */
struct AttachmentRule
{
    bool autoSave = true;
    /** 0 means no limit. */
    qint64 maxSize = 0;
};

/** The choice the stored settings make. */
AttachmentMode attachmentMode(bool autoSave, qint64 maxSize);
/**
 * The settings for a choice. Small keeps a limit set before (previousMaxSize) and starts from
 * smallAttachmentDefault without one.
 */
AttachmentRule attachmentRule(AttachmentMode mode, qint64 previousMaxSize);

/**
 * The rule an installation that ran before gets once, at its first start of 0.2.57 (the owner's
 * decision of 2026-11-16: turn it on once for those who have the app already): files download by
 * themselves up to smallAttachmentDefault at least. Always stays Always and a larger limit stays.
 * Settings marks the installation then, so whatever the person chooses afterwards is kept.
 */
AttachmentRule attachmentRuleAtUpdate(bool autoSave, qint64 maxSize);

/**
 * Where a file a contact sends is saved by itself, or an empty string when it waits for Accept.
 * A folder chosen for the contact takes every file within the size limit; the folder of the
 * settings, else downloads, takes them only while files are saved by themselves (autoSave).
 */
QString autoAcceptFolder(const QString& contactFolder, bool autoSave, const QString& globalFolder,
                         const QString& downloads, qint64 maxSize, qint64 fileSize);
/**
 * The folder the question where to save a file opens in, after Accept: the folder of the settings
 * while it is one (isFolder), else downloads while it is one, else home. A setting left empty or a
 * folder that is gone opened the question in the folder the app runs in, which is the root of the
 * disk for an app started from the macOS Finder, where nothing can be written.
 */
QString saveQuestionFolder(const QString& globalFolder, const QString& downloads,
                           const QString& home,
                           const std::function<bool(const QString&)>& isFolder);
/**
 * KHANDAQ (15.12.2026): the place that question suggests for a file that comes: in folder
 * (saveQuestionFolder), under the last part of the name its sender gave, so that it opens in that
 * folder whatever path the name holds; folder itself, with no name, for a name with no last part
 * of its own (empty, ".", "..", or one that ends in "/").
 */
QString saveQuestionPath(const QString& folder, const QString& fileName);
/**
 * How the page says the folder files are saved to: downloadsName (the name of the downloads folder
 * in the language of the interface) when it is that folder or none is chosen, else its path, the
 * home folder written as ~ where tildeForHome says the system writes it so.
 */
QString folderLabel(const QString& folder, const QString& downloads, const QString& downloadsName,
                    const QString& home, bool tildeForHome);

/**
 * The keys whose messages this profile keeps and does not show in any group (Hide their messages
 * in a group dossier, docs/DESIGN-group-mentions-hidden.md section 3), as Settings > Privacy lists
 * them: each once, in upper case as toxcore gives a key, in the order they were hidden, without
 * the blank lines the old free-text field of the list could leave.
 */
QStringList hiddenKeys(const QStringList& stored);
/** The list with key shown again: every entry that holds it goes, however it was spaced. */
QStringList withoutHiddenKey(const QStringList& stored, const QString& key);

/**
 * KHANDAQ (task 25, batch 0): the language of the set (tools/site-i18n/languages.json, through the
 * generated airlanguagelist.h) that a language tag or a locale name is in: "fa", "fa_IR", "pt-BR"
 * read as their language, any Chinese as zh_CN; nullptr for a language outside the set.
 * KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): by the rule of the system's language: the tag,
 * whatever its case and "_" or "-", is one of the language's systemTags or begins with one and a
 * "-", and begins with none of its notSystemTags. "pa_PK", "pa-Arab-PK" and "pnb" are Punjabi in
 * Shahmukhi (pa_PK); "pa", "pa_IN" and "pa-Guru" (Gurmukhi) are none; "ku-Arab-IQ" (Central
 * Kurdish) is not Kurmanji, "sd-Deva" not the Sindhi of the set.
 */
const AirLanguageList::Language* listedLanguage(const QString& tag);
/**
 * KHANDAQ (09.12.2026): the language of the set a locale name or a desktop code is in, as the
 * generated tables of the design tokens name it (AirTokens::themeNameLanguages,
 * naskhFirstLanguages): the language of its desktop code, zh_CN as "zh", pa_PK (pnb) as "pa".
 * Empty outside the set: a Gurmukhi "pa_IN" names no column of those tables.
 */
QString tokenLanguage(const QString& locale);
/**
 * The languages the interface offers, as the desktop names them (Chinese is zh_CN), in the order the
 * list shows them after Match system: those of tools/app-languages/offered.json for the desktop, in
 * the owner's order of the set (task 25, batch 0; before, task 19C, SET-07). A language enters
 * offered.json only once check_app_languages.py finds it whole here.
 */
QStringList interfaceLanguages();
/**
 * KHANDAQ (task 19C, SET-07): the language the interface speaks for a choice. A language the list
 * offers is itself; Match system (no choice) and a language the list no longer offers take the
 * first of the system's languages, most wanted first, that the list has, and English when it has
 * none of them. A system language is read by the rule of the system's language (listedLanguage,
 * docs/APP-LANGUAGES.md 2.1): any Chinese is zh_CN, pt_BR and pt_PT are pt, pa-PK is pa_PK and
 * Gurmukhi Punjabi is none.
 */
QString languageInEffect(const QString& choice, const QStringList& systemLanguages);
/**
 * The same for the languages offered, as the desktop names them (interfaceLanguages() in the app;
 * a test gives its own, as tools/app-languages/system_language_vectors.json does).
 */
QString languageInEffect(const QString& choice, const QStringList& systemLanguages,
                         const QStringList& offered);
/** Whether a choice follows the system: Match system, or a language the list no longer offers. */
bool followsSystemLanguage(const QString& choice);
/**
 * A language named in itself (Russian in Cyrillic, Arabic in Arabic), as the list shows it: the
 * "native" name of tools/site-i18n/languages.json, as the site names it; no two languages of the
 * list read the same. A language outside the set is named as Qt names it in itself.
 */
QString languageName(const QString& locale);
/**
 * KHANDAQ (task 25, batch 0): whether the language is written right to left, by the "dir" of
 * tools/site-i18n/languages.json, whether or not its translation is whole; for a language outside
 * the set, whether its translation says "RTL" (`translatedDirection`).
 */
bool rightToLeft(const QString& locale, const QString& translatedDirection);
/**
 * KHANDAQ (task 25, batch 0, decision 5 of docs/APP-LANGUAGES.md): the language of the words a
 * writer whose interface speaks `language` puts on the wire, as a forward's line or a reply's label
 * of a file: its own when it is one of the languages every client out there reads ("en", "ru",
 * "ar", "zh": tools/replies WIRE_LANGUAGES; any Chinese is "zh"), "en" otherwise.
 */
QString wireLanguage(const QString& language);

} // namespace Air

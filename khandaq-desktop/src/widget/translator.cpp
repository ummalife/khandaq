/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/


#include "translator.h"
#include "src/model/air/airpreferences.h"
#include "src/widget/air/airsystemwords.h"
#include <QApplication>
#include <QDebug>
#include <QLibraryInfo>
#include <QLocale>
#include <QMutexLocker>
#include <QString>
#include <QTranslator>
#include <algorithm>

QTranslator* Translator::core_translator{nullptr};
QTranslator* Translator::app_translator{nullptr};
QVector<std::shared_ptr<Translator::Callback>> Translator::callbacks;
QMutex Translator::lock;
QString Translator::language;
QMutex Translator::languageLock;

/**
 * @brief Loads the translations according to the settings or locale.
 *
 * KHANDAQ (09.12.2026): then calls the handlers registered when the pass begins, in their order,
 * without holding the lock. A handler may make or remove what has handlers of its own, and change
 * the language again: ChatForm::retranslateUi rebuilds the rows of its tray, and each new row
 * registers its handler. Under the lock that locked it a second time on the same thread, and the
 * window froze for good (a change to Arabic or Persian with a message in transit, whose time took
 * other digits). A handler unregistered during the pass is not called after that:
 * its owner may be gone. One registered during the pass is not called in it: the language, its
 * locale and its direction are in force before the first handler runs, so a widget made then sets
 * its words in the new language as it is made, as every widget does whenever it is made.
 */
void Translator::translate(const QString& localeName)
{
    const QVector<std::shared_ptr<Callback>> pass = load(localeName);
    for (const std::shared_ptr<Callback>& callback : pass) {
        if (isRegistered(*callback)) {
            // The pass holds the handler: it may unregister itself while it runs.
            callback->retranslate();
        }
    }
}

/**
 * @brief Installs the translations and the direction of a language, under the lock.
 * @return The handlers registered now, for the pass of translate().
 */
QVector<std::shared_ptr<Translator::Callback>> Translator::load(const QString& localeName)
{
    QMutexLocker locker{&lock};

    // KHANDAQ (09.12.2026): Qt's own words on our screens (a text's menu, OK and Cancel) in ours.
    AirSystemWords::install();

    if (!core_translator)
        core_translator = new QTranslator();

    if (!app_translator)
        app_translator = new QTranslator();

    // Remove old translations
    QCoreApplication::removeTranslator(core_translator);
    QApplication::removeTranslator(app_translator);

    // Load translations
    QString locale = localeName.isEmpty() ? QLocale::system().name().section('_', 0, 0) : localeName;
    {
        QMutexLocker languageLocker{&languageLock};
        language = locale;
    }

    if (core_translator->load(locale, ":translations/")) {
        qDebug() << "Loaded translation" << locale;

        // System menu translation
        QString s_locale = "qt_" + locale;
        QString location = QLibraryInfo::location(QLibraryInfo::TranslationsPath);
        if (app_translator->load(s_locale, location)) {
            QApplication::installTranslator(app_translator);
            qDebug() << "System translation loaded" << locale;
        } else {
            qDebug() << "System translation not loaded" << locale;
        }

        // Application translation
        QCoreApplication::installTranslator(core_translator);
    } else {
        qDebug() << "Error loading translation" << locale;
    }

    // After the language is changed from RTL to LTR, the layout direction isn't
    // always restored
    const QString direction =
        QApplication::tr("LTR", "Translate this string to the string 'RTL' in"
                                " right-to-left languages (for example Hebrew and"
                                " Arabic) to get proper widget layout");

    // KHANDAQ (task 25, batch 0): a language of the set is mirrored by its "dir" in
    // tools/site-i18n/languages.json, so a right-to-left language reads right to left even where
    // its translation is not whole; the translated word decides only outside the set.
    QGuiApplication::setLayoutDirection(Air::rightToLeft(locale, direction) ? Qt::RightToLeft
                                                                             : Qt::LeftToRight);

    return callbacks;
}

bool Translator::isRegistered(const Callback& callback)
{
    QMutexLocker locker{&lock};
    return callback.registered;
}

QLocale Translator::locale()
{
    QMutexLocker languageLocker{&languageLock};
    return language.isEmpty() ? QLocale() : QLocale(language);
}

/**
 * @brief Register a function to be called when the UI needs to be retranslated.
 * @param f Function, wich will called.
 * @param owner Widget to retanslate.
 */
void Translator::registerHandler(const std::function<void()>& f, void* owner)
{
    QMutexLocker locker{&lock};
    callbacks.push_back(std::make_shared<Callback>(Callback{owner, f, true}));
}

/**
 * @brief Unregisters all handlers of an owner.
 * @param owner Owner to unregister.
 */
void Translator::unregister(void* owner)
{
    QMutexLocker locker{&lock};
    for (const std::shared_ptr<Callback>& callback : callbacks) {
        if (callback->owner == owner) {
            callback->registered = false;
        }
    }
    callbacks.erase(std::remove_if(begin(callbacks), end(callbacks),
                                   [=](const std::shared_ptr<Callback>& c) {
                                       return c->owner == owner;
                                   }),
                    end(callbacks));
}

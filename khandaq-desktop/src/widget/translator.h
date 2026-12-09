/*
    Copyright © 2015-2019 by The qTox Project Contributors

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


#pragma once

#include <QLocale>
#include <QMutex>
#include <QPair>
#include <QVector>
#include <functional>
#include <memory>

class QTranslator;

class Translator
{
public:
    static void translate(const QString& localeName);
    /**
     * The locale of the language the interface speaks now: the one translate() loaded, or the
     * default locale before the first call.
     */
    static QLocale locale();
    static void registerHandler(const std::function<void()>& f, void* owner);
    static void unregister(void* owner);

private:
    /** A handler of an owner, as registerHandler() took it. */
    struct Callback
    {
        void* owner;
        std::function<void()> retranslate;
        /** Until unregister() takes it out: a pass of translate() under way skips it then. */
        bool registered;
    };
    static QVector<std::shared_ptr<Callback>> callbacks;
    /** Guards callbacks, the flag of each and the translators; never held over a handler. */
    static QMutex lock;
    static QVector<std::shared_ptr<Callback>> load(const QString& localeName);
    static bool isRegistered(const Callback& callback);
    /**
     * The language translate() loaded last. It has a lock of its own: locale() may be asked while
     * translate() holds lock.
     */
    static QString language;
    static QMutex languageLock;
    static QTranslator* core_translator;
    static QTranslator* app_translator;
};

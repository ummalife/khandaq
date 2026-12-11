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

#include <QPointer>
#include <QString>
#include <QTimer>
#include <QMargins>
#include <QVector>
#include <QWidget>

#include <functional>

class AirButton;
class QAbstractButton;
class AirCallBand;
class AirSecretField;
class LockSession;
class QGridLayout;
class QLabel;
class QVariantAnimation;

/**
 * KHANDAQ (task 18, D2; docs/DESIGN-spaces.md 7): the lock screen over a window. The wordmark, the cells of a PIN
 * of 4 or 6 digits or the field of a password, the keypad, "Forgot PIN?" and the wait when there is one; no name,
 * avatar, count or space, as it cannot know whose it will be. It is drawn in the default palette on the lock ground,
 * by the system's light or dark and never by the open profile's theme.
 *
 * Keys: the digits of the number row and the numeric keypad and the digits of 5.2, Backspace, Enter for a
 * password, Escape clears. Every wrong try gets the same words and the same shake (none with reduced motion), and
 * none comes earlier than LockSession::minimumAnswerMs. The keypad keeps its order from right to left. A screen
 * reader hears the prompt, "n of 6 entered", the refusal and the wait, never a space.
 */
class AirLockScreen final : public QWidget
{
    Q_OBJECT
public:
    /** Checks the profile's password; empty when the profile has none. */
    using PasswordCheck = std::function<bool(const QString&)>;

    AirLockScreen(QWidget* window, LockSession& session, PasswordCheck profilePassword);
    ~AirLockScreen() override;

    /** Over the whole window, in front of everything in it, the focus in its field. */
    void open();
    /** Whether the keys take input: not during a wait or while an attempt waits for its answer. */
    bool takesInput() const;
    /** What the cells show, for a test: how many digits are typed. */
    int typedCount() const;
    /** The words under the field: the refusal or the wait. */
    QString statusText() const;
    /**
     * Whether object is the screen, a dialog it opened, or inside one of them (the menu of a field included): what
     * the cover over the window lets take input (LockCover).
     */
    bool holds(const QObject* object) const;
    /** The dialogs it opened that are still there, the oldest first. */
    QVector<QWidget*> openDialogs() const;

    /**
     * KHANDAQ (task 18, D4b; DESIGN-spaces.md 9.4): the call of lead, the band of a chat, shown over the lock while it
     * rings or goes on, with its buttons, in the lock's colours; showName at the level of the profile. Null for none.
     */
    void showCall(AirCallBand* lead, bool showName);

    /** KHANDAQ (task 18, D3): the words of every wrong try, with what is left from n = 7 when erasing is on. */
    static QString wrongWords(bool password, int remaining);
    /** "Too many tries. Try again in m:ss.", in the app's numerals. */
    static QString waitWords(qint64 seconds);
    /**
     * KHANDAQ (K5, X-2; DESIGN-spaces.md 7.3): a wait and the tries left after it, the sentence of each, when the lock
     * says them (remaining 0 or more), as the lock screen keeps them for the whole wait.
     */
    static QString waitWords(qint64 seconds, int remaining);

signals:
    /**
     * A right PIN, password or recovery key opened slot (0 the main space). withoutPin: a recovery key or the
     * profile's password opened it, and a new PIN is to be set (11).
     */
    void unlocked(int slot, bool withoutPin);
    /** The tenth wrong try in a row with erasing on (section 6), or Erase everything held from "Forgot PIN?" (11). */
    void eraseDue();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;

private:
    void build();
    void retranslate();
    void typeDigit(char digit);
    void eraseDigit();
    void clearInput();
    void submit();
    void refreshCells();
    void setTakesInput(bool takes);
    void showWrong(int remaining, qint64 wait);
    void startWait(qint64 seconds);
    void tick();
    void shake();
    void say(const QString& words, bool problem);
    /**
     * KHANDAQ (task 18): the wordmark, the prompt and the status in the lock's colours, whatever the window under the
     * lock gives its labels; again at each change of theme, which clears the sheets under the window.
     */
    void paintWords();
    /**
     * KHANDAQ (task 18): the column in the height of the window, the least one of the app (420 px) included: smaller
     * keys and gaps as far as it takes; again when the window, the status or a call changes it.
     */
    void fitColumn();
    void takeColumnStep(int step);
    void askForgot();
    void askRecovery();
    void askProfilePassword();
    void askErase();
    void keep(QWidget* dialog);

    LockSession& session;
    PasswordCheck profilePassword;
    int length = 0;
    QString typed;
    bool input = true;
    qint64 waitEnds = 0;
    int ticks = 0;
    QTimer waitTimer;
    QLabel* wordmark = nullptr;
    QLabel* prompt = nullptr;
    QWidget* cells = nullptr;
    AirSecretField* field = nullptr;
    QLabel* status = nullptr;
    QWidget* keypad = nullptr;
    QVector<QAbstractButton*> keys;
    /** The margins the style gives the column and the keypad, which the roomiest step keeps. */
    QMargins columnMargins;
    QMargins keypadMargins;
    AirButton* forgot = nullptr;
    QWidget* shaken = nullptr;
    QPointer<QVariantAnimation> shaking;
    QVector<QPointer<QWidget>> dialogs;
    /** The attempt under way is the profile's password. */
    bool byProfilePassword = false;
    /** What the status says is a refusal or a wait, in the lock's danger colour. */
    bool saysProblem = false;
    class CallStrip;
    CallStrip* call = nullptr;
};

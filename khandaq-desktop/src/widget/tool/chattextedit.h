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

#pragma once

#include <QTextEdit>

#include <functional>

class ChatTextEdit final : public QTextEdit
{
    Q_OBJECT
public:
    explicit ChatTextEdit(QWidget* parent = nullptr);
    ~ChatTextEdit();
    void setLastMessage(QString lm);
    void sendKeyEvent(QKeyEvent* event);
    /**
     * Up in an empty field asks handler first: it may put a message that has not left yet back
     * into the field to edit, and returns whether it did. Otherwise the last text comes back.
     */
    void setEditLastHandler(std::function<bool()> handler);
    /**
     * KHANDAQ (parity 28.11.2026, Android #238): whether the field holds nothing but white space,
     * read from its start up to the first char that is not; the handlers of each key asked the
     * whole text for that.
     */
    bool isBlank() const;
    /**
     * KHANDAQ (parity 28.11.2026): the first length chars of toPlainText(), read without the rest
     * of the text; all of it when it is shorter.
     */
    QString textStart(int length) const;

    /** What a paste brings into the field, in the order it is tried. */
    enum class PasteKind
    {
        /** Files of this computer: they are sent, as when they are dropped. */
        Files,
        /** The text, inserted as typed; also what a paste with nothing else comes to. */
        Text,
        /** A picture with no text beside it, or only its address, offered to be sent. */
        Image,
    };
    /**
     * Files when the paste holds files of this computer, then any text that is more than spaces
     * and line breaks, and a picture only when there is no such text. A text that is only a web,
     * file or data address beside a picture is the picture's when the html of the paste shows
     * only pictures, as a browser's Copy image puts it. hasImage is false where no picture is
     * taken: nothing then connects to pasteImage.
     */
    static PasteKind pasteKind(bool hasLocalFiles, const QString& text, bool hasImage,
                               const QString& html = QString());

signals:
    void enterPressed();
    void escapePressed();
    void tabPressed();
    void keyPressed();
    void pasteImage(const QPixmap& pixmap);
    void pasteFiles(const QStringList& paths);

protected:
    void keyPressEvent(QKeyEvent* event) final;
    void insertFromMimeData(const QMimeData* source) override;
    void resizeEvent(QResizeEvent* event) final;
    /**
     * KHANDAQ (task 16, design/DESIGN.md "Typography"): a new font, the type of message text at the message size,
     * reaches the placeholder too and the height of the field.
     */
    void changeEvent(QEvent* event) final;

private:
    void updateHeightForContent();
    /**
     * KHANDAQ (task 27, docs/DESIGN-emoji.md): a removed emoji typed with the system's emoji picker or
     * pasted does not stay in the field: the text becomes EmojiRules::typed of it, the caret where it
     * was. Not while an input method composes.
     */
    void keepTypedEmoji();
    bool tryHandlePaste(const QMimeData* mimeData);

private:
    QString lastMessage;
    std::function<bool()> editLast;
};

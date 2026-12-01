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

#include <QLabel>

#include <functional>

class QLineEdit;

class CroppingLabel : public QLabel
{
    Q_OBJECT
public:
    explicit CroppingLabel(QWidget* parent = nullptr);
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.3): what an edit must pass to be finished. While the
     * text fails it, Enter keeps the edit open, and leaving the field drops the edit as Esc does;
     * no check, every edit finishes.
     */
    void setEditCheck(std::function<bool(const QString&)> passes);

public slots:
    void editBegin();
    void setEditable(bool editable);
    void setElideMode(Qt::TextElideMode elide);

    QString fullText();

public slots:
    void setText(const QString& text);
    void setPlaceholderText(const QString& text);
    void minimizeMaximumWidth();

signals:
    void editFinished(const QString& newText);
    void editRemoved();
    /** KHANDAQ (names, 30.11.2026): the person changed the text being edited. */
    void editTextChanged(const QString& text);
    /** KHANDAQ (names, 30.11.2026): Enter on a text the edit check refuses kept the edit open. */
    void editRefused();
    void clicked();

protected:
    void paintEvent(QPaintEvent* paintEvent) override;
    void setElidedText();
    void hideTextEdit();
    void showTextEdit();
    void resizeEvent(QResizeEvent* ev) final;
    QSize sizeHint() const final;
    QSize minimumSizeHint() const final;
    void mouseReleaseEvent(QMouseEvent* e) final;

private slots:
    void editingFinished();

private:
    QString origText;
    QLineEdit* textEdit;
    bool blockPaintEvents;
    bool editable;
    Qt::TextElideMode elideMode;
    std::function<bool(const QString&)> editCheck;
};

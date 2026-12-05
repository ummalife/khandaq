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

#include "chatlinecontent.h"
#include <QGraphicsProxyWidget>

class AirBubbleBody;
class FileTransferWidget;

class ChatLineContentProxy : public ChatLineContent
{
    Q_OBJECT

public:
    enum ChatLineContentProxyType
    {
        GenericType,
        FileTransferWidgetType = 0,
    };

public:
    ChatLineContentProxy(QWidget* widget, int minWidth, float widthInPercent = 1.0f);
    ChatLineContentProxy(FileTransferWidget* widget, int minWidth, float widthInPercent = 1.0f);

    QRectF boundingRect() const override;
    void setWidth(float width) override;
    void paint(QPainter* painter, const QStyleOptionGraphicsItem* option, QWidget* widget) override;
    qreal getAscent() const override;
    /** The name the widget gives a screen reader: a file says its name, size and state. */
    QString getSpokenText() const override;

    /** KHANDAQ (#102): what stands in a bubble is asked of the widget (AirBubbleBody). */
    Measure measureWithin(qreal most) override;
    Picture picture() const override;
    void setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners) override;
    void setMetaPlate(const QRectF& plate) override;
    qreal lastBaseline() const override;
    void setBubbleInks(const AirBubble::Inks& inks) override;
    /**
     * KHANDAQ (task 14, desktop part 2): a file entry hears when its line comes on screen or goes
     * off it (FileTransferWidget::setOnScreen).
     */
    void visibilityChanged(bool visible) override;

    QWidget* getWidget() const;
    ChatLineContentProxyType getWidgetType() const;

protected:
    ChatLineContentProxy(QWidget* widget, ChatLineContentProxyType type, int minWidth,
                         float widthInPercent);

private:
    /** The widget as what stands in a bubble; null for one that is not asked. */
    AirBubbleBody* bubbleBody() const;

    QGraphicsProxyWidget* proxy;
    float widthPercent;
    int widthMin;
    /** The room under the widget; none under what stands in a bubble, which has its padding. */
    int roomBelow = 5;
    const ChatLineContentProxyType widgetType;
};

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

#include "chatlinecontentproxy.h"
#include "airbubblebody.h"
#include "src/chatlog/content/filetransferwidget.h"
#include <QDebug>
#include <QLayout>
#include <QPainter>
#include <QWidget>

/**
 * @enum ChatLineContentProxy::ChatLineContentProxyType
 * @brief Type tag to avoid dynamic_cast of contained QWidget*
 *
 * @value GenericType
 * @value FileTransferWidgetType = 0
 */

ChatLineContentProxy::ChatLineContentProxy(QWidget* widget, ChatLineContentProxyType type,
                                           int minWidth, float widthInPercent)
    : widthPercent(widthInPercent)
    , widthMin(minWidth)
    , widgetType{type}
{
    proxy = new QGraphicsProxyWidget(this);
    proxy->setWidget(widget);
    if (bubbleBody()) {
        roomBelow = 0;
    }
}

ChatLineContentProxy::ChatLineContentProxy(QWidget* widget, int minWidth, float widthInPercent)
    : ChatLineContentProxy(widget, GenericType, minWidth, widthInPercent)
{
}

ChatLineContentProxy::ChatLineContentProxy(FileTransferWidget* widget, int minWidth, float widthInPercent)
    : ChatLineContentProxy(widget, FileTransferWidgetType, minWidth, widthInPercent)
{
}

QRectF ChatLineContentProxy::boundingRect() const
{
    QRectF result = proxy->boundingRect();
    result.setHeight(result.height() + roomBelow);
    return result;
}

void ChatLineContentProxy::paint(QPainter* painter, const QStyleOptionGraphicsItem* option,
                                 QWidget* widget)
{
    painter->setClipRect(boundingRect());
    proxy->paint(painter, option, widget);
}

void ChatLineContentProxy::visibilityChanged(bool visible)
{
    if (auto* const entry = qobject_cast<FileTransferWidget*>(getWidget())) {
        entry->setOnScreen(visible);
    }
}

qreal ChatLineContentProxy::getAscent() const
{
    return 7.0;
}

QString ChatLineContentProxy::getSpokenText() const
{
    const QWidget* const widget = getWidget();
    return widget ? widget->accessibleName() : QString();
}

AirBubbleBody* ChatLineContentProxy::bubbleBody() const
{
    return qobject_cast<AirBubbleBody*>(proxy->widget());
}

ChatLineContent::Measure ChatLineContentProxy::measureWithin(qreal most)
{
    const AirBubbleBody* const body = bubbleBody();
    return body ? body->measureWithin(static_cast<int>(most))
                : ChatLineContent::measureWithin(most);
}

ChatLineContent::Picture ChatLineContentProxy::picture() const
{
    const AirBubbleBody* const body = bubbleBody();
    return body ? body->picture() : ChatLineContent::picture();
}

void ChatLineContentProxy::setBubbleOutline(const QRectF& box, const AirBubble::Corners& corners)
{
    if (AirBubbleBody* const body = bubbleBody()) {
        body->setBubbleOutline(box, corners);
    }
}

void ChatLineContentProxy::setMetaPlate(const QRectF& plate)
{
    if (AirBubbleBody* const body = bubbleBody()) {
        body->setMetaPlate(plate);
    }
}

qreal ChatLineContentProxy::lastBaseline() const
{
    const AirBubbleBody* const body = bubbleBody();
    return body ? body->lastBaseline() : ChatLineContent::lastBaseline();
}

void ChatLineContentProxy::setBubbleInks(const AirBubble::Inks& inks)
{
    if (AirBubbleBody* const body = bubbleBody()) {
        body->setBubbleInks(inks);
    }
}

QWidget* ChatLineContentProxy::getWidget() const
{
    return proxy->widget();
}

void ChatLineContentProxy::setWidth(float width)
{
    prepareGeometryChange();
    QWidget* const widget = proxy->widget();
    const int fixedWidth = qMax(static_cast<int>(width * widthPercent), widthMin);
    // A widget whose height follows its width (a file entry with a note that wraps) gets both
    // here, before the line takes its height, so the scene learns the change in time.
    if (widget->hasHeightForWidth()) {
        widget->setFixedSize(fixedWidth, widget->heightForWidth(fixedWidth));
        // The widget's size is the one measure: the proxy would otherwise hold its geometry inside
        // the limits it last read from the widget's layout, and a file entry whose buttons left
        // once it was done would keep the line as tall as before.
        proxy->setMinimumSize(widget->size());
        proxy->setMaximumSize(widget->size());
    } else {
        widget->setFixedWidth(fixedWidth);
    }
}

ChatLineContentProxy::ChatLineContentProxyType ChatLineContentProxy::getWidgetType() const
{
    return widgetType;
}

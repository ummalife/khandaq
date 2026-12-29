#!/usr/bin/env python3
"""The icon set of the design kit v2 (design/system/icons) in each client's format.

Reads monochrome SVG icons (Lucide and the kit's own marks) and writes Android VectorDrawables, or a
normalised SVG: one path per shape with every presentation attribute spelled out, the input for an iOS
asset catalog or a Qt resource. design/system/build.py imports this module to write the Android
drawables and the iOS image sets; the command line is for trying a file and for the checks. Only the
standard library.

Usage:
    kit_icons.py android SVG... --out DIR [--prefix kq_ic_] [--stroke W] [--tint ?attr/kqInk] [--mirror NAME,...]
    kit_icons.py svg SVG... --out DIR [--stroke W]
    kit_icons.py check-kit KIT_DIR    the sources and catalog.json against an unpacked kit
    kit_icons.py --self-test

Kept: the viewBox (an origin other than 0,0 becomes a translated group), the stroke width, caps, joins
and miter limit, the fill rule, fill and stroke opacity, presentation attributes inherited from <svg> and
<g> (also from a style attribute), translate, scale and rotate transforms (as nested groups). Circles,
ellipses, rectangles (rounded too), lines, polylines and polygons become paths; path data is re-written
with every command and arc flag spelled out, since compact arc flags ("a1 1 0 011 1") read differently
on older path parsers. A stroke width given on the command line scales every stroke of the icon by the
ratio to the width of its <svg> element.

Refused, as an error rather than a silently missing or wrongly coloured line: any element other than
svg, g, path, circle, ellipse, rect, line, polyline, polygon, title and desc; matrix and skew transforms;
dashes, masks, clips, filters, markers; and any colour but the ink (currentColor or black, or the one
colour catalog.json declares as a source's ink, as the kit's mark has its own green), because the clients
tint these icons and a second colour would be tinted away.
"""

import argparse
import json
import math
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SVG_NS = "{http://www.w3.org/2000/svg}"
INK = "#FF000000"
HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
ICONS_DIR = ROOT / "design" / "system" / "icons"
CATALOG = ICONS_DIR / "catalog.json"

# The presentation attributes a child takes from its <svg> or <g>, with the SVG defaults.
INHERITED = {
    "fill": "black",
    "stroke": "none",
    "stroke-width": "1",
    "stroke-linecap": "butt",
    "stroke-linejoin": "miter",
    "stroke-miterlimit": "4",
    "fill-rule": "nonzero",
    "fill-opacity": "1",
    "stroke-opacity": "1",
}
# Attributes with no VectorDrawable equivalent: present with any value but these, they are an error.
UNSUPPORTED = {
    "stroke-dasharray": {"none"},
    "stroke-dashoffset": {"0"},
    "clip-path": {"none"},
    "mask": {"none"},
    "filter": {"none"},
    "marker-start": {"none"},
    "marker-mid": {"none"},
    "marker-end": {"none"},
    "vector-effect": {"none"},
    "paint-order": {"normal"},
}
SHAPES = {"path", "circle", "ellipse", "rect", "line", "polyline", "polygon"}
IGNORED = {"title", "desc"}
CAPS = {"butt": "butt", "round": "round", "square": "square"}
JOINS = {"miter": "miter", "round": "round", "bevel": "bevel"}
INK_NAMES = {"currentcolor", "black", "#000", "#000000", "#ff000000"}

ARITY = {"m": 2, "z": 0, "l": 2, "h": 1, "v": 1, "c": 6, "s": 4, "q": 4, "t": 2, "a": 7}
NUMBER = re.compile(r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")
SEPARATORS = " \t\r\n,"
TRANSFORM = re.compile(r"\s*([a-zA-Z]+)\s*\(([^)]*)\)\s*,?")


class IconError(Exception):
    """An icon this converter cannot draw faithfully."""


# ---- numbers and path data -----------------------------------------------------------------------

def num(value):
    """A number as path data and XML want it: no exponent, at most four decimals, no trailing zeros."""
    if not math.isfinite(value):
        raise IconError(f"not a finite number: {value}")
    text = f"{value:.4f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def parse_path(data):
    """[(command, [numbers])] for SVG path data, one entry per command, implicit repeats made explicit."""
    commands = []
    i, size = 0, len(data)
    command = None

    def skip(position):
        while position < size and data[position] in SEPARATORS:
            position += 1
        return position

    i = skip(i)
    while i < size:
        if data[i].isalpha():
            command = data[i]
            if command.lower() not in ARITY:
                raise IconError(f"unknown path command {command!r} in {data[:40]!r}")
            i = skip(i + 1)
            if command in "Zz":
                commands.append((command, []))
                continue
        elif command is None or command in "Zz":
            raise IconError(f"path data without a command at {i}: {data[:40]!r}")
        arity = ARITY[command.lower()]
        values = []
        for index in range(arity):
            i = skip(i)
            if command in "Aa" and index in (3, 4):
                if i >= size or data[i] not in "01":
                    raise IconError(f"arc flag must be 0 or 1 at {i}: {data[:40]!r}")
                values.append(float(data[i]))
                i += 1
                continue
            match = NUMBER.match(data, i)
            if not match:
                raise IconError(f"expected a number at {i}: {data[:40]!r}")
            values.append(float(match.group()))
            i = match.end()
        commands.append((command, values))
        # A moveto followed by more pairs draws lines to them.
        if command == "M":
            command = "L"
        elif command == "m":
            command = "l"
        i = skip(i)
    if commands and commands[0][0] not in "Mm":
        raise IconError(f"path data must start with a moveto: {data[:40]!r}")
    # The first moveto of a path is absolute even when written "m" (its other pairs stay relative); spelled
    # "M", the path keeps its place when it is joined to the end of another one.
    if commands and commands[0][0] == "m":
        commands[0] = ("M", commands[0][1])
    return commands


def write_path(commands):
    return "".join(command + " ".join(num(value) for value in values) for command, values in commands)


def normalise_path(data):
    return write_path(parse_path(data))


# ---- shapes -----------------------------------------------------------------------------------------

def length(attributes, key, default=None):
    value = attributes.get(key)
    if value is None:
        if default is None:
            raise IconError(f"missing attribute {key}")
        return default
    value = value.strip()
    if value.endswith("px"):
        value = value[:-2]
    try:
        return float(value)
    except ValueError:
        raise IconError(f"{key}={value!r} is not a plain number") from None


def points(text):
    values = [float(match.group()) for match in NUMBER.finditer(text or "")]
    if len(values) < 4 or len(values) % 2:
        raise IconError(f"points need two or more coordinate pairs: {text!r}")
    return list(zip(values[0::2], values[1::2]))


def ellipse_path(cx, cy, rx, ry):
    """Four quarter arcs from the rightmost point, clockwise on screen, as SVG draws a circle."""
    arc = [rx, ry, 0, 0, 1]
    return write_path([
        ("M", [cx + rx, cy]),
        ("A", arc + [cx, cy + ry]),
        ("A", arc + [cx - rx, cy]),
        ("A", arc + [cx, cy - ry]),
        ("A", arc + [cx + rx, cy]),
        ("Z", []),
    ])


def rect_path(x, y, w, h, rx, ry):
    """The outline of a rectangle as the SVG specification draws it, rounded corners included."""
    if rx <= 0 or ry <= 0:
        return write_path([("M", [x, y]), ("H", [x + w]), ("V", [y + h]), ("H", [x]), ("Z", [])])
    arc = [rx, ry, 0, 0, 1]
    return write_path([
        ("M", [x + rx, y]),
        ("H", [x + w - rx]),
        ("A", arc + [x + w, y + ry]),
        ("V", [y + h - ry]),
        ("A", arc + [x + w - rx, y + h]),
        ("H", [x + rx]),
        ("A", arc + [x, y + h - ry]),
        ("V", [y + ry]),
        ("A", arc + [x + rx, y]),
        ("Z", []),
    ])


def shape_path(tag, attributes):
    if tag == "path":
        return normalise_path(attributes.get("d", ""))
    if tag == "circle":
        r = length(attributes, "r")
        return ellipse_path(length(attributes, "cx", 0.0), length(attributes, "cy", 0.0), r, r)
    if tag == "ellipse":
        return ellipse_path(length(attributes, "cx", 0.0), length(attributes, "cy", 0.0),
                            length(attributes, "rx"), length(attributes, "ry"))
    if tag == "rect":
        w, h = length(attributes, "width"), length(attributes, "height")
        rx = attributes.get("rx")
        ry = attributes.get("ry")
        rx = float(rx) if rx not in (None, "auto") else None
        ry = float(ry) if ry not in (None, "auto") else None
        rx, ry = (rx if rx is not None else ry or 0.0), (ry if ry is not None else rx or 0.0)
        return rect_path(length(attributes, "x", 0.0), length(attributes, "y", 0.0), w, h,
                         min(rx, w / 2), min(ry, h / 2))
    if tag == "line":
        return write_path([("M", [length(attributes, "x1", 0.0), length(attributes, "y1", 0.0)]),
                           ("L", [length(attributes, "x2", 0.0), length(attributes, "y2", 0.0)])])
    pairs = points(attributes.get("points"))
    commands = [("M", list(pairs[0]))] + [("L", list(pair)) for pair in pairs[1:]]
    if tag == "polygon":
        commands.append(("Z", []))
    return write_path(commands)


# ---- the icon tree ----------------------------------------------------------------------------------

class Shape:
    """One painted path: its data and its paint, in the icon's own units."""

    def __init__(self, data, style):
        self.data = data
        self.style = style


class Group:
    """Children under one transform; the transform is (kind, values) or None."""

    def __init__(self, transform, children):
        self.transform = transform
        self.children = children


class Icon:
    def __init__(self, name, view_box, stroke, root):
        self.name = name
        self.view_box = view_box
        # The width of the <svg> element's stroke: the reference a requested width scales from.
        self.stroke = stroke
        self.root = root

    def shapes(self):
        stack = [self.root]
        while stack:
            node = stack.pop()
            if isinstance(node, Shape):
                yield node
            else:
                stack.extend(reversed(node.children))


def local(tag):
    return tag[len(SVG_NS):] if tag.startswith(SVG_NS) else tag


def declared(element):
    """The element's attributes with its style declarations over them, as CSS has it."""
    attributes = {local(key): value for key, value in element.attrib.items()}
    for declaration in attributes.pop("style", "").split(";"):
        if ":" in declaration:
            key, value = declaration.split(":", 1)
            attributes[key.strip()] = value.strip()
    return attributes


def paint(value, where, inks=frozenset()):
    value = value.strip()
    if value.lower() == "none":
        return False
    if value.lower() in INK_NAMES or value.lower() in inks:
        return True
    raise IconError(f"{where}: colour {value!r}; icons are drawn in one ink (currentColor) and tinted")


def opacity(value, where):
    try:
        number = float(value)
    except ValueError:
        raise IconError(f"{where}: opacity {value!r} is not a number") from None
    if not 0 <= number <= 1:
        raise IconError(f"{where}: opacity {value!r} out of 0..1")
    return number


def resolve_style(inherited, where, inks=frozenset()):
    style = {
        "fill": paint(inherited["fill"], where, inks),
        "stroke": paint(inherited["stroke"], where, inks),
        "width": length(inherited, "stroke-width"),
        "cap": CAPS.get(inherited["stroke-linecap"]),
        "join": JOINS.get(inherited["stroke-linejoin"]),
        "miter": length(inherited, "stroke-miterlimit"),
        "even_odd": inherited["fill-rule"] == "evenodd",
        "fill_alpha": opacity(inherited["fill-opacity"], where) * inherited["opacity"],
        "stroke_alpha": opacity(inherited["stroke-opacity"], where) * inherited["opacity"],
    }
    if style["cap"] is None:
        raise IconError(f"{where}: stroke-linecap {inherited['stroke-linecap']!r}")
    if style["join"] is None:
        raise IconError(f"{where}: stroke-linejoin {inherited['stroke-linejoin']!r}")
    if inherited["fill-rule"] not in ("nonzero", "evenodd"):
        raise IconError(f"{where}: fill-rule {inherited['fill-rule']!r}")
    return style


def parse_transform(text, where):
    """[(kind, values)] in document order: the first is the outermost group."""
    result = []
    position = 0
    text = text.strip()
    while position < len(text):
        match = TRANSFORM.match(text, position)
        if not match:
            raise IconError(f"{where}: transform {text!r}")
        kind = match.group(1)
        values = [float(item.group()) for item in NUMBER.finditer(match.group(2))]
        if kind == "translate" and len(values) in (1, 2):
            result.append(("translate", values + [0.0] * (2 - len(values))))
        elif kind == "scale" and len(values) in (1, 2):
            result.append(("scale", values if len(values) == 2 else values * 2))
        elif kind == "rotate" and len(values) in (1, 3):
            result.append(("rotate", values if len(values) == 3 else values + [0.0, 0.0]))
        else:
            raise IconError(f"{where}: transform {kind}({match.group(2)}) has no VectorDrawable group")
        position = match.end()
    return result


def build(element, inherited, where, inks=frozenset()):
    """The element as a Shape or a Group, or None for a title or a description."""
    tag = local(element.tag)
    if tag in IGNORED:
        return None
    if tag not in SHAPES and tag != "g":
        raise IconError(f"{where}: <{tag}> cannot be drawn by a VectorDrawable")
    attributes = declared(element)
    for key, allowed in UNSUPPORTED.items():
        if key in attributes and attributes[key].strip() not in allowed:
            raise IconError(f"{where}: {key}={attributes[key]!r} has no VectorDrawable equivalent")
    mine = dict(inherited)
    for key in INHERITED:
        if key in attributes:
            mine[key] = attributes[key]
    mine["opacity"] = inherited["opacity"] * opacity(attributes.get("opacity", "1"), where)
    if tag == "g":
        node = Group(None, [child for child in (build(item, mine, where, inks) for item in element) if child])
    else:
        node = Shape(shape_path(tag, attributes), resolve_style(mine, f"{where} <{tag}>", inks))
    transforms = parse_transform(attributes.get("transform", ""), where)
    for transform in reversed(transforms):
        node = Group(transform, [node])
    return node


def load_svg(path, name=None, ink=None):
    """The icon of an SVG file; `ink` is a colour drawn as the ink besides currentColor and black."""
    path = Path(path)
    name = name or path.stem
    inks = frozenset([ink.strip().lower()]) if ink else frozenset()
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise IconError(f"{path.name}: {error}") from None
    if local(root.tag) != "svg":
        raise IconError(f"{path.name}: the root is <{local(root.tag)}>, not <svg>")
    attributes = declared(root)
    box = [float(item.group()) for item in NUMBER.finditer(attributes.get("viewBox", ""))]
    if len(box) != 4:
        box = [0.0, 0.0, length(attributes, "width"), length(attributes, "height")]
    if box[2] <= 0 or box[3] <= 0:
        raise IconError(f"{path.name}: viewBox {box}")
    for key, allowed in UNSUPPORTED.items():
        if key in attributes and attributes[key].strip() not in allowed:
            raise IconError(f"{path.name}: {key}={attributes[key]!r} has no VectorDrawable equivalent")
    inherited = dict(INHERITED)
    for key in INHERITED:
        if key in attributes:
            inherited[key] = attributes[key]
    inherited["opacity"] = opacity(attributes.get("opacity", "1"), path.name)
    children = [child for child in (build(item, inherited, path.name, inks) for item in root) if child]
    if not children:
        raise IconError(f"{path.name}: nothing to draw")
    transforms = parse_transform(attributes.get("transform", ""), path.name)
    tree = Group(None, children)
    for transform in reversed(transforms):
        tree = Group(transform, [tree])
    icon = Icon(name, box, length(inherited, "stroke-width"), tree)
    if not any(shape.style["fill"] or shape.style["stroke"] for shape in icon.shapes()):
        raise IconError(f"{path.name}: every shape is unpainted")
    return icon


def filled(icon, name=None):
    """The icon with every painted shape also filled in the ink, as a page draws it under `svg{fill:currentColor}`:
    a stroked outline becomes a solid shape whose corners keep the round joins of its line."""
    def fill(node):
        if isinstance(node, Shape):
            if not (node.style["fill"] or node.style["stroke"]):
                return node
            style = dict(node.style)
            if not style["fill"]:
                style["fill"] = True
                style["fill_alpha"] = style["stroke_alpha"] if style["stroke"] else 1.0
            return Shape(node.data, style)
        return Group(node.transform, [fill(child) for child in node.children])

    return Icon(name or icon.name, icon.view_box, icon.stroke, fill(icon.root))


def load_item(item):
    """The icon of an item of android_drawables or ios_image_sets: its source, with its ink, filled for a
    filled variant, drawn shape by shape for a variant of iOS (ios.variants)."""
    icon = load_svg(item["source"], item["icon"], ink=item.get("ink"))
    if item.get("shapes"):
        return shaped(icon, item["shapes"])
    return filled(icon) if item.get("fill") else icon


# ---- an icon drawn shape by shape (catalog.json ios.variants) ---------------------------------------

# The Lucide sources are written to three decimals: two lengths nearer than NEAR are one, and two directions
# nearer than SMOOTH (in radians) are one.
NEAR = 1e-3
SMOOTH = 1e-2


def tracked(commands):
    """[(command, values, start, end)] for parsed path data: each command with the absolute points it starts and
    ends at."""
    result = []
    current = first = (0.0, 0.0)
    for command, values in commands:
        lower = command.lower()
        relative = command == lower
        x, y = current
        if lower == "z":
            end = first
        elif lower == "h":
            end = (x + values[0] if relative else values[0], y)
        elif lower == "v":
            end = (x, y + values[0] if relative else values[0])
        else:
            end = (x + values[-2], y + values[-1]) if relative else (values[-2], values[-1])
        result.append((command, values, current, end))
        if lower == "m":
            first = end
        current = end
    return result


def closed_subpaths(data):
    """Path data with each subpath closed, as a fill closes it (an open one by its chord), and each moveto
    absolute, so the subpaths keep their places when others are joined to them."""
    out = []
    for command, values, _, end in tracked(parse_path(data)):
        if command in "Mm":
            if out and out[-1][0] not in "Zz":
                out.append(("Z", []))
            out.append(("M", list(end)))
        else:
            out.append((command, values))
    if out and out[-1][0] not in "Zz":
        out.append(("Z", []))
    return write_path(out)


def distance(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def arc_segment(start, end, values, where):
    """A circular arc of path data as a segment: its centre, radius, start angle and turn (radians, positive
    clockwise on the screen), from the endpoints as the SVG specification takes them (F.6.5, F.6.6)."""
    rx, ry, _, large, sweep = values[:5]
    rx, ry = abs(rx), abs(ry)
    if rx <= NEAR or ry <= NEAR:
        return ("line", start, end, None)
    if abs(rx - ry) > NEAR:
        raise IconError(f"{where}: an elliptical arc, whose offset is no arc")
    half = ((start[0] - end[0]) / 2, (start[1] - end[1]) / 2)
    squared = half[0] ** 2 + half[1] ** 2
    radius = max(rx, math.sqrt(squared))
    factor = math.sqrt(max(0.0, (radius * radius - squared) / squared))
    if large == sweep:
        factor = -factor
    centre = (factor * half[1] + (start[0] + end[0]) / 2, -factor * half[0] + (start[1] + end[1]) / 2)
    first = math.atan2(start[1] - centre[1], start[0] - centre[0])
    turn = math.atan2(end[1] - centre[1], end[0] - centre[0]) - first
    if sweep and turn < 0:
        turn += 2 * math.pi
    elif not sweep and turn > 0:
        turn -= 2 * math.pi
    return ("arc", start, end, (centre, radius, first, turn))


def outline(data, where):
    """The one subpath of path data as segments [(kind, start, end, arc)], each a line or a circular arc, and
    whether it is closed. More than one subpath, a curve or an elliptical arc is refused: their offsets are no
    lines and arcs."""
    segments = []
    closed = False
    for index, (command, values, start, end) in enumerate(tracked(parse_path(data))):
        lower = command.lower()
        if lower == "m" and index == 0:
            continue
        if lower == "m" or closed:
            raise IconError(f"{where}: more than one subpath")
        if lower in "cqst":
            raise IconError(f"{where}: a curve ({command}), whose offset is no line or arc")
        closed = lower == "z"
        if distance(start, end) <= NEAR:
            continue
        segments.append(arc_segment(start, end, values, where) if lower == "a" else ("line", start, end, None))
    if not segments:
        raise IconError(f"{where}: nothing to close along")
    return segments, closed or distance(segments[0][1], segments[-1][2]) <= NEAR


def segment_length(segment):
    kind, start, end, arc = segment
    return distance(start, end) if kind == "line" else abs(arc[3]) * arc[1]


def segment_point(segment, t):
    kind, start, end, arc = segment
    if kind == "line":
        return (start[0] + (end[0] - start[0]) * t, start[1] + (end[1] - start[1]) * t)
    centre, radius, first, turn = arc
    angle = first + turn * t
    return (centre[0] + radius * math.cos(angle), centre[1] + radius * math.sin(angle))


def segment_direction(segment, t):
    """The unit direction of a segment at t, the way the path draws it."""
    kind, start, end, arc = segment
    if kind == "line":
        size = distance(start, end)
        return ((end[0] - start[0]) / size, (end[1] - start[1]) / size)
    _, _, first, turn = arc
    angle = first + turn * t
    sign = 1.0 if turn > 0 else -1.0
    return (-math.sin(angle) * sign, math.cos(angle) * sign)


def segment_foot(segment, point):
    """(distance, t): the point of a segment nearest to `point`."""
    kind, start, end, arc = segment
    if kind == "line":
        dx, dy = end[0] - start[0], end[1] - start[1]
        t = min(1.0, max(0.0, ((point[0] - start[0]) * dx + (point[1] - start[1]) * dy) / (dx * dx + dy * dy)))
    else:
        centre, _, first, turn = arc
        angle = math.atan2(point[1] - centre[1], point[0] - centre[0])
        along = (angle - first) % (2 * math.pi) if turn > 0 else (first - angle) % (2 * math.pi)
        if along <= abs(turn):
            t = along / abs(turn)
        else:
            t = 0.0 if distance(point, start) <= distance(point, end) else 1.0
    return distance(point, segment_point(segment, t)), t


def closing(data, along, width, where):
    """The path data that closes the open path `data` along the shape `along` at the gap the source keeps
    between them: its ends must stand as far from that shape, square on; the gap is that distance less half of
    the line, so the fill stops where the line's round caps stop. From the end of the path the closing goes to
    the shape's offset at the gap, along it the shorter way to the start's foot, then back to the start. The way
    along the shape must be lines and circular arcs without a corner: anything else is refused."""
    commands = tracked(parse_path(data))
    letters = [command for command, _, _, _ in commands]
    if sum(command in "Mm" for command in letters) != 1 or any(command in "Zz" for command in letters):
        raise IconError(f"{where}: only one open path closes along another shape")
    segments, closed = outline(along, where)
    lengths = [segment_length(segment) for segment in segments]
    feet = []
    for point in (commands[-1][3], commands[0][3]):
        away, t, index = min(segment_foot(segment, point) + (index,) for index, segment in enumerate(segments))
        feet.append((point, away, index, t))
    (_, end_gap, end_index, end_t), (_, start_gap, start_index, start_t) = feet
    if abs(end_gap - start_gap) > NEAR:
        raise IconError(f"{where}: its ends stand {num(end_gap)} and {num(start_gap)} from the shape it closes along")
    gap = end_gap - width / 2
    if gap <= NEAR:
        raise IconError(f"{where}: its line meets the shape it closes along")
    total = sum(lengths)
    end_at = sum(lengths[:end_index]) + lengths[end_index] * end_t
    start_at = sum(lengths[:start_index]) + lengths[start_index] * start_t
    if closed:
        ahead, back = (start_at - end_at) % total, (end_at - start_at) % total
        if abs(ahead - back) <= NEAR:
            raise IconError(f"{where}: both ways along the shape it closes along are as long")
        forward, left = (True, ahead) if ahead < back else (False, back)
    else:
        forward, left = start_at >= end_at, abs(start_at - end_at)

    def heading(index, t):
        dx, dy = segment_direction(segments[index], t)
        return (dx, dy) if forward else (-dx, -dy)

    sides = []
    for point, away, index, t in feet:
        dx, dy = heading(index, t)
        foot = segment_point(segments[index], t)
        cross = dx * (point[1] - foot[1]) - dy * (point[0] - foot[0])
        if abs(abs(cross) - away) > SMOOTH * away:
            raise IconError(f"{where}: an end of it does not face the shape it closes along square on")
        sides.append(1.0 if cross > 0 else -1.0)
    if sides[0] != sides[1]:
        raise IconError(f"{where}: its ends stand on two sides of the shape it closes along")
    side = sides[0]

    def offset(index, t):
        point, (dx, dy) = segment_point(segments[index], t), heading(index, t)
        return [point[0] - dy * side * gap, point[1] + dx * side * gap]

    pieces = []
    index, t = end_index, end_t
    for _ in range(2 * len(segments) + 1):
        room = lengths[index] * ((1 - t) if forward else t)
        if left <= room + NEAR:
            pieces.append((index, t, start_t if index == start_index else (1.0 if forward else 0.0)))
            break
        pieces.append((index, t, 1.0 if forward else 0.0))
        left -= room
        index = (index + (1 if forward else -1)) % len(segments)
        t = 0.0 if forward else 1.0
    out = [("L", offset(end_index, end_t))]
    before = heading(end_index, end_t)
    for index, first, last in pieces + [(start_index, start_t, start_t)]:
        after = heading(index, first)
        if before[0] * after[0] + before[1] * after[1] < math.cos(SMOOTH):
            corner = segment_point(segments[index], first)
            raise IconError(f"{where}: the shape it closes along turns a corner at "
                            f"({num(corner[0])}, {num(corner[1])})")
        before = heading(index, last)
        if lengths[index] * abs(last - first) <= NEAR:
            continue
        kind, _, _, arc = segments[index]
        if kind == "line":
            out.append(("L", offset(index, last)))
            continue
        centre, radius, _, turn = arc
        point, (dx, dy) = segment_point(segments[index], first), after
        outward = (point[0] - centre[0]) * -dy * side + (point[1] - centre[1]) * dx * side > 0
        radius = radius + gap if outward else radius - gap
        if radius <= NEAR:
            raise IconError(f"{where}: the gap is wider than a round of the shape it closes along")
        span = abs(turn) * abs(last - first)
        flags = [1.0 if span > math.pi else 0.0, 1.0 if (turn > 0) == forward else 0.0]
        out.append(("A", [radius, radius, 0.0] + flags + offset(index, last)))
    return write_path(out + [("Z", [])])


def shaped(icon, actions, name=None):
    """The icon drawn shape by shape (catalog.json ios.variants), one action for each shape of the source in its
    order, so that a source redrawn with another number of shapes fails rather than drifting:
    - "line": the shape as the source draws it;
    - "fill": the shape filled in the ink and still drawn with its line, without the shapes cut out of it;
    - {"cut": k, "line": true or false}: the shape cut out of the fill of shape k (an open one closed by its
      chord), its line drawn or not;
    - {"close": j}: an open shape filled, closed along shape j at the gap the source keeps between them
      (closing), its line drawn.
    The icon must be lines only, without groups."""
    shapes = icon.root.children
    if icon.root.transform is not None or not all(isinstance(shape, Shape) for shape in shapes):
        raise IconError(f"{icon.name}: drawn shape by shape only without groups")
    if not all(shape.style["stroke"] and not shape.style["fill"] for shape in shapes):
        raise IconError(f"{icon.name}: drawn shape by shape only from lines")
    if not isinstance(actions, list) or len(actions) != len(shapes):
        raise IconError(f"{icon.name}: {len(actions) if isinstance(actions, list) else actions!r} actions for "
                        f"{len(shapes)} shapes")
    steps = []
    for index, action in enumerate(actions):
        if action in ("line", "fill"):
            steps.append((action, None, True))
        elif isinstance(action, dict) and set(action) == {"cut", "line"} and isinstance(action["line"], bool):
            steps.append(("cut", action["cut"], action["line"]))
        elif isinstance(action, dict) and set(action) == {"close"}:
            steps.append(("close", action["close"], True))
        else:
            raise IconError(f"{icon.name}: shape {index}: {action!r} is no action (line, fill, cut or close)")
        kind, other, _ = steps[-1]
        if other is not None and (type(other) is not int or not 0 <= other < len(shapes) or other == index):
            raise IconError(f"{icon.name}: shape {index}: {kind} names shape {other!r}")
    for index, (kind, other, _) in enumerate(steps):
        if kind == "cut" and steps[other][0] != "fill":
            raise IconError(f"{icon.name}: shape {index} is cut out of shape {other}, which is not filled")
    if all(kind == "line" for kind, _, _ in steps):
        raise IconError(f"{icon.name}: every shape is a line, so the variant is the icon itself")
    out = []
    for index, (shape, (kind, other, line)) in enumerate(zip(shapes, steps)):
        fill = dict(shape.style, fill=True, fill_alpha=shape.style["stroke_alpha"])
        holes = [shapes[hole].data for hole, (cut, target, _) in enumerate(steps) if cut == "cut" and target == index]
        if kind == "fill" and not holes:
            out.append(Shape(shape.data, fill))
            continue
        if kind == "fill":
            data = "".join(closed_subpaths(part) for part in [shape.data] + holes)
            out.append(Shape(data, dict(fill, stroke=False, even_odd=True)))
        elif kind == "close":
            data = shape.data + closing(shape.data, shapes[other].data, shape.style["width"],
                                        f"{icon.name}: shape {index}")
            out.append(Shape(data, dict(fill, stroke=False)))
        if line:
            out.append(shape)
    return Icon(name or icon.name, icon.view_box, icon.stroke, Group(None, out))


# ---- Android VectorDrawable -------------------------------------------------------------------------

def comment_lines(comment, indent=""):
    if not comment:
        return []
    if "--" in comment:
        raise IconError("an XML comment cannot contain '--'")
    return [f"{indent}<!-- {line} -->" if line else "" for line in comment.split("\n")]


def path_runs(children):
    """Adjacent unfilled shapes with the same stroke merge into one path; filled ones stay alone, so a
    fill rule never meets another shape's outline."""
    runs = []
    for child in children:
        if isinstance(child, Shape) and runs and isinstance(runs[-1], Shape) \
                and not child.style["fill"] and not runs[-1].style["fill"] and child.style == runs[-1].style:
            runs[-1] = Shape(runs[-1].data + child.data, child.style)
        else:
            runs.append(child)
    return runs


def vector_path(shape, scale, indent, colour=INK):
    style = shape.style
    lines = [f"{indent}<path", f'{indent}    android:pathData="{shape.data}"']
    if style["fill"]:
        lines.append(f'{indent}    android:fillColor="{colour}"')
        if style["even_odd"]:
            lines.append(f'{indent}    android:fillType="evenOdd"')
        if style["fill_alpha"] < 1:
            lines.append(f'{indent}    android:fillAlpha="{num(style["fill_alpha"])}"')
    if style["stroke"] and style["width"] > 0:
        lines.append(f'{indent}    android:strokeColor="{colour}"')
        lines.append(f'{indent}    android:strokeWidth="{num(style["width"] * scale)}"')
        if style["stroke_alpha"] < 1:
            lines.append(f'{indent}    android:strokeAlpha="{num(style["stroke_alpha"])}"')
        lines.append(f'{indent}    android:strokeLineCap="{style["cap"]}"')
        lines.append(f'{indent}    android:strokeLineJoin="{style["join"]}"')
        if style["join"] == "miter" and style["miter"] != 4:
            lines.append(f'{indent}    android:strokeMiterLimit="{num(style["miter"])}"')
    lines[-1] += " />"
    return lines


def group_attributes(transform):
    kind, values = transform
    if kind == "translate":
        return [f'android:translateX="{num(values[0])}"', f'android:translateY="{num(values[1])}"']
    if kind == "scale":
        return [f'android:scaleX="{num(values[0])}"', f'android:scaleY="{num(values[1])}"']
    return [f'android:rotation="{num(values[0])}"', f'android:pivotX="{num(values[1])}"',
            f'android:pivotY="{num(values[2])}"']


def vector_nodes(group, scale, indent, colour=INK):
    lines = []
    for child in path_runs(group.children):
        if isinstance(child, Shape):
            if child.style["fill"] or (child.style["stroke"] and child.style["width"] > 0):
                lines += vector_path(child, scale, indent, colour)
            continue
        inner = vector_nodes(child, scale, indent + "    ", colour)
        if child.transform is None:
            lines += [line[4:] if line.startswith(indent + "    ") else line for line in inner]
            continue
        attributes = group_attributes(child.transform)
        lines.append(f"{indent}<group " + f"\n{indent}    ".join(attributes) + ">")
        lines += inner
        lines.append(f"{indent}</group>")
    return lines


def stroke_scale(icon, stroke):
    if stroke is None:
        return 1.0
    if stroke <= 0 or icon.stroke <= 0:
        raise IconError(f"{icon.name}: cannot scale a stroke of {icon.stroke} to {stroke}")
    return stroke / icon.stroke


COLOUR_VALUE = re.compile(r"\?attr/[A-Za-z0-9_]+|@(android:)?color/[A-Za-z0-9_]+|#[0-9A-Fa-f]{6,8}")


def vector_drawable(icon, stroke=None, tint=None, mirrored=False, comment=None, size_dp=None, colour=None):
    """The icon as an Android VectorDrawable: drawn in black, or in `colour` (a theme attribute, so no colour
    literal is written), tinted by `tint` (a colour, ?attr or @color) unless the view tints it, mirrored in
    right-to-left layouts when `mirrored`."""
    if tint is not None and not COLOUR_VALUE.fullmatch(tint):
        raise IconError(f"tint {tint!r}: give ?attr/name, @color/name or #AARRGGBB")
    if colour is not None and not COLOUR_VALUE.fullmatch(colour):
        raise IconError(f"colour {colour!r}: give ?attr/name, @color/name or #AARRGGBB")
    min_x, min_y, width, height = icon.view_box
    if size_dp is None:
        size_w, size_h = width, height
    else:
        size_w = size_h = size_dp
        if width != height:
            size_h = size_dp * height / width
    head = [
        '<?xml version="1.0" encoding="utf-8"?>',
        *comment_lines(comment),
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        f'    android:width="{num(size_w)}dp"',
        f'    android:height="{num(size_h)}dp"',
        f'    android:viewportWidth="{num(width)}"',
        f'    android:viewportHeight="{num(height)}"',
    ]
    if tint is not None:
        head.append(f'    android:tint="{tint}"')
    if mirrored:
        head.append('    android:autoMirrored="true"')
    head[-1] += ">"
    scale = stroke_scale(icon, stroke)
    body_root = icon.root
    if min_x or min_y:
        body_root = Group(("translate", [-min_x, -min_y]), [icon.root])
        body_root = Group(None, [body_root])
    body = vector_nodes(body_root, scale, "    ", colour or INK)
    return "\n".join(head + body + ["</vector>", ""])


# ---- normalised SVG ---------------------------------------------------------------------------------

def svg_transform(transform):
    kind, values = transform
    return f"{kind}({' '.join(num(value) for value in values)})"


def svg_nodes(group, scale, colour, indent):
    lines = []
    for child in path_runs(group.children):
        if isinstance(child, Group):
            inner = svg_nodes(child, scale, colour, indent + "  ")
            if child.transform is None:
                lines += [line[2:] if line.startswith(indent + "  ") else line for line in inner]
            else:
                lines += [f'{indent}<g transform="{svg_transform(child.transform)}">', *inner, f"{indent}</g>"]
            continue
        style = child.style
        attributes = [f'd="{child.data}"', f'fill="{colour if style["fill"] else "none"}"']
        if style["fill"] and style["even_odd"]:
            attributes.append('fill-rule="evenodd"')
        if style["fill"] and style["fill_alpha"] < 1:
            attributes.append(f'fill-opacity="{num(style["fill_alpha"])}"')
        if style["stroke"] and style["width"] > 0:
            attributes += [f'stroke="{colour}"', f'stroke-width="{num(style["width"] * scale)}"',
                           f'stroke-linecap="{style["cap"]}"', f'stroke-linejoin="{style["join"]}"']
            if style["join"] == "miter" and style["miter"] != 4:
                attributes.append(f'stroke-miterlimit="{num(style["miter"])}"')
            if style["stroke_alpha"] < 1:
                attributes.append(f'stroke-opacity="{num(style["stroke_alpha"])}"')
        else:
            attributes.append('stroke="none"')
        lines.append(f"{indent}<path {' '.join(attributes)}/>")
    return lines


def normalised_svg(icon, stroke=None, colour="currentColor", comment=None, size=None):
    """The icon with every shape a path and every attribute spelled out on it."""
    min_x, min_y, width, height = icon.view_box
    size_w = size or width
    size_h = size_w * height / width
    head = [*comment_lines(comment),
            f'<svg xmlns="http://www.w3.org/2000/svg" width="{num(size_w)}" height="{num(size_h)}" '
            f'viewBox="{num(min_x)} {num(min_y)} {num(width)} {num(height)}">']
    body = svg_nodes(Group(None, [icon.root]), stroke_scale(icon, stroke), colour, "  ")
    return "\n".join(head + body + ["</svg>", ""])


# ---- the catalog of the kit -------------------------------------------------------------------------

def load_catalog(path=CATALOG):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def catalog_icons(path=CATALOG):
    """[(name, svg path, mirrored)] of every icon the clients ship: the Lucide set and the kit's own
    marks marked for release, in the catalog's order."""
    catalog = load_catalog(path)
    folder = Path(path).parent
    result = []
    for name, spec in catalog["icons"].items():
        result.append((name, folder / "lucide" / f"{name}.svg", bool(spec.get("mirror"))))
    for name, spec in catalog["extensions"].items():
        if spec.get("release"):
            result.append((name, folder / "extensions" / f"{name}.svg", bool(spec.get("mirror"))))
    names = [name for name, _, _ in result]
    if len(set(names)) != len(names):
        raise IconError("catalog.json names an icon twice")
    for name, source, _ in result:
        if not source.is_file():
            raise IconError(f"catalog.json names {name}, but {source} is missing")
    return result


def android_name(prefix, name):
    resource = prefix + name.replace("-", "_")
    if not re.fullmatch(r"[a-z][a-z0-9_]*", resource):
        raise IconError(f"{name}: {resource} is not a valid Android resource name")
    return resource


def variants(path=CATALOG):
    """[{name, icon, source, mirrored, fill}] of the variants catalog.json draws from an icon of the set (variants:
    name -> {icon, fill}): play-filled is play filled in its ink, as the kit's video length plate draws it."""
    catalog = load_catalog(path)
    icons = {name: (source, mirrored) for name, source, mirrored in catalog_icons(path)}
    result = []
    for name, spec in catalog.get("variants", {}).items():
        if spec.get("icon") not in icons:
            raise IconError(f"variants: {name} names {spec.get('icon')}, which the set does not ship")
        if name in icons:
            raise IconError(f"variants: {name} is already an icon of the set")
        if spec.get("fill") is not True:
            raise IconError(f"variants: {name} draws nothing of its own (fill: true is the one variant there is)")
        source, mirrored = icons[spec["icon"]]
        result.append({"name": name, "icon": spec["icon"], "source": source, "mirrored": mirrored, "fill": True})
    return result


def ios_variants(path=CATALOG):
    """[{name, icon, source, mirrored, shapes}] of the variants iOS draws shape by shape from an icon of the set
    (catalog.json ios.variants: name -> {icon, shapes, role}; shaped), the filled glyphs of the chosen tab. Android
    draws none of them."""
    catalog = load_catalog(path)
    icons = {name: (source, mirrored) for name, source, mirrored in catalog_icons(path)}
    taken = set(icons) | set(catalog.get("variants", {}))
    result = []
    for name, spec in catalog.get("ios", {}).get("variants", {}).items():
        if spec.get("icon") not in icons:
            raise IconError(f"ios.variants: {name} names {spec.get('icon')}, which the set does not ship")
        if name in taken:
            raise IconError(f"ios.variants: {name} is already an icon or a variant of the set")
        if not isinstance(spec.get("shapes"), list):
            raise IconError(f"ios.variants: {name} gives no action for each shape (shapes)")
        source, mirrored = icons[spec["icon"]]
        result.append({"name": name, "icon": spec["icon"], "source": source, "mirrored": mirrored,
                       "shapes": spec["shapes"]})
    return result


def brand_marks(path=CATALOG):
    """[{name, source, ink, android, ios, colour}] of the kit's brand marks (catalog.json brand): drawn whole,
    in one colour, at their own size."""
    catalog = load_catalog(path)
    folder = Path(path).parent
    result = []
    for name, spec in catalog.get("brand", {}).items():
        source = folder / spec["source"]
        if not source.is_file():
            raise IconError(f"catalog.json brand names {name}, but {source} is missing")
        result.append({"name": name, "source": source, "ink": spec.get("ink"), "android": spec["android"],
                       "ios": spec["ios"], "colour": spec.get("colour")})
    return result


def android_drawables(path=CATALOG):
    """[{resource, icon, source, mirrored, tint, kind, ink, colour}] for every drawable Android ships from the
    set: each icon as <prefix><name> (kind icon), the older names the catalog keeps (android.keep: resource
    -> icon), the older drawables it redraws in place with their own tint (android.swap: resource -> {icon,
    tint}), and the brand marks (brand: drawn in their colour attribute, untinted)."""
    catalog = load_catalog(path)
    android = catalog.get("android", {})
    prefix = android.get("prefix", "kq_ic_")
    tint = android.get("tint", "?attr/kqInk")
    icons = {name: (source, mirrored) for name, source, mirrored in catalog_icons(path)}
    result = []
    for name, (source, mirrored) in icons.items():
        result.append({"resource": android_name(prefix, name), "icon": name, "source": source,
                       "mirrored": mirrored, "tint": tint, "kind": "icon"})
    for variant in variants(path):
        result.append({"resource": android_name(prefix, variant["name"]), "icon": variant["icon"],
                       "source": variant["source"], "mirrored": variant["mirrored"], "tint": tint, "kind": "variant",
                       "fill": True})
    for resource, name in android.get("keep", {}).items():
        result.append({"resource": resource, "icon": name, "source": None, "mirrored": None, "tint": tint,
                       "kind": "keep"})
    for resource, spec in android.get("swap", {}).items():
        result.append({"resource": resource, "icon": spec["icon"], "source": None, "mirrored": None,
                       "tint": spec.get("tint", tint), "kind": "swap"})
    for mark in brand_marks(path):
        result.append({"resource": mark["android"], "icon": mark["name"], "source": mark["source"],
                       "mirrored": False, "tint": None, "kind": "brand", "ink": mark["ink"],
                       "colour": mark["colour"]})
    for item in result:
        item.setdefault("ink", None)
        item.setdefault("colour", None)
        item.setdefault("fill", False)
    for item in result:
        if item["source"] is None:
            if item["icon"] not in icons:
                raise IconError(f"android: {item['resource']} names {item['icon']}, which the set does not ship")
            item["source"], item["mirrored"] = icons[item["icon"]]
        if not re.fullmatch(r"[a-z][a-z0-9_]*", item["resource"]):
            raise IconError(f"android: {item['resource']} is not a valid resource name")
    resources = [item["resource"] for item in result]
    if len(set(resources)) != len(resources):
        raise IconError("android: two drawables share a resource name")
    return result


def ios_image_sets(path=CATALOG):
    """[{asset, icon, source, mirrored, kind, ink}] for every image set iOS ships from the set: each icon as
    <prefix><name> (kind icon), the variants (kind variant: those of every client, then those iOS draws shape by
    shape, ios.variants, with their shapes), the older names the catalog keeps (ios.keep: asset -> icon), and the
    brand marks (kind brand). Each is a template image in black that the view's tint colours."""
    catalog = load_catalog(path)
    ios = catalog.get("ios", {})
    prefix = ios.get("prefix", "kq-")
    icons = {name: (source, mirrored) for name, source, mirrored in catalog_icons(path)}
    result = [{"asset": prefix + name, "icon": name, "source": source, "mirrored": mirrored, "kind": "icon",
               "ink": None, "fill": False} for name, (source, mirrored) in icons.items()]
    for variant in variants(path):
        result.append({"asset": prefix + variant["name"], "icon": variant["icon"], "source": variant["source"],
                       "mirrored": variant["mirrored"], "kind": "variant", "ink": None, "fill": True})
    for variant in ios_variants(path):
        result.append({"asset": prefix + variant["name"], "icon": variant["icon"], "source": variant["source"],
                       "mirrored": variant["mirrored"], "kind": "variant", "ink": None, "fill": True,
                       "shapes": variant["shapes"]})
    for asset, name in ios.get("keep", {}).items():
        if name not in icons:
            raise IconError(f"ios: {asset} names {name}, which the set does not ship")
        source, mirrored = icons[name]
        result.append({"asset": asset, "icon": name, "source": source, "mirrored": mirrored, "kind": "keep",
                       "ink": None, "fill": False})
    for mark in brand_marks(path):
        result.append({"asset": mark["ios"], "icon": mark["name"], "source": mark["source"], "mirrored": False,
                       "kind": "brand", "ink": mark["ink"], "fill": False})
    for item in result:
        if not re.fullmatch(r"[a-z][a-z0-9-]*", item["asset"]):
            raise IconError(f"ios: {item['asset']} is not a valid image set name")
    assets = [item["asset"] for item in result]
    if len(set(assets)) != len(assets):
        raise IconError("ios: two image sets share a name")
    return result


# KHANDAQ (main, 19.12.2026, the RTL audit): the clients mirror these right to left besides the kit's mirrorRTL, as
# Material mirrors them: log out, the direction of a call and the speaker (catalog.json "mirror").
MIRRORED_BEYOND_THE_KIT = {"log-out", "phone-incoming", "phone-outgoing", "phone-missed", "volume", "volume-2", "volume-x"}


def check_kit(kit):
    """Problems between the sources here and an unpacked kit; an empty list when they agree."""
    kit = Path(kit)
    problems = []
    catalog = load_catalog()
    pairs = [(ICONS_DIR / "lucide", kit / "Handoff" / "Mobile" / "icons"),
             (ICONS_DIR / "extensions", kit / "assets" / "extensions"),
             (ICONS_DIR / "brand", kit / "assets" / "brand")]
    for ours, theirs in pairs:
        mine = {path.name for path in ours.glob("*.svg")}
        their = {path.name for path in theirs.glob("*.svg")}
        for name in sorted(mine ^ their):
            problems.append(f"{name}: in {'ours' if name in mine else 'the kit'} only ({ours.name})")
        for name in sorted(mine & their):
            # The kit wrote its own marks with CRLF; they are kept with LF, as every text file here.
            mine_bytes, their_bytes = ((folder / name).read_bytes().replace(b"\r\n", b"\n") for folder in (ours, theirs))
            if mine_bytes != their_bytes:
                problems.append(f"{ours.name}/{name}: differs from the kit")
    lucide = {path.stem for path in (ICONS_DIR / "lucide").glob("*.svg")}
    if set(catalog["icons"]) != lucide:
        problems.append(f"catalog.json icons differ from lucide/: {sorted(set(catalog['icons']) ^ lucide)}")
    extensions = {path.stem for path in (ICONS_DIR / "extensions").glob("*.svg")}
    if set(catalog["extensions"]) != extensions:
        problems.append(f"catalog.json extensions differ from extensions/: "
                        f"{sorted(set(catalog['extensions']) ^ extensions)}")
    brand = {f"brand/{path.name}" for path in (ICONS_DIR / "brand").glob("*.svg")}
    named = {spec["source"] for spec in catalog.get("brand", {}).values()}
    if named != brand:
        problems.append(f"catalog.json brand differs from brand/: {sorted(named ^ brand)}")
    tokens_path = kit / "Handoff" / "Mobile" / "Khandaq.tokens.json"
    tokens = json.loads(tokens_path.read_text(encoding="utf-8"))
    icons = tokens["icons"]
    mirrored = {name for name, spec in catalog["icons"].items() if spec.get("mirror")}
    if mirrored - MIRRORED_BEYOND_THE_KIT != set(icons["mirrorRTL"]) or not MIRRORED_BEYOND_THE_KIT <= mirrored:
        expected = set(icons["mirrorRTL"]) | MIRRORED_BEYOND_THE_KIT
        problems.append(f"mirror flags differ from the kit's mirrorRTL and the clients' own: {sorted(mirrored ^ expected)}")
    if catalog["source"]["version"] != icons["version"] or catalog["stroke"] != icons["strokeWidth"]:
        problems.append("the Lucide version or the stroke differs from the kit's tokens")
    if catalog["actions"] != icons["actions"]:
        problems.append("actions differ from the kit's icons.actions")
    semantic = {key: value["icon"] for key, value in tokens["semantic"].items()}
    if catalog["semantic"] != semantic:
        problems.append("semantic differs from the kit's semantic icons")
    return problems


# ---- self-test --------------------------------------------------------------------------------------

def self_test():
    import tempfile

    def svg(body, root='viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" '
                       'stroke-linecap="round" stroke-linejoin="round"'):
        folder = Path(tempfile.mkdtemp(prefix="kit-icons-"))
        path = folder / "t.svg"
        path.write_text(f'<!-- note --><svg xmlns="http://www.w3.org/2000/svg" {root}>{body}</svg>',
                        encoding="utf-8")
        return load_svg(path)

    def fails(body, text, **extra):
        try:
            svg(body, **extra) if extra else svg(body)
        except IconError as error:
            assert text in str(error), (text, str(error))
            return
        raise AssertionError(f"accepted: {body}")

    # Path data: compact arc flags, implicit lines after a moveto, exponents, separators.
    assert normalise_path("M1 1a1 1 0 011 1") == "M1 1a1 1 0 0 1 1 1", normalise_path("M1 1a1 1 0 011 1")
    assert normalise_path("m1,2 3,4 5,6z") == "M1 2l3 4l5 6z"
    assert normalise_path("M1 1z m2 2 1 1") == "M1 1zm2 2l1 1"
    assert normalise_path("M.5-.5h1e1v-2.25") == "M0.5 -0.5h10v-2.25"
    assert normalise_path("M10.03 15.76a3 3 0 0 0-1.8-1.8") == "M10.03 15.76a3 3 0 0 0 -1.8 -1.8"
    for bad in ("L1 1", "M1", "M1 1a1 1 0 2 1 1 1", "M1 1x2", "M1 1z3"):
        try:
            parse_path(bad)
        except IconError:
            continue
        raise AssertionError(f"accepted path {bad!r}")

    # Shapes become paths; one stroke style merges into one path.
    icon = svg('<circle cx="12" cy="12" r="10"/><line x1="2" y1="3" x2="4" y2="5"/>'
               '<rect x="3" y="4" width="10" height="6" rx="2"/><polyline points="1 1 2 2 3 1"/>')
    drawable = vector_drawable(icon, stroke=1.5, tint="?attr/kqInk", mirrored=True, comment="Made here.")
    assert drawable.count("<path") == 1, drawable
    assert "M22 12A10 10 0 0 1 12 22A10 10 0 0 1 2 12A10 10 0 0 1 12 2A10 10 0 0 1 22 12Z" in drawable
    assert "M2 3L4 5" in drawable and "M5 4H11A2 2 0 0 1 13 6V8A2 2 0 0 1 11 10H5" in drawable
    assert "M1 1L2 2L3 1" in drawable
    assert 'android:strokeWidth="1.5"' in drawable and 'android:strokeLineCap="round"' in drawable
    assert 'android:tint="?attr/kqInk"' in drawable and 'android:autoMirrored="true"' in drawable
    assert "<!-- Made here. -->" in drawable and "fillColor" not in drawable
    assert drawable.endswith("</vector>\n")

    # A filled dot keeps its own path and its fill, with the stroke it inherits.
    icon = svg('<path d="M18 6 6 18"/><path d="m6 6 12 12"/>')
    assert 'android:pathData="M18 6L6 18M6 6l12 12"' in vector_drawable(icon), "a joined path keeps its place"
    icon = svg('<path d="M1 1h2"/><circle cx="4" cy="4" r="1" fill="currentColor"/><path d="M5 5h1"/>')
    drawable = vector_drawable(icon)
    assert drawable.count("<path") == 3 and drawable.count(f'android:fillColor="{INK}"') == 1, drawable
    assert 'android:strokeWidth="2"' in drawable

    # Fill rule, opacity, miter limit, style attribute, groups with transforms, a viewBox origin.
    icon = svg('<g style="fill:currentColor;stroke:none" transform="translate(1 2) rotate(45 12 12)">'
               '<path fill-rule="evenodd" opacity="0.5" d="M0 0h4v4z"/></g>',
               root='viewBox="-2 -3 24 24" stroke="black" stroke-linejoin="miter" stroke-miterlimit="2"')
    drawable = vector_drawable(icon)
    assert 'android:fillType="evenOdd"' in drawable and 'android:fillAlpha="0.5"' in drawable, drawable
    assert "strokeColor" not in drawable
    assert 'android:translateX="2"' in drawable and 'android:translateY="3"' in drawable
    assert 'android:translateX="1"' in drawable and 'android:rotation="45"' in drawable
    assert drawable.index('android:translateX="1"') < drawable.index('android:rotation="45"')
    normalised = normalised_svg(icon)
    assert 'transform="translate(1 2)"' in normalised and 'fill-rule="evenodd"' in normalised, normalised
    assert 'viewBox="-2 -3 24 24"' in normalised

    # Refusals.
    fails('<text x="1" y="1">a</text>', "<text>")
    fails('<path d="M1 1h1" stroke="#ff0000"/>', "colour")
    fails('<path d="M1 1h1" transform="matrix(1 0 0 1 0 0)"/>', "matrix")
    fails('<path d="M1 1h1" stroke-dasharray="2 2"/>', "stroke-dasharray")
    fails('<path d="M1 1h1"/>', "every shape is unpainted", root='viewBox="0 0 24 24" fill="none"')
    try:
        vector_drawable(svg('<path d="M1 1h1"/>'), tint="red")
    except IconError:
        pass
    else:
        raise AssertionError("accepted a bad tint")
    assert android_name("kq_ic_", "grid-3x3") == "kq_ic_grid_3x3"

    # A source's declared ink is the ink; any other colour is still refused; a colour attribute is written as given.
    folder = Path(tempfile.mkdtemp(prefix="kit-icons-"))
    (folder / "m.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 46" fill="#066755">'
                                  '<path d="M1 1h4v4z"/><circle cx="9" cy="9" r="2"/></svg>', encoding="utf-8")
    mark = vector_drawable(load_svg(folder / "m.svg", ink="#066755"), colour="?attr/kqAccent")
    assert mark.count('android:fillColor="?attr/kqAccent"') == 2 and "#" not in mark.split("<vector", 1)[1], mark
    assert 'android:width="40dp"' in mark and 'android:height="46dp"' in mark and "android:tint" not in mark
    try:
        load_svg(folder / "m.svg")
    except IconError as error:
        assert "colour" in str(error)
    else:
        raise AssertionError("accepted an undeclared colour")
    try:
        vector_drawable(load_svg(folder / "m.svg", ink="#066755"), colour="green")
    except IconError:
        pass
    else:
        raise AssertionError("accepted a bad colour")

    # The real sources: every icon of the catalog and every brand mark converts.
    for name, source, mirrored in catalog_icons():
        vector_drawable(load_svg(source, name), stroke=1.7, tint="?attr/kqInk", mirrored=mirrored)
        normalised_svg(load_svg(source, name))
    for mark in brand_marks():
        vector_drawable(load_svg(mark["source"], mark["name"], ink=mark["ink"]), colour=mark["colour"])
        normalised_svg(load_svg(mark["source"], mark["name"], ink=mark["ink"]), colour="#000000")
    # A filled variant: the outline filled and still stroked with its round joins, in one path.
    play = filled(svg('<path d="M5 5l14 7l-14 7z"/>'))
    drawable = vector_drawable(play, stroke=1.8, tint="?attr/kqInk")
    assert drawable.count("<path") == 1 and f'android:fillColor="{INK}"' in drawable \
        and 'android:strokeWidth="1.8"' in drawable and 'android:strokeLineJoin="round"' in drawable, drawable
    plain = normalised_svg(play, colour="#000000")
    assert 'fill="#000000"' in plain and 'stroke="#000000"' in plain and 'fill="none"' not in plain, plain
    items = {item["resource"]: item for item in android_drawables()}
    assert items["kq_ic_play_filled"]["fill"] and items["kq_ic_play_filled"]["icon"] == "play"
    assert not items["kq_ic_play"]["fill"]
    vector_drawable(load_item(items["kq_ic_play_filled"]), stroke=1.8)
    sets = {item["asset"]: item for item in ios_image_sets()}
    assert sets["kq-play-filled"]["fill"] and not sets["kq-play"]["fill"] and sets["kq-pause-filled"]["fill"]
    assert sets["kq-trash"]["icon"] == "trash-2" and sets["kq-reply"]["mirrored"] and not sets["kq-x"]["mirrored"]
    assert {item["asset"] for item in sets.values() if item["kind"] == "icon"} == {
        "kq-" + name for name, _, _ in catalog_icons()}

    # iOS draws its variants shape by shape (ios.variants), from the sources of the set; Android draws none of them.
    shaped_sets = {item["asset"]: item for item in sets.values() if item.get("shapes")}
    assert set(shaped_sets) == {"kq-messages-square-filled", "kq-contact-round-filled", "kq-phone-filled",
                                "kq-settings-filled"}, sorted(shaped_sets)
    assert {variant["name"] for variant in ios_variants()} == {name[3:] for name in shaped_sets}
    assert not {item["icon"] for item in items.values() if item["kind"] == "variant"} & {"settings", "contact-round"}
    assert not {android_name("kq_ic_", name[3:]) for name in shaped_sets} & set(items), "Android draws iOS's variants"

    def drawn(asset):
        """The paths of an image set: (d, filled, even odd, stroked)."""
        text = normalised_svg(load_item(shaped_sets[asset]), stroke=1.8, colour="#000000")
        return [(path["d"], path["fill"] != "none", path.get("fill-rule") == "evenodd", path["stroke"] != "none")
                for path in (dict(re.findall(r'([a-z-]+)="([^"]*)"', line)) for line in text.splitlines()
                             if line.lstrip().startswith("<path"))]

    front = normalise_path("M16 10a2 2 0 0 1-2 2H6.828a2 2 0 0 0-1.414.586l-2.202 2.202A.71.71 0 0 1 2 14.286V4a2 2 0 0 "
                           "1 2-2h10a2 2 0 0 1 2 2z")
    back = normalise_path("M20 9a2 2 0 0 1 2 2v10.286a.71.71 0 0 1-1.212.502l-2.202-2.202A2 2 0 0 0 17.172 19H10a2 2 "
                          "0 0 1-2-2v-1")
    # The back bubble stops at the gap of the source: 4 from the front one at both ends, less half of the line.
    assert drawn("kq-messages-square-filled") == [
        (front, True, False, True), (back + "L8 15.1L14 15.1A5.1 5.1 0 0 0 19.1 10L19.1 9Z", True, False, False),
        (back, False, False, True)], drawn("kq-messages-square-filled")
    card = rect_path(3, 3, 18, 18, 2, 2)
    head = ellipse_path(12, 11, 4, 4)
    shoulders = "M17.915 21a6 6 0 1 0 -12 0"
    assert drawn("kq-contact-round-filled") == [
        ("M16 2v2" + shoulders + "M8 2v2" + head, False, False, True),
        (card + shoulders + "Z" + head, True, True, False), (card, False, False, True)], drawn("kq-contact-round-filled")
    assert len(drawn("kq-phone-filled")) == 1 and drawn("kq-phone-filled")[0][1:] == (True, False, True)
    gear = drawn("kq-settings-filled")
    assert len(gear) == 2 and gear[0][0] == gear[1][0] + "Z" + ellipse_path(12, 12, 3, 3), gear
    assert gear[0][1:] == (True, True, False) and gear[1][1:] == (False, False, True), gear

    def refused(body, actions, text):
        try:
            shaped(svg(body), actions)
        except IconError as error:
            assert text in str(error), (text, str(error))
            return
        raise AssertionError(f"accepted {actions} for {body}")

    two = '<path d="M2 2h4"/><path d="M2 6h4"/>'
    refused(two, ["fill"], "1 actions for 2 shapes")
    refused(two, ["fill", "glow"], "is no action")
    refused(two, ["fill", {"cut": 0}], "is no action")
    refused(two, ["line", {"cut": 0, "line": True}], "which is not filled")
    refused(two, ["fill", {"cut": 1, "line": True}], "names shape 1")
    refused(two, ["fill", {"close": 2}], "names shape 2")
    refused(two, ["line", "line"], "every shape is a line")
    refused('<g><path d="M2 2h4"/></g>', ["fill"], "without groups")
    refused('<path d="M2 2h4" fill="currentColor"/>', ["fill"], "only from lines")
    square = '<path d="M2 2h10v10h-10z"/>'
    # The way along the square from the foot of one end to the other's passes its corner at (12, 12).
    refused(square + '<path d="M16 8L16 16L8 16"/>', ["fill", {"close": 0}], "turns a corner at (12, 12)")
    refused(square + '<path d="M16 8L16 16L8 17"/>', ["fill", {"close": 0}], "ends stand 5 and 4")
    refused(square + '<path d="M16 8h2v2z"/>', ["fill", {"close": 0}], "only one open path")
    refused(square + '<path d="M13 8L13 13L8 13"/>', ["fill", {"close": 0}], "its line meets")
    refused('<path d="M2 12C2 2 22 2 22 12"/><path d="M4 16h16"/>', ["fill", {"close": 0}], "a curve (C)")
    refused('<path d="M2 12A10 5 0 0 1 22 12"/><path d="M4 16h16"/>', ["fill", {"close": 0}], "elliptical arc")
    refused('<path d="M2 2h4M2 6h4"/><path d="M8 9h4"/>', ["fill", {"close": 0}], "more than one subpath")
    # A hole without its line: the hole is the shape's own outline, and only the outer shape keeps its line.
    plate = shaped(svg('<rect x="2" y="2" width="20" height="20"/><circle cx="12" cy="12" r="4"/>'),
                   ["fill", {"cut": 0, "line": False}])
    assert [shape.data for shape in plate.shapes()] == ["M2 2H22V22H2Z" + ellipse_path(12, 12, 4, 4), "M2 2H22V22H2Z"]
    print("kit_icons self-test: ok")


# ---- command line -----------------------------------------------------------------------------------

def main(argv=None):
    if argv is None:
        argv = sys.argv[1:]
    if argv == ["--self-test"]:
        self_test()
        return 0
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    android = commands.add_parser("android", help="write VectorDrawables")
    android.add_argument("sources", nargs="+", type=Path)
    android.add_argument("--out", required=True, type=Path)
    android.add_argument("--prefix", default="kq_ic_")
    android.add_argument("--stroke", type=float)
    android.add_argument("--tint")
    android.add_argument("--mirror", default="", help="comma-separated icon names drawn mirrored in RTL")
    plain = commands.add_parser("svg", help="write normalised SVG")
    plain.add_argument("sources", nargs="+", type=Path)
    plain.add_argument("--out", required=True, type=Path)
    plain.add_argument("--stroke", type=float)
    kit = commands.add_parser("check-kit", help="compare the sources and the catalog with an unpacked kit")
    kit.add_argument("kit", type=Path)
    args = parser.parse_args(argv)
    try:
        if args.command == "check-kit":
            problems = check_kit(args.kit)
            for problem in problems:
                print(problem, file=sys.stderr)
            print(f"kit icons: {'ok' if not problems else str(len(problems)) + ' problem(s)'}")
            return 1 if problems else 0
        args.out.mkdir(parents=True, exist_ok=True)
        mirrored = {name.strip() for name in getattr(args, "mirror", "").split(",") if name.strip()}
        for source in args.sources:
            icon = load_svg(source)
            if args.command == "android":
                target = args.out / f"{android_name(args.prefix, icon.name)}.xml"
                text = vector_drawable(icon, stroke=args.stroke, tint=args.tint, mirrored=icon.name in mirrored,
                                       comment=f"Converted from {source.name} by tools/icons/kit_icons.py.")
            else:
                target = args.out / f"{icon.name}.svg"
                text = normalised_svg(icon, stroke=args.stroke)
            target.write_text(text, encoding="utf-8", newline="\n")
            print(target)
    except IconError as error:
        print(f"kit_icons: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""KHANDAQ (parity MSG-06): the reference of Copy Link, checked against message_links.json.

The links of a message are what its bubble shows as a link, so a client finds them with whatever its
bubble uses (iOS NSDataDetector, Android the patterns of EmojiTextViewLinks, the desktop
TextFormatter). What the three agree on is here: a web address with a scheme or with "www.", without
the punctuation that ends the sentence or the brackets round it; the order; the link pressed, else
the first; and that it is copied as the words write it. What only some bubbles show is in vectors
that say so in "needs"; a client takes the vectors all of whose needs are its own:

  email        an e-mail address                    iOS, Android
  bare-domain  a domain without a scheme or "www."  iOS
  markdown     the address of "[label](address)"    iOS (the desktop draws no Markdown)
  tox-id       "tox:" and an ID                     Android, the desktop
  unicode      letters other than ASCII in a path   iOS, the desktop, Android's own regular expressions

    python3 -I tools/messages/message_links_check.py

Standard library only.
"""
import json
import re
import sys
from pathlib import Path

VECTORS = Path(__file__).with_name("message_links.json")
NEEDS = {"email", "bare-domain", "markdown", "tox-id", "unicode"}

OPENING = {"(": ")", "[": "]", "'": "'", '"': '"'}
ENDING = "?.!:,"

WEB = re.compile(r"(?<!\S)\S*?((?:https?://|ftp://|www\.)\S+)")
TOX = re.compile(r"(?<!\S)(tox:[0-9A-Za-z]{76})(?![0-9A-Za-z])")
EMAIL = re.compile(r"(?<![\w.+-])([\w.+-]+@[\w-]+(?:\.[\w-]+)+)")
BARE = re.compile(r"(?<![\w.@/-])([a-z0-9-]+\.(?:com|org))(?![\w/.-]*\w)")
MARKDOWN = re.compile(r"\[([^\]\n]+)\]\(([^()\s]+)\)")


def stripped(word: str, start: int):
    """The address that starts at `start` of `word`, without what surrounds it; None for another."""
    first, last = 0, len(word)
    while first < last:
        if OPENING.get(word[first]) == word[last - 1] and last - first > 1:
            first, last = first + 1, last - 1
        elif word[last - 1] in ENDING:
            last -= 1
        else:
            break
    return word[start:last] if first == start and last > start else None


def links_of(text: str, needs: set) -> list:
    """(start, end, address) of each link, in the order they stand."""
    found = []
    if "markdown" in needs:
        for match in MARKDOWN.finditer(text):
            inner = links_of(match.group(2), set())
            if len(inner) == 1 and inner[0][2] == match.group(2):
                found.append((match.start(), match.end(), match.group(2)))
    for match in WEB.finditer(text):
        address = stripped(match.group(0), match.start(1) - match.start(0))
        if address:
            found.append((match.start(1), match.start(1) + len(address), address))
    if "tox-id" in needs:
        found += [(m.start(1), m.end(1), m.group(1)) for m in TOX.finditer(text)]
    if "email" in needs:
        found += [(m.start(1), m.end(1), m.group(1)) for m in EMAIL.finditer(text)]
    if "bare-domain" in needs:
        found += [(m.start(1), m.end(1), m.group(1)) for m in BARE.finditer(text)]
    # The first to start wins, the longer of two that start together; a link inside it is the same link.
    found.sort(key=lambda link: (link[0], -link[1]))
    links, end = [], -1
    for link in found:
        if link[0] >= end:
            links.append(link)
            end = link[1]
    return links


def copied(links: list, pressed) -> str | None:
    """`pressed` is the address of the link pressed, as the words write it, or None."""
    if pressed in links:
        return pressed
    return links[0] if links else None


def main() -> int:
    document = json.loads(VECTORS.read_text(encoding="utf-8"))
    failures, seen = [], set()
    for vector in document["cases"]:
        needs = set(vector.get("needs", []))
        if vector["id"] in seen or needs - NEEDS:
            failures.append(f"{vector['id']}: a second one of this id, or an unknown need")
        seen.add(vector["id"])
        links = [link[2] for link in links_of(vector["text"], needs)]
        if links != vector["links"]:
            failures.append(f"{vector['id']}: links {links!r}, expected {vector['links']!r}")
        for address in links:
            if address not in vector["text"]:
                failures.append(f"{vector['id']}: {address!r} is not as the words write it")
        copy = copied(links, vector.get("pressed"))
        if copy != vector["copy"]:
            failures.append(f"{vector['id']}: copies {copy!r}, expected {vector['copy']!r}")
    for failure in failures:
        print(failure, file=sys.stderr)
    print(f"{len(document['cases'])} vectors, {len(failures)} failures")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())

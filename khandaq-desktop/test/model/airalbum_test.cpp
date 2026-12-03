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

#include "src/model/air/airalbum.h"
#include "src/widget/air/airstrings.h"

#include <QSet>
#include <QTranslator>
#include <QtTest/QtTest>

#include <memory>
#include <vector>

/**
 * KHANDAQ (30.11.2026): media albums (DESIGN-media-albums.md). The tags, the grids, the names, the
 * notification words and the assembly of rows are those of media_album_vectors.py at the
 * repository root, which every client's tests copy: the values below come from its --json.
 */
namespace {
struct TagVector
{
    const char* name;
    const char* hex;
    bool text;
    bool album;
    const char* albumId;
    int index;
    int count;
    int videos;
    bool caption;
};

struct CellVector
{
    int x;
    int y;
    int w;
    int h;
};

struct DrawnVector
{
    int n;
    int width;
    bool mirrored;
    int height;
    std::vector<CellVector> cells;
};

struct NameVector
{
    std::vector<const char*> names;
    std::vector<const char*> sent;
};

struct BodyVector
{
    int count;
    int videos;
    const char* body;
};

struct RowVector
{
    qint64 n;
    bool file;
    const char* author;
    const char* id;
    qint64 t;
    bool plain;
    qint64 moved;
};

struct GridVector
{
    qint64 anchor;
    std::vector<qint64> cells;
    qint64 caption;
};

struct AssemblyVector
{
    const char* name;
    bool person;
    qint64 now;
    std::vector<RowVector> rows;
    std::vector<GridVector> grids;
    std::vector<qint64> hidden;
};

// Copied from `python3 media_album_vectors.py --json` at the repository root; do not edit.
const TagVector tagVectors[] = {
    {"item-first", "4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, true, "0102030405060708", 0, 3, 1, true},
    {"item-last", "4B514101010203040506070802030101B0B1B2B3B4B5B6B7B8B9BABBBCBDBEBF", false, true, "0102030405060708", 2, 3, 1, true},
    {"caption", "4B5141010102030405060708FF030101C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF", true, true, "0102030405060708", -1, 3, 1, true},
    {"flags-unknown-bits", "4B514101010203040506070800030181A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, true, "0102030405060708", 0, 3, 1, true},
    {"count-ten", "4B514101FFFFFFFFFFFFFFFF090A0A0000000000000000000000000000000000", false, true, "ffffffffffffffff", 9, 10, 10, false},
    {"lowercase", "4b514101010203040506070800030101a0a1a2a3a4a5a6a7a8a9aaabacadaeaf", false, true, "0102030405060708", 0, 3, 1, true},
    {"index-equals-count", "4B514101010203040506070803030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"count-one", "4B514101010203040506070800010001A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"count-twenty", "4B51410120202020202020201314070100000000000000000000000000000000", false, true, "2020202020202020", 19, 20, 7, true},
    {"count-eleven", "4B5141010102030405060708000B0101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, true, "0102030405060708", 0, 11, 1, true},
    {"count-twenty-one", "4B514101010203040506070800150101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"videos-over-count", "4B514101010203040506070800030401A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"zero-album", "4B514101000000000000000000030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"version-two", "4B514102010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", false, false, "", 0, 0, 0, false},
    {"caption-on-a-file", "4B5141010102030405060708FF030101C0C1C2C3C4C5C6C7C8C9CACBCCCDCECF", false, false, "", 0, 0, 0, false},
    {"item-on-a-text", "4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAEAF", true, false, "", 0, 0, 0, false},
    {"random", "5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A5A", false, false, "", 0, 0, 0, false},
    {"short", "4B514101010203040506070800030101A0A1A2A3A4A5A6A7A8A9AAABACADAE", false, false, "", 0, 0, 0, false},
};
const DrawnVector drawnVectors[] = {
    {2, 240, false, 120, {{0, 0, 119, 120}, {121, 0, 119, 120}}},
    {3, 240, false, 160, {{0, 0, 159, 160}, {161, 0, 79, 79}, {161, 81, 79, 79}}},
    {4, 240, false, 240, {{0, 0, 119, 119}, {121, 0, 119, 119}, {0, 121, 119, 119}, {121, 121, 119, 119}}},
    {5, 240, false, 200, {{0, 0, 119, 119}, {121, 0, 119, 119}, {0, 121, 79, 79}, {81, 121, 78, 79}, {161, 121, 79, 79}}},
    {6, 240, false, 160, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 79}, {81, 81, 78, 79}, {161, 81, 79, 79}}},
    {7, 240, false, 320, {{0, 0, 119, 119}, {121, 0, 119, 119}, {0, 121, 119, 118}, {121, 121, 119, 118}, {0, 241, 79, 79}, {81, 241, 78, 79}, {161, 241, 79, 79}}},
    {8, 240, false, 280, {{0, 0, 119, 119}, {121, 0, 119, 119}, {0, 121, 79, 78}, {81, 121, 78, 78}, {161, 121, 79, 78}, {0, 201, 79, 79}, {81, 201, 78, 79}, {161, 201, 79, 79}}},
    {9, 240, false, 240, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 78}, {81, 81, 78, 78}, {161, 81, 79, 78}, {0, 161, 79, 79}, {81, 161, 78, 79}, {161, 161, 79, 79}}},
    {10, 240, false, 400, {{0, 0, 119, 119}, {121, 0, 119, 119}, {0, 121, 119, 118}, {121, 121, 119, 118}, {0, 241, 79, 78}, {81, 241, 78, 78}, {161, 241, 79, 78}, {0, 321, 79, 79}, {81, 321, 78, 79}, {161, 321, 79, 79}}},
    {11, 240, false, 200, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 59, 58}, {61, 81, 58, 58}, {121, 81, 58, 58}, {181, 81, 59, 58}, {0, 141, 59, 59}, {61, 141, 58, 59}, {121, 141, 58, 59}, {181, 141, 59, 59}}},
    {12, 240, false, 180, {{0, 0, 59, 59}, {61, 0, 58, 59}, {121, 0, 58, 59}, {181, 0, 59, 59}, {0, 61, 59, 58}, {61, 61, 58, 58}, {121, 61, 58, 58}, {181, 61, 59, 58}, {0, 121, 59, 59}, {61, 121, 58, 59}, {121, 121, 58, 59}, {181, 121, 59, 59}}},
    {13, 240, false, 300, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 78}, {81, 81, 78, 78}, {161, 81, 79, 78}, {0, 161, 79, 78}, {81, 161, 78, 78}, {161, 161, 79, 78}, {0, 241, 59, 59}, {61, 241, 58, 59}, {121, 241, 58, 59}, {181, 241, 59, 59}}},
    {14, 240, false, 280, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 78}, {81, 81, 78, 78}, {161, 81, 79, 78}, {0, 161, 59, 58}, {61, 161, 58, 58}, {121, 161, 58, 58}, {181, 161, 59, 58}, {0, 221, 59, 59}, {61, 221, 58, 59}, {121, 221, 58, 59}, {181, 221, 59, 59}}},
    {15, 240, false, 260, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 59, 58}, {61, 81, 58, 58}, {121, 81, 58, 58}, {181, 81, 59, 58}, {0, 141, 59, 58}, {61, 141, 58, 58}, {121, 141, 58, 58}, {181, 141, 59, 58}, {0, 201, 59, 59}, {61, 201, 58, 59}, {121, 201, 58, 59}, {181, 201, 59, 59}}},
    {16, 240, false, 240, {{0, 0, 59, 59}, {61, 0, 58, 59}, {121, 0, 58, 59}, {181, 0, 59, 59}, {0, 61, 59, 58}, {61, 61, 58, 58}, {121, 61, 58, 58}, {181, 61, 59, 58}, {0, 121, 59, 58}, {61, 121, 58, 58}, {121, 121, 58, 58}, {181, 121, 59, 58}, {0, 181, 59, 59}, {61, 181, 58, 59}, {121, 181, 58, 59}, {181, 181, 59, 59}}},
    {17, 240, false, 360, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 78}, {81, 81, 78, 78}, {161, 81, 79, 78}, {0, 161, 79, 78}, {81, 161, 78, 78}, {161, 161, 79, 78}, {0, 241, 59, 58}, {61, 241, 58, 58}, {121, 241, 58, 58}, {181, 241, 59, 58}, {0, 301, 59, 59}, {61, 301, 58, 59}, {121, 301, 58, 59}, {181, 301, 59, 59}}},
    {18, 240, false, 340, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 79, 78}, {81, 81, 78, 78}, {161, 81, 79, 78}, {0, 161, 59, 58}, {61, 161, 58, 58}, {121, 161, 58, 58}, {181, 161, 59, 58}, {0, 221, 59, 58}, {61, 221, 58, 58}, {121, 221, 58, 58}, {181, 221, 59, 58}, {0, 281, 59, 59}, {61, 281, 58, 59}, {121, 281, 58, 59}, {181, 281, 59, 59}}},
    {19, 240, false, 320, {{0, 0, 79, 79}, {81, 0, 78, 79}, {161, 0, 79, 79}, {0, 81, 59, 58}, {61, 81, 58, 58}, {121, 81, 58, 58}, {181, 81, 59, 58}, {0, 141, 59, 58}, {61, 141, 58, 58}, {121, 141, 58, 58}, {181, 141, 59, 58}, {0, 201, 59, 58}, {61, 201, 58, 58}, {121, 201, 58, 58}, {181, 201, 59, 58}, {0, 261, 59, 59}, {61, 261, 58, 59}, {121, 261, 58, 59}, {181, 261, 59, 59}}},
    {20, 240, false, 300, {{0, 0, 59, 59}, {61, 0, 58, 59}, {121, 0, 58, 59}, {181, 0, 59, 59}, {0, 61, 59, 58}, {61, 61, 58, 58}, {121, 61, 58, 58}, {181, 61, 59, 58}, {0, 121, 59, 58}, {61, 121, 58, 58}, {121, 121, 58, 58}, {181, 121, 59, 58}, {0, 181, 59, 58}, {61, 181, 58, 58}, {121, 181, 58, 58}, {181, 181, 59, 58}, {0, 241, 59, 59}, {61, 241, 58, 59}, {121, 241, 58, 59}, {181, 241, 59, 59}}},
    {2, 257, false, 129, {{0, 0, 128, 129}, {130, 0, 127, 129}}},
    {3, 257, false, 171, {{0, 0, 170, 171}, {172, 0, 85, 85}, {172, 87, 85, 84}}},
    {4, 257, false, 257, {{0, 0, 128, 128}, {130, 0, 127, 128}, {0, 130, 128, 127}, {130, 130, 127, 127}}},
    {5, 257, false, 214, {{0, 0, 128, 128}, {130, 0, 127, 128}, {0, 130, 85, 84}, {87, 130, 83, 84}, {172, 130, 85, 84}}},
    {6, 257, false, 171, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 84}, {87, 87, 83, 84}, {172, 87, 85, 84}}},
    {7, 257, false, 343, {{0, 0, 128, 128}, {130, 0, 127, 128}, {0, 130, 128, 126}, {130, 130, 127, 126}, {0, 258, 85, 85}, {87, 258, 83, 85}, {172, 258, 85, 85}}},
    {8, 257, false, 300, {{0, 0, 128, 128}, {130, 0, 127, 128}, {0, 130, 85, 83}, {87, 130, 83, 83}, {172, 130, 85, 83}, {0, 215, 85, 85}, {87, 215, 83, 85}, {172, 215, 85, 85}}},
    {9, 257, false, 257, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 83}, {87, 87, 83, 83}, {172, 87, 85, 83}, {0, 172, 85, 85}, {87, 172, 83, 85}, {172, 172, 85, 85}}},
    {10, 257, false, 428, {{0, 0, 128, 128}, {130, 0, 127, 128}, {0, 130, 128, 126}, {130, 130, 127, 126}, {0, 258, 85, 84}, {87, 258, 83, 84}, {172, 258, 85, 84}, {0, 344, 85, 84}, {87, 344, 83, 84}, {172, 344, 85, 84}}},
    {11, 257, false, 214, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 63, 62}, {65, 87, 63, 62}, {130, 87, 62, 62}, {194, 87, 63, 62}, {0, 151, 63, 63}, {65, 151, 63, 63}, {130, 151, 62, 63}, {194, 151, 63, 63}}},
    {12, 257, false, 193, {{0, 0, 63, 63}, {65, 0, 63, 63}, {130, 0, 62, 63}, {194, 0, 63, 63}, {0, 65, 63, 63}, {65, 65, 63, 63}, {130, 65, 62, 63}, {194, 65, 63, 63}, {0, 130, 63, 63}, {65, 130, 63, 63}, {130, 130, 62, 63}, {194, 130, 63, 63}}},
    {13, 257, false, 321, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 83}, {87, 87, 83, 83}, {172, 87, 85, 83}, {0, 172, 85, 84}, {87, 172, 83, 84}, {172, 172, 85, 84}, {0, 258, 63, 63}, {65, 258, 63, 63}, {130, 258, 62, 63}, {194, 258, 63, 63}}},
    {14, 257, false, 300, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 83}, {87, 87, 83, 83}, {172, 87, 85, 83}, {0, 172, 63, 63}, {65, 172, 63, 63}, {130, 172, 62, 63}, {194, 172, 63, 63}, {0, 237, 63, 63}, {65, 237, 63, 63}, {130, 237, 62, 63}, {194, 237, 63, 63}}},
    {15, 257, false, 278, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 63, 62}, {65, 87, 63, 62}, {130, 87, 62, 62}, {194, 87, 63, 62}, {0, 151, 63, 62}, {65, 151, 63, 62}, {130, 151, 62, 62}, {194, 151, 63, 62}, {0, 215, 63, 63}, {65, 215, 63, 63}, {130, 215, 62, 63}, {194, 215, 63, 63}}},
    {16, 257, false, 257, {{0, 0, 63, 63}, {65, 0, 63, 63}, {130, 0, 62, 63}, {194, 0, 63, 63}, {0, 65, 63, 63}, {65, 65, 63, 63}, {130, 65, 62, 63}, {194, 65, 63, 63}, {0, 130, 63, 62}, {65, 130, 63, 62}, {130, 130, 62, 62}, {194, 130, 63, 62}, {0, 194, 63, 63}, {65, 194, 63, 63}, {130, 194, 62, 63}, {194, 194, 63, 63}}},
    {17, 257, false, 386, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 83}, {87, 87, 83, 83}, {172, 87, 85, 83}, {0, 172, 85, 84}, {87, 172, 83, 84}, {172, 172, 85, 84}, {0, 258, 63, 62}, {65, 258, 63, 62}, {130, 258, 62, 62}, {194, 258, 63, 62}, {0, 322, 63, 64}, {65, 322, 63, 64}, {130, 322, 62, 64}, {194, 322, 63, 64}}},
    {18, 257, false, 364, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 85, 83}, {87, 87, 83, 83}, {172, 87, 85, 83}, {0, 172, 63, 63}, {65, 172, 63, 63}, {130, 172, 62, 63}, {194, 172, 63, 63}, {0, 237, 63, 62}, {65, 237, 63, 62}, {130, 237, 62, 62}, {194, 237, 63, 62}, {0, 301, 63, 63}, {65, 301, 63, 63}, {130, 301, 62, 63}, {194, 301, 63, 63}}},
    {19, 257, false, 343, {{0, 0, 85, 85}, {87, 0, 83, 85}, {172, 0, 85, 85}, {0, 87, 63, 62}, {65, 87, 63, 62}, {130, 87, 62, 62}, {194, 87, 63, 62}, {0, 151, 63, 62}, {65, 151, 63, 62}, {130, 151, 62, 62}, {194, 151, 63, 62}, {0, 215, 63, 62}, {65, 215, 63, 62}, {130, 215, 62, 62}, {194, 215, 63, 62}, {0, 279, 63, 64}, {65, 279, 63, 64}, {130, 279, 62, 64}, {194, 279, 63, 64}}},
    {20, 257, false, 321, {{0, 0, 63, 63}, {65, 0, 63, 63}, {130, 0, 62, 63}, {194, 0, 63, 63}, {0, 65, 63, 63}, {65, 65, 63, 63}, {130, 65, 62, 63}, {194, 65, 63, 63}, {0, 130, 63, 62}, {65, 130, 63, 62}, {130, 130, 62, 62}, {194, 130, 63, 62}, {0, 194, 63, 62}, {65, 194, 63, 62}, {130, 194, 62, 62}, {194, 194, 63, 62}, {0, 258, 63, 63}, {65, 258, 63, 63}, {130, 258, 62, 63}, {194, 258, 63, 63}}},
    {3, 240, true, 160, {{81, 0, 159, 160}, {0, 0, 79, 79}, {0, 81, 79, 79}}},
    {5, 240, true, 200, {{121, 0, 119, 119}, {0, 0, 119, 119}, {161, 121, 79, 79}, {81, 121, 78, 79}, {0, 121, 79, 79}}},
    {13, 240, true, 300, {{161, 0, 79, 79}, {81, 0, 78, 79}, {0, 0, 79, 79}, {161, 81, 79, 78}, {81, 81, 78, 78}, {0, 81, 79, 78}, {161, 161, 79, 78}, {81, 161, 78, 78}, {0, 161, 79, 78}, {181, 241, 59, 59}, {121, 241, 58, 59}, {61, 241, 58, 59}, {0, 241, 59, 59}}},
    {3, 257, true, 171, {{87, 0, 170, 171}, {0, 0, 85, 85}, {0, 87, 85, 84}}},
    {5, 257, true, 214, {{130, 0, 127, 128}, {0, 0, 128, 128}, {172, 130, 85, 84}, {87, 130, 83, 84}, {0, 130, 85, 84}}},
    {13, 257, true, 321, {{172, 0, 85, 85}, {87, 0, 83, 85}, {0, 0, 85, 85}, {172, 87, 85, 83}, {87, 87, 83, 83}, {0, 87, 85, 83}, {172, 172, 85, 84}, {87, 172, 83, 84}, {0, 172, 85, 84}, {194, 258, 63, 63}, {130, 258, 62, 63}, {65, 258, 63, 63}, {0, 258, 63, 63}}},
    {20, 480, false, 600, {{0, 0, 119, 119}, {121, 0, 118, 119}, {241, 0, 118, 119}, {361, 0, 119, 119}, {0, 121, 119, 118}, {121, 121, 118, 118}, {241, 121, 118, 118}, {361, 121, 119, 118}, {0, 241, 119, 118}, {121, 241, 118, 118}, {241, 241, 118, 118}, {361, 241, 119, 118}, {0, 361, 119, 118}, {121, 361, 118, 118}, {241, 361, 118, 118}, {361, 361, 119, 118}, {0, 481, 119, 119}, {121, 481, 118, 119}, {241, 481, 118, 119}, {361, 481, 119, 119}}},
};
const NameVector nameVectors[] = {
    {{"a.jpg", "a.jpg", "a.jpg"}, {"a.jpg", "a_2.jpg", "a_3.jpg"}},
    {{"a.jpg", "a_2.jpg", "a.jpg"}, {"a.jpg", "a_2.jpg", "a_3.jpg"}},
    {{"IMG.JPG", "img.jpg"}, {"IMG.JPG", "img_2.jpg"}},
    {{"video", "video"}, {"video", "video_2"}},
    {{".photo", ".photo"}, {".photo", ".photo_2"}},
    {{"a.b.jpg", "a.b.jpg"}, {"a.b.jpg", "a.b_2.jpg"}},
    {{"1.jpg", "2.mp4"}, {"1.jpg", "2.mp4"}},
};
const BodyVector bodyVectors[] = {
    {5, 0, "📷 Album: 5 photos"},
    {5, 2, "📷 Album: 3 photos, 2 videos"},
    {4, 4, "🎬 Album: 4 videos"},
    {2, 1, "📷 Album: 1 photo, 1 video"},
};
const AssemblyVector assemblyVectors[] = {
    {"order-2-0-1", true, 1764500010000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500001000LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500002000LL, false, -1LL}},
     {{0, {1, 2, 0}, -1}},
     {1, 2}},
    {"same-item-twice", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000500LL, false, -1LL}, {2, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}},
     {{0, {0, 2}, -1}},
     {1, 2}},
    {"two-ids-one-index", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000107070707070707070707070707070700", 1764500000500LL, false, -1LL}, {2, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}},
     {{0, {0, 2}, -1}},
     {2}},
    {"another-count", true, 1764500010000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500000500LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}},
     {{0, {0, 2}, -1}},
     {2}},
    {"waiting", true, 1764500060000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, 1764500000000LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500001000LL, false, 1764500001000LL}},
     {{0, {0, 1, -1}, -1}},
     {1}},
    {"quiet-90-s", true, 1764500091000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, 1764500000000LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002", 1764500001000LL, false, 1764500001000LL}},
     {{0, {0, 1}, -1}},
     {1}},
    {"late-item", true, 1764500200000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002", 1764500001000LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500190000LL, false, 1764500195000LL}},
     {{0, {0, 2, 1}, -1}},
     {1, 2}},
    {"after-a-restart", true, 1764500005000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500001000LL, false, -1LL}},
     {{0, {0, 1}, -1}},
     {1}},
    {"one-item-left", true, 1764500005000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, false, "them", "4B5141010A0A0A0A0A0A0A0AFF030001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC", 1764500000500LL, true, -1LL}},
     {},
     {}},
    {"person-caption-first", true, 1764500010000LL,
     {{0, false, "them", "4B5141010A0A0A0A0A0A0A0AFF020001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC", 1764500000000LL, true, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500001000LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500002000LL, false, -1LL}},
     {{1, {1, 2}, 0}},
     {0, 2}},
    {"person-caption-alone", true, 1764500010000LL,
     {{0, false, "them", "4B5141010B0B0B0B0B0B0B0BFF020001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC", 1764500000000LL, true, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500001000LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500002000LL, false, -1LL}},
     {{1, {1, 2}, -1}},
     {2}},
    {"person-caption-other-author", true, 1764500010000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}, {2, false, "self", "4B5141010A0A0A0A0A0A0A0AFF020001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC", 1764500002000LL, true, -1LL}},
     {{0, {0, 1}, -1}},
     {1}},
    {"group-caption-between", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0003000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0203000100000000000000000000000000000002", 1764500001000LL, false, -1LL}, {2, false, "m2", "", 1764500001500LL, true, -1LL}, {3, true, "m1", "4B5141010A0A0A0A0A0A0A0A0103000100000000000000000000000000000001", 1764500002000LL, false, -1LL}, {4, false, "m1", "", 1764500003000LL, true, -1LL}},
     {{0, {0, 3, 1}, 4}},
     {1, 3, 4}},
    {"group-caption-late", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}, {2, false, "m1", "", 1764500006001LL, true, -1LL}},
     {{0, {0, 1}, -1}},
     {1}},
    {"group-caption-not-plain", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500001000LL, false, -1LL}, {2, false, "m1", "", 1764500001500LL, false, -1LL}, {3, false, "m1", "", 1764500002000LL, true, -1LL}},
     {{0, {0, 1}, 3}},
     {1, 3}},
    {"group-no-caption-flag", false, 1764500010000LL,
     {{0, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000000000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000000000000000000000000000000000001", 1764500001000LL, false, -1LL}, {2, false, "m1", "", 1764500001500LL, true, -1LL}},
     {{0, {0, 1}, -1}},
     {1}},
    {"relayed-rows", false, 1764500010000LL,
     {{0, true, "m2", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010A0A0A0A0A0A0A0A0002000100000000000000000000000000000000", 1764500000100LL, false, -1LL}, {2, true, "m1", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500000200LL, false, -1LL}, {3, true, "m2", "4B5141010A0A0A0A0A0A0A0A0102000100000000000000000000000000000001", 1764500000300LL, false, -1LL}},
     {{0, {0, 3}, -1}, {1, {1, 2}, -1}},
     {2, 3}},
    {"fifteen-to-a-person", true, 1764500060000LL,
     {{0, true, "them", "4B5141010A0A0A0A0A0A0A0A0E0F00010000000000000000000000000000000E", 1764500000000LL, false, -1LL}, {1, true, "them", "4B5141010A0A0A0A0A0A0A0A000F000100000000000000000000000000000000", 1764500000100LL, false, -1LL}, {2, true, "them", "4B5141010A0A0A0A0A0A0A0A010F000100000000000000000000000000000001", 1764500000200LL, false, -1LL}, {3, true, "them", "4B5141010A0A0A0A0A0A0A0A020F000100000000000000000000000000000002", 1764500000300LL, false, -1LL}, {4, true, "them", "4B5141010A0A0A0A0A0A0A0A030F000100000000000000000000000000000003", 1764500000400LL, false, -1LL}, {5, true, "them", "4B5141010A0A0A0A0A0A0A0A040F000100000000000000000000000000000004", 1764500000500LL, false, -1LL}, {6, true, "them", "4B5141010A0A0A0A0A0A0A0A050F000100000000000000000000000000000005", 1764500000600LL, false, -1LL}, {7, true, "them", "4B5141010A0A0A0A0A0A0A0A060F000100000000000000000000000000000006", 1764500000700LL, false, -1LL}, {8, true, "them", "4B5141010A0A0A0A0A0A0A0A070F000100000000000000000000000000000007", 1764500000800LL, false, -1LL}, {9, true, "them", "4B5141010A0A0A0A0A0A0A0A080F000100000000000000000000000000000008", 1764500000900LL, false, -1LL}, {10, true, "them", "4B5141010A0A0A0A0A0A0A0A090F000100000000000000000000000000000009", 1764500001000LL, false, -1LL}, {11, true, "them", "4B5141010A0A0A0A0A0A0A0A0A0F00010000000000000000000000000000000A", 1764500001100LL, false, -1LL}, {12, true, "them", "4B5141010A0A0A0A0A0A0A0A0B0F00010000000000000000000000000000000B", 1764500001200LL, false, -1LL}, {13, true, "them", "4B5141010A0A0A0A0A0A0A0A0C0F00010000000000000000000000000000000C", 1764500001300LL, false, -1LL}, {14, true, "them", "4B5141010A0A0A0A0A0A0A0A0D0F00010000000000000000000000000000000D", 1764500001400LL, false, -1LL}, {15, false, "them", "4B5141010A0A0A0A0A0A0A0AFF0F0001CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC", 1764500002000LL, true, -1LL}},
     {{0, {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 0}, 15}},
     {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}},
    {"twenty-in-a-group", false, 1764500060000LL,
     {{0, true, "m1", "4B5141010B0B0B0B0B0B0B0B0014070100000000000000000000000000000000", 1764500000000LL, false, -1LL}, {1, true, "m1", "4B5141010B0B0B0B0B0B0B0B0114070100000000000000000000000000000001", 1764500001000LL, false, -1LL}, {2, true, "m1", "4B5141010B0B0B0B0B0B0B0B0214070100000000000000000000000000000002", 1764500002000LL, false, -1LL}, {3, true, "m1", "4B5141010B0B0B0B0B0B0B0B0314070100000000000000000000000000000003", 1764500003000LL, false, -1LL}, {4, true, "m1", "4B5141010B0B0B0B0B0B0B0B0414070100000000000000000000000000000004", 1764500004000LL, false, -1LL}, {5, false, "m2", "", 1764500004500LL, true, -1LL}, {6, true, "m1", "4B5141010B0B0B0B0B0B0B0B0514070100000000000000000000000000000005", 1764500005000LL, false, -1LL}, {7, true, "m1", "4B5141010B0B0B0B0B0B0B0B0614070100000000000000000000000000000006", 1764500006000LL, false, -1LL}, {8, true, "m1", "4B5141010B0B0B0B0B0B0B0B0714070100000000000000000000000000000007", 1764500007000LL, false, -1LL}, {9, true, "m1", "4B5141010B0B0B0B0B0B0B0B0814070100000000000000000000000000000008", 1764500008000LL, false, -1LL}, {10, true, "m1", "4B5141010B0B0B0B0B0B0B0B0914070100000000000000000000000000000009", 1764500009000LL, false, -1LL}, {11, true, "m1", "4B5141010B0B0B0B0B0B0B0B0A1407010000000000000000000000000000000A", 1764500010000LL, false, -1LL}, {12, true, "m1", "4B5141010B0B0B0B0B0B0B0B0B1407010000000000000000000000000000000B", 1764500011000LL, false, -1LL}, {13, true, "m1", "4B5141010B0B0B0B0B0B0B0B0C1407010000000000000000000000000000000C", 1764500012000LL, false, -1LL}, {14, true, "m1", "4B5141010B0B0B0B0B0B0B0B0D1407010000000000000000000000000000000D", 1764500013000LL, false, -1LL}, {15, true, "m1", "4B5141010B0B0B0B0B0B0B0B0E1407010000000000000000000000000000000E", 1764500014000LL, false, -1LL}, {16, true, "m1", "4B5141010B0B0B0B0B0B0B0B0F1407010000000000000000000000000000000F", 1764500015000LL, false, -1LL}, {17, true, "m1", "4B5141010B0B0B0B0B0B0B0B1014070100000000000000000000000000000010", 1764500016000LL, false, -1LL}, {18, true, "m1", "4B5141010B0B0B0B0B0B0B0B1114070100000000000000000000000000000011", 1764500017000LL, false, -1LL}, {19, true, "m1", "4B5141010B0B0B0B0B0B0B0B1214070100000000000000000000000000000012", 1764500018000LL, false, -1LL}, {20, true, "m1", "4B5141010B0B0B0B0B0B0B0B1314070100000000000000000000000000000013", 1764500019000LL, false, -1LL}, {21, true, "m1", "4B5141010B0B0B0B0B0B0B0B0514070100000000000000000000000000000005", 1764500025000LL, false, -1LL}, {22, false, "m1", "", 1764500021000LL, true, -1LL}},
     {{0, {0, 1, 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20}, 22}},
     {1, 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22}},
};

/**
 * The table of section 4.1: the cells of n on the canvas of 600 units, and its height. 11 to 20
 * (task 14, 03.12.2026): rows of three, then rows of four.
 */
struct GridTable
{
    int n;
    int height;
    std::vector<CellVector> cells;
};

const GridTable gridTable[] = {
    {2, 300, {{0, 0, 300, 300}, {300, 0, 300, 300}}},
    {3, 400, {{0, 0, 400, 400}, {400, 0, 200, 200}, {400, 200, 200, 200}}},
    {4, 600, {{0, 0, 300, 300}, {300, 0, 300, 300}, {0, 300, 300, 300}, {300, 300, 300, 300}}},
    {5,
     500,
     {{0, 0, 300, 300}, {300, 0, 300, 300}, {0, 300, 200, 200}, {200, 300, 200, 200},
      {400, 300, 200, 200}}},
    {6,
     400,
     {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200},
      {200, 200, 200, 200}, {400, 200, 200, 200}}},
    {7,
     800,
     {{0, 0, 300, 300}, {300, 0, 300, 300}, {0, 300, 300, 300}, {300, 300, 300, 300},
      {0, 600, 200, 200}, {200, 600, 200, 200}, {400, 600, 200, 200}}},
    {8,
     700,
     {{0, 0, 300, 300}, {300, 0, 300, 300}, {0, 300, 200, 200}, {200, 300, 200, 200},
      {400, 300, 200, 200}, {0, 500, 200, 200}, {200, 500, 200, 200}, {400, 500, 200, 200}}},
    {9,
     600,
     {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200},
      {200, 200, 200, 200}, {400, 200, 200, 200}, {0, 400, 200, 200}, {200, 400, 200, 200},
      {400, 400, 200, 200}}},
    {10,
     1000,
     {{0, 0, 300, 300}, {300, 0, 300, 300}, {0, 300, 300, 300}, {300, 300, 300, 300},
      {0, 600, 200, 200}, {200, 600, 200, 200}, {400, 600, 200, 200}, {0, 800, 200, 200},
      {200, 800, 200, 200}, {400, 800, 200, 200}}},
    {11, 500, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 150, 150}, {150, 200, 150, 150}, {300, 200, 150, 150}, {450, 200, 150, 150}, {0, 350, 150, 150}, {150, 350, 150, 150}, {300, 350, 150, 150}, {450, 350, 150, 150}}},
    {12, 450, {{0, 0, 150, 150}, {150, 0, 150, 150}, {300, 0, 150, 150}, {450, 0, 150, 150}, {0, 150, 150, 150}, {150, 150, 150, 150}, {300, 150, 150, 150}, {450, 150, 150, 150}, {0, 300, 150, 150}, {150, 300, 150, 150}, {300, 300, 150, 150}, {450, 300, 150, 150}}},
    {13, 750, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200}, {200, 200, 200, 200}, {400, 200, 200, 200}, {0, 400, 200, 200}, {200, 400, 200, 200}, {400, 400, 200, 200}, {0, 600, 150, 150}, {150, 600, 150, 150}, {300, 600, 150, 150}, {450, 600, 150, 150}}},
    {14, 700, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200}, {200, 200, 200, 200}, {400, 200, 200, 200}, {0, 400, 150, 150}, {150, 400, 150, 150}, {300, 400, 150, 150}, {450, 400, 150, 150}, {0, 550, 150, 150}, {150, 550, 150, 150}, {300, 550, 150, 150}, {450, 550, 150, 150}}},
    {15, 650, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 150, 150}, {150, 200, 150, 150}, {300, 200, 150, 150}, {450, 200, 150, 150}, {0, 350, 150, 150}, {150, 350, 150, 150}, {300, 350, 150, 150}, {450, 350, 150, 150}, {0, 500, 150, 150}, {150, 500, 150, 150}, {300, 500, 150, 150}, {450, 500, 150, 150}}},
    {16, 600, {{0, 0, 150, 150}, {150, 0, 150, 150}, {300, 0, 150, 150}, {450, 0, 150, 150}, {0, 150, 150, 150}, {150, 150, 150, 150}, {300, 150, 150, 150}, {450, 150, 150, 150}, {0, 300, 150, 150}, {150, 300, 150, 150}, {300, 300, 150, 150}, {450, 300, 150, 150}, {0, 450, 150, 150}, {150, 450, 150, 150}, {300, 450, 150, 150}, {450, 450, 150, 150}}},
    {17, 900, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200}, {200, 200, 200, 200}, {400, 200, 200, 200}, {0, 400, 200, 200}, {200, 400, 200, 200}, {400, 400, 200, 200}, {0, 600, 150, 150}, {150, 600, 150, 150}, {300, 600, 150, 150}, {450, 600, 150, 150}, {0, 750, 150, 150}, {150, 750, 150, 150}, {300, 750, 150, 150}, {450, 750, 150, 150}}},
    {18, 850, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 200, 200}, {200, 200, 200, 200}, {400, 200, 200, 200}, {0, 400, 150, 150}, {150, 400, 150, 150}, {300, 400, 150, 150}, {450, 400, 150, 150}, {0, 550, 150, 150}, {150, 550, 150, 150}, {300, 550, 150, 150}, {450, 550, 150, 150}, {0, 700, 150, 150}, {150, 700, 150, 150}, {300, 700, 150, 150}, {450, 700, 150, 150}}},
    {19, 800, {{0, 0, 200, 200}, {200, 0, 200, 200}, {400, 0, 200, 200}, {0, 200, 150, 150}, {150, 200, 150, 150}, {300, 200, 150, 150}, {450, 200, 150, 150}, {0, 350, 150, 150}, {150, 350, 150, 150}, {300, 350, 150, 150}, {450, 350, 150, 150}, {0, 500, 150, 150}, {150, 500, 150, 150}, {300, 500, 150, 150}, {450, 500, 150, 150}, {0, 650, 150, 150}, {150, 650, 150, 150}, {300, 650, 150, 150}, {450, 650, 150, 150}}},
    {20, 750, {{0, 0, 150, 150}, {150, 0, 150, 150}, {300, 0, 150, 150}, {450, 0, 150, 150}, {0, 150, 150, 150}, {150, 150, 150, 150}, {300, 150, 150, 150}, {450, 150, 150, 150}, {0, 300, 150, 150}, {150, 300, 150, 150}, {300, 300, 150, 150}, {450, 300, 150, 150}, {0, 450, 150, 150}, {150, 450, 150, 150}, {300, 450, 150, 150}, {450, 450, 150, 150}, {0, 600, 150, 150}, {150, 600, 150, 150}, {300, 600, 150, 150}, {450, 600, 150, 150}}},
};

QVector<QRect> rects(const std::vector<CellVector>& cells)
{
    QVector<QRect> out;
    for (const CellVector& cell : cells) {
        out.append(QRect(cell.x, cell.y, cell.w, cell.h));
    }
    return out;
}

QVector<qint64> numbers(const std::vector<qint64>& values)
{
    QVector<qint64> out;
    for (const qint64 value : values) {
        out.append(value);
    }
    return out;
}

QVector<Air::Album::Row> rowsOf(const AssemblyVector& scenario)
{
    QVector<Air::Album::Row> rows;
    for (const RowVector& vector : scenario.rows) {
        Air::Album::Row row;
        row.n = vector.n;
        row.file = vector.file;
        row.author = QString::fromLatin1(vector.author);
        row.id = QByteArray::fromHex(vector.id);
        row.timeMs = vector.t;
        row.plain = vector.plain;
        row.movedMs = vector.moved;
        rows.append(row);
    }
    return rows;
}

Air::EntryMarks reacted(std::initializer_list<std::pair<const char*, const char*>> reactions)
{
    Air::EntryMarks marks;
    for (const auto& reaction : reactions) {
        marks.react(QString::fromLatin1(reaction.second), QString::fromUtf8(reaction.first), true);
    }
    return marks;
}
} // namespace

class TestAirAlbum : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void cleanup();

    void tagsReadAsTheVectorsSay();
    void aTagIsMadeAsTheVectorsHaveIt();
    void theGridIsTheTableOfTheContract();
    void cellsAreDrawnAsTheVectorsHaveThem();
    void namesOfAnAlbumNeverRepeat();
    void notificationsSayWhatTheAlbumHolds();
    void theWordsOfAnAlbumAreRussianToo();
    void rowsJoinAlbumsAsTheVectorsHaveThem();
    void aMovingAlbumSaysWhenItTurnsQuiet();
    void anAlbumKeepsItsItemsByIndexOnceQuiet();
    void aPlanTagsEveryItemOfOneAlbum();
    void aPlanTakesTwoToTwentyPhotosAndVideosOnly();
    void theCaptionFitsOneMessage();
    void reactionsOfAnAlbumCountEachPersonOncePerEmoji();
    void theMarkOfAnAlbumIsItsLeastItem();
    void theProgressOfAnAlbumCountsItsItemsAndBytes();
    void anAlbumAlertsOnceBetweenTwoPeople();
    void anAlbumAlertsOnceInAGroup();

private:
    void use(const QString& language);
    std::unique_ptr<QTranslator> translator;
};

void TestAirAlbum::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirAlbum::cleanup()
{
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
        translator.reset();
    }
}

void TestAirAlbum::use(const QString& language)
{
    cleanup();
    translator.reset(new QTranslator);
    QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
    QCoreApplication::installTranslator(translator.get());
}

void TestAirAlbum::tagsReadAsTheVectorsSay()
{
    for (const TagVector& vector : tagVectors) {
        const QByteArray id = QByteArray::fromHex(vector.hex);
        const Air::Album::Where where =
            vector.text ? Air::Album::Where::Text : Air::Album::Where::File;
        Air::Album::Tag tag;
        QVERIFY2(Air::Album::readTag(id, where, &tag) == vector.album, vector.name);
        QVERIFY2(Air::Album::readTag(id, where) == vector.album, vector.name);
        if (!vector.album) {
            continue;
        }
        QCOMPARE(tag.albumId.toHex(), QByteArray(vector.albumId));
        QCOMPARE(tag.index, vector.index);
        QCOMPARE(tag.isCaption(), vector.index < 0);
        QCOMPARE(tag.count, vector.count);
        QCOMPARE(tag.videos, vector.videos);
        QCOMPARE(tag.hasCaption, vector.caption);
    }
}

void TestAirAlbum::aTagIsMadeAsTheVectorsHaveIt()
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray::fromHex("0102030405060708");
    tag.index = 0;
    tag.count = 3;
    tag.videos = 1;
    tag.hasCaption = true;
    QByteArray random;
    for (int i = 0xA0; i < 0xB0; ++i) {
        random.append(static_cast<char>(i));
    }
    QCOMPARE(Air::Album::makeTag(tag, random).toHex().toUpper(),
             QByteArray(tagVectors[0].hex));
    tag.index = -1;
    QByteArray captionRandom;
    for (int i = 0xC0; i < 0xD0; ++i) {
        captionRandom.append(static_cast<char>(i));
    }
    QCOMPARE(Air::Album::makeTag(tag, captionRandom).toHex().toUpper(),
             QByteArray(tagVectors[2].hex));
    // Without the random part given, it is made anew for each.
    const QByteArray first = Air::Album::makeTag(tag);
    const QByteArray second = Air::Album::makeTag(tag);
    QCOMPARE(first.size(), Air::Album::tagBytes);
    QCOMPARE(first.left(16), second.left(16));
    QVERIFY(first.mid(16) != second.mid(16));
    QVERIFY(Air::Album::readTag(first, Air::Album::Where::Text));
    QVERIFY(Air::Album::newAlbumId() != Air::Album::newAlbumId());
    QCOMPARE(Air::Album::newAlbumId().size(), Air::Album::albumIdBytes);
}

void TestAirAlbum::theGridIsTheTableOfTheContract()
{
    for (const GridTable& table : gridTable) {
        int height = -1;
        QCOMPARE(Air::Album::gridCells(table.n, &height), rects(table.cells));
        QCOMPARE(height, table.height);
    }
    int height = -1;
    QVERIFY(Air::Album::gridCells(1, &height).isEmpty());
    QCOMPARE(height, 0);
    QVERIFY(Air::Album::gridCells(21).isEmpty());
    // Every n the tag reads has a grid of n cells: the two limits are one (section 8.1).
    for (int n = Air::Album::minCount; n <= Air::Album::maxCount; ++n) {
        QCOMPARE(Air::Album::gridCells(n).size(), n);
    }
}

void TestAirAlbum::cellsAreDrawnAsTheVectorsHaveThem()
{
    for (const DrawnVector& vector : drawnVectors) {
        int height = -1;
        const QVector<QRect> cells =
            Air::Album::drawnCells(vector.n, vector.width, vector.mirrored, &height);
        QCOMPARE(cells, rects(vector.cells));
        QCOMPARE(height, vector.height);
    }
    // Half a point goes up: 257 * 300 / 600 is 128.5.
    QCOMPARE(Air::Album::edgeAt(300, 257), 129);
    QCOMPARE(Air::Album::edgeAt(200, 257), 86);
}

void TestAirAlbum::namesOfAnAlbumNeverRepeat()
{
    for (const NameVector& vector : nameVectors) {
        QStringList names;
        for (const char* name : vector.names) {
            names.append(QString::fromUtf8(name));
        }
        QStringList sent;
        for (const char* name : vector.sent) {
            sent.append(QString::fromUtf8(name));
        }
        QCOMPARE(Air::Album::distinctNames(names), sent);
    }
    // Without case whichever comes first, as the vectors say of the other order.
    QCOMPARE(Air::Album::distinctNames({QStringLiteral("img.jpg"), QStringLiteral("IMG.JPG")}),
             (QStringList{QStringLiteral("img.jpg"), QStringLiteral("IMG_2.JPG")}));
}

void TestAirAlbum::notificationsSayWhatTheAlbumHolds()
{
    use(QStringLiteral("en"));
    for (const BodyVector& vector : bodyVectors) {
        QCOMPARE(AirStrings::albumAlertText(vector.count, vector.videos),
                 QString::fromUtf8(vector.body));
    }
    QCOMPARE(AirStrings::albumText(5, 0), QStringLiteral("Album: 5 photos"));
    QCOMPARE(AirStrings::albumHoldsText(3, 2), QStringLiteral("1 photo, 2 videos"));
}

void TestAirAlbum::theWordsOfAnAlbumAreRussianToo()
{
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::albumText(5, 0), QStringLiteral("Альбом: 5 фото"));
    QCOMPARE(AirStrings::albumText(5, 2), QStringLiteral("Альбом: 3 фото, 2 видео"));
    QCOMPARE(AirStrings::text(AirStrings::Text::AlbumViewerCount).arg(2).arg(5),
             QStringLiteral("2 из 5"));
    // KHANDAQ (task 14, 03.12.2026): the words of section 1.5 in every language of the client.
    const struct
    {
        const char* language;
        QString tooMany;
        QString chosen;
        QString sending;
        QString received;
        QString notSent;
    } languages[] = {
        {"ru", QStringLiteral("Не больше 20 фото и видео за раз"), QStringLiteral("Выбрано: 3 из 20"),
         QStringLiteral("Отправка: 7 из 20, 43%"), QStringLiteral("Получено: 7 из 20"),
         QStringLiteral("Не отправлено: 2")},
        {"ar", QStringLiteral("حتى 20 صورة ومقطع فيديو في المرة الواحدة"),
         QStringLiteral("المحدد: 3 من 20"), QStringLiteral("جارٍ الإرسال: 7 من 20، 43%"),
         QStringLiteral("تم الاستلام: 7 من 20"), QStringLiteral("لم يُرسل: 2")},
        {"zh_CN", QStringLiteral("一次最多 20 张照片和视频"), QStringLiteral("已选：3 / 20"),
         QStringLiteral("正在发送：7 / 20，43%"), QStringLiteral("已接收：7 / 20"),
         QStringLiteral("未发送：2")},
    };
    for (const auto& expected : languages) {
        use(QString::fromLatin1(expected.language));
        using AirStrings::Text;
        QCOMPARE(AirStrings::text(Text::AlbumTooMany), expected.tooMany);
        QCOMPARE(AirStrings::text(Text::AlbumChosen).arg(3).arg(20), expected.chosen);
        QCOMPARE(AirStrings::text(Text::AlbumSending).arg(7).arg(20).arg(43), expected.sending);
        QCOMPARE(AirStrings::text(Text::AlbumReceived).arg(7).arg(20), expected.received);
        QCOMPARE(AirStrings::text(Text::AlbumNotSent).arg(2), expected.notSent);
        QVERIFY(AirStrings::text(Text::AlbumSaveItem) != QStringLiteral("Save"));
    }
}

void TestAirAlbum::rowsJoinAlbumsAsTheVectorsHaveThem()
{
    for (const AssemblyVector& scenario : assemblyVectors) {
        const Air::Album::Assembly assembly =
            Air::Album::assemble(scenario.person, scenario.now, rowsOf(scenario));
        QVERIFY2(assembly.grids.size() == static_cast<int>(scenario.grids.size()), scenario.name);
        for (int i = 0; i < assembly.grids.size(); ++i) {
            const Air::Album::Grid& grid = assembly.grids.at(i);
            const GridVector& expected = scenario.grids.at(static_cast<size_t>(i));
            QVERIFY2(grid.anchor == expected.anchor, scenario.name);
            QVERIFY2(grid.cells == numbers(expected.cells), scenario.name);
            QVERIFY2(grid.caption == expected.caption, scenario.name);
        }
        QVERIFY2(assembly.hidden == numbers(scenario.hidden), scenario.name);
    }
}

void TestAirAlbum::aMovingAlbumSaysWhenItTurnsQuiet()
{
    // The vector "waiting": the album last moved at T0 + 1000 and waits for its third item.
    const AssemblyVector& waiting = assemblyVectors[4];
    QCOMPARE(QByteArray(waiting.name), QByteArray("waiting"));
    const Air::Album::Assembly assembly =
        Air::Album::assemble(waiting.person, waiting.now, rowsOf(waiting));
    QCOMPARE(assembly.quietAtMs, waiting.rows.at(1).moved + Air::Album::quietMs);
    // A whole album has nothing to wait for, and one that is quiet nothing to turn.
    const AssemblyVector& late = assemblyVectors[6];
    QCOMPARE(QByteArray(late.name), QByteArray("late-item"));
    QCOMPARE(Air::Album::assemble(late.person, late.now, rowsOf(late)).quietAtMs, qint64(-1));
    QCOMPARE(Air::Album::assemble(waiting.person, waiting.now + Air::Album::quietMs,
                                  rowsOf(waiting))
                 .quietAtMs,
             qint64(-1));
}

void TestAirAlbum::anAlbumKeepsItsItemsByIndexOnceQuiet()
{
    const AssemblyVector& quiet = assemblyVectors[5];
    QCOMPARE(QByteArray(quiet.name), QByteArray("quiet-90-s"));
    const Air::Album::Assembly assembly =
        Air::Album::assemble(quiet.person, quiet.now, rowsOf(quiet));
    QCOMPARE(assembly.grids.size(), 1);
    // The cells are what is here; the items keep their places, for Reply and the reactions.
    QCOMPARE(assembly.grids.at(0).items, (QVector<qint64>{0, -1, 1}));
    QCOMPARE(assembly.grids.at(0).shape.count, 3);
}

void TestAirAlbum::aPlanTagsEveryItemOfOneAlbum()
{
    const QStringList names{QStringLiteral("a.jpg"), QStringLiteral("clip.mp4"),
                            QStringLiteral("a.jpg")};
    const Air::Album::Plan plan = Air::Album::plan(names, QStringLiteral("  At the sea  "));
    QCOMPARE(plan.itemIds.size(), 3);
    QCOMPARE(plan.names,
             (QStringList{QStringLiteral("a.jpg"), QStringLiteral("clip.mp4"),
                          QStringLiteral("a_2.jpg")}));
    QSet<QByteArray> ids;
    for (int index = 0; index < plan.itemIds.size(); ++index) {
        Air::Album::Tag tag;
        QVERIFY(Air::Album::readTag(plan.itemIds.at(index), Air::Album::Where::File, &tag));
        QCOMPARE(tag.albumId, plan.shape.albumId);
        QCOMPARE(tag.index, index);
        QCOMPARE(tag.count, 3);
        QCOMPARE(tag.videos, 1);
        QVERIFY(tag.hasCaption);
        ids.insert(plan.itemIds.at(index));
    }
    QCOMPARE(ids.size(), 3);
    Air::Album::Tag caption;
    QVERIFY(Air::Album::readTag(plan.captionId, Air::Album::Where::Text, &caption));
    QVERIFY(caption.isCaption());
    QCOMPARE(caption.albumId, plan.shape.albumId);
    // Each Send is an album of its own; without words there is no caption.
    const Air::Album::Plan again = Air::Album::plan(names, QStringLiteral(" "));
    QVERIFY(again.shape.albumId != plan.shape.albumId);
    QVERIFY(again.captionId.isEmpty());
    Air::Album::Tag item;
    QVERIFY(Air::Album::readTag(again.itemIds.at(0), Air::Album::Where::File, &item));
    QVERIFY(!item.hasCaption);
}

/** KHANDAQ (task 14, 03.12.2026): up to 20, in any mix; the 21st makes none (section 1.1). */
void TestAirAlbum::aPlanTakesTwoToTwentyPhotosAndVideosOnly()
{
    QVERIFY(Air::Album::plan({QStringLiteral("a.jpg")}, QString()).itemIds.isEmpty());
    QStringList twenty;
    for (int i = 0; i < 20; ++i) {
        const QString kind = i % 3 == 0 ? QStringLiteral("mp4") : QStringLiteral("png");
        twenty.append(QStringLiteral("%1.%2").arg(i).arg(kind));
    }
    for (const int count : {2, 10, 15, 20}) {
        const Air::Album::Plan plan =
            Air::Album::plan(twenty.mid(0, count), QStringLiteral("Trip"));
        QCOMPARE(plan.itemIds.size(), count);
        Air::Album::Tag last;
        QVERIFY(Air::Album::readTag(plan.itemIds.last(), Air::Album::Where::File, &last));
        QCOMPARE(last.index, count - 1);
        QCOMPARE(last.count, count);
        QCOMPARE(last.videos, (count + 2) / 3);
        QVERIFY(Air::Album::readTag(plan.captionId, Air::Album::Where::Text));
    }
    twenty.append(QStringLiteral("20.png"));
    QVERIFY(Air::Album::plan(twenty, QString()).itemIds.isEmpty());
    QVERIFY(!Air::Album::canGoAsAlbum(twenty));
    // Documents, voice notes and anything else are never part of an album.
    QVERIFY(!Air::Album::canGoAsAlbum({QStringLiteral("a.jpg"), QStringLiteral("plan.pdf")}));
    QVERIFY(!Air::Album::canGoAsAlbum(
        {QStringLiteral("a.jpg"), QStringLiteral("voice_1.file.m4a")}));
    QVERIFY(Air::Album::canGoAsAlbum({QStringLiteral("A.HEIC"), QStringLiteral("b.MOV")}));
}

void TestAirAlbum::theCaptionFitsOneMessage()
{
    QVERIFY(Air::Album::captionFits(QString(Air::Album::captionMaxBytes, QLatin1Char('a'))));
    QVERIFY(!Air::Album::captionFits(QString(Air::Album::captionMaxBytes + 1, QLatin1Char('a'))));
    // Bytes of UTF-8, not characters: two for a Cyrillic letter, four for an emoji.
    QVERIFY(Air::Album::captionFits(QString(667, QChar(0x0436))));
    QVERIFY(!Air::Album::captionFits(QString(668, QChar(0x0436))));
    QString faces;
    for (int i = 0; i < 334; ++i) {
        faces += QString::fromUtf8("\xF0\x9F\x98\x80");
    }
    QVERIFY(!Air::Album::captionFits(faces));
    faces.chop(2);
    QVERIFY(Air::Album::captionFits(faces));
}

void TestAirAlbum::reactionsOfAnAlbumCountEachPersonOncePerEmoji()
{
    const Air::EntryMarks merged = Air::Album::mergedMarks(
        {reacted({{"\xE2\x9D\xA4", "anna"}, {"\xF0\x9F\x91\x8D", "bilal"}}),
         reacted({{"\xE2\x9D\xA4", "anna"}}), reacted({{"\xE2\x9D\xA4", "omar"}})});
    QCOMPARE(merged.reactions.size(), 2);
    QCOMPARE(merged.reactions.at(0).emoji, QString::fromUtf8("\xE2\x9D\xA4"));
    QCOMPARE(merged.reactions.at(0).actors,
             (QStringList{QStringLiteral("anna"), QStringLiteral("omar")}));
    QCOMPARE(merged.reactions.at(1).actors, QStringList{QStringLiteral("bilal")});
    QVERIFY(!merged.edited);
    QVERIFY(Air::Album::mergedMarks({}).isEmpty());
}

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.2): the progress of a whole album: the
 * items whole of its count; for ours the share of the bytes of the items here that went, while one
 * still goes or waits to go, then how many were not sent; for theirs only while one comes. A cell
 * whose item has not come counts toward the count only.
 */
void TestAirAlbum::theProgressOfAnAlbumCountsItsItemsAndBytes()
{
    using Air::Album::ItemMove;
    using Says = Air::Album::Progress::Says;
    const auto item = [](ToxFile::FileStatus status, qint64 size, qint64 moved) {
        ItemMove move;
        move.here = true;
        move.status = status;
        move.size = size;
        move.moved = moved;
        return move;
    };
    // 20 of ours: 7 went whole, one half way, the rest wait their turn.
    QVector<ItemMove> twenty;
    for (int i = 0; i < 20; ++i) {
        twenty.append(item(i < 7 ? ToxFile::FINISHED : ToxFile::INITIALIZING, 1000, 0));
    }
    twenty[7] = item(ToxFile::TRANSMITTING, 1000, 600);
    Air::Album::Progress progress = Air::Album::progressOf(true, 20, twenty);
    QVERIFY(progress.says == Says::Sending);
    QCOMPARE(progress.whole, 7);
    QCOMPARE(progress.count, 20);
    QCOMPARE(progress.percent, 38);
    QCOMPARE(progress.failed, 0);

    // A sample past its size counts as its size, one of a paused item as it is.
    twenty[7] = item(ToxFile::PAUSED, 1000, 5000);
    QCOMPARE(Air::Album::progressOf(true, 20, twenty).percent, 40);

    // Nothing goes any more: two broke or were cancelled, the rest went.
    for (ItemMove& move : twenty) {
        move = item(ToxFile::FINISHED, 1000, 0);
    }
    twenty[3] = item(ToxFile::BROKEN, 1000, 200);
    twenty[15] = item(ToxFile::CANCELED, 1000, 0);
    progress = Air::Album::progressOf(true, 20, twenty);
    QVERIFY(progress.says == Says::NotSent);
    QCOMPARE(progress.whole, 18);
    QCOMPARE(progress.failed, 2);
    // While one of them goes again, the album goes.
    twenty[3] = item(ToxFile::INITIALIZING, 1000, 0);
    progress = Air::Album::progressOf(true, 20, twenty);
    QVERIFY(progress.says == Says::Sending);
    QCOMPARE(progress.percent, 90);
    QCOMPARE(progress.failed, 1);
    // All of it went: nothing to say.
    twenty[3] = item(ToxFile::FINISHED, 1000, 0);
    twenty[15] = item(ToxFile::FINISHED, 1000, 0);
    QVERIFY(Air::Album::progressOf(true, 20, twenty).says == Says::Nothing);

    // 15 that come: 4 here whole, one comes, 10 not here yet.
    QVector<ItemMove> fifteen(15);
    for (int i = 0; i < 4; ++i) {
        fifteen[i] = item(ToxFile::FINISHED, 1000, 0);
    }
    fifteen[4] = item(ToxFile::TRANSMITTING, 1000, 100);
    progress = Air::Album::progressOf(false, 15, fifteen);
    QVERIFY(progress.says == Says::Received);
    QCOMPARE(progress.whole, 4);
    QCOMPARE(progress.count, 15);
    // One that waits for Accept moves nothing, and one that stopped is no failure of ours.
    fifteen[4] = item(ToxFile::INITIALIZING, 1000, 0);
    QVERIFY(Air::Album::progressOf(false, 15, fifteen).says == Says::Nothing);
    fifteen[4] = item(ToxFile::BROKEN, 1000, 0);
    QVERIFY(Air::Album::progressOf(false, 15, fifteen).says == Says::Nothing);

    // An album of nothing here, or of empty files, says no share it cannot have.
    QVERIFY(Air::Album::progressOf(true, 2, QVector<ItemMove>(2)).says == Says::Nothing);
    progress =
        Air::Album::progressOf(true, 2, {item(ToxFile::INITIALIZING, 0, 0), ItemMove{}});
    QVERIFY(progress.says == Says::Sending);
    QCOMPARE(progress.percent, 0);
}

/** The mark of an album of ours: failed when an item failed, else what its least item has. */
void TestAirAlbum::theMarkOfAnAlbumIsItsLeastItem()
{
    using Air::EntryStatus;
    QCOMPARE(Air::Album::mergedStatus({}), EntryStatus::None);
    QCOMPARE(Air::Album::mergedStatus({EntryStatus::Seen, EntryStatus::Delivered}),
             EntryStatus::Delivered);
    QCOMPARE(Air::Album::mergedStatus({EntryStatus::Delivered, EntryStatus::Sending,
                                       EntryStatus::Seen}),
             EntryStatus::Sending);
    QCOMPARE(Air::Album::mergedStatus({EntryStatus::Seen, EntryStatus::Failed,
                                       EntryStatus::Transit}),
             EntryStatus::Failed);
    QCOMPARE(Air::Album::mergedStatus({EntryStatus::None, EntryStatus::Sent}), EntryStatus::Sent);
}

namespace {
QByteArray albumTag(int index, int count, int videos, bool hasCaption, char album = '\x01')
{
    Air::Album::Tag tag;
    tag.albumId = QByteArray(Air::Album::albumIdBytes, album);
    tag.index = index;
    tag.count = count;
    tag.videos = videos;
    tag.hasCaption = hasCaption;
    return Air::Album::makeTag(tag);
}
} // namespace

/**
 * Section 5.5: the first row of an album alerts, with what it holds; the same row again answers
 * the same; the other items and the caption do not; a caption that comes first alerts for the
 * album, with its words; an ordinary file alerts as before.
 */
void TestAirAlbum::anAlbumAlertsOnceBetweenTwoPeople()
{
    const qint64 t0 = 1764500000000;
    Air::Album::AlertGate gate;
    const QString chat = QStringLiteral("anna");
    const QByteArray second = albumTag(1, 3, 1, true);

    const Air::Album::AlertGate::Verdict first = gate.file(chat, chat, second, t0);
    QVERIFY(first.alerts);
    QVERIFY(first.album);
    QCOMPARE(first.count, 3);
    QCOMPARE(first.videos, 1);
    QVERIFY(gate.file(chat, chat, second, t0 + 10).alerts);
    QVERIFY(!gate.file(chat, chat, albumTag(0, 3, 1, true), t0 + 20).alerts);
    const Air::Album::AlertGate::Verdict caption =
        gate.personText(chat, chat, albumTag(-1, 3, 1, true), QStringLiteral("Sea"), t0 + 30);
    QVERIFY(!caption.alerts);
    QVERIFY(caption.album);

    // Another album whose caption comes first.
    const Air::Album::AlertGate::Verdict words = gate.personText(
        chat, chat, albumTag(-1, 2, 0, true, '\x02'), QStringLiteral("Hills"), t0 + 40);
    QVERIFY(words.alerts);
    QVERIFY(words.album);
    QCOMPARE(words.caption, QStringLiteral("Hills"));
    QCOMPARE(words.count, 2);
    QVERIFY(!gate.file(chat, chat, albumTag(0, 2, 0, true, '\x02'), t0 + 50).alerts);

    // An item that says otherwise than the first (another count) is a file of its own and alerts
    // as one.
    const Air::Album::AlertGate::Verdict otherShape =
        gate.file(chat, chat, albumTag(2, 4, 1, true), t0 + 55);
    QVERIFY(otherShape.alerts);
    QVERIFY(!otherShape.album);

    // The same album in another chat is another album; an untagged file and text alert alone.
    QVERIFY(gate.file(QStringLiteral("bilal"), QStringLiteral("bilal"), second, t0 + 60).alerts);
    const Air::Album::AlertGate::Verdict plain =
        gate.file(chat, chat, QByteArray(32, '\x05'), t0 + 70);
    QVERIFY(plain.alerts);
    QVERIFY(!plain.album);
    QVERIFY(!gate.personText(chat, chat, QByteArray(32, '\x05'), QStringLiteral("hi"), t0 + 80)
                 .album);

    // Forgotten half an hour after its last row: it alerts again.
    QVERIFY(gate.file(chat, chat, albumTag(2, 3, 1, true),
                      t0 + 30 + Air::Album::AlertGate::forgetMs + 1)
                .alerts);
}

/**
 * In a group a text has no tag: the author's first plain text up to 5 s after item count minus 1
 * is the caption and alerts nobody, when the flag says there is one.
 */
void TestAirAlbum::anAlbumAlertsOnceInAGroup()
{
    const qint64 t0 = 1764500000000;
    Air::Album::AlertGate gate;
    const QString chat = QStringLiteral("group");
    const QString member = QStringLiteral("omar");

    QVERIFY(!gate.groupText(chat, member, true, t0).album);
    QVERIFY(gate.file(chat, member, albumTag(0, 2, 0, true), t0).alerts);
    // Before the last item a text is a text.
    QVERIFY(gate.groupText(chat, member, true, t0 + 100).alerts);
    QVERIFY(!gate.file(chat, member, albumTag(1, 2, 0, true), t0 + 1000).alerts);
    // Not plain, or of another member: no caption.
    QVERIFY(gate.groupText(chat, member, false, t0 + 1500).alerts);
    QVERIFY(gate.groupText(chat, QStringLiteral("anna"), true, t0 + 1600).alerts);
    const Air::Album::AlertGate::Verdict caption = gate.groupText(chat, member, true, t0 + 2000);
    QVERIFY(!caption.alerts);
    QVERIFY(caption.album);
    // Only one caption.
    QVERIFY(gate.groupText(chat, member, true, t0 + 2500).alerts);

    // Without the flag, or past 5 s, the text alerts.
    QVERIFY(gate.file(chat, member, albumTag(1, 2, 0, false, '\x03'), t0 + 3000).alerts);
    QVERIFY(gate.groupText(chat, member, true, t0 + 3100).alerts);
    QVERIFY(gate.file(chat, member, albumTag(1, 2, 0, true, '\x04'), t0 + 4000).alerts);
    QVERIFY(gate.groupText(chat, member, true, t0 + 9001).alerts);
}

QTEST_GUILESS_MAIN(TestAirAlbum)
#include "airalbum_test.moc"

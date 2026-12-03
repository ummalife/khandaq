#pragma once

#include <cstddef>
#include <cstdint>

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the most a file may weigh, 2 GiB, to a person and
 * in a group, sent and taken. A file of exactly the cap goes; one byte more is refused.
 */
constexpr std::uint64_t KHANDAQ_MAX_FILE_TRANSFER_BYTES = 2048ULL * 1024ULL * 1024ULL;

/**
 * KHANDAQ (task 14, section 3): the most a group file of version 0x01 may weigh, 200 MiB: every
 * client takes it. A larger one goes as the v2 offer, which no earlier client takes.
 */
constexpr std::uint64_t KHANDAQ_V1_FILE_TRANSFER_BYTES = 200ULL * 1024ULL * 1024ULL;

/** Single-packet NGC file payload (TRIfA pkt 0x11). */
constexpr std::size_t NGC_SINGLE_PKT_MAX_FILESIZE = 36701;

constexpr std::uint8_t NGC_PKT_FILE = 0x11;
constexpr std::uint8_t NGC_PKT_SYNC_FILE = 0x03;
constexpr std::uint8_t NGC_PKT_FILE_BEGIN = 0x12;
constexpr std::uint8_t NGC_PKT_FILE_CHUNK = 0x13;
/** A receiver asks the sender for the chunks it misses (Air::FileRequest). */
constexpr std::uint8_t NGC_PKT_FILE_REQUEST = 0x14;

constexpr std::size_t NGC_FILE_HEADER_SIZE = 6 + 1 + 1 + 32 + 4 + 255;
constexpr std::size_t NGC_FILE_BEGIN_SIZE = NGC_FILE_HEADER_SIZE + 8 + 4 + 4;
constexpr std::size_t NGC_FILE_CHUNK_HEADER_SIZE = 6 + 1 + 1 + 32 + 4 + 4;
constexpr std::size_t NGC_FILE_REQUEST_HEADER_SIZE = 6 + 1 + 1 + 32 + 4;
constexpr std::size_t NGC_MAX_PACKET_SIZE = 37000;
constexpr std::size_t NGC_CHUNK_PAYLOAD_MAX = NGC_MAX_PACKET_SIZE - NGC_FILE_CHUNK_HEADER_SIZE;

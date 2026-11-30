#!/usr/bin/env python3
# KHANDAQ (C3, video keyframe recovery): a damaged H264 frame is not decoded; the picture holds the last whole frame
# and the sender is asked for a keyframe.
#
# toxav has no retransmission of video fragments, and vc_iterate decoded every frame that came, whole or not, and
# every frame after a lost one. Such a frame decodes against references the decoder does not have; the picture stays
# broken until the next keyframe, which the sender makes every 6 s on its own. On the loopback bench (H264, the
# network loss applied to the A/V packets) 70-77 % of the frames shown at 5 % loss were broken (PSNR under 25 dB).
#
# vc_hold_for_keyframe (video.c) now asks the sender for a keyframe over the comm channel
# (PACKET_TOXAV_COMM_CHANNEL_REQUEST_KEYFRAME, which zoff's toxav answers with a forced keyframe) while a frame is
# damaged, at most once in VIDEO_MIN_REQUEST_KEYFRAME_INTERVAL_MS_FOR_KF. An H264 frame with fragments missing or a
# lost frame before it, and every frame after it until a whole IDR, is not decoded, so the picture holds the last
# whole frame. An H264 frame counts as a keyframe only when its first slice is an IDR: x264 also flags the recovery
# point of its intra refresh as a keyframe, and that is a P frame. A peer that does not answer the request must not
# freeze the picture: after VIDEO_KEYFRAME_WAIT_FUSE_MS without a whole IDR, frames are decoded as before until one
# comes. VP8 is decoded as it comes, as before: its keyframes are large and at a few percent of loss seldom arrive
# whole, and the iOS toxav, the peer VP8 is for, does not answer the request; holding it left the picture stale
# longer on the bench (53 -> 79 % of the time at 5 % loss). H265 is left as it was. Nothing changes on the wire.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore and its amalgamation) carries the same text;
# scripts/check-toxav-calls.py holds them together.
#
# Context-independent substring replace (robust to line drift), same convention as the other apply_khandaq_*.py
# scripts. A target that is missing or not unique fails the build, so an .so cannot ship without the change. Run
# during the native build against a freshly-cloned toxcore tree, after apply_khandaq_toxav_vp8_rate.py:
#   python3 apply_khandaq_toxav_keyframe_wait.py toxav
import os
import sys

MARKER = "KHANDAQ (C3, video keyframe recovery)"

# --- video.h: the state of the wait for a keyframe ---
ORIG_FIELDS = "    uint8_t send_keyframe_request_received;\n"

REPL_FIELDS = ("    uint8_t send_keyframe_request_received;\n"
               "    /* KHANDAQ (C3, video keyframe recovery): see vc_hold_for_keyframe() in video.c */\n"
               "    uint8_t keyframe_wait_state;\n"
               "    uint8_t keyframe_request_sent;\n"
               "    uint64_t keyframe_wait_since_ms;\n"
               "    uint64_t keyframe_request_sent_ms;\n")

# --- video.c: the wait, ahead of vc_iterate ---
ORIG_HOLD = ("/* --- VIDEO DECODING happens here --- */\n"
             "/* --- VIDEO DECODING happens here --- */\n"
             "/* --- VIDEO DECODING happens here --- */\n"
             "uint8_t vc_iterate(VCSession *vc, Tox *tox, uint8_t skip_video_flag, uint64_t *a_r_timestamp,\n")

REPL_HOLD = (
    "/* KHANDAQ (C3, video keyframe recovery): toxav decoded every frame that came, whole or not, and every frame after\n"
    " * a lost one. Such a frame decodes against references the decoder does not have, and the picture stayed broken\n"
    " * until the next keyframe, which the sender makes every 6 s on its own. Now the sender is asked for a keyframe\n"
    " * (PACKET_TOXAV_COMM_CHANNEL_REQUEST_KEYFRAME, which zoff's toxav answers with a forced keyframe) at most once in\n"
    " * VIDEO_MIN_REQUEST_KEYFRAME_INTERVAL_MS_FOR_KF while a frame is damaged; and an H264 frame with fragments\n"
    " * missing or a lost frame before it, and every frame after it until a whole IDR, is not decoded, so the picture\n"
    " * holds the last whole frame. A peer that does not answer must not freeze the picture: after\n"
    " * VIDEO_KEYFRAME_WAIT_FUSE_MS without a whole IDR, frames are decoded as before until one comes. */\n"
    "#define VIDEO_KEYFRAME_WAIT_FUSE_MS (1500)\n"
    "\n"
    "enum {\n"
    "    VIDEO_KEYFRAME_WAIT_NONE = 0,\n"
    "    VIDEO_KEYFRAME_WAIT_HOLDING = 1,\n"
    "    VIDEO_KEYFRAME_WAIT_FUSE_BLOWN = 2,\n"
    "};\n"
    "\n"
    "/* Whether an H264 frame (Annex B) is an IDR, by the type of its first slice. x264 also flags the recovery point of\n"
    " * its intra refresh as a keyframe, and that is a P frame (NAL type 1) that needs the frames before it. A payload\n"
    " * without start codes is taken at its keyframe flag. */\n"
    "static bool vc_h264_frame_is_idr(const uint8_t *data, uint32_t length, bool keyframe_flag)\n"
    "{\n"
    "    bool has_start_code = false;\n"
    "\n"
    "    for (uint32_t i = 0; i + 3 < length; ++i) {\n"
    "        if (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {\n"
    "            has_start_code = true;\n"
    "            const uint8_t nal_type = data[i + 3] & 0x1F;\n"
    "\n"
    "            if (nal_type >= 1 && nal_type <= 5) {\n"
    "                return nal_type == 5;\n"
    "            }\n"
    "\n"
    "            i += 2;\n"
    "        }\n"
    "    }\n"
    "\n"
    "    return has_start_code ? false : keyframe_flag;\n"
    "}\n"
    "\n"
    "/* Returns true when `p` is not to be decoded; the caller frees it. `frames_lost_before` is the number of frames\n"
    " * missing between the last frame taken and this one. */\n"
    "static bool vc_hold_for_keyframe(VCSession *vc, Tox *tox, const struct RTPHeader *header, const struct RTPMessage *p,\n"
    "                                 uint32_t full_data_len, bool keyframe_flag, bool h264_frame, int32_t frames_lost_before)\n"
    "{\n"
    "    if (vc->video_decoder_codec_used == TOXAV_ENCODER_CODEC_USED_H265) {\n"
    "        return false;\n"
    "    }\n"
    "\n"
    "    const uint64_t now = current_time_monotonic(vc->av->toxav_mono_time);\n"
    "    const bool whole = header->received_length_full >= full_data_len;\n"
    "\n"
    "    if (whole && keyframe_flag && (!h264_frame || vc_h264_frame_is_idr(p->data, full_data_len, keyframe_flag))) {\n"
    "        vc->keyframe_wait_state = VIDEO_KEYFRAME_WAIT_NONE;\n"
    "        return false;\n"
    "    }\n"
    "\n"
    "    const bool damaged = !whole || frames_lost_before > 0;\n"
    "\n"
    "    if (damaged && vc->keyframe_wait_state == VIDEO_KEYFRAME_WAIT_NONE) {\n"
    "        vc->keyframe_wait_state = VIDEO_KEYFRAME_WAIT_HOLDING;\n"
    "        vc->keyframe_wait_since_ms = now;\n"
    "    }\n"
    "\n"
    "    if ((damaged || vc->keyframe_wait_state == VIDEO_KEYFRAME_WAIT_HOLDING)\n"
    "            && (vc->keyframe_request_sent == 0\n"
    "                || now - vc->keyframe_request_sent_ms >= VIDEO_MIN_REQUEST_KEYFRAME_INTERVAL_MS_FOR_KF)) {\n"
    "        uint8_t request[2];\n"
    "        request[0] = PACKET_TOXAV_COMM_CHANNEL;\n"
    "        request[1] = PACKET_TOXAV_COMM_CHANNEL_REQUEST_KEYFRAME;\n"
    "        const int result = video_send_custom_lossless_packet(tox, vc->friend_number, request, sizeof(request));\n"
    "        vc->keyframe_request_sent = 1;\n"
    "        vc->keyframe_request_sent_ms = now;\n"
    "        LOGGER_API_DEBUG(tox, \"video damaged (whole=%d lost_before=%d), keyframe requested: %d\", (int)whole,\n"
    "                         (int)frames_lost_before, result);\n"
    "    }\n"
    "\n"
    "    /* VP8 is decoded as it comes, as before; only the request is new. Its keyframes are large and at a few\n"
    "     * percent of loss seldom arrive whole, and the iOS toxav, the peer VP8 is for, does not answer the\n"
    "     * request: on the bench holding VP8 left the picture stale longer than its damaged frames did. */\n"
    "    if (!h264_frame || vc->keyframe_wait_state != VIDEO_KEYFRAME_WAIT_HOLDING) {\n"
    "        return false;\n"
    "    }\n"
    "\n"
    "    if (now - vc->keyframe_wait_since_ms >= VIDEO_KEYFRAME_WAIT_FUSE_MS) {\n"
    "        LOGGER_API_WARNING(tox, \"no whole keyframe %d ms after a damaged frame, decoding as it comes\",\n"
    "                           (int)(now - vc->keyframe_wait_since_ms));\n"
    "        vc->keyframe_wait_state = VIDEO_KEYFRAME_WAIT_FUSE_BLOWN;\n"
    "        return false;\n"
    "    }\n"
    "\n"
    "    return true;\n"
    "}\n"
    "\n"
    "/* --- VIDEO DECODING happens here --- */\n"
    "/* --- VIDEO DECODING happens here --- */\n"
    "/* --- VIDEO DECODING happens here --- */\n"
    "uint8_t vc_iterate(VCSession *vc, Tox *tox, uint8_t skip_video_flag, uint64_t *a_r_timestamp,\n")

# --- video.c, vc_iterate: remember how many frames were lost before this one ---
ORIG_LOST = ("        if ((int32_t)header_v3_0->sequnum != (int32_t)(vc->last_seen_fragment_seqnum + 1)) {\n"
             "            int32_t missing_frames_count = (int32_t)header_v3_0->sequnum -\n"
             "                                           (int32_t)(vc->last_seen_fragment_seqnum + 1);\n")

REPL_LOST = ("        // KHANDAQ (C3, video keyframe recovery): frames lost before this one; their references are gone.\n"
             "        int32_t frames_lost_before = 0;\n"
             "\n"
             "        if ((int32_t)header_v3_0->sequnum != (int32_t)(vc->last_seen_fragment_seqnum + 1)) {\n"
             "            int32_t missing_frames_count = (int32_t)header_v3_0->sequnum -\n"
             "                                           (int32_t)(vc->last_seen_fragment_seqnum + 1);\n"
             "            frames_lost_before = missing_frames_count;\n")

# --- video.c, vc_iterate: hold a damaged frame instead of decoding it ---
ORIG_GATE = ("        //* MID UNLOCK *//\n"
             "        // pthread_mutex_unlock(vc->queue_mutex);\n"
             "\n")

REPL_GATE = ("        //* MID UNLOCK *//\n"
             "        // pthread_mutex_unlock(vc->queue_mutex);\n"
             "\n"
             "        // KHANDAQ (C3, video keyframe recovery): a damaged frame, and the frames after it until a whole\n"
             "        // keyframe, are not decoded; the picture holds the last whole frame.\n"
             "        if (vc_hold_for_keyframe(vc, tox, header_v3, p, full_data_len,\n"
             "                                 (int)data_type == (int)video_frame_type_KEYFRAME,\n"
             "                                 h264_encoded_video_frame == 1, frames_lost_before)) {\n"
             "            free(p);\n"
             "            pthread_mutex_unlock(vc->queue_mutex);\n"
             "            return 0;\n"
             "        }\n"
             "\n")

PATCHES = (
    ("video.h", ((ORIG_FIELDS, REPL_FIELDS),)),
    ("video.c", ((ORIG_HOLD, REPL_HOLD), (ORIG_LOST, REPL_LOST), (ORIG_GATE, REPL_GATE))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_toxav_keyframe_wait: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_toxav_keyframe_wait: expected exactly one target in " + path
                                 + ", found " + str(count) + " -- toxcore may have changed; aborting so the build"
                                 " does not ship calls that show broken video until the next keyframe.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_toxav_keyframe_wait: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxav"))

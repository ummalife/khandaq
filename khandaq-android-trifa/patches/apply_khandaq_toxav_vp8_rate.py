#!/usr/bin/env python3
# KHANDAQ (C2, VP8 rate control): the VP8 encoder is given its time in its own units, and the desktop a slower speed
# setting.
#
# VP8 is what a call with the iOS client runs on. encode_frame_vpx gave the encoder the record time of a frame in
# milliseconds while its timebase (g_timebase) is 1/10000 s, and every frame a duration of 41 ms. The rate control
# so saw a tenth of the time pass, kept the quantizer at its maximum (50) and missed the bitrate it was set to: at
# 640x480 and 25 fps it sent 744 kbit/s for 300 and for 600, and the same 744 for 1200, where it could have spent
# twice as much. The time now goes in timebase units (pts x 10), and each frame lasts the mean time between frames;
# send_frames_vpx turns the pts it gets back into milliseconds, so the record time on the wire is as before.
#
# With the time right, the speed setting (cpu-used) decides the rest: at 16, the fastest, the encoder still sends
# 744 kbit/s for 600 at the maximum quantizer; at 8 it meets the bitrate (611) for about 1.7 times the encoding time.
# VP8E_SET_CPUUSED_VALUE is 8 on the desktop and stays 16 on Android (HW_CODEC_CONFIG_TRIFA, which every ABI of
# deps.sh builds with) until the CPU and heat of phones are measured; -DVP8E_SET_CPUUSED_VALUE=N sets it per build.
# Nothing changes on the wire.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore and its amalgamation) carries the same text;
# scripts/check-toxav-calls.py holds them together.
#
# Context-independent substring replace (robust to line drift), same convention as the other apply_khandaq_*.py
# scripts. A target that is missing or not unique fails the build, so an .so cannot ship without the change. Run
# during the native build against a freshly-cloned toxcore tree, after apply_khandaq_toxav_audio_conceal.py:
#   python3 apply_khandaq_toxav_vp8_rate.py toxav
import os
import sys

MARKER = "KHANDAQ (C2, VP8 rate control)"

# --- rtp.h: the speed setting, per platform ---
ORIG_CPU_USED = "#define VP8E_SET_CPUUSED_VALUE (16)\n"

REPL_CPU_USED = ("/* KHANDAQ (C2, VP8 rate control): the speed setting of the VP8 encoder (cpu-used; higher is faster and\n"
                 " * worse). At 16 the encoder sends 744 kbit/s for 600 at 640x480, its quantizer at the maximum; at 8 it\n"
                 " * meets the bitrate for about 1.7 times the encoding time. The desktop takes 8; Android keeps 16 until the\n"
                 " * CPU and heat of phones are measured. -DVP8E_SET_CPUUSED_VALUE=N sets it per build. */\n"
                 "#ifndef VP8E_SET_CPUUSED_VALUE\n"
                 "#ifdef HW_CODEC_CONFIG_TRIFA\n"
                 "#define VP8E_SET_CPUUSED_VALUE (16)\n"
                 "#else\n"
                 "#define VP8E_SET_CPUUSED_VALUE (8)\n"
                 "#endif\n"
                 "#endif\n")

# --- video.h: the time of the last frame and the mean frame duration, in the encoder's timebase ---
ORIG_FIELDS = "    uint64_t last_encoded_frame_ts;\n"

REPL_FIELDS = ("    uint64_t last_encoded_frame_ts;\n"
               "    /* KHANDAQ (C2, VP8 rate control): pts of the last frame given to the VP8 encoder and the mean frame\n"
               "     * duration, both in its timebase (0.1 ms) */\n"
               "    int64_t vpx_last_pts;\n"
               "    uint32_t vpx_frame_duration;\n")

# --- codecs/vpx/codec.c, encode_frame_vpx: pts and duration in timebase units ---
ORIG_ENCODE = ("#if 0\n"
               "    uint32_t duration = (ms_to_last_frame * 10) + 1;\n"
               "\n"
               "    if (duration > 10000) {\n"
               "        duration = 10000;\n"
               "    }\n"
               "\n"
               "#else\n"
               "    // set to hardcoded 24fps (this is only for vpx internal calculations!!)\n"
               "    uint32_t duration = (41 * 10); // HINT: 24fps ~= 41ms\n"
               "#endif\n"
               "\n"
               "    vpx_codec_err_t vrc = vpx_codec_encode(call->video->encoder, &img,\n"
               "                                           (int64_t) * video_frame_record_timestamp, duration,\n"
               "                                           vpx_encode_flags,\n"
               "                                           VPX_DL_REALTIME);\n")

REPL_ENCODE = ("    /* KHANDAQ (C2, VP8 rate control): the encoder counts time in its timebase, 1/10000 s (g_timebase). It\n"
               "     * was given the record time in milliseconds and 41 ms for every frame, so its rate control saw a\n"
               "     * tenth of the time pass and kept the quantizer at its maximum. The record time now goes in timebase\n"
               "     * units, each frame lasts the mean time between frames (over about 8 frames, 41 ms for the first,\n"
               "     * a gap counting 1 s at most), and the pts only goes forward. send_frames_vpx turns it back into\n"
               "     * milliseconds. */\n"
               "    VCSession *const vc = call->video;\n"
               "    int64_t pts = (int64_t)(*video_frame_record_timestamp) * 10;\n"
               "\n"
               "    if (vc->vpx_frame_duration == 0) {\n"
               "        vc->vpx_frame_duration = 41 * 10;\n"
               "    } else {\n"
               "        if (pts <= vc->vpx_last_pts) {\n"
               "            pts = vc->vpx_last_pts + 1;\n"
               "        }\n"
               "\n"
               "        int64_t since_last = pts - vc->vpx_last_pts;\n"
               "\n"
               "        if (since_last > 10000) {\n"
               "            since_last = 10000;\n"
               "        }\n"
               "\n"
               "        vc->vpx_frame_duration = (uint32_t)((7 * (int64_t)vc->vpx_frame_duration + since_last) / 8);\n"
               "\n"
               "        if (vc->vpx_frame_duration == 0) {\n"
               "            vc->vpx_frame_duration = 1;\n"
               "        }\n"
               "    }\n"
               "\n"
               "    vc->vpx_last_pts = pts;\n"
               "\n"
               "    vpx_codec_err_t vrc = vpx_codec_encode(vc->encoder, &img, pts, vc->vpx_frame_duration,\n"
               "                                           vpx_encode_flags,\n"
               "                                           VPX_DL_REALTIME);\n")

# --- codecs/vpx/codec.c, send_frames_vpx: the pts back in milliseconds ---
ORIG_RECORD_TIME = "            *video_frame_record_timestamp = (uint64_t)pkt->data.frame.pts;\n"

REPL_RECORD_TIME = ("            // KHANDAQ (C2, VP8 rate control): the pts is in the encoder's timebase (0.1 ms), the record time\n"
                    "            // in milliseconds.\n"
                    "            *video_frame_record_timestamp = (uint64_t)pkt->data.frame.pts / 10;\n")

PATCHES = (
    ("rtp.h", ((ORIG_CPU_USED, REPL_CPU_USED),)),
    ("video.h", ((ORIG_FIELDS, REPL_FIELDS),)),
    ("codecs/vpx/codec.c", ((ORIG_ENCODE, REPL_ENCODE), (ORIG_RECORD_TIME, REPL_RECORD_TIME))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_toxav_vp8_rate: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_toxav_vp8_rate: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " VP8 calls whose encoder misses its bitrate.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_toxav_vp8_rate: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxav"))

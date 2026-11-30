#!/usr/bin/env python3
# KHANDAQ (C1, audio loss concealment): a lost audio packet is made up for from the packet after it, and that packet
# is played.
#
# On a gap in the sequence numbers, ac_iterate played one Opus PLC frame and threw away the packet that showed the
# gap. Every lost packet so cost two frames of speech, and a gap of several packets one PLC frame in all. On the
# loopback bench (two toxes, speech, the network loss applied to the A/V packets), the share of speech heard was 86 %
# at 5 % loss and 68-70 % at 15 %.
#
# Each Opus packet carries a low bitrate copy of the frame before it (in-band FEC, LBRR; the encoder already runs with
# OPUS_SET_INBAND_FEC and a packet loss percentage). ac_conceal_lost_frames now decodes the last missing frame from it,
# conceals those before it with PLC, at most AUDIO_MAX_CONCEALED_MS of them, and ac_iterate then decodes the packet
# itself. Nothing changes on the wire.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore and its amalgamation) carries the same text;
# scripts/check-toxav-calls.py holds them together.
#
# Context-independent substring replace (robust to line drift), same convention as the other apply_khandaq_*.py
# scripts. A target that is missing or not unique fails the build, so an .so cannot ship without the change. Run
# during the native build against a freshly-cloned toxcore tree, after apply_khandaq_audio_length.py:
#   python3 apply_khandaq_toxav_audio_conceal.py toxav
import os
import sys

MARKER = "KHANDAQ (C1, audio loss concealment)"

# --- audio.h: how many frames are missing before the packet jbuf_read returned ---
ORIG_FIELD = ("    int32_t lp_seqnum_new; /* last incoming packet sequence number */\n")

REPL_FIELD = ("    int32_t lp_seqnum_new; /* last incoming packet sequence number */\n"
              "    /* KHANDAQ (C1, audio loss concealment): frames missing before the packet jbuf_read returned */\n"
              "    int32_t lp_missing_frames;\n")

# --- audio.c, jbuf_read: count the missing frames ---
ORIG_GAP = ("                    if (diff > 1) {\n")

REPL_GAP = ("                    if (diff > 1) {\n"
            "                        // KHANDAQ (C1, audio loss concealment): ac_iterate makes up for them.\n"
            "                        ac->lp_missing_frames = (int32_t)(diff - 1);\n")

# --- audio.c: the concealment, between jbuf_is_empty and ac_iterate ---
ORIG_CONCEAL = ("    bool res = tsb_empty(q);\n"
                "    return res;\n"
                "}\n"
                "\n"
                "uint8_t ac_iterate(ACSession *ac, uint64_t *a_r_timestamp, uint64_t *a_l_timestamp, "
                "uint64_t *v_r_timestamp,\n")

REPL_CONCEAL = (
    "    bool res = tsb_empty(q);\n"
    "    return res;\n"
    "}\n"
    "\n"
    "/* KHANDAQ (C1, audio loss concealment): makes up for the frames missing before `msg`, the packet that showed\n"
    " * the gap. Each Opus packet carries a low bitrate copy of the frame before it (in-band FEC): the last missing\n"
    " * frame is decoded from it, those before it are concealed (PLC), and the caller then decodes `msg` itself.\n"
    " * toxcore used to play one PLC frame for any gap and throw `msg` away, so a lost packet cost two frames of\n"
    " * speech. The missing frames are taken to be as long as `msg`; at most AUDIO_MAX_CONCEALED_MS is made up, so\n"
    " * that a jump of the sequence numbers (the other side restarting its audio) is not seconds of made up sound.\n"
    " * The frames go out without a timestamp, as the PLC frame did. Called with the queue unlocked. */\n"
    "#define AUDIO_MAX_CONCEALED_MS (120)\n"
    "\n"
    "static void ac_conceal_lost_frames(ACSession *ac, const struct RTPMessage *msg)\n"
    "{\n"
    "    const int32_t missing_frames = ac->lp_missing_frames;\n"
    "    ac->lp_missing_frames = 0;\n"
    "\n"
    "    if (ac->decoder == nullptr || ac->lp_sampling_rate <= 0) {\n"
    "        return;\n"
    "    }\n"
    "\n"
    "    const bool has_fec_source = msg != nullptr && msg->len > 4;\n"
    "    int frame_size = 0;\n"
    "\n"
    "    if (has_fec_source) {\n"
    "        frame_size = opus_decoder_get_nb_samples(ac->decoder, msg->data + 4, (opus_int32)(msg->len - 4));\n"
    "    }\n"
    "\n"
    "    if (frame_size <= 0) {\n"
    "        frame_size = (ac->lp_sampling_rate * ac->lp_frame_duration) / 1000;\n"
    "    }\n"
    "\n"
    "    if (frame_size <= 0 || frame_size > AUDIO_MAX_BUFFER_SIZE_PCM16_FOR_FRAME_PER_CHANNEL) {\n"
    "        return;\n"
    "    }\n"
    "\n"
    "    const int64_t max_frames = ((int64_t)ac->lp_sampling_rate * AUDIO_MAX_CONCEALED_MS / 1000) / frame_size;\n"
    "    int64_t frames = missing_frames > 0 ? missing_frames : 1;\n"
    "\n"
    "    if (frames > max_frames) {\n"
    "        frames = max_frames > 0 ? max_frames : 1;\n"
    "    }\n"
    "\n"
    "    for (int64_t i = 0; i < frames; ++i) {\n"
    "        int rc;\n"
    "\n"
    "        if (has_fec_source && i == frames - 1) {\n"
    "            rc = opus_decode(ac->decoder, msg->data + 4, (opus_int32)(msg->len - 4), ac->temp_audio_buffer,\n"
    "                             frame_size, 1);\n"
    "        } else {\n"
    "            rc = opus_decode(ac->decoder, nullptr, 0, ac->temp_audio_buffer, frame_size, 1);\n"
    "        }\n"
    "\n"
    "        if (rc <= 0) {\n"
    "            LOGGER_API_WARNING(ac->tox, \"Concealing a lost frame failed: %s\", opus_strerror(rc));\n"
    "            return;\n"
    "        }\n"
    "\n"
    "        if (ac->acb_pts) {\n"
    "            ac->acb_pts(ac->av, ac->friend_number, ac->temp_audio_buffer, rc, ac->lp_channel_count,\n"
    "                        ac->lp_sampling_rate, ac->acb_pts_user_data, 0);\n"
    "        } else if (ac->acb) {\n"
    "            ac->acb(ac->av, ac->friend_number, ac->temp_audio_buffer, rc, ac->lp_channel_count,\n"
    "                    ac->lp_sampling_rate, ac->acb_user_data);\n"
    "        }\n"
    "    }\n"
    "}\n"
    "\n"
    "uint8_t ac_iterate(ACSession *ac, uint64_t *a_r_timestamp, uint64_t *a_l_timestamp, uint64_t *v_r_timestamp,\n")

# --- audio.c, ac_iterate: the old branch is left for a gap without a packet ---
ORIG_LOST = ("        if (rc == AUDIO_LOST_FRAME_INDICATOR) {\n"
             "            LOGGER_API_DEBUG(ac->tox, \"OPUS correction for lost frame (3)\");\n")

REPL_LOST = ("        // KHANDAQ (C1, audio loss concealment): a gap that came with a packet is made up for below, and the\n"
             "        // packet is decoded; this branch is left for a gap without one.\n"
             "        if (rc == AUDIO_LOST_FRAME_INDICATOR && msg == nullptr) {\n"
             "            LOGGER_API_DEBUG(ac->tox, \"OPUS correction for lost frame (3)\");\n")

# --- audio.c, ac_iterate: make up for the gap, then go on to decode the packet ---
ORIG_DECODE = ("        } else {\n"
               "\n"
               "            int use_fec = 0;\n")

REPL_DECODE = ("        } else {\n"
               "\n"
               "            int use_fec = 0;\n"
               "\n"
               "            // KHANDAQ (C1, audio loss concealment): the frames missing before this packet first.\n"
               "            if (rc == AUDIO_LOST_FRAME_INDICATOR) {\n"
               "                ac_conceal_lost_frames(ac, msg);\n"
               "                rc = 0;\n"
               "            }\n"
               "\n")

PATCHES = (
    ("audio.h", ((ORIG_FIELD, REPL_FIELD),)),
    ("audio.c", ((ORIG_GAP, REPL_GAP), (ORIG_CONCEAL, REPL_CONCEAL), (ORIG_LOST, REPL_LOST),
                 (ORIG_DECODE, REPL_DECODE))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_toxav_audio_conceal: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_toxav_audio_conceal: expected exactly one target in " + path
                                 + ", found " + str(count) + " -- toxcore may have changed; aborting so the build"
                                 " does not ship calls that drop the audio packet after every loss.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_toxav_audio_conceal: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxav"))

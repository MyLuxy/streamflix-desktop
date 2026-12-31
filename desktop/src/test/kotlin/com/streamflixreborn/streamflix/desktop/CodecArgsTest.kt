package com.streamflixreborn.streamflix.desktop

import kotlin.test.*

class CodecArgsTest {
    private val h264 = "  Stream #0:0[0x100]: Video: h264 (High) ([27][0][0][0] / 0x001B), yuv420p(tv, bt709), 1280x720, 25 fps"
    private val aac = "  Stream #0:1[0x101](ita): Audio: aac (LC) ([15][0][0][0] / 0x000F), 48000 Hz, stereo, fltp"

    private fun copied(vararg lines: String) = codecArgs(lines.joinToString("\n")).let {
        (it[it.indexOf("-c:v") + 1] == "copy") to (it[it.indexOf("-c:a") + 1] == "copy")
    }

    @Test fun h264AndAacAreCopied() = assertEquals(true to true, copied(h264, aac))
    @Test fun hevcIsEncoded() = assertEquals(false to true, copied(h264.replace("h264 (High)", "hevc (Main)"), aac))
    @Test fun tenBitIsEncoded() = assertEquals(false to true, copied(h264.replace("yuv420p", "yuv420p10le"), aac))
    @Test fun otherAudioIsEncoded() = assertEquals(true to false, copied(h264, aac.replace("aac (LC)", "ac3")))
    @Test fun oneOddTrackIsEnoughToEncode() = assertEquals(true to false, copied(h264, aac, aac.replace("aac (LC)", "mp3")))
    @Test fun unreadableInputIsEncoded() = assertEquals(false to false, copied("Invalid data found when processing input"))
}

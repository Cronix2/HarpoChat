// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFormatTest {
    @Test fun paysage_1080p_vers_848x480() = assertEquals(848 to 480, VideoFormat.outputSize(1920, 1080, 0))

    @Test fun portrait_rotation_90_vers_480x848() = assertEquals(480 to 848, VideoFormat.outputSize(1920, 1080, 90))

    @Test fun rotation_180_garde_les_axes() = assertEquals(848 to 480, VideoFormat.outputSize(1920, 1080, 180))

    @Test fun source_4_3_vers_640x480() = assertEquals(640 to 480, VideoFormat.outputSize(1440, 1080, 0))

    @Test fun petite_source_non_agrandie() = assertEquals(320 to 240, VideoFormat.outputSize(320, 240, 0))

    @Test fun tres_large_garde_ses_proportions() {
        // 21:9 : le grand côté est plafonné à 848, le petit suit (et non 480, qui écraserait l'image).
        val (w, h) = VideoFormat.outputSize(2560, 1080, 0)
        assertEquals(848, w)
        assertEquals(352, h)
    }

    @Test fun multiples_de_16() {
        val (w, h) = VideoFormat.outputSize(300, 200, 0)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
        assertEquals(288 to 192, w to h)
    }
}

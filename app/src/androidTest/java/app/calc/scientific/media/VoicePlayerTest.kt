// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.calc.scientific.media.voice.VoicePlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class VoicePlayerTest {
    @Test fun un_vocal_de_deux_minutes_se_lit_et_s_arrete() = runBlocking {
        val pcm = ShortArray(16_000 * 120) { (3000 * sin(2 * PI * 220 * it / 16_000)).toInt().toShort() }
        withContext(Dispatchers.Main) {
            val player = VoicePlayer(this)
            player.play("v", pcm)
            assertEquals("v", player.playing.value)
            delay(800)
            assertTrue("position ${player.position.value}", player.position.value > 0f)
            player.stop()
            assertNull(player.playing.value)
        }
    }
}

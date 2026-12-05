// SPDX-License-Identifier: MIT
package app.calc.scientific.media.video

import android.net.Uri

/**
 * La vidéo en attente de traitement, en mémoire seulement. Une instance par session : vidée au
 * verrouillage, et l'enregistrement de la caméra (brut, non masqué) est alors mis à zéro.
 */
class VideoDraft {
    sealed class Source {
        /** MP4 brut de la caméra de l'app, en mémoire. */
        class Recorded(val mp4: ByteArray) : Source()
        /** Vidéo de la galerie : lue sans copie, par son descripteur. */
        class Gallery(val uri: Uri) : Source()
    }

    @Volatile var threadId: String? = null; private set
    @Volatile var source: Source? = null; private set

    @Synchronized
    fun start(threadId: String, source: Source) {
        clear()
        this.threadId = threadId
        this.source = source
    }

    @Synchronized
    fun clear() {
        (source as? Source.Recorded)?.mp4?.fill(0)
        source = null
        threadId = null
    }
}

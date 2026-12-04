// SPDX-License-Identifier: MIT
package app.calc.scientific.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * La photo en cours de préparation, en mémoire seulement. Une instance par session :
 * elle est vidée au verrouillage, et une détection qui se termine après coup est ignorée.
 */
class PhotoDraft<I : Any>(private val scope: CoroutineScope, private val detect: (I) -> List<Face>) {
    private val _faces = MutableStateFlow<List<Face>?>(null)
    /** Visages trouvés ; null tant que la détection tourne. */
    val faces: StateFlow<List<Face>?> = _faces

    @Volatile var threadId: String? = null; private set
    @Volatile var image: I? = null; private set
    private var job: Job? = null
    @Volatile private var generation = 0

    @Synchronized
    fun start(threadId: String, image: I) {
        clear()
        this.threadId = threadId
        this.image = image
        val mine = generation
        job = scope.launch {
            val found = withContext(Dispatchers.Default) { detect(image) }
            synchronized(this@PhotoDraft) { if (generation == mine) _faces.value = found }
        }
    }

    @Synchronized
    fun clear() {
        generation++
        job?.cancel()
        job = null
        threadId = null
        image = null
        _faces.value = null
    }
}

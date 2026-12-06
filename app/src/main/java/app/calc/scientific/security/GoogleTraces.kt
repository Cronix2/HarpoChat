// SPDX-License-Identifier: MIT
package app.calc.scientific.security

import android.content.Context
import java.io.File

/**
 * Fichiers laissés par l'ancien scanner de QR de Google (ML Kit et sa télémétrie) dans les versions
 * qui l'utilisaient : un identifiant d'installation stable et une base d'événements. L'app n'en
 * dépend plus ; ils sont retirés au démarrage, et l'effacement supprime de toute façon tout.
 */
object GoogleTraces {
    fun isTrace(name: String): Boolean =
        name.startsWith("com.google.android.datatransport") || name.startsWith("com.google.mlkit")

    fun clean(ctx: Context) {
        ctx.databaseList().filter(::isTrace).forEach { ctx.deleteDatabase(it) }
        File(ctx.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().filter { isTrace(it.name) }.forEach { it.delete() }
    }
}

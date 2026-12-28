package app.retilo.collector.core

import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Kilka list naraz: np. pięć działów zeskanowanych osobno i wysłanych razem w biurze. Każda ma swój folder. Usunięta
 * znika z wyboru, a przez tydzień da się ją przywrócić.
 */
class ProtocolLists(private val root: File) {
    private val all = ArrayList<ProtocolStore>()

    /** Tryb inwentaryzacji ma osobne listy: w nim widać tylko je, a poza nim tylko zwykłe. */
    var inventoryMode = false

    @Synchronized
    fun load(now: LocalDateTime) {
        all.clear()
        root.listFiles { file -> file.isDirectory }?.sortedBy { it.name }?.forEach { folder ->
            val list = ProtocolStore(folder.name, folder)
            try {
                list.load()
            } catch (error: Exception) {
                // Jedna uszkodzona lista nie może zabrać pozostałych.
                Journal.write("Lista ${folder.name}", error)
                return@forEach
            }
            val removed = list.removed
            if (list.gone && removed != null && Duration.between(removed, now) > ProtocolStore.KEEP_REMOVED) {
                folder.deleteRecursively()
            } else {
                all.add(list)
            }
        }
    }

    val everything: List<ProtocolStore> @Synchronized get() = all.toList()

    /** Listy do wyboru, po numerze. */
    val visible: List<ProtocolStore>
        @Synchronized get() = all.filter { it.inventory == inventoryMode && !it.gone }.sortedWith(compareBy({ it.number }, { it.created }))

    val canCreate: Boolean get() = visible.size < MAX

    fun find(key: String): ProtocolStore? = everything.firstOrNull { it.key == key }

    /** Nowa pusta lista z najniższym wolnym numerem. */
    @Synchronized
    fun create(now: LocalDateTime): ProtocolStore {
        val taken = visible.map { it.number }.toSet()
        val key = now.format(KEY) + "-" + UUID.randomUUID().toString().take(6)
        val list = ProtocolStore(key, File(root, key))
        list.start(generateSequence(1) { it + 1 }.first { it !in taken }, now, inventoryMode)
        all.add(list)
        return list
    }

    /** Usunięte listy, które da się jeszcze przywrócić, od ostatniej. */
    val removed: List<ProtocolStore>
        @Synchronized get() = all.filter { it.inventory == inventoryMode && it.gone && it.canRestore }.sortedByDescending { it.removed }

    companion object {
        const val MAX = 9
        private val KEY = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")
    }
}

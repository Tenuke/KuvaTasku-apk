package fi.kuvatasku

import java.io.File

/** Active players retain their files; only unleased preview copies are evicted. */
object PreviewFiles {
    private val active = mutableMapOf<String, Int>()
    @Synchronized fun acquire(file: File) { active[file.path] = (active[file.path] ?: 0) + 1 }
    @Synchronized fun release(file: File) { val count = (active[file.path] ?: 1) - 1; if(count <= 0) active.remove(file.path) else active[file.path] = count }
    @Synchronized fun trim(directory: File, reserve: Long) {
        val files = directory.listFiles()?.filter { it.isFile }.orEmpty()
        var bytes = files.sumOf { it.length() }
        files.sortedBy { it.lastModified() }.forEach { file ->
            if(bytes + reserve > 1024L * 1024 * 1024 && file.path !in active) {
                val length = file.length(); if(file.delete()) bytes -= length
            }
        }
        require(bytes + reserve <= 1024L * 1024 * 1024) { "Sulje aiemmat pilviesikatselut vapauttaaksesi tilaa" }
    }
}

package com.minidaw.app

import java.io.File

/** Быстрые места файловой системы для Desktop-браузера: домашняя папка и стандартные каталоги, корни дисков (File.listRoots), в WSL2 - /mnt/c, /mnt/d... */
val IS_DESKTOP_JVM: Boolean = (System.getProperty("java.vm.name") ?: "").let { !it.contains("Dalvik", true) } &&
    (System.getProperty("java.vendor") ?: "") != "The Android Project"

class DesktopPlace(val label: String, val dir: File)

fun desktopQuickDirs(): List<DesktopPlace> {
    val home = File(System.getProperty("user.home") ?: return emptyList())
    val r = ArrayList<DesktopPlace>()
    r.add(DesktopPlace("Home", home))
    for (n in listOf("Desktop", "Music", "Downloads", "Documents")) File(home, n).takeIf { it.isDirectory }?.let { r.add(DesktopPlace(n, it)) }
    return r
}

fun desktopDrives(): List<DesktopPlace> {
    val r = ArrayList<DesktopPlace>(); val seen = HashSet<String>()
    fun add(label: String, f: File) { if (seen.add(f.absolutePath)) r.add(DesktopPlace(label, f)) }
    runCatching { File.listRoots()?.forEach { f -> add(f.absolutePath.trimEnd('/', '\\').ifEmpty { "/" }.let { if (it.length == 2 && it[1] == ':') "$it\\" else it }, f) } }
    // WSL2: Windows-диски смонтированы как /mnt/<буква>
    runCatching {
        File("/mnt").listFiles { f -> f.isDirectory && f.name.length == 1 && f.name[0].isLetter() }?.sortedBy { it.name }?.forEach { f ->
            if (f.list() != null) add(f.name.uppercase() + ": (/mnt/${f.name})", f)
        }
    }
    return r
}

/** Папка, которую открываем при первом запуске, если ничего не выбрано: ~/Music, иначе ~/Downloads, иначе ~. */
fun desktopStartDir(): File? {
    val home = File(System.getProperty("user.home") ?: return null)
    return listOf("Music", "Downloads").map { File(home, it) }.firstOrNull { it.isDirectory } ?: home.takeIf { it.isDirectory }
}

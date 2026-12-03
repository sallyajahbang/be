package com.sally.gallery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Satu baris di grid: header tanggal (selebar grid), satu media, atau ruang kosong di awal/akhir grid. */
sealed class GalleryEntry(val key: String, val type: Int) {
    class Header(val label: String, epochDay: Long) : GalleryEntry("h$epochDay", 0)
    class Media(val item: MediaItem, val mediaIndex: Int) : GalleryEntry("m${item.id}", 1)

    /**
     * Pengganti contentPadding: ruang untuk toolbar (atas) dan navigation bar (bawah).
     * Dengan begini koordinat item di layoutInfo sama persis dengan koordinat di layar.
     */
    class Inset(val bottom: Boolean) : GalleryEntry(if (bottom) "inset-bottom" else "inset-top", if (bottom) 3 else 2)
}

/**
 * Daftar media (urut terbaru dulu) beserta daftar baris grid yang sudah disisipi header tanggal.
 * Index grid != index media, jadi ada pemetaan di kedua arah.
 */
/** Satu folder berisi media. [media] urut terbaru dulu, jadi item pertama dipakai sebagai sampul. */
class MediaFolder(
    val path: String,
    val name: String,
    val media: List<MediaItem>,
    /** Grid isi folder; dibangun di background saat memuat, bukan di main thread saat folder dibuka. */
    val gallery: GalleryData,
)

private val INTERNAL_ROOT = Regex("^/storage/emulated/\\d+$")

private fun folderName(path: String): String = when {
    path.isEmpty() -> "Lainnya"
    INTERNAL_ROOT.matches(path) -> "Penyimpanan internal"
    else -> path.substringAfterLast('/')
}

/** Semua folder, urut berdasarkan nama. Folder bernama sama di lokasi berbeda tetap terpisah. */
private fun buildFolders(media: List<MediaItem>): List<MediaFolder> =
    media.groupBy { it.folderPath }
        .map { (path, items) ->
            MediaFolder(path, folderName(path), items, buildGalleryData(items, withFolders = false))
        }
        .sortedWith(
            compareBy<MediaFolder, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.path },
        )

class GalleryData(
    val media: List<MediaItem>,
    val entries: List<GalleryEntry>,
    private val mediaToEntry: IntArray,
    val folders: List<MediaFolder> = emptyList(),
) {
    fun gridIndexOf(mediaIndex: Int): Int = mediaToEntry.getOrElse(mediaIndex) { 0 }

    /** -1 kalau index grid itu header atau di luar daftar. */
    fun mediaIndexAt(gridIndex: Int): Int =
        (entries.getOrNull(gridIndex) as? GalleryEntry.Media)?.mediaIndex ?: -1

    companion object {
        val Empty = GalleryData(emptyList(), emptyList(), IntArray(0))
    }
}

/** Dipanggil di background thread; media harus sudah terurut dari tanggal terbaru. */
fun buildGalleryData(media: List<MediaItem>, withFolders: Boolean = true): GalleryData {
    if (media.isEmpty()) return GalleryData.Empty

    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val formatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale("id", "ID"))

    val entries = ArrayList<GalleryEntry>(media.size + 64)
    val mediaToEntry = IntArray(media.size)
    var lastDay: LocalDate? = null

    entries += GalleryEntry.Inset(bottom = false)
    media.forEachIndexed { i, item ->
        val day = Instant.ofEpochMilli(item.dateMillis).atZone(zone).toLocalDate()
        if (day != lastDay) {
            val label = when (day) {
                today -> "Hari ini"
                today.minusDays(1) -> "Kemarin"
                else -> formatter.format(day)
            }
            entries += GalleryEntry.Header(label, day.toEpochDay())
            lastDay = day
        }
        mediaToEntry[i] = entries.size
        entries += GalleryEntry.Media(item, i)
    }
    entries += GalleryEntry.Inset(bottom = true)
    return GalleryData(media, entries, mediaToEntry, if (withFolders) buildFolders(media) else emptyList())
}

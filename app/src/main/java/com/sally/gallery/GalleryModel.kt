package com.sally.gallery

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Satu baris di grid: header tanggal (selebar grid) atau satu media. */
sealed class GalleryEntry(val key: String, val type: Int) {
    class Header(val label: String, epochDay: Long) : GalleryEntry("h$epochDay", 0)
    class Media(val item: MediaItem, val mediaIndex: Int) : GalleryEntry("m${item.id}", 1)
}

/**
 * Daftar media (urut terbaru dulu) beserta daftar baris grid yang sudah disisipi header tanggal.
 * Index grid != index media, jadi ada pemetaan di kedua arah.
 */
class GalleryData(
    val media: List<MediaItem>,
    val entries: List<GalleryEntry>,
    private val mediaToEntry: IntArray,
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
fun buildGalleryData(media: List<MediaItem>): GalleryData {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val formatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale("id", "ID"))

    val entries = ArrayList<GalleryEntry>(media.size + 64)
    val mediaToEntry = IntArray(media.size)
    var lastDay: LocalDate? = null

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
    return GalleryData(media, entries, mediaToEntry)
}

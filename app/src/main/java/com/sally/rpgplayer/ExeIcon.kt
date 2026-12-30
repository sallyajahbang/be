package com.sally.rpgplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

// Largest icon from a Windows exe (PE resources), reading only what is needed
fun exeIcon(file: File): Bitmap? = runCatching {
  RandomAccessFile(file, "r").use { f ->
    fun read(at: Long, n: Int): ByteBuffer {
      require(n in 0..4_000_000)
      val a = ByteArray(n); f.seek(at); f.readFully(a)
      return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
    }
    fun u16(at: Long) = read(at, 2).short.toInt() and 0xFFFF
    fun u32(at: Long) = read(at, 4).int.toLong() and 0xFFFFFFFFL

    val pe = u32(0x3C)
    val opt = pe + 24
    val dirs = opt + if (u16(opt) == 0x20B) 112 else 96
    val rva = u32(dirs + 16)
    val sections = opt + u16(pe + 20)
    fun offset(v: Long): Long {
      for (i in 0 until u16(pe + 6)) {
        val s = sections + i * 40
        val va = u32(s + 12)
        if (v >= va && v < va + maxOf(u32(s + 8), u32(s + 16))) return v - va + u32(s + 20)
      }
      error("bad rva")
    }
    val base = offset(rva)
    fun entries(dir: Long) = (0 until u16(dir + 12) + u16(dir + 14)).map {
      u32(dir + 16 + it * 8) to (u32(dir + 20 + it * 8) and 0x7FFFFFFF)
    }
    fun data(off: Long): ByteArray {
      val lang = entries(base + off).first().second
      return read(offset(u32(base + lang)), u32(base + lang + 4).toInt()).array()
    }
    val types = entries(base).toMap()
    val group = ByteBuffer.wrap(data(entries(base + types.getValue(14L)).first().second)).order(ByteOrder.LITTLE_ENDIAN)
    val best = (0 until group.getShort(4).toInt()).map { 6 + it * 14 }.maxBy {
      val w = group.get(it).toInt() and 0xFF
      (if (w == 0) 256 else w) * 100 + group.getShort(it + 6)
    }
    val id = group.getShort(best + 12).toLong() and 0xFFFF
    val img = data(entries(base + types.getValue(3L)).toMap().getValue(id))
    // PNG decodes as is, a DIB needs a one-entry ICO header
    val bytes = if (img[0] == 0x89.toByte()) img else {
      val ico = ByteBuffer.allocate(22 + img.size).order(ByteOrder.LITTLE_ENDIAN)
      ico.putShort(0).putShort(1).putShort(1).put(group.array(), best, 8).putInt(img.size).putInt(22).put(img)
      ico.array()
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
  }
}.getOrNull()

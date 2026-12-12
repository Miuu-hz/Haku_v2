package com.bbpillow.haku.page.attachment

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import kotlin.coroutines.cancellation.CancellationException

/**
 * Extracts text from Word 97-2003 (.doc) OLE2 Compound File Binary attachments
 * using only JDK/Kotlin stdlib with strict bounds, cycle, and size guards.
 */
object DocTextExtractor : AttachmentTextExtractor {
  private const val DOC_MIME = "application/msword"
  private const val ENCRYPTED_MESSAGE = "ไฟล์ Word นี้ถูกเข้ารหัส อ่านข้อความไม่ได้"

  private val CFB_MAGIC = byteArrayOf(
    0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
    0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
  )
  private const val CFB_HEADER_BYTES = 512
  private const val DIR_ENTRY_BYTES = 128
  private const val FIB_MIN_BYTES = 0x01AA
  private const val WORD_IDENT = 0xA5EC
  private const val MIN_NFIB_WORD97 = 0x00C1
  private const val FLAG_ENCRYPTED = 0x0100
  private const val FLAG_WHICH_TBL_STM = 0x0200
  private const val F_COMPRESSED_MASK = 0x40000000L
  private const val FC_VALUE_MASK = 0x3FFFFFFFL

  private const val MAX_SECTORS = 65_536
  private const val MAX_DIR_ENTRIES = 4_096
  private const val MAX_PIECES = 100_000
  private const val MAX_FIELD_DEPTH = 64
  private const val PIECE_SLICE_BYTES = 65_536

  private const val FREESECT = -1 // 0xFFFFFFFF
  private const val ENDOFCHAIN = -2 // 0xFFFFFFFE

  private const val TYPE_STORAGE_ROOT = 5
  private const val TYPE_STREAM = 2

  private val CP1252: Charset = Charset.forName("windows-1252")

  override fun extract(name: String, mime: String, bytes: ByteArray): ExtractResult {
    val cleanMime = mime.substringBefore(';').trim().lowercase()
    val isDocExt = name.endsWith(".doc", ignoreCase = true)
    if (cleanMime != DOC_MIME && !isDocExt) return ExtractResult.Unsupported
    if (bytes.size > AttachmentLimits.MAX_BYTES) return ExtractResult.Failed("file too large")

    return try {
      extractDoc(bytes)
    } catch (t: Throwable) {
      if (t is CancellationException) throw t
      ExtractResult.Failed("doc unreadable: ${t::class.simpleName}")
    }
  }

  private fun extractDoc(bytes: ByteArray): ExtractResult {
    val cfb = parseCfb(bytes) ?: return ExtractResult.Failed("invalid OLE2 compound file")
    val wordDocEntry = cfb.findStream("WordDocument")
      ?: return ExtractResult.Failed("missing WordDocument stream")
    val wordDoc = cfb.readStream(wordDocEntry)
      ?: return ExtractResult.Failed("unreadable WordDocument stream")
    if (wordDoc.size < FIB_MIN_BYTES) {
      return ExtractResult.Failed("truncated Word FIB")
    }

    val wIdent = readUInt16LE(wordDoc, 0x0000)
    if (wIdent != WORD_IDENT) {
      return ExtractResult.Failed("not a Word 97-2003 document")
    }
    val nFib = readUInt16LE(wordDoc, 0x0002)
    if (nFib < MIN_NFIB_WORD97) {
      return ExtractResult.Failed("รูปแบบไฟล์ .doc รุ่นเก่าเกินไป อ่านไม่ได้")
    }

    val flags = readUInt16LE(wordDoc, 0x000A)
    if ((flags and FLAG_ENCRYPTED) != 0) {
      return ExtractResult.Failed(ENCRYPTED_MESSAGE)
    }

    val tableName = if ((flags and FLAG_WHICH_TBL_STM) != 0) "1Table" else "0Table"
    val tableEntry = cfb.findStream(tableName)
      ?: return ExtractResult.Failed("missing $tableName stream")
    val tableStream = cfb.readStream(tableEntry)
      ?: return ExtractResult.Failed("unreadable $tableName stream")

    val fcClx = readUInt32LE(wordDoc, 0x01A2)
    val lcbClx = readUInt32LE(wordDoc, 0x01A6)
    if (fcClx < 0L || lcbClx <= 0L || fcClx + lcbClx > tableStream.size.toLong()) {
      return ExtractResult.Failed("invalid CLX bounds")
    }

    return extractFromClx(wordDoc, tableStream, fcClx.toInt(), (fcClx + lcbClx).toInt())
  }

  private fun extractFromClx(
    wordDoc: ByteArray,
    tableStream: ByteArray,
    clxStart: Int,
    clxEnd: Int,
  ): ExtractResult {
    var pos = clxStart
    while (pos < clxEnd && tableStream[pos] == 0x01.toByte()) {
      if (pos + 3 > clxEnd) return ExtractResult.Failed("truncated CLX Prc")
      val cbGrpprl = readUInt16LE(tableStream, pos + 1)
      pos += 3 + cbGrpprl
      if (pos > clxEnd) return ExtractResult.Failed("truncated CLX Grpprl")
    }
    if (pos + 5 > clxEnd || tableStream[pos] != 0x02.toByte()) {
      return ExtractResult.Failed("missing CLX Pcdt")
    }
    val lcbPcd = readUInt32LE(tableStream, pos + 1)
    val plcStart = pos + 5
    if (lcbPcd < 4L || plcStart.toLong() + lcbPcd > clxEnd.toLong() || (lcbPcd - 4L) % 12L != 0L) {
      return ExtractResult.Failed("invalid PlcPcd size")
    }
    val pieceCount = ((lcbPcd - 4L) / 12L).toInt()
    if (pieceCount > MAX_PIECES) {
      return ExtractResult.Failed("too many pieces")
    }

    val pcdBase = plcStart + 4 * (pieceCount + 1)
    val sb = StringBuilder()
    val fieldState = FieldState()
    val maxDecodedBytes = minOf(wordDoc.size.toLong() * 2L, AttachmentLimits.MAX_BYTES.toLong() * 2L)
    var totalDecodedBytes = 0L

    for (i in 0 until pieceCount) {
      val cpStart = readUInt32LE(tableStream, plcStart + i * 4)
      val cpEnd = readUInt32LE(tableStream, plcStart + (i + 1) * 4)
      val cpLenLong = cpEnd - cpStart
      if (cpLenLong < 0L || cpLenLong > AttachmentLimits.MAX_BYTES.toLong()) {
        return ExtractResult.Failed("invalid piece CP range")
      }
      val cpLen = cpLenLong.toInt()
      if (cpLen == 0) continue

      val fcRaw = readUInt32LE(tableStream, pcdBase + i * 8 + 2)
      val isCompressed = (fcRaw and F_COMPRESSED_MASK) != 0L
      val fcMasked = fcRaw and FC_VALUE_MASK
      val byteOffset = if (isCompressed) fcMasked / 2L else fcMasked
      val byteLen = if (isCompressed) cpLen.toLong() else cpLen.toLong() * 2L
      if (byteOffset < 0L || byteOffset + byteLen > wordDoc.size.toLong()) {
        return ExtractResult.Failed("piece out of bounds")
      }

      totalDecodedBytes += byteLen
      if (totalDecodedBytes > maxDecodedBytes) {
        return ExtractResult.Failed("piece decode budget exceeded")
      }

      val charset = if (isCompressed) CP1252 else Charsets.UTF_16LE
      var sliceOff = byteOffset.toInt()
      var remainingBytes = byteLen.toInt()
      while (remainingBytes > 0 && sb.length <= AttachmentLimits.MAX_EXTRACTED_CHARS) {
        var sliceLen = minOf(remainingBytes, PIECE_SLICE_BYTES)
        if (!isCompressed && sliceLen < remainingBytes && sliceLen > 2) {
          val lastUnit = readUInt16LE(wordDoc, sliceOff + sliceLen - 2)
          if (lastUnit in 0xD800..0xDBFF) {
            sliceLen -= 2
          }
        }
        val pieceText = String(wordDoc, sliceOff, sliceLen, charset)
        val err = appendCleanedPiece(pieceText, sb, fieldState)
        if (err != null) return err
        sliceOff += sliceLen
        remainingBytes -= sliceLen
      }
      if (sb.length > AttachmentLimits.MAX_EXTRACTED_CHARS) break
    }

    if (fieldState.pendingBell && sb.length <= AttachmentLimits.MAX_EXTRACTED_CHARS) {
      sb.append('\t')
    }
    return capText(sb.toString())
  }

  private class FieldState {
    val seenSep = BooleanArray(MAX_FIELD_DEPTH)
    var depth = 0
    var unfinished = 0
    var pendingBell = false
  }

  private fun appendCleanedPiece(
    piece: String,
    sb: StringBuilder,
    state: FieldState,
  ): ExtractResult.Failed? {
    for (ch in piece) {
      when (ch.code) {
        0x13 -> {
          if (state.depth >= MAX_FIELD_DEPTH) {
            return ExtractResult.Failed("field nesting too deep")
          }
          state.seenSep[state.depth] = false
          state.depth++
          state.unfinished++
        }
        0x14 -> {
          if (state.depth > 0 && !state.seenSep[state.depth - 1]) {
            state.seenSep[state.depth - 1] = true
            state.unfinished--
          }
        }
        0x15 -> {
          if (state.depth > 0) {
            state.depth--
            if (!state.seenSep[state.depth]) state.unfinished--
          }
        }
        else -> {
          if (state.unfinished > 0) continue
          when (ch.code) {
            0x07 -> {
              if (state.pendingBell) {
                sb.append('\n')
                state.pendingBell = false
              } else {
                state.pendingBell = true
              }
            }
            0x0D, 0x0B, 0x0C -> {
              if (state.pendingBell) {
                sb.append('\t')
                state.pendingBell = false
              }
              sb.append('\n')
            }
            0x09, 0x0A -> {
              if (state.pendingBell) {
                sb.append('\t')
                state.pendingBell = false
              }
              sb.append(ch)
            }
            else -> {
              if (ch.code >= 0x20) {
                if (state.pendingBell) {
                  sb.append('\t')
                  state.pendingBell = false
                }
                sb.append(ch)
              }
            }
          }
        }
      }
      if (sb.length > AttachmentLimits.MAX_EXTRACTED_CHARS) break
    }
    return null
  }

  private class DirEntry(
    val name: String,
    val type: Int,
    val sectStart: Int,
    val size: Long,
  )

  private class CfbContainer(
    private val bytes: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val miniSectorCutoff: Long,
    private val fatSectors: IntArray,
    private val entries: List<DirEntry>,
    private val miniStream: ByteArray,
    private val miniFat: ByteArray,
  ) {
    fun findStream(name: String): DirEntry? =
      entries.firstOrNull { it.type == TYPE_STREAM && it.name.equals(name, ignoreCase = true) }

    fun readStream(entry: DirEntry): ByteArray? {
      if (entry.size == 0L) return ByteArray(0)
      if (entry.size < 0L || entry.size > AttachmentLimits.MAX_BYTES.toLong()) return null
      return if (entry.size < miniSectorCutoff) {
        readMiniFatStream(entry.sectStart, entry.size)
      } else {
        readNormalFatStream(bytes, sectorSize, fatSectors, entry.sectStart, entry.size, exactSize = true)
      }
    }

    private fun readMiniFatStream(startSect: Int, expectedSize: Long): ByteArray? {
      val out = ByteArrayOutputStream(expectedSize.toInt().coerceAtMost(4096))
      val visited = HashSet<Int>()
      var cur = startSect
      while (cur != ENDOFCHAIN && cur != FREESECT) {
        if (cur < 0 || !visited.add(cur) || visited.size > MAX_SECTORS) return null
        val offset = cur.toLong() * miniSectorSize.toLong()
        val remaining = expectedSize - out.size().toLong()
        if (offset < 0L || offset >= miniStream.size.toLong()) return null
        val avail = miniStream.size.toLong() - offset
        val toRead = minOf(miniSectorSize.toLong(), remaining).toInt()
        if (toRead <= 0 || avail < toRead.toLong()) return null
        out.write(miniStream, offset.toInt(), toRead)
        if (out.size().toLong() >= expectedSize) break
        val fatEntryOffset = cur.toLong() * 4L
        if (fatEntryOffset + 4L > miniFat.size.toLong()) return null
        cur = readInt32LE(miniFat, fatEntryOffset.toInt())
      }
      if (out.size().toLong() != expectedSize) return null
      return out.toByteArray()
    }
  }

  private fun parseCfb(bytes: ByteArray): CfbContainer? {
    if (bytes.size < CFB_HEADER_BYTES) return null
    for (i in CFB_MAGIC.indices) {
      if (bytes[i] != CFB_MAGIC[i]) return null
    }

    val sectorShift = readUInt16LE(bytes, 0x1E)
    if (sectorShift != 9 && sectorShift != 12) return null
    val sectorSize = 1 shl sectorShift
    if (bytes.size < sectorSize) return null

    val miniSectorShift = readUInt16LE(bytes, 0x20)
    if (miniSectorShift != 6) return null
    val miniSectorSize = 1 shl miniSectorShift

    val sectDirStart = readInt32LE(bytes, 0x30)
    val miniCutoff = readUInt32LE(bytes, 0x38)
    if (miniCutoff <= 0L || miniCutoff > AttachmentLimits.MAX_BYTES.toLong()) return null
    val sectMiniFatStart = readInt32LE(bytes, 0x3C)
    val csectMiniFat = readUInt32LE(bytes, 0x40)
    val sectDifStart = readInt32LE(bytes, 0x44)
    val csectDif = readUInt32LE(bytes, 0x48)

    val fatSectors = collectFatSectors(bytes, sectorSize, sectDifStart, csectDif) ?: return null
    if (fatSectors.isEmpty()) return null

    val maxDirBytes = MAX_DIR_ENTRIES.toLong() * DIR_ENTRY_BYTES.toLong()
    val dirBytes = readNormalFatStream(bytes, sectorSize, fatSectors, sectDirStart, maxDirBytes, exactSize = false)
      ?: return null
    if (dirBytes.size < DIR_ENTRY_BYTES) return null

    val entries = parseDirectory(dirBytes, sectorShift) ?: return null
    val rootEntry = entries.firstOrNull { it.type == TYPE_STORAGE_ROOT } ?: return null

    val miniStream = if (rootEntry.size > 0L && rootEntry.sectStart != ENDOFCHAIN && rootEntry.sectStart != FREESECT) {
      readNormalFatStream(bytes, sectorSize, fatSectors, rootEntry.sectStart, rootEntry.size, exactSize = true)
        ?: return null
    } else {
      ByteArray(0)
    }

    val miniFat = if (csectMiniFat > 0L && sectMiniFatStart != ENDOFCHAIN && sectMiniFatStart != FREESECT) {
      val maxMiniFatBytes = minOf(csectMiniFat * sectorSize.toLong(), AttachmentLimits.MAX_BYTES.toLong())
      readNormalFatStream(bytes, sectorSize, fatSectors, sectMiniFatStart, maxMiniFatBytes, exactSize = false)
        ?: return null
    } else {
      ByteArray(0)
    }

    return CfbContainer(
      bytes = bytes,
      sectorSize = sectorSize,
      miniSectorSize = miniSectorSize,
      miniSectorCutoff = miniCutoff,
      fatSectors = fatSectors,
      entries = entries,
      miniStream = miniStream,
      miniFat = miniFat,
    )
  }

  private fun collectFatSectors(
    bytes: ByteArray,
    sectorSize: Int,
    sectDifStart: Int,
    csectDif: Long,
  ): IntArray? {
    val list = ArrayList<Int>()
    for (i in 0 until 109) {
      val s = readInt32LE(bytes, 0x4C + i * 4)
      if (s != FREESECT && s != ENDOFCHAIN) {
        if (!isValidSector(bytes, sectorSize, s)) return null
        list.add(s)
      }
    }
    if (csectDif > 0L && sectDifStart != ENDOFCHAIN && sectDifStart != FREESECT) {
      val intsPerSector = sectorSize / 4
      val visitedDif = HashSet<Int>()
      var curDif = sectDifStart
      var count = 0L
      while (curDif != ENDOFCHAIN && curDif != FREESECT && count < csectDif) {
        if (!isValidSector(bytes, sectorSize, curDif) || !visitedDif.add(curDif)) return null
        if (visitedDif.size > MAX_SECTORS) return null
        val difOff = ((curDif.toLong() + 1L) * sectorSize).toInt()
        for (j in 0 until intsPerSector - 1) {
          val s = readInt32LE(bytes, difOff + j * 4)
          if (s != FREESECT && s != ENDOFCHAIN) {
            if (!isValidSector(bytes, sectorSize, s)) return null
            if (list.size >= MAX_SECTORS) return null
            list.add(s)
          }
        }
        curDif = readInt32LE(bytes, difOff + (intsPerSector - 1) * 4)
        count++
      }
    }
    return list.toIntArray()
  }

  private fun isValidSector(bytes: ByteArray, sectorSize: Int, sectId: Int): Boolean {
    if (sectId < 0) return false
    val off = (sectId.toLong() + 1L) * sectorSize.toLong()
    return off >= sectorSize.toLong() && off + sectorSize.toLong() <= bytes.size.toLong()
  }

  private fun fatNext(bytes: ByteArray, sectorSize: Int, fatSectors: IntArray, sectId: Int): Int? {
    if (sectId < 0) return null
    val entriesPerSector = sectorSize / 4
    val fatIdx = sectId / entriesPerSector
    val entryIdx = sectId % entriesPerSector
    if (fatIdx >= fatSectors.size) return null
    val fatOff = (fatSectors[fatIdx].toLong() + 1L) * sectorSize.toLong() + entryIdx.toLong() * 4L
    if (fatOff + 4L > bytes.size.toLong()) return null
    return readInt32LE(bytes, fatOff.toInt())
  }

  private fun readNormalFatStream(
    bytes: ByteArray,
    sectorSize: Int,
    fatSectors: IntArray,
    startSect: Int,
    maxSize: Long,
    exactSize: Boolean,
  ): ByteArray? {
    if (maxSize < 0L || maxSize > AttachmentLimits.MAX_BYTES.toLong()) return null
    if (maxSize == 0L) return ByteArray(0)

    val out = ByteArrayOutputStream(maxSize.toInt().coerceAtMost(8192))
    val visited = HashSet<Int>()
    var cur = startSect
    while (cur != ENDOFCHAIN && cur != FREESECT) {
      if (cur < 0 || !visited.add(cur) || visited.size > MAX_SECTORS) return null
      val off = (cur.toLong() + 1L) * sectorSize.toLong()
      if (off < sectorSize.toLong() || off >= bytes.size.toLong()) return null
      val avail = bytes.size.toLong() - off
      val remaining = maxSize - out.size().toLong()
      val toRead = minOf(sectorSize.toLong(), remaining).toInt()
      if (toRead <= 0 || avail < toRead.toLong()) return null
      out.write(bytes, off.toInt(), toRead)
      val next = fatNext(bytes, sectorSize, fatSectors, cur) ?: return null
      if (out.size().toLong() >= maxSize) {
        if (!exactSize && next != ENDOFCHAIN && next != FREESECT) return null
        break
      }
      cur = next
    }
    if (exactSize && out.size().toLong() != maxSize) return null
    return out.toByteArray()
  }

  private fun parseDirectory(dirBytes: ByteArray, sectorShift: Int): List<DirEntry>? {
    val count = dirBytes.size / DIR_ENTRY_BYTES
    if (count > MAX_DIR_ENTRIES) return null
    val entries = ArrayList<DirEntry>(count)
    for (i in 0 until count) {
      val off = i * DIR_ENTRY_BYTES
      val type = dirBytes[off + 0x42].toInt() and 0xFF
      if (type == 0) continue
      val cb = readUInt16LE(dirBytes, off + 0x40)
      val name = if (cb in 2..64) {
        val len = (cb - 2).coerceAtMost(64)
        String(dirBytes, off, len, Charsets.UTF_16LE).trimEnd('\u0000')
      } else {
        ""
      }
      val sectStart = readInt32LE(dirBytes, off + 0x74)
      val size = if (sectorShift == 9) {
        readUInt32LE(dirBytes, off + 0x78)
      } else {
        readInt64LE(dirBytes, off + 0x78)
      }
      if (type == TYPE_STREAM || type == TYPE_STORAGE_ROOT) {
        if (size < 0L || size > AttachmentLimits.MAX_BYTES.toLong()) return null
      }
      entries.add(DirEntry(name = name, type = type, sectStart = sectStart, size = size))
    }
    return entries
  }

  private fun readUInt16LE(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

  private fun readInt32LE(b: ByteArray, off: Int): Int =
    (b[off].toInt() and 0xFF) or
      ((b[off + 1].toInt() and 0xFF) shl 8) or
      ((b[off + 2].toInt() and 0xFF) shl 16) or
      ((b[off + 3].toInt() and 0xFF) shl 24)

  private fun readUInt32LE(b: ByteArray, off: Int): Long =
    readInt32LE(b, off).toLong() and 0xFFFFFFFFL

  private fun readInt64LE(b: ByteArray, off: Int): Long {
    val lo = readUInt32LE(b, off)
    val hi = readInt32LE(b, off + 4).toLong()
    return (hi shl 32) or lo
  }
}

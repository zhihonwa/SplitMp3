package com.example.splitmp3

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

object Mp3Editor {

    private const val EDGE_FADE_MS = 2000.0
    private const val MIDDLE_FADE_MS = 1000.0
    private const val SILENCE_GAIN = 0.0

    private val CRC_TABLE = IntArray(256) { value ->
        var crc = value shl 8
        repeat(8) {
            crc = if ((crc and 0x8000) != 0) (crc shl 1) xor 0x8005 else crc shl 1
        }
        crc and 0xFFFF
    }

    private class FadeSegment(
        val fromMs: Double,
        val toMs: Double,
        val fromGain: Double,
        val toGain: Double
    )

    private class FrameLayout(
        val gainBitOffsets: IntArray,
        val crcByteOffset: Int,
        val sideInfoByteLength: Int
    )

    fun deleteRange(input: File, output: File, startMs: Long, endMs: Long) {
        if (endMs <= startMs) {
            throw IllegalArgumentException("结束位置必须在开始位置之后")
        }

        val mp3 = Mp3Parser.parse(input)
        val kept = mp3.frames.filter { frame ->
            val middle = (frame.startMs + frame.endMs) / 2
            middle < startMs || middle >= endMs
        }

        if (kept.isEmpty()) {
            throw IllegalArgumentException("不能删除全部音频")
        }

        write(mp3, kept, output)
    }

    private fun write(mp3: Mp3File, kept: List<Mp3Frame>, output: File) {
        FileOutputStream(output).use { out ->
            if (mp3.id3v2.isNotEmpty()) {
                out.write(mp3.id3v2)
            }

            RandomAccessFile(mp3.file, "r").use { raf ->
                val buffer = ByteArray(64 * 1024)
                var spanStart = -1L
                var spanEnd = -1L

                fun flushSpan() {
                    if (spanStart < 0) return
                    raf.seek(spanStart)
                    var remaining = spanEnd - spanStart
                    while (remaining > 0) {
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = raf.read(buffer, 0, toRead)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        remaining -= read
                    }
                    spanStart = -1L
                }

                for (frame in kept) {
                    val frameEnd = frame.offset + frame.length
                    if (spanStart < 0) {
                        spanStart = frame.offset
                        spanEnd = frameEnd
                    } else if (frame.offset == spanEnd) {
                        spanEnd = frameEnd
                    } else {
                        flushSpan()
                        spanStart = frame.offset
                        spanEnd = frameEnd
                    }
                }
                flushSpan()
            }
        }

        if (kept.first().offset == mp3.frames.first().offset) {
            stripXingHeader(output, mp3.id3v2.size.toLong(), kept.first().length)
        }
    }

    private fun stripXingHeader(file: File, frameOffset: Long, frameLength: Int) {
        val maxRead = minOf(frameLength, 128)
        if (maxRead < 4) return

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(frameOffset)
            val data = ByteArray(maxRead)
            raf.readFully(data)

            for (tag in arrayOf("Xing", "Info", "VBRI")) {
                val index = indexOf(data, tag.toByteArray(Charsets.US_ASCII))
                if (index >= 0) {
                    raf.seek(frameOffset + index)
                    raf.write(ByteArray(4))
                    return
                }
            }
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    fun applyFades(
        input: File,
        output: File,
        startCut: Boolean,
        endCut: Boolean,
        middleCutsMs: List<Long>
    ) {
        val mp3 = Mp3Parser.parse(input)
        val segments = buildFadeSegments(mp3.durationMs, startCut, endCut, middleCutsMs)

        if (segments.isEmpty()) {
            input.copyTo(output, overwrite = true)
            return
        }

        val lastFrameOffset = mp3.frames.last().offset
        FileOutputStream(output).use { out ->
            if (mp3.id3v2.isNotEmpty()) {
                out.write(mp3.id3v2)
            }

            RandomAccessFile(mp3.file, "r").use { raf ->
                for (frame in mp3.frames) {
                    val data = ByteArray(frame.length)
                    raf.seek(frame.offset)
                    raf.readFully(data)

                    val centerMs = (frame.startMs + frame.endMs) / 2.0
                    var gain = gainAt(centerMs, segments)
                    if (endCut && frame.offset == lastFrameOffset) {
                        gain = SILENCE_GAIN
                    }
                    if (gain < 1.0) {
                        applyGain(data, gain)
                    }
                    out.write(data)
                }
            }
        }
    }

    private fun buildFadeSegments(
        durationMs: Long,
        startCut: Boolean,
        endCut: Boolean,
        middleCutsMs: List<Long>
    ): List<FadeSegment> {
        val duration = durationMs.toDouble()
        val segments = ArrayList<FadeSegment>()

        if (startCut) {
            segments.add(FadeSegment(0.0, minOf(EDGE_FADE_MS, duration), SILENCE_GAIN, 1.0))
        }
        if (endCut) {
            segments.add(
                FadeSegment(maxOf(0.0, duration - EDGE_FADE_MS), duration, 1.0, SILENCE_GAIN)
            )
        }
        for (cut in middleCutsMs) {
            val position = cut.toDouble()
            if (position <= 0.0 || position >= duration) continue

            val fadeOutStart = maxOf(0.0, position - MIDDLE_FADE_MS)
            if (fadeOutStart < position) {
                segments.add(FadeSegment(fadeOutStart, position, 1.0, SILENCE_GAIN))
            }
            val fadeInEnd = minOf(duration, position + MIDDLE_FADE_MS)
            if (fadeInEnd > position) {
                segments.add(FadeSegment(position, fadeInEnd, SILENCE_GAIN, 1.0))
            }
        }
        return segments
    }

    private fun gainAt(timeMs: Double, segments: List<FadeSegment>): Double {
        var gain = 1.0
        for (segment in segments) {
            if (timeMs < segment.fromMs || timeMs > segment.toMs) continue
            val span = segment.toMs - segment.fromMs
            val ratio = if (span <= 0.0) 1.0 else ((timeMs - segment.fromMs) / span).coerceIn(0.0, 1.0)
            val value = segment.fromGain + (segment.toGain - segment.fromGain) * ratio
            if (value < gain) gain = value
        }
        return gain.coerceIn(0.0, 1.0)
    }

    private fun applyGain(frame: ByteArray, gain: Double) {
        val layout = frameLayout(frame) ?: return
        val mute = gain <= 0.0001
        val delta = if (mute) {
            0
        } else {
            Math.round(4.0 * Math.log(gain) / Math.log(2.0)).toInt()
        }
        if (!mute && delta == 0) return

        var changed = false
        for (bitOffset in layout.gainBitOffsets) {
            val current = readBits(frame, bitOffset, 8)
            val next = if (mute) 0 else (current + delta).coerceIn(0, 255)
            if (next != current) {
                writeBits(frame, bitOffset, 8, next)
                changed = true
            }
        }

        if (changed && layout.crcByteOffset >= 0) {
            recomputeCrc(frame, layout)
        }
    }

    private fun frameLayout(frame: ByteArray): FrameLayout? {
        if (frame.size < 4) return null

        val b0 = frame[0].toInt() and 0xFF
        val b1 = frame[1].toInt() and 0xFF
        val b3 = frame[3].toInt() and 0xFF
        if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null

        val version = (b1 shr 3) and 0x03
        if (version == 1) return null
        val layer = (b1 shr 1) and 0x03
        if (layer != 1) return null

        val hasCrc = (b1 and 0x01) == 0
        val mono = ((b3 shr 6) and 0x03) == 3
        val channels = if (mono) 1 else 2
        val isMpeg1 = version == 3

        val headerBits = 32 + if (hasCrc) 16 else 0
        val firstBlockBit: Int
        val blockBits: Int
        val blockCount: Int
        val sideInfoBytes: Int

        if (isMpeg1) {
            firstBlockBit = 9 + (if (mono) 5 else 3) + 4 * channels
            blockBits = 59
            blockCount = 2 * channels
            sideInfoBytes = if (mono) 17 else 32
        } else {
            firstBlockBit = 8 + (if (mono) 1 else 2)
            blockBits = 63
            blockCount = channels
            sideInfoBytes = if (mono) 9 else 17
        }

        val offsets = IntArray(blockCount)
        for (i in 0 until blockCount) {
            val offset = headerBits + firstBlockBit + i * blockBits + 21
            if ((offset + 8) / 8 > frame.size) return null
            offsets[i] = offset
        }

        return FrameLayout(
            gainBitOffsets = offsets,
            crcByteOffset = if (hasCrc) 4 else -1,
            sideInfoByteLength = sideInfoBytes
        )
    }

    private fun recomputeCrc(frame: ByteArray, layout: FrameLayout) {
        if (layout.crcByteOffset < 0) return
        val sideStart = layout.crcByteOffset + 2
        val sideEnd = sideStart + layout.sideInfoByteLength
        if (sideEnd > frame.size) return

        var crc = 0xFFFF
        crc = crcUpdate(crc, frame[2].toInt())
        crc = crcUpdate(crc, frame[3].toInt())
        for (i in sideStart until sideEnd) {
            crc = crcUpdate(crc, frame[i].toInt())
        }
        frame[layout.crcByteOffset] = ((crc ushr 8) and 0xFF).toByte()
        frame[layout.crcByteOffset + 1] = (crc and 0xFF).toByte()
    }

    private fun crcUpdate(crc: Int, value: Int): Int {
        val index = ((crc ushr 8) xor (value and 0xFF)) and 0xFF
        return ((crc shl 8) xor CRC_TABLE[index]) and 0xFFFF
    }

    private fun readBits(data: ByteArray, bitOffset: Int, count: Int): Int {
        var result = 0
        for (i in 0 until count) {
            val bit = bitOffset + i
            val byteIndex = bit ushr 3
            if (byteIndex >= data.size) return result
            val bitIndex = 7 - (bit and 7)
            result = (result shl 1) or ((data[byteIndex].toInt() ushr bitIndex) and 1)
        }
        return result
    }

    private fun writeBits(data: ByteArray, bitOffset: Int, count: Int, value: Int) {
        for (i in 0 until count) {
            val bit = bitOffset + i
            val byteIndex = bit ushr 3
            if (byteIndex >= data.size) return
            val bitIndex = 7 - (bit and 7)
            val bitValue = (value ushr (count - 1 - i)) and 1
            val mask = 1 shl bitIndex
            val current = data[byteIndex].toInt()
            data[byteIndex] = if (bitValue == 1) {
                (current or mask).toByte()
            } else {
                (current and mask.inv()).toByte()
            }
        }
    }
}

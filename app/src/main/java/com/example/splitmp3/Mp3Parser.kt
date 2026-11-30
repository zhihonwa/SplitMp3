package com.example.splitmp3

import java.io.File
import java.io.RandomAccessFile

data class Mp3Frame(
    val offset: Long,
    val length: Int,
    val startMs: Long,
    val endMs: Long
)

class Mp3File(
    val file: File,
    val id3v2: ByteArray,
    val frames: List<Mp3Frame>,
    val sampleRate: Int,
    val durationMs: Long
)

object Mp3Parser {

    private val MPEG1_LAYER3 = intArrayOf(
        0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, -1
    )

    private val MPEG2_LAYER3 = intArrayOf(
        0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, -1
    )

    private val SAMPLE_RATES = arrayOf(
        intArrayOf(11025, 12000, 8000),
        intArrayOf(0, 0, 0),
        intArrayOf(22050, 24000, 16000),
        intArrayOf(44100, 48000, 32000)
    )

    private data class Header(
        val frameLength: Int,
        val sampleRate: Int,
        val samplesPerFrame: Int
    )

    fun parse(file: File): Mp3File {
        require(file.exists()) { "文件不存在" }
        RandomAccessFile(file, "r").use { raf ->
            val fileLength = raf.length()
            if (fileLength < 4) throw IllegalArgumentException("文件太小，无法识别")

            val id3v2 = readId3v2(raf, fileLength)
            var pos = id3v2.size.toLong()
            val frames = ArrayList<Mp3Frame>()
            val headerBytes = ByteArray(4)
            var sampleRate = 0
            var totalSamples = 0L

            while (pos + 4 <= fileLength) {
                raf.seek(pos)
                raf.readFully(headerBytes)
                val header = parseHeader(headerBytes)
                if (header == null) {
                    pos++
                    continue
                }
                if (pos + header.frameLength > fileLength) {
                    pos++
                    continue
                }
                if (sampleRate == 0) sampleRate = header.sampleRate

                val startMs = totalSamples * 1000 / sampleRate
                totalSamples += header.samplesPerFrame
                val endMs = totalSamples * 1000 / sampleRate

                frames.add(Mp3Frame(pos, header.frameLength, startMs, endMs))
                pos += header.frameLength
            }

            if (frames.isEmpty()) {
                throw IllegalArgumentException("没有找到有效的 MP3 音频帧，请确认文件是 MPEG Layer III 格式")
            }

            return Mp3File(
                file = file,
                id3v2 = id3v2,
                frames = frames,
                sampleRate = sampleRate,
                durationMs = frames.last().endMs
            )
        }
    }

    private fun parseHeader(bytes: ByteArray): Header? {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF

        if (b0 != 0xFF || (b1 and 0xE0) != 0xE0) return null

        val version = (b1 shr 3) and 0x03
        if (version == 1) return null

        val layer = (b1 shr 1) and 0x03
        if (layer != 1) return null

        val bitrateIndex = (b2 shr 4) and 0x0F
        if (bitrateIndex == 0 || bitrateIndex == 15) return null

        val sampleRateIndex = (b2 shr 2) and 0x03
        if (sampleRateIndex == 3) return null

        val padding = (b2 shr 1) and 0x01
        val isMpeg1 = version == 3
        val bitrate = if (isMpeg1) {
            MPEG1_LAYER3[bitrateIndex]
        } else {
            MPEG2_LAYER3[bitrateIndex]
        }
        if (bitrate <= 0) return null

        val sampleRate = SAMPLE_RATES[version][sampleRateIndex]
        if (sampleRate <= 0) return null

        val samplesPerFrame = if (isMpeg1) 1152 else 576
        val coefficient = if (isMpeg1) 144 else 72
        val frameLength = coefficient * bitrate * 1000 / sampleRate + padding
        if (frameLength < 4) return null

        return Header(frameLength, sampleRate, samplesPerFrame)
    }

    private fun readId3v2(raf: RandomAccessFile, fileLength: Long): ByteArray {
        if (fileLength < 10) return ByteArray(0)

        val head = ByteArray(10)
        raf.seek(0)
        raf.readFully(head)

        if (head[0] != 'I'.code.toByte() ||
            head[1] != 'D'.code.toByte() ||
            head[2] != '3'.code.toByte()
        ) {
            return ByteArray(0)
        }

        val size = ((head[6].toInt() and 0x7F) shl 21) or
            ((head[7].toInt() and 0x7F) shl 14) or
            ((head[8].toInt() and 0x7F) shl 7) or
            (head[9].toInt() and 0x7F)

        var total = 10L + size
        if ((head[5].toInt() and 0x10) != 0) total += 10
        if (total > fileLength) total = fileLength
        if (total <= 0) return ByteArray(0)

        val data = ByteArray(total.toInt())
        raf.seek(0)
        raf.readFully(data)
        return data
    }
}

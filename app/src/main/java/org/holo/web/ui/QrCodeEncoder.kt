/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import java.nio.charset.Charset

/**
 * Zero-dependency pure-Kotlin QR Code encoder (ISO/IEC 18004, Byte Mode, Level L, Versions 1..10).
 * Generates pixel matrix for direct Canvas rendering without any third-party libraries.
 */
object QrCodeEncoder {

    data class QrMatrix(
        val size: Int,
        val modules: BooleanArray
    ) {
        fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val dataCodewords: Int,
        val ecPerBlock: Int,
        val g1Blocks: Int,
        val g1Data: Int,
        val g2Blocks: Int,
        val g2Data: Int,
        val alignments: IntArray
    )

    // Level L specifications for Versions 1..10
    private val VERSIONS = arrayOf(
        VersionSpec(1, 19, 7, 1, 19, 0, 0, intArrayOf()),
        VersionSpec(2, 34, 10, 1, 34, 0, 0, intArrayOf(6, 18)),
        VersionSpec(3, 55, 15, 1, 55, 0, 0, intArrayOf(6, 22)),
        VersionSpec(4, 80, 20, 1, 80, 0, 0, intArrayOf(6, 26)),
        VersionSpec(5, 108, 26, 1, 108, 0, 0, intArrayOf(6, 30)),
        VersionSpec(6, 136, 18, 2, 68, 0, 0, intArrayOf(6, 34)),
        VersionSpec(7, 156, 20, 2, 78, 0, 0, intArrayOf(6, 22, 38)),
        VersionSpec(8, 194, 24, 2, 97, 0, 0, intArrayOf(6, 24, 42)),
        VersionSpec(9, 232, 30, 2, 116, 0, 0, intArrayOf(6, 26, 46)),
        VersionSpec(10, 274, 18, 2, 68, 2, 69, intArrayOf(6, 28, 50))
    )

    private val UTF8 = Charset.forName("UTF-8")

    fun encode(text: String): QrMatrix {
        val rawBytes = text.toByteArray(UTF8)
        val payload = if (rawBytes.size > 271) rawBytes.copyOf(271) else rawBytes
        val spec = VERSIONS.firstOrNull {
            val countBits = if (it.version <= 9) 8 else 16
            val neededBytes = (4 + countBits + payload.size * 8 + 7) / 8
            neededBytes <= it.dataCodewords
        } ?: VERSIONS.last()

        val bitStream = BitBuffer()
        bitStream.appendBits(0b0100, 4) // Byte mode
        bitStream.appendBits(payload.size, if (spec.version <= 9) 8 else 16)
        for (b in payload) {
            bitStream.appendBits(b.toInt() and 0xFF, 8)
        }
        val maxBits = spec.dataCodewords * 8
        val termBits = minOf(4, maxBits - bitStream.bitLen)
        if (termBits > 0) bitStream.appendBits(0, termBits)
        while (bitStream.bitLen % 8 != 0) bitStream.appendBits(0, 1)
        var padByte = 0xEC
        while (bitStream.bitLen < maxBits) {
            bitStream.appendBits(padByte, 8)
            padByte = if (padByte == 0xEC) 0x11 else 0xEC
        }

        val dataBytes = bitStream.toByteArray()
        val interleaved = buildInterleavedCodewords(dataBytes, spec)

        val size = 17 + spec.version * 4
        val grid = BooleanArray(size * size)
        val isFunc = BooleanArray(size * size)

        drawFinder(grid, isFunc, size, 0, 0)
        drawFinder(grid, isFunc, size, size - 7, 0)
        drawFinder(grid, isFunc, size, 0, size - 7)

        for (i in 8 until size - 8) {
            val dark = (i % 2) == 0
            setFunc(grid, isFunc, size, i, 6, dark)
            setFunc(grid, isFunc, size, 6, i, dark)
        }

        // Dark module
        setFunc(grid, isFunc, size, 8, 4 * spec.version + 9, true)

        // Alignment patterns
        val align = spec.alignments
        for (ay in align) {
            for (ax in align) {
                val overlapsTopLeft = ax <= 8 && ay <= 8
                val overlapsTopRight = ax >= size - 9 && ay <= 8
                val overlapsBottomLeft = ax <= 8 && ay >= size - 9
                if (!overlapsTopLeft && !overlapsTopRight && !overlapsBottomLeft) {
                    drawAlignment(grid, isFunc, size, ax, ay)
                }
            }
        }

        // Reserve format info cells
        reserveFormatAndVersion(isFunc, size, spec.version)

        // Place data bits
        placeCodewords(grid, isFunc, size, interleaved)

        // Pick best mask pattern 0..7
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestGrid = grid
        for (mask in 0 until 8) {
            val candidate = grid.copyOf()
            applyMask(candidate, isFunc, size, mask)
            drawFormatInfo(candidate, size, mask)
            if (spec.version >= 7) drawVersionInfo(candidate, size, spec.version)
            val pen = computePenalty(candidate, size)
            if (pen < bestPenalty) {
                bestPenalty = pen
                bestMask = mask
                bestGrid = candidate
            }
        }
        return QrMatrix(size, bestGrid)
    }

    private fun drawFinder(grid: BooleanArray, isFunc: BooleanArray, size: Int, ox: Int, oy: Int) {
        for (dy in -1..7) {
            for (dx in -1..7) {
                val x = ox + dx
                val y = oy + dy
                if (x !in 0 until size || y !in 0 until size) continue
                val dark = dx in 0..6 && dy in 0..6 && (
                    dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4)
                    )
                setFunc(grid, isFunc, size, x, y, dark)
            }
        }
    }

    private fun drawAlignment(grid: BooleanArray, isFunc: BooleanArray, size: Int, cx: Int, cy: Int) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                setFunc(grid, isFunc, size, cx + dx, cy + dy, dist != 1)
            }
        }
    }

    private fun setFunc(grid: BooleanArray, isFunc: BooleanArray, size: Int, x: Int, y: Int, dark: Boolean) {
        val idx = y * size + x
        grid[idx] = dark
        isFunc[idx] = true
    }

    private fun reserveFormatAndVersion(isFunc: BooleanArray, size: Int, version: Int) {
        for (i in 0..8) {
            if (i != 6) {
                isFunc[8 * size + i] = true
                isFunc[i * size + 8] = true
            }
        }
        for (i in 0..7) {
            isFunc[8 * size + (size - 1 - i)] = true
            isFunc[(size - 1 - i) * size + 8] = true
        }
        isFunc[(size - 8) * size + 8] = true
        if (version >= 7) {
            for (i in 0 until 6) {
                for (j in 0 until 3) {
                    isFunc[i * size + (size - 11 + j)] = true
                    isFunc[(size - 11 + j) * size + i] = true
                }
            }
        }
    }

    private fun placeCodewords(grid: BooleanArray, isFunc: BooleanArray, size: Int, codewords: ByteArray) {
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                for (j in 0 until 2) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    val idx = y * size + x
                    if (!isFunc[idx] && bitIdx < totalBits) {
                        val b = (codewords[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1
                        grid[idx] = b != 0
                        bitIdx++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(grid: BooleanArray, isFunc: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunc[idx]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> ((x * y) % 2) + ((x * y) % 3) == 0
                    6 -> (((x * y) % 2) + ((x * y) % 3)) % 2 == 0
                    else -> (((x + y) % 2) + ((x * y) % 3)) % 2 == 0
                }
                if (invert) grid[idx] = !grid[idx]
            }
        }
    }

    private fun drawFormatInfo(grid: BooleanArray, size: Int, mask: Int) {
        // Error correction Level L = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        for (i in 0 until 10) {
            rem = (rem shl 1) xor (((rem ushr 9) and 1) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412
        for (i in 0..5) setBit(grid, size, 8, i, ((bits ushr i) and 1) != 0)
        setBit(grid, size, 8, 7, ((bits ushr 6) and 1) != 0)
        setBit(grid, size, 8, 8, ((bits ushr 7) and 1) != 0)
        setBit(grid, size, 7, 8, ((bits ushr 8) and 1) != 0)
        for (i in 9..14) setBit(grid, size, 14 - i, 8, ((bits ushr i) and 1) != 0)

        for (i in 0..7) setBit(grid, size, size - 1 - i, 8, ((bits ushr i) and 1) != 0)
        for (i in 8..14) setBit(grid, size, 8, size - 15 + i, ((bits ushr i) and 1) != 0)
        setBit(grid, size, 8, size - 8, true)
    }

    private fun drawVersionInfo(grid: BooleanArray, size: Int, version: Int) {
        var rem = version
        for (i in 0 until 12) {
            rem = (rem shl 1) xor (((rem ushr 11) and 1) * 0x1F25)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val bit = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            setBit(grid, size, a, b, bit)
            setBit(grid, size, b, a, bit)
        }
    }

    private fun setBit(grid: BooleanArray, size: Int, x: Int, y: Int, v: Boolean) {
        grid[y * size + x] = v
    }

    private fun computePenalty(grid: BooleanArray, size: Int): Int {
        var score = 0
        for (y in 0 until size) {
            var runLen = 1
            var prev = grid[y * size]
            for (x in 1 until size) {
                val cur = grid[y * size + x]
                if (cur == prev) runLen++ else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = cur
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (x in 0 until size) {
            var runLen = 1
            var prev = grid[x]
            for (y in 1 until size) {
                val cur = grid[y * size + x]
                if (cur == prev) runLen++ else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = cur
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        return score
    }

    private fun buildInterleavedCodewords(data: ByteArray, spec: VersionSpec): ByteArray {
        val rsDiv = reedSolomonDivisor(spec.ecPerBlock)
        val totalBlocks = spec.g1Blocks + spec.g2Blocks
        val blocks = ArrayList<ByteArray>(totalBlocks)
        val eccs = ArrayList<ByteArray>(totalBlocks)
        var off = 0
        for (i in 0 until totalBlocks) {
            val len = if (i < spec.g1Blocks) spec.g1Data else spec.g2Data
            val blk = data.copyOfRange(off, off + len)
            blocks.add(blk)
            eccs.add(reedSolomonRemainder(blk, rsDiv))
            off += len
        }
        val out = ArrayList<Byte>(data.size + totalBlocks * spec.ecPerBlock)
        val maxData = maxOf(spec.g1Data, spec.g2Data)
        for (col in 0 until maxData) {
            for (blk in blocks) {
                if (col < blk.size) out.add(blk[col])
            }
        }
        for (col in 0 until spec.ecPerBlock) {
            for (ec in eccs) out.add(ec[col])
        }
        return out.toByteArray()
    }

    private fun reedSolomonDivisor(degree: Int): ByteArray {
        val res = ByteArray(degree)
        res[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in res.indices) {
                res[j] = gfMultiply(res[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < res.size) {
                    res[j] = (res[j].toInt() xor (res[j + 1].toInt() and 0xFF)).toByte()
                }
            }
            root = gfMultiply(root, 0x02)
        }
        return res
    }

    private fun reedSolomonRemainder(data: ByteArray, divisor: ByteArray): ByteArray {
        val rem = ByteArray(divisor.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor (rem[0].toInt() and 0xFF)
            System.arraycopy(rem, 1, rem, 0, rem.size - 1)
            rem[rem.size - 1] = 0
            for (i in divisor.indices) {
                rem[i] = ((rem[i].toInt() and 0xFF) xor gfMultiply(divisor[i].toInt() and 0xFF, factor)).toByte()
            }
        }
        return rem
    }

    private fun gfMultiply(xIn: Int, yIn: Int): Int {
        var x = xIn
        var y = yIn
        var z = 0
        for (bit in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr bit) and 1) * x)
        }
        return z
    }

    private class BitBuffer {
        private val bytes = ArrayList<Byte>()
        var bitLen = 0
            private set

        fun appendBits(value: Int, len: Int) {
            for (i in len - 1 downTo 0) {
                val bit = (value ushr i) and 1
                if (bitLen == bytes.size * 8) bytes.add(0)
                if (bit != 0) {
                    val idx = bitLen ushr 3
                    bytes[idx] = (bytes[idx].toInt() or (1 shl (7 - (bitLen and 7)))).toByte()
                }
                bitLen++
            }
        }

        fun toByteArray(): ByteArray = bytes.toByteArray()
    }
}

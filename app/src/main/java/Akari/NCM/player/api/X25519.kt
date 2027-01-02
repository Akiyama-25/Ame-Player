package Akari.NCM.player.api

import java.math.BigInteger
import java.security.SecureRandom

/**
 * Pure Kotlin RFC 7748 X25519 (Curve25519 ECDH) implementation compatible with Android API 26+.
 * Avoids requiring API 33+ JCA X25519 providers or adding external crypto libraries.
 */
internal object X25519 {
    const val KEY_SIZE = 32

    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.valueOf(2))
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val BASE_POINT: ByteArray = ByteArray(KEY_SIZE).apply { this[0] = 9 }

    fun generatePrivateKey(random: SecureRandom = SecureRandom()): ByteArray {
        val priv = ByteArray(KEY_SIZE)
        random.nextBytes(priv)
        return clampScalarBytes(priv)
    }

    fun publicFromPrivate(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "X25519 private key must be $KEY_SIZE bytes" }
        return scalarMult(privateKey, BASE_POINT)
    }

    fun scalarMult(scalar: ByteArray, uCoordinate: ByteArray): ByteArray {
        require(scalar.size == KEY_SIZE) { "X25519 scalar must be $KEY_SIZE bytes" }
        require(uCoordinate.size == KEY_SIZE) { "X25519 u-coordinate must be $KEY_SIZE bytes" }

        val k = decodeLittleEndian(clampScalarBytes(scalar))
        val uCopy = uCoordinate.copyOf()
        uCopy[31] = (uCopy[31].toInt() and 0x7F).toByte()
        val x1 = decodeLittleEndian(uCopy).mod(P)

        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (k.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)

            val daPlusCb = da.add(cb).mod(P)
            val daMinusCb = da.subtract(cb).mod(P)
            x3 = daPlusCb.multiply(daPlusCb).mod(P)
            z3 = x1.multiply(daMinusCb.multiply(daMinusCb).mod(P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }

        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }

        val res = x2.multiply(z2.modPow(P_MINUS_2, P)).mod(P)
        return encodeLittleEndian(res)
    }

    private fun clampScalarBytes(input: ByteArray): ByteArray {
        val out = input.copyOf()
        out[0] = (out[0].toInt() and 0xF8).toByte()
        out[31] = ((out[31].toInt() and 0x7F) or 0x40).toByte()
        return out
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val bigEndian = ByteArray(bytes.size)
        for (i in bytes.indices) {
            bigEndian[i] = bytes[bytes.size - 1 - i]
        }
        return BigInteger(1, bigEndian)
    }

    private fun encodeLittleEndian(value: BigInteger): ByteArray {
        val bigEndian = value.toByteArray()
        val out = ByteArray(KEY_SIZE)
        var dstIdx = 0
        for (i in bigEndian.size - 1 downTo 0) {
            if (dstIdx >= KEY_SIZE) break
            out[dstIdx++] = bigEndian[i]
        }
        return out
    }
}

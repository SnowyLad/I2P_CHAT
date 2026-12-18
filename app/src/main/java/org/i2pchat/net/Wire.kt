package org.i2pchat.net

import org.i2pchat.core.Crypto
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Stream layout (after the SAM stream is open):
 *   initiator -> "I2C1" | staticPub(32) | ephPub(32)
 *   responder -> ephPub(32)
 *   then frames both ways: u32 length | AEAD(type(1) | payload)
 */
object Wire {
    val MAGIC = "I2C1".toByteArray()
    const val T_TEXT = 1
    const val T_FSTART = 2
    const val T_FCHUNK = 3
    const val T_FEND = 4
    const val T_ACK = 5
    const val CHUNK = 32 * 1024
    private const val MAX_FRAME = CHUNK + 1024

    fun writeFrame(out: OutputStream, ch: Crypto.Channel, type: Int, payload: ByteArray = ByteArray(0)) {
        val pt = ByteArray(1 + payload.size)
        pt[0] = type.toByte()
        System.arraycopy(payload, 0, pt, 1, payload.size)
        val ct = ch.seal(pt)
        DataOutputStream(out).writeInt(ct.size)
        out.write(ct)
        out.flush()
    }

    fun readFrame(ins: InputStream, ch: Crypto.Channel): Pair<Int, ByteArray> {
        val len = DataInputStream(ins).readInt()
        if (len < 17 || len > MAX_FRAME + 16) throw java.io.IOException("bad frame length")
        val ct = org.i2pchat.core.readFully(ins, len)
        val pt = ch.open(ct)
        return (pt[0].toInt() and 0xff) to pt.copyOfRange(1, pt.size)
    }

    private fun DataOutputStream.str(s: String) { val b = s.toByteArray(); writeInt(b.size); write(b) }
    private fun DataInputStream.str(max: Int): String {
        val n = readInt()
        if (n < 0 || n > max) throw java.io.IOException("bad string length")
        val b = ByteArray(n); readFully(b); return String(b)
    }

    fun textPayload(id: Long, ts: Long, name: String, text: String): ByteArray = ByteArrayOutputStream().also {
        DataOutputStream(it).apply { writeLong(id); writeLong(ts); str(name); str(text) }
    }.toByteArray()

    class Text(val id: Long, val ts: Long, val name: String, val text: String)
    fun parseText(p: ByteArray): Text = DataInputStream(ByteArrayInputStream(p)).let { Text(it.readLong(), it.readLong(), it.str(200), it.str(16_000)) }

    fun fileStartPayload(id: Long, ts: Long, name: String, kind: Int, size: Long, dur: Long, fname: String): ByteArray =
        ByteArrayOutputStream().also {
            DataOutputStream(it).apply { writeLong(id); writeLong(ts); str(name); writeByte(kind); writeLong(size); writeLong(dur); str(fname) }
        }.toByteArray()

    class FileStart(val id: Long, val ts: Long, val name: String, val kind: Int, val size: Long, val dur: Long, val fname: String)
    fun parseFileStart(p: ByteArray): FileStart = DataInputStream(ByteArrayInputStream(p)).let {
        FileStart(it.readLong(), it.readLong(), it.str(200), it.readUnsignedByte(), it.readLong(), it.readLong(), it.str(400))
    }

    fun ackPayload(id: Long): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).writeLong(id) }.toByteArray()
    fun parseAck(p: ByteArray): Long = DataInputStream(ByteArrayInputStream(p)).readLong()
}

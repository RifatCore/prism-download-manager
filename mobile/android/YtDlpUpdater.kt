package dev.prism.manager

import java.io.File
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.bc.BcPGPObjectFactory
import org.bouncycastle.openpgp.bc.BcPGPPublicKeyRingCollection
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider

/** Replaces yt-dlp only with a file listed in a release manifest signed by yt-dlp's key. */
object YtDlpUpdater {
  private const val BASE = "https://github.com/yt-dlp/yt-dlp/releases/latest/download"

  /** Returns true if a new verified copy was installed. Throws, keeping the old one, on any failure. */
  fun update(target: File, publicKey: InputStream): Boolean {
    val sums = fetch("SHA2-256SUMS", 64 shl 10)
    verify(sums, fetch("SHA2-256SUMS.sig", 16 shl 10), publicKey)
    val expected = String(sums).lineSequence()
      .map { it.trim().split(Regex("\\s+")) }
      .firstOrNull { it.size == 2 && it[1] == "yt-dlp" }?.get(0)
      ?: error("yt-dlp missing from manifest")
    if (target.isFile && sha256(target.readBytes()) == expected) return false

    val bytes = fetch("yt-dlp", 32 shl 20)
    check(sha256(bytes) == expected) { "yt-dlp checksum mismatch" }
    val tmp = File(target.parentFile, "yt-dlp.tmp")
    try {
      tmp.writeBytes(bytes)
      Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE)
    } finally {
      tmp.delete()
    }
    return true
  }

  fun verify(data: ByteArray, signature: ByteArray, publicKey: InputStream) {
    val keys = BcPGPPublicKeyRingCollection(PGPUtil.getDecoderStream(publicKey))
    val list = BcPGPObjectFactory(signature).nextObject() as? PGPSignatureList
      ?: error("not a PGP signature")
    val sig = list[0]
    val key = keys.getPublicKey(sig.keyID) ?: error("signed by an unknown key")
    sig.init(BcPGPContentVerifierBuilderProvider(), key)
    sig.update(data)
    check(sig.verify()) { "bad signature" }
  }

  private fun sha256(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private fun fetch(name: String, limit: Int): ByteArray {
    val c = URL("$BASE/$name").openConnection() as HttpsURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 20_000
    try {
      check(c.responseCode == 200) { "$name: HTTP ${c.responseCode}" }
      c.inputStream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 shl 10)
        while (true) {
          val n = input.read(buf)
          if (n < 0) return out.toByteArray()
          check(out.size() + n <= limit) { "$name is too large" }
          out.write(buf, 0, n)
        }
      }
    } finally {
      c.disconnect()
    }
  }
}

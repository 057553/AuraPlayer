package btm.m.auraplayer.feature.kugou

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The primitives KuGou's client protocol is built from.
 *
 * Everything here is plain JVM (no Android classes) so the signature vectors, the KRC decoder and
 * the login-refresh envelope can be covered by ordinary unit tests.
 *
 * Two details differ from the usual Java defaults and both are load-bearing:
 * - AES keys/IVs are the ASCII of the hex-shaped secret strings, not the bytes those strings name,
 *   because the client hands `CryptoJS` a UTF-8 word array.
 * - `p` / `pk` in the login envelope is *raw* RSA: the payload is right-padded with zeroes to the
 *   modulus length and exponentiated without any padding scheme.
 */
internal object KugouCrypto {

    private val HEX = "0123456789abcdef".toCharArray()

    fun md5Hex(text: String): String = md5Hex(text.toByteArray(Charsets.UTF_8))

    fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        val out = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            out[i * 2] = HEX[v ushr 4]
            out[i * 2 + 1] = HEX[v and 0x0F]
        }
        return String(out)
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "odd hex length" }
        return ByteArray(clean.length / 2) { i ->
            ((clean[i * 2].digitToInt(16) shl 4) or clean[i * 2 + 1].digitToInt(16)).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX[v ushr 4]
            out[i * 2 + 1] = HEX[v and 0x0F]
        }
        return String(out)
    }

    /** AES/CBC/PKCS7 with the key and IV taken as UTF-8 text (see the class comment). */
    fun aesCbcEncrypt(plain: ByteArray, key: String, iv: String): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        return cipher.doFinal(plain)
    }

    fun aesCbcEncrypt(plain: String, key: String, iv: String): ByteArray =
        aesCbcEncrypt(plain.toByteArray(Charsets.UTF_8), key, iv)

    fun aesCbcDecrypt(cipherText: ByteArray, key: String, iv: String): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        return cipher.doFinal(cipherText)
    }

    fun aesCbcDecryptBase64(text: String, key: String, iv: String): String? = runCatching {
        String(aesCbcDecrypt(base64Decode(text) ?: return null, key, iv), Charsets.UTF_8)
    }.getOrNull()

    fun aesCbcEncryptHex(plain: String, key: String, iv: String): String =
        bytesToHex(aesCbcEncrypt(plain, key, iv))

    fun aesCbcDecryptHexToObject(text: String, key: String, iv: String): org.json.JSONObject? = runCatching {
        org.json.JSONObject(String(aesCbcDecrypt(hexToBytes(text), key, iv), Charsets.UTF_8))
    }.getOrNull()

    private fun publicKey(publicKeyPem: String): java.security.PublicKey {
        val body = publicKeyPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .filterNot { it.isWhitespace() }
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(base64Decode(body) ?: error("bad key")))
    }

    /** Standard PKCS#1 v1.5 encryption; used where the client uses `forge`'s RSAES-PKCS1-V1_5. */
    fun rsaPkcs1EncryptHex(publicKeyPem: String, plain: String): String {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey(publicKeyPem))
        return bytesToHex(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    /** Raw RSA: payload left-aligned in a modulus-sized block, zero padded, no padding scheme. Lowercase hex. */
    fun rsaRawEncryptHex(publicKeyPem: String, plain: String): String {
        val key = publicKey(publicKeyPem)
        val size = (key as java.security.interfaces.RSAPublicKey).modulus.bitLength().let { (it + 7) / 8 }
        val payload = plain.toByteArray(Charsets.UTF_8)
        require(payload.size <= size) { "payload larger than RSA block" }
        val padded = ByteArray(size)
        payload.copyInto(padded, 0)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return bytesToHex(cipher.doFinal(padded)).padStart(size * 2, '0')
    }

    fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun base64Decode(text: String): ByteArray? = runCatching {
        Base64.getMimeDecoder().decode(text.trim())
    }.getOrNull()

    /** zlib inflate; null when the payload is not a zlib stream (i.e. not an encrypted KRC). */
    fun inflate(bytes: ByteArray): String? = runCatching {
        InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
            val out = ByteArrayOutputStream(bytes.size * 3)
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                out.write(buffer, 0, n)
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }.getOrNull()

    /** The Lite client's RSA key, verbatim from the APK, used for `p` / `pk` fields. */
    const val LITE_RSA_PUBLIC_KEY = "-----BEGIN PUBLIC KEY-----\n" +
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB\n" +
        "-----END PUBLIC KEY-----"

    // Login envelope constants (Lite client).
    const val LOGIN_TOKEN_KEY = "c24f74ca2820225badc01946dba4fdf7"
    const val LOGIN_TOKEN_IV = "adc01946dba4fdf7"
    const val LOGIN_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020"
    const val LOGIN_T2_IV = "17a20ae7adae7020"
    const val LOGIN_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98"
    const val LOGIN_T1_IV = "04bd09a46d8add98"
    const val LOGIN_T3 = "MCwwLDAsMCwwLDAsMCwwLDA="
}

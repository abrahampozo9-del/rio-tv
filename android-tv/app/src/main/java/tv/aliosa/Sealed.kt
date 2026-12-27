package tv.aliosa

import android.util.Base64
import java.security.KeyFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/** Cierra un texto con la clave pública: solo se abre con la privada, que no está ni en la app ni donde se guarda. */
object Sealed {
    /** Clave AES cifrada con RSA (384 bytes), vector (12) y texto en AES-GCM; todo en base64. */
    fun seal(text: String, publicKey: String): String {
        val rsa = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(publicKey, Base64.DEFAULT)))
        val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val body = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, aes) }
        val data = body.doFinal(text.toByteArray())
        val lock = Cipher.getInstance("RSA/ECB/OAEPPadding").apply {
            init(Cipher.ENCRYPT_MODE, rsa, OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
        }
        return Base64.encodeToString(lock.doFinal(aes.encoded) + body.iv + data, Base64.NO_WRAP)
    }
}

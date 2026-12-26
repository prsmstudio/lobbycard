package tv.lobbycard

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/** Debug builds only. ADB run-as can deliver a sealed envelope to the private cache. */
internal object Development {
    fun provision(c: Context) {
        if (File(c.cacheDir, "compare").delete()) {
            val catalog = Catalog(Vault.load(c))
            val renderer = Renderer(c)
            for (id in listOf(TitleId(true, 693134), TitleId(false, 95396))) {
                val film = catalog.details(id)
                for (theme in Theme.entries) {
                    renderer.render(catalog::artwork, film, theme, File(c.cacheDir, "${id.id}-$theme.jpg"))
                }
            }
            return
        }
        val alias = "lobbycard.transfer"
        val provider = "AndroidKeyStore"
        val store = KeyStore.getInstance(provider).apply { load(null) }
        val inbound = File(c.cacheDir, "transfer.bin")
        val publicKey = File(c.cacheDir, "transfer.der")
        if (!inbound.exists()) {
            if (Vault.configured(c)) return
            val key = store.getCertificate(alias)?.publicKey ?:
                KeyPairGenerator.getInstance("RSA", provider).run {
                    initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_DECRYPT)
                        .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP).build())
                    generateKeyPair().public
                }
            publicKey.writeBytes(key.encoded)
            return
        }
        try {
            val envelope = inbound.readBytes()
            val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            rsa.init(Cipher.DECRYPT_MODE, store.getKey(alias, null),
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT))
            val key = rsa.doFinal(envelope, 0, 256)
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, envelope, 256, 12))
            key.fill(0)
            val bytes = aes.doFinal(envelope, 268, envelope.size - 268)
            try {
                val obj = JSONObject(bytes.decodeToString())
                Vault.save(c, Credentials(obj.getString("tmdb"), obj.optString("ratings")))
            } finally { bytes.fill(0) }
        } finally {
            inbound.delete()
            publicKey.delete()
            store.deleteEntry(alias)
        }
    }
}

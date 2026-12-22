package tv.lobbycard

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class Credentials(val tmdb: String, val ratings: String,
    val trakt: Account? = null, val simkl: Account? = null, val jellyfin: Account? = null,
    val letterboxd: Account? = null, val plex: Account? = null, val wetrakr: Account? = null) {
    init { require(tmdb.isNotBlank()) }

    fun account(source: Source): Account? = when (source.provider) {
        "TMDB" -> Account(tmdb, ratings)
        "Trakt" -> trakt
        "Simkl" -> simkl
        "Jellyfin" -> jellyfin
        "MDBList" -> ratings.takeIf { it.isNotBlank() }?.let { Account(it, "") }
        "Letterboxd" -> letterboxd
        "Plex" -> plex
        "WeTrakr" -> wetrakr
        else -> null
    }

    fun replace(source: Source, value: Account?): Credentials? = when (source.provider) {
        "TMDB" -> value?.let { Credentials(it.client, it.access, trakt, simkl, jellyfin, letterboxd, plex, wetrakr) }
        "Trakt" -> Credentials(tmdb, ratings, value, simkl, jellyfin, letterboxd, plex, wetrakr)
        "Simkl" -> Credentials(tmdb, ratings, trakt, value, jellyfin, letterboxd, plex, wetrakr)
        "Jellyfin" -> Credentials(tmdb, ratings, trakt, simkl, value, letterboxd, plex, wetrakr)
        "MDBList" -> Credentials(tmdb, value?.client.orEmpty(), trakt, simkl, jellyfin, letterboxd, plex, wetrakr)
        "Letterboxd" -> Credentials(tmdb, ratings, trakt, simkl, jellyfin, value, plex, wetrakr)
        "Plex" -> Credentials(tmdb, ratings, trakt, simkl, jellyfin, letterboxd, value, wetrakr)
        "WeTrakr" -> Credentials(tmdb, ratings, trakt, simkl, jellyfin, letterboxd, plex, value)
        else -> null
    }
}

internal class Account(val client: String, val access: String, val userId: String = "", val device: String = "",
                      val refresh: String = "", val expires: Long = 0, val issuer: String = "")

internal object Vault {
    private const val alias = "lobbycard.standalone.v1"
    private const val provider = "AndroidKeyStore"
    private val store get() = KeyStore.getInstance(provider).apply { load(null) }
    private fun file(c: Context) = AtomicFile(File(c.noBackupFilesDir, "providers.enc"))
    fun configured(c: Context) = file(c).baseFile.exists()

    fun save(c: Context, credentials: Credentials) {
        val key = store.getKey(alias, null) as? SecretKey ?:
            KeyGenerator.getInstance("AES", provider).run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val bytes = JSONObject().put("tmdb", credentials.tmdb).put("ratings", credentials.ratings)
            .put("trakt", credentials.trakt?.client).put("traktAccess", credentials.trakt?.access)
            .put("refresh", credentials.trakt?.refresh).put("expires", credentials.trakt?.expires)
            .put("issuer", credentials.trakt?.issuer)
            .put("simkl", credentials.simkl?.client).put("token", credentials.simkl?.access)
            .put("simklRefresh", credentials.simkl?.refresh).put("simklExpires", credentials.simkl?.expires)
            .put("simklIssuer", credentials.simkl?.issuer)
            .put("jellyfin", credentials.jellyfin?.client).put("session", credentials.jellyfin?.access)
            .put("user", credentials.jellyfin?.userId).put("device", credentials.jellyfin?.device)
            .put("letterboxd", credentials.letterboxd?.client)
            .put("plex", credentials.plex?.client).put("plexToken", credentials.plex?.access)
            .put("plexUser", credentials.plex?.userId).put("plexDevice", credentials.plex?.device)
            .put("plexName", credentials.plex?.issuer)
            .put("wetrakr", credentials.wetrakr?.client).put("wetrakrToken", credentials.wetrakr?.access)
            .put("wetrakrRefresh", credentials.wetrakr?.refresh)
            .put("wetrakrExpires", credentials.wetrakr?.expires)
            .toString().encodeToByteArray()
        val encrypted = try { cipher.doFinal(bytes) } finally { bytes.fill(0) }
        val out = file(c)
        val stream = out.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(encrypted)
            out.finishWrite(stream)
        } catch (ex: Exception) {
            out.failWrite(stream)
            throw ex
        }
    }

    fun load(c: Context): Credentials {
        val data = file(c).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, store.getKey(alias, null), GCMParameterSpec(128, data, 0, 12))
        val bytes = cipher.doFinal(data, 12, data.size - 12)
        return try {
            val obj = JSONObject(bytes.decodeToString())
            fun account(key: String, value: String) = if (obj.has(key))
                Account(obj.getString(key), obj.getString(value)) else null
            Credentials(obj.getString("tmdb"), obj.optString("ratings"),
                if (obj.has("traktAccess")) Account(obj.getString("trakt"), obj.getString("traktAccess"),
                    refresh = obj.optString("refresh"), expires = obj.optLong("expires"), issuer = obj.optString("issuer"))
                else account("trakt", "username"),
                if (obj.has("simkl")) Account(obj.getString("simkl"), obj.getString("token"),
                    refresh = obj.optString("simklRefresh"), expires = obj.optLong("simklExpires"),
                    issuer = obj.optString("simklIssuer")) else null,
                if (obj.has("jellyfin")) Account(obj.getString("jellyfin"), obj.getString("session"),
                    obj.getString("user"), obj.getString("device")) else null,
                obj.optString("letterboxd").takeIf { it.isNotBlank() }?.let { Account(it, "") },
                if (obj.has("plexToken")) Account(obj.optString("plex"), obj.optString("plexToken"),
                    obj.optString("plexUser"), obj.optString("plexDevice"), issuer = obj.optString("plexName")) else null,
                if (obj.has("wetrakrToken")) Account(obj.optString("wetrakr"), obj.optString("wetrakrToken"),
                    refresh = obj.optString("wetrakrRefresh"), expires = obj.optLong("wetrakrExpires"),
                    issuer = "wetrakr") else null)
        } finally { bytes.fill(0) }
    }

    fun clear(c: Context) {
        file(c).delete()
        simklCache(c).delete()
        store.deleteEntry(alias)
    }
}

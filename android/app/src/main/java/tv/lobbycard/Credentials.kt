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
    val wetrakr: Account? = null, val emby: Account? = null,
    val plex: Account? = null) {
    init { require(tmdb.isNotBlank()) }

    private fun copy(
        tmdb: String = this.tmdb, ratings: String = this.ratings,
        trakt: Account? = this.trakt, simkl: Account? = this.simkl, jellyfin: Account? = this.jellyfin,
        wetrakr: Account? = this.wetrakr, emby: Account? = this.emby,
        plex: Account? = this.plex
    ) = Credentials(tmdb, ratings, trakt, simkl, jellyfin, wetrakr, emby, plex)

    fun account(source: Source): Account? = account(source.provider)

    fun account(provider: String): Account? = when (provider) {
        "TMDB" -> Account(tmdb, ratings)
        "Trakt" -> trakt
        "Simkl" -> simkl
        "Jellyfin" -> jellyfin
        "WeTrakr" -> wetrakr
        "Emby" -> emby
        "Plex" -> plex
        else -> null
    }

    fun replace(source: Source, value: Account?): Credentials? = replace(source.provider, value)

    fun replace(provider: String, value: Account?): Credentials? = when (provider) {
        "TMDB" -> value?.let { copy(tmdb = it.client, ratings = it.access) }
        "Trakt" -> copy(trakt = value)
        "Simkl" -> copy(simkl = value)
        "Jellyfin" -> copy(jellyfin = value)
        "WeTrakr" -> copy(wetrakr = value)
        "Emby" -> copy(emby = value)
        "Plex" -> copy(plex = value)
        else -> null
    }

    fun withRatings(value: String?) = copy(ratings = value.orEmpty())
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
            .put("wetrakr", credentials.wetrakr?.client).put("wetrakrToken", credentials.wetrakr?.access)
            .put("wetrakrRefresh", credentials.wetrakr?.refresh).put("wetrakrExpires", credentials.wetrakr?.expires)
            .put("emby", mediaAccount(credentials.emby))
            .put("plex", credentials.plex?.client).put("plexToken", credentials.plex?.access)
            .put("plexUser", credentials.plex?.userId).put("plexDevice", credentials.plex?.device)
            .put("plexName", credentials.plex?.issuer)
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
            decodeStored(JSONObject(bytes.decodeToString()))
        } finally { bytes.fill(0) }
    }

    internal fun decodeStored(obj: JSONObject): Credentials {
        val trakt = obj.optString("trakt").takeIf { it.isNotBlank() }?.let { client ->
            if (obj.has("traktAccess")) Account(client, obj.getString("traktAccess"),
                refresh = obj.optString("refresh"), expires = obj.optLong("expires"), issuer = obj.optString("issuer"))
            else Account(client, obj.optString("username"))
        }
        return Credentials(obj.getString("tmdb"), obj.optString("ratings"), trakt,
            if (obj.has("simkl")) Account(obj.getString("simkl"), obj.getString("token"),
                refresh = obj.optString("simklRefresh"), expires = obj.optLong("simklExpires"),
                issuer = obj.optString("simklIssuer")) else null,
            if (obj.has("jellyfin")) Account(obj.getString("jellyfin"), obj.getString("session"),
                obj.getString("user"), obj.getString("device")) else null,
            obj.optString("wetrakrToken").takeIf { it.isNotBlank() }?.let { token ->
                Account(obj.optString("wetrakr"), token, refresh = obj.optString("wetrakrRefresh"),
                    expires = obj.optLong("wetrakrExpires"), issuer = "wetrakr")
            },
            mediaAccount(obj.optJSONObject("emby")),
            obj.optString("plexToken").takeIf { it.isNotBlank() }?.let { token ->
                Account(obj.optString("plex"), token, obj.optString("plexUser"),
                    obj.optString("plexDevice"), issuer = obj.optString("plexName"))
             })
    }

    private fun mediaAccount(account: Account?): JSONObject? = account?.let {
        JSONObject().put("url", it.client).put("access", it.access)
            .put("user", it.userId).put("device", it.device)
    }

    private fun mediaAccount(account: JSONObject?): Account? = account?.let {
        Account(it.getString("url"), it.getString("access"), it.getString("user"), it.getString("device"))
    }

    fun clear(c: Context) {
        file(c).delete()
        simklCache(c).delete()
        store.deleteEntry(alias)
        ServerTokens.clearAll(c)
    }
}

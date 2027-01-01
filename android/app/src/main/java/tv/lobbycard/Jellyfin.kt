package tv.lobbycard

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

internal data class QuickConnect(val secret: String, val code: String)

internal class Jellyfin(private val request: (Request) -> JSONObject) {
    private fun headers(device: String) =
        """MediaBrowser Client="Lobbycard", Device="Android TV", DeviceId="$device", Version="1.0"""".trim()

    private fun base(address: String): String {
        val url = address.toHttpUrlOrNull()?.takeIf {
            it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
        } ?: throw SourceError("Enter a full URL, including http:// or https://.")
        return url.toString().trimEnd('/')
    }

    private fun call(url: String, device: String, body: String? = null): JSONObject {
        val builder = Request.Builder().url(url).header("Authorization", headers(device))
        if (body != null) builder.post(body.toRequestBody("application/json".toMediaType()))
        return request(builder.build())
    }

    private fun session(url: String, device: String, reply: JSONObject): Account {
        val token = reply.getString("AccessToken")
        val user = reply.getJSONObject("User").getString("Id")
        require(token.matches(Regex("[A-Za-z0-9._-]+")) && user.matches(Regex("[a-fA-F0-9-]{32,36}")))
        return Account(url, token, user, device)
    }

    fun login(address: String, username: String, password: String, emby: Boolean = false): Account {
        val url = base(address)
        val device = UUID.randomUUID().toString()
        val body = JSONObject().put("Username", username).put("Pw", password).toString()
        if (!emby) return session(url, device, call("$url/Users/AuthenticateByName", device, body))
        val endpoint = if (url.substringAfterLast('/').equals("emby", ignoreCase = true)) url else "$url/emby"
        val reply = request(Request.Builder().url("$endpoint/Users/AuthenticateByName")
            .header("Authorization", headers(device).replaceFirst("MediaBrowser ", "Emby "))
            .post(body.toRequestBody("application/json".toMediaType())).build())
        val token = reply.getString("AccessToken")
        val user = reply.getJSONObject("User").getString("Id")
        require(token.isNotBlank() && user.isNotBlank())
        return Account(endpoint, token, user, device)
    }

    /** Starts a Quick Connect pairing request. The code is typed into a signed-in Jellyfin client. */
    fun startQuickConnect(address: String, device: String): QuickConnect {
        val url = base(address)
        val reply = try {
            call("$url/QuickConnect/Initiate", device, "{}")
        } catch (e: IOException) {
            if (e.message == "Check the provider credentials.")
                throw SourceError("Quick Connect is disabled on this server. Enable it in the Jellyfin dashboard, or sign in with your password.")
            throw e
        }
        val secret = reply.optString("Secret")
        val code = reply.optString("Code")
        if (secret.isBlank() || code.isBlank()) throw SourceError("Quick Connect is unavailable on this server.")
        return QuickConnect(secret, code)
    }

    fun pollQuickConnect(address: String, secret: String, device: String): Boolean {
        val url = "${base(address)}/QuickConnect/Connect".toHttpUrl().newBuilder()
            .addQueryParameter("secret", secret).build()
        val reply = try {
            request(Request.Builder().url(url).header("Authorization", headers(device)).build())
        } catch (e: IOException) {
            if (e.message?.endsWith("HTTP 404.") == true) throw SourceError("Code expired. Request a new one.")
            throw e
        }
        return reply.optBoolean("Authenticated", false)
    }

    fun loginQuickConnect(address: String, secret: String, device: String): Account {
        val url = base(address)
        val reply = call("$url/Users/AuthenticateWithQuickConnect", device,
            JSONObject().put("Secret", secret).toString())
        return session(url, device, reply)
    }

    private fun pages(account: Account, path: String): Sequence<JSONObject> = sequence {
        var offset = 0
        val emby = account.client.trimEnd('/').substringAfterLast('/').equals("emby", ignoreCase = true)
        do {
            val url = "${account.client}/$path&userId=${account.userId}&fields=ProviderIds" +
                "&enableImages=false&enableUserData=false&limit=200&startIndex=$offset"
            val request = Request.Builder().url(url)
            if (emby) {
                request.header("X-Emby-Token", account.access)
                    .header("X-Emby-Authorization",
                        headers(account.device).replaceFirst("MediaBrowser ", "Emby "))
            } else {
                request.header("Authorization", headers(account.device) + ", Token=\"${account.access}\"")
            }
            val page = request(request.build())
            val items = page.getJSONArray("Items")
            if (items.length() == 0) break
            yieldAll(items.objects())
            offset += items.length()
        } while (offset < page.getInt("TotalRecordCount"))
    }

    private val itemId = Regex("[a-fA-F0-9-]{32,36}")

    fun lists(account: Account, playlists: Boolean): List<LibraryList> {
        val type = if (playlists) "Playlist" else "BoxSet"
        return pages(account, "Items?recursive=true&includeItemTypes=$type&sortBy=SortName").mapNotNull { row ->
            val id = row.text("Id")
            if (!id.matches(itemId) || (playlists && row.text("MediaType") == "Audio")) null
            else LibraryList("$type/$id", row.text("Name").ifBlank { type })
        }.toList()
    }

    fun library(account: Account, key: String? = null): List<TitleId> {
        val titles = linkedMapOf<String, TitleId>()
        val series = linkedSetOf<String>()
        val id = key?.substringAfter('/')
        if (id != null) require(id.matches(itemId))
        val path = when (key?.substringBefore('/')) {
            null -> "Items?recursive=true&includeItemTypes=Movie,Series&isMissing=false&sortBy=SortName"
            "BoxSet" -> "Items?parentId=$id&recursive=false&isMissing=false"
            "Playlist" -> "Playlists/$id/Items?enableTotalRecordCount=true"
            else -> throw SourceError("Choose a Jellyfin collection or playlist.")
        }
        fun add(item: JSONObject) {
            val type = item.text("Type")
            if (type == "Episode" || type == "Season") {
                item.text("SeriesId").takeIf { it.matches(itemId) }?.let(series::add)
                return
            }
            if (type != "Movie" && type != "Series" || item.text("LocationType") == "Virtual") return
            val tmdb = item.optJSONObject("ProviderIds")?.optInt("Tmdb") ?: return
            val itemKey = item.text("Id")
            if (tmdb <= 0 || !itemKey.matches(itemId)) return
            val title = TitleId(type == "Movie", tmdb, "jellyfin://items/$itemKey")
            titles[title.path] = title
        }
        pages(account, path).forEach(::add)
        for (batch in series.chunked(50))
            pages(account, "Items?ids=${batch.joinToString(",")}&includeItemTypes=Series").forEach(::add)
        return titles.values.toList()
    }
}

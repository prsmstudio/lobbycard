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

    fun login(address: String, username: String, password: String): Account {
        val url = base(address)
        val device = UUID.randomUUID().toString()
        val reply = call("$url/Users/AuthenticateByName", device,
            JSONObject().put("Username", username).put("Pw", password).toString())
        return session(url, device, reply)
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

    fun library(account: Account): List<TitleId> {
        val titles = linkedMapOf<String, TitleId>()
        var offset = 0
        do {
            val url = "${account.client}/Items?userId=${account.userId}&recursive=true" +
                "&includeItemTypes=Movie,Series&fields=ProviderIds&isMissing=false" +
                "&enableImages=false&enableUserData=false&sortBy=SortName&limit=200&startIndex=$offset"
            val page = request(Request.Builder().url(url)
                .header("Authorization", headers(account.device) + ", Token=\"${account.access}\"").build())
            val items = page.getJSONArray("Items")
            if (items.length() == 0) break
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                val type = item.optString("Type")
                if (type != "Movie" && type != "Series" || item.optString("LocationType") == "Virtual") continue
                val tmdb = item.optJSONObject("ProviderIds")?.optInt("Tmdb") ?: continue
                val id = item.optString("Id")
                if (tmdb <= 0 || !id.matches(Regex("[a-fA-F0-9-]{32,36}"))) continue
                val title = TitleId(type == "Movie", tmdb, "jellyfin://items/$id")
                titles[title.path] = title
            }
            offset += items.length()
        } while (offset < page.getInt("TotalRecordCount"))
        return titles.values.toList()
    }
}

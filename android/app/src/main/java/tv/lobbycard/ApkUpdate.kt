package tv.lobbycard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateProvider : FileProvider()

internal object ApkUpdate {
    private val http = OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(2, TimeUnit.MINUTES).build()

    fun request(apk: UpdateApk) = http.newCall(Request.Builder().url(apk.url)
        .header("User-Agent", "Lobbycard/${BuildConfig.VERSION_NAME}").build())

    fun copy(apk: UpdateApk, input: InputStream, output: OutputStream, progress: (Int) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32768)
        var total = 0L
        var percent = -1
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= apk.size)
            hash.update(buffer, 0, count)
            output.write(buffer, 0, count)
            val next = (total * 100 / apk.size).toInt()
            if (next != percent) {
                percent = next
                progress(next)
            }
        }
        require(total == apk.size)
        val digest = hash.digest().joinToString("") { "%02x".format(it) }
        require("sha256:$digest" == apk.digest)
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, apk: UpdateApk) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = requireNotNull(pm.getPackageArchiveInfo(file.path, flags))
        fun PackageInfo.version() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28)
            signingInfo?.apkContentsSigners.orEmpty().toSet() else signatures.orEmpty().toSet()
        require(candidate.packageName == context.packageName && candidate.versionName == apk.version)
        require(candidate.version() > installed.version())
        val trusted = installed.signers()
        require(trusted.isNotEmpty() && candidate.signers() == trusted)
    }

    fun download(context: Context, apk: UpdateApk, call: okhttp3.Call, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates")
        check(dir.isDirectory || dir.mkdirs())
        val temp = File.createTempFile("download", ".apk", dir)
        try {
            call.execute().use { response ->
                check(response.code == 200)
                val input = requireNotNull(response.body).byteStream()
                temp.outputStream().use { copy(apk, input, it, progress) }
            }
            verify(context, temp, apk)
            val target = File(dir, "update.apk")
            check(!call.isCanceled() && temp.renameTo(target))
            return target
        } finally {
            temp.delete()
        }
    }

    fun installer(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

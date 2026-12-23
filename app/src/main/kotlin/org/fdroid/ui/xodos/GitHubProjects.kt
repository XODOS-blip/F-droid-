package org.fdroid.ui.xodos

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONArray
import org.json.JSONObject

data class Project(
  val id: Long,
  val tag: String,
  val name: String,
  val description: String,
  val fileName: String,
  val url: String,
  val sizeMb: Double,
  val downloads: Int,
)

/** Projects are GitHub releases. GitHub itself enforces who may publish or delete them. */
class GitHubProjects(private val repo: String, private val token: String? = null) {

  private val client =
    OkHttpClient.Builder()
      .readTimeout(2, TimeUnit.MINUTES)
      .writeTimeout(10, TimeUnit.MINUTES)
      .build()
  private val api = "https://api.github.com/repos/$repo"
  private val json = "application/json".toMediaType()

  private fun call(url: String, method: String = "GET", body: RequestBody? = null): String {
    val request =
      Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .apply { if (token != null) header("Authorization", "Bearer $token") }
        .method(method, body)
        .build()
    client.newCall(request).execute().use {
      if (!it.isSuccessful) throw IOException("GitHub respondió ${it.code}")
      return it.body?.string().orEmpty()
    }
  }

  fun canWrite(): Boolean =
    JSONObject(call(api)).optJSONObject("permissions")?.optBoolean("push") == true

  fun list(): List<Project> {
    val releases = JSONArray(call("$api/releases?per_page=100"))
    return (0 until releases.length()).mapNotNull { i ->
      val r = releases.getJSONObject(i)
      val asset = r.getJSONArray("assets").optJSONObject(0)
      if (r.getBoolean("draft") || !r.getString("tag_name").startsWith("p-") || asset == null) {
        null
      } else {
        Project(
          id = r.getLong("id"),
          tag = r.getString("tag_name"),
          name = r.optString("name"),
          description = if (r.isNull("body")) "" else r.getString("body"),
          fileName = asset.getString("name"),
          url = asset.getString("browser_download_url"),
          sizeMb = asset.getLong("size") / 1_048_576.0,
          downloads = asset.getInt("download_count"),
        )
      }
    }
  }

  fun publish(context: Context, name: String, description: String, file: Uri) {
    val fileName = displayName(context, file)
    val draft =
      JSONObject()
        .put("tag_name", "p-${System.currentTimeMillis()}")
        .put("name", name)
        .put("body", description)
        .put("draft", true)
    val release =
      JSONObject(call("$api/releases", "POST", draft.toString().toRequestBody(json)))
    val id = release.getLong("id")
    try {
      val body =
        object : RequestBody() {
          override fun contentType() = "application/octet-stream".toMediaType()

          override fun contentLength() =
            context.contentResolver.openAssetFileDescriptor(file, "r")?.use { it.length } ?: -1L

          override fun writeTo(sink: BufferedSink) {
            val input =
              context.contentResolver.openInputStream(file)
                ?: throw IOException("No se pudo abrir el archivo")
            input.source().use { sink.writeAll(it) }
          }
        }
      val upload =
        "https://uploads.github.com/repos/$repo/releases/$id/assets?name=${Uri.encode(fileName)}"
      call(upload, "POST", body)
      call("$api/releases/$id", "PATCH", """{"draft":false}""".toRequestBody(json))
    } catch (e: Exception) {
      runCatching { call("$api/releases/$id", "DELETE") }
      throw e
    }
  }

  fun delete(project: Project) {
    call("$api/releases/${project.id}", "DELETE")
    runCatching { call("$api/git/refs/tags/${project.tag}", "DELETE") }
  }

  fun displayName(context: Context, uri: Uri): String =
    context.contentResolver
      .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "proyecto.apk"
}

package com.example.audio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class AudiusTrack(
    val id: String,
    val title: String,
    val artist: String
)

object AudiusApi {

    // Voir la doc : https://api.audius.co/v1#/
    private const val BASE_URL = "https://api.audius.co"
    private const val APP_NAME = "audio_app"

    suspend fun searchTracks(query: String): List<AudiusTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val url = URL("$BASE_URL/v1/tracks/search?query=$encodedQuery&limit=20&app_name=$APP_NAME")

        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
        }

        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val data = root.optJSONArray("data") ?: return@withContext emptyList()

            buildList {
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val id = item.optString("id", null) ?: item.optString("track_id", null)
                    val title = item.optString("title", "")
                    val user = item.optJSONObject("user")
                    val artist = user?.optString("name", "") ?: ""

                    if (!id.isNullOrBlank() && title.isNotBlank()) {
                        add(AudiusTrack(id = id, title = title, artist = artist))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadTrackToFile(trackId: String, destFile: File): File =
        withContext(Dispatchers.IO) {
            val url = URL("$BASE_URL/v1/tracks/$trackId/stream?app_name=$APP_NAME")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 15000
            }

            try {
                connection.inputStream.use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } finally {
                connection.disconnect()
            }

            destFile
        }
}


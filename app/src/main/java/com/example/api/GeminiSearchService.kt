package com.example.api

import com.example.model.Song
import com.example.BuildConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

// --- Gemini Request / Response models ---

data class Content(
    val parts: List<Part>
)

data class Part(
    val text: String
)

data class GenerationConfig(
    val responseMimeType: String? = null
)

data class GenerateContentRequest(
    val contents: List<Content>,
    val generationConfig: GenerationConfig? = null
)

data class GenerateContentResponse(
    val candidates: List<Candidate>?
)

data class Candidate(
    val content: Content?
)

// --- Retrofit API Service Interface ---

interface GeminiApiService {
    @POST("v1beta/models/gemini-3.5-flash:generateContent")
    suspend fun generateContent(
        @Query("key") apiKey: String,
        @Body request: GenerateContentRequest
    ): GenerateContentResponse
}

object GeminiClient {
    private const val BASE_URL = "https://generativelanguage.googleapis.com/"

    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BODY
        })
        .build()

    private val retrofit = Retrofit.Builder()
        .baseUrl(BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    val service: GeminiApiService = retrofit.create(GeminiApiService::class.java)

    // Helper data class for parsed song item from Gemini with nullable and default values.
    data class GeminiSong(
        val title: String? = "",
        val artist: String? = "",
        val youtubeVideoId: String? = "",
        val num: String? = "1"
    )

    suspend fun searchSongsOnYouTube(query: String): List<Song> {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isEmpty() || apiKey == "MY_GEMINI_API_KEY" || apiKey == "null") {
            return fallbackYouTubeSearch(query)
        }

        return try {
            val prompt = """
                You are a YouTube search engine for a clean, vibrant Neon music player. The user searched for: "$query".
                Please find the actual correct, popular 11-character YouTube video ID, Title, and Artist for this track. Use your knowledge to provide the real, high-quality, non-broken video ID.
                Return a JSON array containing up to 12 song objects. 
                Each song object MUST have exactly these keys:
                - "title": (String) title of the song
                - "artist": (String) artist name
                - "youtubeVideoId": (String) the correct, actual 11-character YouTube video ID (e.g. "kJQP7kiw5Fk" for Despacito, "60ItHLz5WEA" for Faded)

                Respond strictly with valid JSON. Do not wrap the JSON inside markdown (no ```json code blocks or any comments).
                Example requested format:
                [
                  {"title": "Faded", "artist": "Alan Walker", "youtubeVideoId": "60ItHLz5WEA"}
                ]
            """.trimIndent()

            val request = GenerateContentRequest(
                contents = listOf(Content(parts = listOf(Part(text = prompt)))),
                generationConfig = GenerationConfig(responseMimeType = "application/json")
            )

            val response = service.generateContent(apiKey, request)
            val text = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                ?: throw Exception("لم يتم استلام أي استجابة من خادم Gemini")

            // Extremely robust extraction pattern looking for starting [ and ending ] to isolate JSON array
            val startIndex = text.indexOf('[')
            val endIndex = text.lastIndexOf(']')
            val sanitized = if (startIndex != -1 && endIndex != -1 && endIndex > startIndex) {
                text.substring(startIndex, endIndex + 1).trim()
            } else {
                text.trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
            }

            val listType = Types.newParameterizedType(List::class.java, GeminiSong::class.java)
            val adapter = moshi.adapter<List<GeminiSong>>(listType)
            val geminiSongs = adapter.fromJson(sanitized) ?: emptyList()

            geminiSongs.mapIndexed { index, geminiSong ->
                Song(
                    id = "${System.currentTimeMillis()}_$index",
                    title = geminiSong.title ?: "عنوان غير معروف",
                    artist = geminiSong.artist ?: "فنان غير معروف",
                    youtubeVideoId = geminiSong.youtubeVideoId ?: "",
                    num = geminiSong.num ?: (index + 1).toString()
                )
            }.filter { it.youtubeVideoId.isNotEmpty() }
        } catch (e: Exception) {
            e.printStackTrace()
            fallbackYouTubeSearch(query)
        }
    }

    private suspend fun fallbackYouTubeSearch(query: String): List<Song> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val url = "https://www.youtube.com/results?search_query=${java.net.URLEncoder.encode(query, "UTF-8")}"
            val request = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/115.0.0.0 Safari/537.36")
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .build()

            val response = okHttpClient.newCall(request).execute()
            val html = response.body?.string() ?: ""
            
            val songs = mutableListOf<Song>()
            
            // Find videoRenderers in ytInitialData JSON
            val pattern = java.util.regex.Pattern.compile("\"videoRenderer\":\\{\"videoId\":\"([^\"]+)\"")
            val matcher = pattern.matcher(html)
            var count = 0
            while (matcher.find() && count < 15) {
                val videoId = matcher.group(1)
                if (songs.any { it.youtubeVideoId == videoId }) continue
                
                // Find video title and artist by scanning substring context around the videoRenderer start index
                val startIdx = matcher.start()
                val contextLength = 2500
                val endIdx = (startIdx + contextLength).coerceAtMost(html.length)
                val context = html.substring(startIdx, endIdx)
                
                var title = "أغنية يوتيوب"
                val titlePattern = java.util.regex.Pattern.compile("\"title\":\\{\"runs\":\\[\\{\"text\":\"([^\"]+)\"")
                val titleMatcher = titlePattern.matcher(context)
                if (titleMatcher.find()) {
                    title = titleMatcher.group(1)
                        .replace("\\u0026", "&")
                        .replace("\\\"", "\"")
                }
                
                var artist = "فنان يوتيوب"
                val artistPattern = java.util.regex.Pattern.compile("\"ownerText\":\\{\"runs\":\\[\\{\"text\":\"([^\"]+)\"")
                val artistMatcher = artistPattern.matcher(context)
                if (artistMatcher.find()) {
                    artist = artistMatcher.group(1)
                        .replace("\\u0026", "&")
                        .replace("\\\"", "\"")
                }
                
                val thumbUrl = "https://img.youtube.com/vi/$videoId/0.jpg"
                
                songs.add(
                    Song(
                        id = "yt_fallback_${System.currentTimeMillis()}_$count",
                        title = title,
                        artist = artist,
                        youtubeVideoId = videoId,
                        num = (count + 1).toString(),
                        thumbnail = thumbUrl
                    )
                )
                count++
            }
            songs
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }
}

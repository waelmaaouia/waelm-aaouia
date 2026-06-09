package com.example.model

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val youtubeVideoId: String,
    val num: String,
    val thumbnail: String = "https://img.youtube.com/vi/$youtubeVideoId/hqdefault.jpg"
)

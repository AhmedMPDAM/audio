package com.example.audio.data

data class Song(
    val id: Int,
    val resourceId: Int?,
    val title: String,
    val artist: String,
    val duration: String,
    val filePath: String? = null
)

package com.example.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.audio.data.Song
import com.example.audio.data.AudiusApi
import com.example.audio.data.AudiusTrack
import com.example.audio.service.AudioPlayerService
import com.example.audio.ui.AudioPlayerScreen
import com.example.audio.ui.SongDetailsScreen
import com.example.audio.ui.theme.AudioTheme
import kotlinx.coroutines.launch
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import com.example.audio.ui.AudiusSearchScreen
import java.io.File

class MainActivity : ComponentActivity() {

    private var receiverRegistered = false
    private var selectedSong by mutableStateOf<Song?>(null)

    // état du service
    private var isServicePlaying by mutableStateOf(false)
    private var currentIndexFromService by mutableStateOf(-1)
    private var positionMs by mutableStateOf(0)
    private var durationMs by mutableStateOf(0)

    private var lastSelectedSongId by mutableStateOf<Int?>(null)

    private val songs = mutableStateListOf(
        Song(1, R.raw.song1, "Got to be good", " Gotts Street Park and Pip Millett", "2:40"),
        Song(2, R.raw.song2, "Thinking about you", "Frank Ocean", "3:21"),
        Song(3, R.raw.song3, "The Less I Know The Better", "Song by Tame Impala", "3:38"),
        Song(4, R.raw.song4, "Seven Nation Army", "Song by The White Stripes", "3:59"),
        Song(5, R.raw.song5, "Heartless", "Kanye", "4:20")
    )

    private val activeSongId: Int?
        get() = if (currentIndexFromService in songs.indices) songs[currentIndexFromService].id else null

    private var isAudiusSearchOpen by mutableStateOf(false)

    private val playerStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioPlayerService.ACTION_STATE_CHANGED) return

            isServicePlaying = intent.getBooleanExtra(AudioPlayerService.EXTRA_IS_PLAYING, false)
            currentIndexFromService = intent.getIntExtra(AudioPlayerService.EXTRA_CURRENT_INDEX, -1)

            positionMs = intent.getIntExtra(AudioPlayerService.EXTRA_POSITION_MS, 0)
            durationMs = intent.getIntExtra(AudioPlayerService.EXTRA_DURATION_MS, 0)

            if (currentIndexFromService in songs.indices) {
                lastSelectedSongId = songs[currentIndexFromService].id
            }
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            AudioTheme {
                val song = selectedSong

                if (isAudiusSearchOpen) {
                    AudiusSearchScreen(
                        onBack = { isAudiusSearchOpen = false },
                        onTrackSelected = { track -> handleAudiusTrackSelected(track) }
                    )
                } else if (song == null) {
                    AudioPlayerScreen(
                        songs = songs,
                        activeSongId = activeSongId,
                        isServicePlaying = isServicePlaying,
                        onPlayClick = { s ->
                            val sameSongPaused =
                                (activeSongId == s.id) && (!isServicePlaying) && (positionMs > 0)
                            if (sameSongPaused) resumeCurrent() else playSong(s)
                        },
                        onPauseClick = { pauseSong() },
                        onSongClick = { s -> selectedSong = s },
                        onAddClick = { isAudiusSearchOpen = true }
                    )
                } else {

                    // ✅ la chanson affichée dans Details est-elle la chanson active du service ?
                    val isThisSongActive = (activeSongId == song.id)

                    SongDetailsScreen(
                        song = song,

                        isPlaying = isServicePlaying && isThisSongActive,

                        positionMs = if (isThisSongActive) positionMs else 0,
                        durationMs = if (isThisSongActive) durationMs else 0,

                        onSeekTo = { newPosMs ->
                            if (isThisSongActive) seekTo(newPosMs)
                        },
                        onBack = { selectedSong = null },

                        onPlay = {
                            val sameSongPaused =
                                (activeSongId == song.id) && (!isServicePlaying) && (positionMs > 0)

                            if (sameSongPaused) resumeCurrent() else playSong(song)
                        },
                        onPause = {
                            if (isThisSongActive) pauseSong()
                        },

                        onNext = {
                            val i = songs.indexOfFirst { it.id == song.id }
                            val next = songs[(i + 1) % songs.size]
                            selectedSong = next
                            playSong(next)
                        },
                        onPrevious = {
                            val i = songs.indexOfFirst { it.id == song.id }
                            val prev = if (i - 1 < 0) songs.last() else songs[i - 1]
                            selectedSong = prev
                            playSong(prev)
                        }
                    )
                }
            }
        }
    }

    private fun handleAudiusTrackSelected(track: AudiusTrack) {
        lifecycleScope.launch {
            try {
                val fileName = "audius_${track.id}.mp3"
                val savedPath: String

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val tempFile = File(cacheDir, fileName)
                    AudiusApi.downloadTrackToFile(track.id, tempFile)

                    val values = ContentValues().apply {
                        put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                        put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/AudiusMusic")
                        put(MediaStore.Audio.Media.TITLE, track.title)
                        put(MediaStore.Audio.Media.ARTIST, track.artist)
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    }

                    val uri = contentResolver.insert(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values
                    ) ?: throw Exception("MediaStore insert failed")

                    contentResolver.openOutputStream(uri)?.use { output ->
                        tempFile.inputStream().use { input -> input.copyTo(output) }
                    }

                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)

                    savedPath = uri.toString()
                    tempFile.delete()
                } else {
                    // Android 9 and below : write directly to shared storage
                    @Suppress("DEPRECATION")
                    val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                    val audiusDir = File(musicDir, "AudiusMusic")
                    if (!audiusDir.exists()) audiusDir.mkdirs()

                    val file = File(audiusDir, fileName)
                    AudiusApi.downloadTrackToFile(track.id, file)
                    savedPath = file.absolutePath
                }

                val newId = (songs.maxOfOrNull { it.id } ?: 0) + 1
                val newSong = Song(
                    id = newId,
                    resourceId = null,
                    title = track.title,
                    artist = track.artist,
                    duration = "3:00",
                    filePath = savedPath
                )
                songs.add(newSong)
                playSong(newSong)
                isAudiusSearchOpen = false
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            registerReceiver(
                playerStateReceiver,
                IntentFilter(AudioPlayerService.ACTION_STATE_CHANGED),
                RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    override fun onStop() {
        super.onStop()
        if (receiverRegistered) {
            unregisterReceiver(playerStateReceiver)
            receiverRegistered = false
        }
    }

    private fun playSong(song: Song) {
        // reset UI pour éviter flash d'ancien temps
        positionMs = 0
        durationMs = 0

        val playlistIds = songs.joinToString(",") { (it.resourceId ?: -1).toString() }
        val playlistFilePaths = songs.joinToString("|") { it.filePath ?: "" }
        val playlistTitles = songs.joinToString("|") { it.title }
        val playlistArtists = songs.joinToString("|") { it.artist }
        val songIndex = songs.indexOfFirst { it.id == song.id }

        val intent = Intent(this, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PLAY
            putExtra(AudioPlayerService.EXTRA_SONG_RESOURCE_ID, song.resourceId)
            putExtra(AudioPlayerService.EXTRA_SONG_TITLE, song.title)
            putExtra(AudioPlayerService.EXTRA_SONG_ARTIST, song.artist)
            putExtra(AudioPlayerService.EXTRA_PLAYLIST_IDS, playlistIds)
            putExtra(AudioPlayerService.EXTRA_PLAYLIST_TITLES, playlistTitles)
            putExtra(AudioPlayerService.EXTRA_PLAYLIST_ARTISTS, playlistArtists)
            putExtra(AudioPlayerService.EXTRA_SONG_FILE_PATH, song.filePath)
            putExtra(AudioPlayerService.EXTRA_PLAYLIST_FILE_PATHS, playlistFilePaths)
            putExtra(AudioPlayerService.EXTRA_SONG_INDEX, songIndex)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)

        lastSelectedSongId = song.id
    }

    private fun resumeCurrent() {
        val intent = Intent(this, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PLAY
        }
        startService(intent)
    }

    private fun pauseSong() {
        val intent = Intent(this, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_PAUSE
        }
        startService(intent)
    }

    private fun seekTo(positionMs: Int) {
        val intent = Intent(this, AudioPlayerService::class.java).apply {
            action = AudioPlayerService.ACTION_SEEK
            putExtra(AudioPlayerService.EXTRA_POSITION_MS, positionMs)
        }
        startService(intent)
    }
}

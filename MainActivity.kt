package com.ramphal.uploadfiletestapp

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    private val videoUrls = listOf(
        "https://avtshare01.rz.tu-ilmenau.de/avt-vqdb-uhd-1/test_1/segments/bigbuck_bunny_8bit_15000kbps_1080p_60.0fps_h264.mp4",
        "https://avtshare01.rz.tu-ilmenau.de/avt-vqdb-uhd-1/test_1/segments/cutting_orange_tuil_15000kbps_1080p_59.94fps_h264.mp4",
        "https://avtshare01.rz.tu-ilmenau.de/avt-vqdb-uhd-1/test_1/segments/vegetables_tuil_15000kbps_1080p_59.94fps_h264.mp4"
    )

    lateinit var button: Button
    lateinit var linearProgressIndicator: LinearProgressIndicator
    lateinit var textView: TextView
    private lateinit var videoPlayerContainer: FrameLayout
    private lateinit var videoView: VideoView
    private lateinit var btnClosePlayer: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        button = findViewById(R.id.button)
        linearProgressIndicator = findViewById(R.id.linearProgressIndicator)
        textView = findViewById(R.id.textView)
        videoPlayerContainer = findViewById(R.id.videoPlayerContainer)
        videoView = findViewById(R.id.videoView)
        btnClosePlayer = findViewById(R.id.btnClosePlayer)

        checkAndPlayLatestVideo()

        button.setOnClickListener {
            val randomUrl = videoUrls.random()

            lifecycleScope.launch {
                downloadFileFlow(this@MainActivity, randomUrl, "SampleVideo")
                    .collect { state ->
                        when (state) {
                            is DownloadState.Idle -> { /* Initial state */ }

                            is DownloadState.Progress -> {
                                button.isEnabled = false
                                linearProgressIndicator.progress = state.percent
                                textView.text = "Downloading ${state.category}: ${state.percent}%"
                            }

                            is DownloadState.Finished -> {
                                val mediaId = ContentUris.parseId(state.uri)
                                val newEntry = DownloadedFile(
                                    mediaId = mediaId,
                                    fileName = state.fileName,
                                    uriString = state.uri.toString(),
                                    category = "Videos"
                                )

                                lifecycleScope.launch(Dispatchers.IO) {
                                    AppDatabase.getDatabase(this@MainActivity).downloadDao().insertFile(newEntry)
                                }
                                Toast.makeText(this@MainActivity, "File Saved!, media ID: $mediaId", Toast.LENGTH_SHORT).show()
                            }

                            is DownloadState.Error -> {
                                button.isEnabled = true
                                textView.text = "Error: ${state.message}"
                                Toast.makeText(this@MainActivity, state.message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
            }
        }
    }

    fun downloadFileFlow(
        context: Context,
        fileUrl: String,
        providedName: String
    ): Flow<DownloadState> = flow {

        val resolver = context.contentResolver
        val appName = context.getString(R.string.app_name)

        try {
            val url = URL(fileUrl)
            val connection = url.openConnection() as HttpURLConnection
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            connection.connect()

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                emit(DownloadState.Error("Server Error: ${connection.responseCode}"))
                return@flow
            }

            val fileLength = connection.contentLength
            val mimeType = connection.contentType ?: "application/octet-stream"
            val category = getCategoryFromMime(mimeType)
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "bin"
            val fullFileName = "${providedName}_${System.currentTimeMillis()}.$extension"
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$appName/$category"

            // Handle URI (Modern vs Legacy)
            var legacyFile: File? = null
            val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fullFileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } else {
                val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "$appName/$category")
                if (!folder.exists()) folder.mkdirs()
                legacyFile = File(folder, fullFileName)
                Uri.fromFile(legacyFile)
            }

            targetUri?.let { uri ->
                val outputStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.openOutputStream(uri)
                } else {
                    FileOutputStream(legacyFile!!)
                }

                connection.inputStream.use { input ->
                    outputStream?.use { output ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var totalDownloaded = 0L
                        var lastProgress = -1

                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            totalDownloaded += bytesRead

                            if (fileLength > 0) {
                                val progress = ((totalDownloaded * 100) / fileLength).toInt()
                                if (progress != lastProgress) {
                                    lastProgress = progress
                                    emit(DownloadState.Progress(progress, category))
                                }
                            }
                        }
                    }
                }

                // Finalize
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val finalValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    resolver.update(uri, finalValues, null, null)
                } else {
                    MediaScannerConnection.scanFile(context, arrayOf(legacyFile!!.absolutePath), null, null)
                }

                // EMIT THE URI BACK TO UI
                emit(DownloadState.Finished(fullFileName, uri))
            }
        } catch (e: Exception) {
            emit(DownloadState.Error(e.localizedMessage ?: "Unknown Error"))
        }
    }.flowOn(Dispatchers.IO) // Ensures the work happens on IO thread

    private fun getCategoryFromMime(mimeType: String): String {
        return when {
            mimeType.startsWith("image/") -> "Images"
            mimeType.startsWith("video/") -> "Videos"
            mimeType.startsWith("audio/") -> "Audio"
            mimeType == "application/pdf" -> "Documents"
            mimeType.contains("msword") || mimeType.contains("officedocument") -> "Documents"
            else -> "Others"
        }
    }

    sealed class DownloadState {
        object Idle : DownloadState()
        data class Progress(val percent: Int, val category: String) : DownloadState()
        data class Finished(val fileName: String, val uri: Uri) : DownloadState()
        data class Error(val message: String) : DownloadState()
    }

    private fun checkAndPlayLatestVideo() {
        lifecycleScope.launch(Dispatchers.IO) {
            val latestFile = AppDatabase.getDatabase(this@MainActivity).downloadDao().getLatestDownload()

            latestFile?.let { fileRecord ->
                // 1. Reconstruct Uri from the MediaStore ID
                val contentUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
                val videoUri = ContentUris.withAppendedId(contentUri, fileRecord.mediaId)

                Log.d("MainActivity", "Latest Video Uri: $videoUri")

                // 2. Industrial Verification: Does the file still exist?
                val exists = try {
                    contentResolver.openFileDescriptor(videoUri, "r")?.use { true } ?: false
                } catch (e: Exception) {
                    false
                }

                Log.d("MainActivity", "File Exists: $exists")

                // 3. Update UI on Main Thread
                withContext(Dispatchers.Main) {
                    if (exists) {
                        playDownloadedVideo(videoUri)
                        Toast.makeText(this@MainActivity, "Resuming: ${fileRecord.fileName}", Toast.LENGTH_SHORT).show()
                    } else {
                        // Cleanup: If the file is gone, delete the dead record from our DB
                        lifecycleScope.launch(Dispatchers.IO) {
                            AppDatabase.getDatabase(this@MainActivity).downloadDao().deleteFile(fileRecord)
                        }
                    }
                }
            }
        }
    }

    private fun playDownloadedVideo(uri: Uri) {
        videoPlayerContainer.visibility = android.view.View.VISIBLE

        val mediaController = android.widget.MediaController(this)
        mediaController.setAnchorView(videoView)

        videoView.setMediaController(mediaController)
        videoView.setVideoURI(uri)

        videoView.setOnPreparedListener { mp ->
            mp.isLooping = true
            videoView.start()
        }

        videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Error playing video", Toast.LENGTH_SHORT).show()
            false
        }
    }
}
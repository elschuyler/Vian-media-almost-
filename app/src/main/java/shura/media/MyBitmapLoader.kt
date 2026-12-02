package shura.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import coil.imageLoader
import coil.request.ImageRequest
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MyBitmapLoader(val context: Context) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = true

    private val loaderScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val videoRetrieverMutex = Mutex()

    private fun decodeDownsampledBitmap(data: ByteArray, maxDim: Int = 256): Bitmap? {
        val options = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, options)
        var sampleSize = 1
        val maxSide = maxOf(options.outWidth, options.outHeight)
        while (maxSide / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }
        val decodeOptions = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, decodeOptions)
    }

    private fun ensureSoftwareNotificationBitmap(
        source: Bitmap?,
        maxDim: Int = 256,
        recycleSourceIfCopied: Boolean = false
    ): Bitmap? {
        if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) {
            return null
        }
        var current: Bitmap = source
        var ownsCurrent = recycleSourceIfCopied

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && current.config == Bitmap.Config.HARDWARE) {
            val softCopy = try {
                current.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) {
                null
            }
            if (ownsCurrent) {
                try { current.recycle() } catch (_: Exception) {}
            }
            if (softCopy == null || softCopy.isRecycled) {
                return null
            }
            current = softCopy
            ownsCurrent = true
        }

        val maxSide = maxOf(current.width, current.height)
        if (maxSide > maxDim) {
            val scale = maxDim.toFloat() / maxSide.toFloat()
            val targetW = (current.width * scale).toInt().coerceAtLeast(1)
            val targetH = (current.height * scale).toInt().coerceAtLeast(1)
            val scaled = try {
                Bitmap.createScaledBitmap(current, targetW, targetH, true)
            } catch (_: Throwable) {
                null
            }
            if (scaled != null && scaled !== current) {
                if (ownsCurrent) {
                    try { current.recycle() } catch (_: Exception) {}
                }
                current = scaled
            }
        }

        return current
    }

    private fun isStaticImageHint(uri: Uri): Boolean {
        val mime = try { context.contentResolver.getType(uri)?.lowercase() } catch (_: Exception) { null }
        if (mime != null && mime.startsWith("image/") && mime != "image/gif" && mime != "image/webp") {
            return true
        }
        val ext = uri.toString().substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
        return ext.isNotEmpty() && ext in shura.media.data.COMMON_IMAGE_EXTENSIONS && ext != "gif" && ext != "webp"
    }

    private fun setRetrieverDataSource(retriever: MediaMetadataRetriever, uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == null && !uri.path.isNullOrBlank()) {
            retriever.setDataSource(uri.path)
        } else {
            retriever.setDataSource(context, uri)
        }
    }

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        val bmp = decodeDownsampledBitmap(data, 256)
            ?: android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
        val safeBmp = ensureSoftwareNotificationBitmap(bmp, 256, recycleSourceIfCopied = true)
        if (safeBmp != null) {
            future.set(safeBmp)
        } else {
            future.setException(Exception("Failed to decode bitmap"))
        }
        return future
    }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        loaderScope.launch {
            var lastStage = "init"
            var lastErrorClass = "none"
            try {
                // 1. Check Coil ImageLoader with hardware bitmaps disabled (reuses Library VideoThumbnailFetcher)
                try {
                    val req = ImageRequest.Builder(context)
                        .data(uri)
                        .size(256)
                        .allowHardware(false)
                        .bitmapConfig(Bitmap.Config.ARGB_8888)
                        .build()
                    val result = context.imageLoader.execute(req)
                    val dr = result.drawable
                    if (dr is android.graphics.drawable.BitmapDrawable && dr.bitmap != null) {
                        val safeBmp = ensureSoftwareNotificationBitmap(
                            dr.bitmap,
                            256,
                            recycleSourceIfCopied = false
                        )
                        if (safeBmp != null) {
                            future.set(safeBmp)
                            return@launch
                        }
                    }
                    lastStage = "coil_empty"
                } catch (e: Exception) {
                    lastStage = "coil"
                    lastErrorClass = e::class.java.simpleName
                }

                val scheme = uri.scheme?.lowercase()
                val isLocalUri = scheme == null || scheme == "content" || scheme == "file"

                // 2. Try ContentResolver loadThumbnail on Android 10+ (OS media thumbnail store, software-converted)
                if (isLocalUri && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        val thumb = context.contentResolver.loadThumbnail(uri, android.util.Size(256, 256), null)
                        val safeBmp = ensureSoftwareNotificationBitmap(
                            thumb,
                            256,
                            recycleSourceIfCopied = true
                        )
                        if (safeBmp != null) {
                            future.set(safeBmp)
                            return@launch
                        }
                        lastStage = "loadThumbnail_null"
                    } catch (e: Exception) {
                        lastStage = "loadThumbnail"
                        lastErrorClass = e::class.java.simpleName
                    }
                }

                // 3. Try MediaMetadataRetriever strictly for local/content audio embedded album art
                if (isLocalUri && shura.media.service.PlayerManager.isAudioOnlyHint(context, uri)) {
                    val retriever = MediaMetadataRetriever()
                    try {
                        setRetrieverDataSource(retriever, uri)
                        val pic = retriever.embeddedPicture
                        if (pic != null) {
                            val bmp = decodeDownsampledBitmap(pic, 256)
                            val safeBmp = ensureSoftwareNotificationBitmap(
                                bmp,
                                256,
                                recycleSourceIfCopied = true
                            )
                            if (safeBmp != null) {
                                future.set(safeBmp)
                                return@launch
                            }
                        }
                        lastStage = "audio_mmr_empty"
                    } catch (e: Exception) {
                        lastStage = "audio_mmr"
                        lastErrorClass = e::class.java.simpleName
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                    }
                } else if (isLocalUri && !isStaticImageHint(uri)) {
                    // 4. Last-resort fallback for file://, SAF documents, and unindexed local videos:
                    // wait briefly for ExoPlayer to finish initial codec setup to avoid HW decoder contention
                    var waitedMs = 0L
                    while (waitedMs < 800L) {
                        val snap = shura.media.service.PlayerManager.playbackState.value
                        val activeUri = snap.currentMediaUri
                        val matchesActive = activeUri == null || activeUri == uri
                        val stillInitializing = matchesActive &&
                            snap.mediaItem != null &&
                            (snap.playbackState == Player.STATE_BUFFERING || snap.playbackState == Player.STATE_IDLE)
                        if (!stillInitializing) break
                        delay(80L)
                        waitedMs += 80L
                    }

                    val frameBmp = videoRetrieverMutex.withLock {
                        val retriever = MediaMetadataRetriever()
                        try {
                            setRetrieverDataSource(retriever, uri)
                            val pic = retriever.embeddedPicture
                            if (pic != null) {
                                decodeDownsampledBitmap(pic, 256)
                            } else {
                                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                                if (hasVideo == null || hasVideo.equals("yes", ignoreCase = true)) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                        retriever.getScaledFrameAtTime(
                                            0L,
                                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                            256,
                                            256
                                        ) ?: retriever.frameAtTime
                                    } else {
                                        retriever.frameAtTime
                                    }
                                } else {
                                    null
                                }
                            }
                        } catch (e: Exception) {
                            lastStage = "video_mmr"
                            lastErrorClass = e::class.java.simpleName
                            null
                        } finally {
                            try { retriever.release() } catch (_: Exception) {}
                        }
                    }

                    val safeFrame = ensureSoftwareNotificationBitmap(
                        frameBmp,
                        256,
                        recycleSourceIfCopied = true
                    )
                    if (safeFrame != null) {
                        future.set(safeFrame)
                        return@launch
                    }
                    if (lastStage != "video_mmr") {
                        lastStage = "video_mmr_empty"
                    }
                }

                LogKeeper.logWarn(
                    "MyBitmapLoader",
                    "No notification bitmap (scheme=${scheme ?: "none"}, stage=$lastStage, err=$lastErrorClass)"
                )
                future.setException(Exception("No bitmap available"))
            } catch (e: Exception) {
                LogKeeper.logWarn(
                    "MyBitmapLoader",
                    "Bitmap load failed (stage=$lastStage, err=${e::class.java.simpleName})"
                )
                future.setException(e)
            }
        }
        return future
    }
}

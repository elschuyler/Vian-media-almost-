package shura.media

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import android.graphics.drawable.BitmapDrawable

class VideoThumbnailFetcher(
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val context = options.context
        val bitmap = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val size = 256
                kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                    val signal = android.os.CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    try {
                        val bmp = context.contentResolver.loadThumbnail(uri, Size(size, size), signal)
                        cont.resume(bmp) { }
                    } catch (e: Exception) {
                        if (e !is android.os.OperationCanceledException) {
                            cont.resume(null) { }
                        } else {
                            cont.cancel(e)
                        }
                    }
                }
            } else {
                val idStr = uri.lastPathSegment
                val id = idStr?.toLongOrNull()
                if (id != null) {
                    @Suppress("DEPRECATION")
                    MediaStore.Video.Thumbnails.getThumbnail(
                        context.contentResolver,
                        id,
                        MediaStore.Video.Thumbnails.MINI_KIND,
                        null
                    )
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }

        val safeBitmap = if (bitmap != null &&
            options.config == Bitmap.Config.ARGB_8888 &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            val copy = try {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) {
                null
            }
            if (copy != null) {
                try { bitmap.recycle() } catch (_: Exception) {}
                copy
            } else {
                bitmap
            }
        } else {
            bitmap
        }

        if (safeBitmap != null) {
            DrawableResult(
                drawable = BitmapDrawable(context.resources, safeBitmap),
                isSampled = true,
                dataSource = DataSource.DISK
            )
        } else {
            null
        }
    }

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != "content") return null
            val authority = data.authority?.lowercase() ?: ""
            val pathLower = data.path?.lowercase() ?: ""
            val ext = (data.lastPathSegment ?: "").substringAfterLast('.', "").lowercase()
            if (ext in shura.media.data.COMMON_IMAGE_EXTENSIONS || ext in shura.media.data.COMMON_AUDIO_EXTENSIONS) {
                return null
            }
            val isMediaStoreAuthority = authority == MediaStore.AUTHORITY || authority == "media"
            if (isMediaStoreAuthority && (pathLower.contains("/audio/") || pathLower.contains("/images/"))) {
                return null
            }
            val isMediaStoreVideo = isMediaStoreAuthority && pathLower.contains("/video/")
            val hasVideoMime = if (isMediaStoreVideo) {
                false
            } else {
                try {
                    options.context.contentResolver.getType(data)?.startsWith("video/") == true
                } catch (_: Exception) {
                    false
                }
            }
            val isVideoUri = isMediaStoreVideo ||
                ext in shura.media.data.COMMON_VIDEO_EXTENSIONS ||
                hasVideoMime
            return if (isVideoUri) {
                VideoThumbnailFetcher(data, options)
            } else {
                null
            }
        }
    }
}

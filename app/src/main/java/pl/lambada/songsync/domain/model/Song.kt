package pl.lambada.songsync.domain.model

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * Data class for representing a song.
 * @param title The title of the song.
 * @param artist The artist of the song.
 * @param imgUri The URI of the image.
 * @param filePath The file path of the song.
 * @param durationMs The song duration in milliseconds, when known.
 * @param albumId MediaStore album id, used for grouping and cover art.
 * @param albumName Album display name from the media tags.
 */
@Parcelize
data class Song(
    val title: String?,
    val artist: String?,
    val imgUri: Uri?,
    val filePath: String?,
    val durationMs: Long? = null,
    val albumId: Long? = null,
    val albumName: String? = null,
) : Parcelable
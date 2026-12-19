package lk.vidsaver.app

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

object Formats {
    private const val SOUND = "ba[acodec^=mp4a]"
    private const val H264 = "bv[vcodec^=avc]"

    // Facebook's ready-made files: H.264 with sound already inside
    private const val HD = "b[format_id^=hd]"
    private const val SD = "b[format_id^=sd]"

    /** What to ask yt-dlp for, safest first. The next one is used only if the result does not play. */
    fun choices(q: Quality): List<String> = when (q) {
        Quality.AUDIO -> listOf("ba/b")
        Quality.P360 -> listOf("$H264+$SOUND/$SD/$HD/b/bv*+ba", "$SD/$HD/b", "bv*+ba/b")
        else -> listOf(
            "$H264[width>=700][height>=700]+$SOUND/$HD/$H264+$SOUND/$SD/b/bv*+ba", "$HD/$SD/b", "bv*+ba/b"
        )
    }

    /** True when this phone can really show a picture from the file. */
    fun plays(file: File): Boolean {
        if (file.extension == "mp3" || file.extension == "m4a") return true
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath)
            r.getFrameAtTime(0) != null
        } catch (e: Exception) {
            false
        } finally {
            r.release()
        }
    }

    /** The codecs inside, for the error details. */
    fun describe(file: File): String {
        val x = MediaExtractor()
        return try {
            x.setDataSource(file.absolutePath)
            (0 until x.trackCount).joinToString {
                val f = x.getTrackFormat(it)
                val size = if (f.containsKey(MediaFormat.KEY_WIDTH))
                    " ${f.getInteger(MediaFormat.KEY_WIDTH)}x${f.getInteger(MediaFormat.KEY_HEIGHT)}" else ""
                f.getString(MediaFormat.KEY_MIME) + size
            }.ifEmpty { "no tracks" }
        } catch (e: Exception) {
            "cannot read ${file.name}: ${e.message}"
        } finally {
            x.release()
        }
    }
}

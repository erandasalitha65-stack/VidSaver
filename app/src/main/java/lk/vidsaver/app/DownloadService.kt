package lk.vidsaver.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Downloads one video after another; keeps going when the app is closed. */
class DownloadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTE, note(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val job = Jobs.find(intent?.getStringExtra("id"))
        worker.execute {
            if (job != null && job.state == State.WAITING) run(job)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun run(job: Job) {
        val dir = File(cacheDir, "dl/${job.id}")
        try {
            set(job, State.PREPARING)
            YoutubeDL.getInstance().init(applicationContext)
            FFmpeg.getInstance().init(applicationContext)
            if (updateDue()) update()

            val url = Links.resolve(job.url)
            // Facebook also offers AV1 and VP9 video, which many phones cannot play.
            // Ask for H.264 first, then check that this phone really can show the result.
            var files = emptyList<File>()
            var bad = ""
            for (formats in Formats.choices(job.quality)) {
                download(job, url, dir, formats)
                if (job.state == State.CANCELLED) return
                files = mediaIn(dir)
                if (files.isEmpty()) throw IllegalStateException("No video found in this link")
                bad = files.firstOrNull { !Formats.plays(it) }?.let { Formats.describe(it) }.orEmpty()
                if (bad.isEmpty()) break
            }

            set(job, State.SAVING)
            files.forEach { save(it, titleFor(it, job.clip)) }
            if (bad.isNotEmpty()) throw IllegalStateException("unplayable: $bad")
            set(job, State.DONE)
        } catch (e: Exception) {
            if (job.state != State.CANCELLED) {
                job.error = e.message.orEmpty()
                set(job, State.FAILED)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun mediaIn(dir: File) = dir.listFiles().orEmpty()
        .filter { it.extension in setOf("mp4", "mkv", "webm", "mov", "mp3", "m4a") }

    private fun download(job: Job, url: String, dir: File, formats: String) {
        var problem = attempt(job, url, dir, formats, false) ?: return
        // Facebook and YouTube change often: if there is a newer engine, get it and try again
        if (update()) problem = attempt(job, url, dir, formats, false) ?: return
        // The Facebook login is used only when the video cannot be had without it
        if (Links.isFacebook(url) && needsLogin(problem.message) && Login.active()) {
            problem = attempt(job, url, dir, formats, true) ?: return
        }
        throw problem
    }

    /** Returns null when it worked, otherwise what went wrong. */
    private fun attempt(job: Job, url: String, dir: File, formats: String, login: Boolean): Exception? = try {
        fetch(job, url, dir, formats, login)
        null
    } catch (e: YoutubeDL.CanceledException) {
        throw e
    } catch (e: Exception) {
        if (job.state == State.CANCELLED) throw e
        e
    }

    private fun fetch(job: Job, url: String, dir: File, formats: String, login: Boolean) {
        if (job.state == State.CANCELLED) return
        dir.deleteRecursively()
        dir.mkdirs()
        val r = YoutubeDLRequest(url)
        r.addOption("--no-playlist")
        // A YouTube link to a whole playlist: take only its first video
        if (Links.isYouTube(url)) r.addOption("--playlist-items", "1")
        r.addOption("--no-mtime")
        r.addOption("--write-info-json")
        r.addOption("--retries", "10")
        r.addOption("--socket-timeout", "30")
        r.addOption("-o", "${dir.absolutePath}/%(id)s.%(ext)s")
        if (login) {
            val file = File(dir, "login.txt")
            Login.write(file)
            r.addOption("--cookies", file.absolutePath)
        }
        r.addOption("-f", formats)
        job.clip?.let {
            // Only this part is fetched, not the whole video
            r.addOption("--download-sections", it.section)
            if (job.quality != Quality.AUDIO) {
                // Re-encode so the cut is exact, not at the nearest key picture
                r.addOption("--force-keyframes-at-cuts")
                r.addOption("--downloader-args", "ffmpeg_o:-preset veryfast -crf 20 -pix_fmt yuv420p")
            }
        }
        if (job.quality == Quality.AUDIO) {
            r.addOption("-x")
            r.addOption("--audio-format", "mp3")
        } else {
            // "res" looks at the smaller side, so upright reels are measured correctly too
            val res = if (job.quality == Quality.BEST) "res" else "res:${job.quality.key}"
            r.addOption("-S", "$res,vcodec:h264,acodec:aac")
            r.addOption("--merge-output-format", "mp4")
        }
        set(job, State.DOWNLOADING)
        var shown = -1
        YoutubeDL.getInstance().execute(r, job.id, false) { p, _, _ ->
            val now = p.toInt().coerceIn(0, 100)
            if (now != shown) {
                shown = now
                job.percent = now
                publish(job)
            }
        }
    }

    private fun titleFor(file: File, clip: Clip?): String {
        val raw = try {
            JSONObject(File(file.parentFile, file.nameWithoutExtension + ".info.json").readText())
                .optString("title")
        } catch (e: Exception) {
            ""
        }
        // Facebook titles look like "12K views · 300 reactions | Real title"
        val clean = raw.replace(Regex("""^[^|]*\b(views|reactions)\b[^|]*\|\s*"""), "")
            .replace(Regex("""[\\/:*?"<>|\x00-\x1F]"""), " ")
            .replace(Regex("""\s+"""), " ").trim().trimStart('.')
        var name = ""
        var i = 0
        while (i < clean.length) { // Never cut a letter or emoji in half
            val n = Character.charCount(clean.codePointAt(i))
            val next = name + clean.substring(i, i + n)
            if (next.toByteArray().size > 150) break
            name = next
            i += n
        }
        return name.ifBlank { "video" } + (clip?.let { " (${it.fileLabel})" } ?: "") + " [${file.nameWithoutExtension.take(40)}]"
    }

    private fun save(file: File, title: String) {
        val audio = file.extension == "mp3" || file.extension == "m4a"
        val mime = when (file.extension) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            else -> "video/mp4"
        }
        val table = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val root = if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$title.${file.extension}")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$root/VidSaver")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(table, v) ?: throw IllegalStateException("Cannot save file")
        try {
            contentResolver.openOutputStream(uri)!!.use { out ->
                file.inputStream().use { it.copyTo(out, 1 shl 18) }
            }
            v.clear()
            v.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, v, null, null)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    private fun updateDue() =
        System.currentTimeMillis() - L.prefs(this).getLong("updated", 0) > 7 * 86_400_000L

    /** Gets the newest yt-dlp. True only when a newer one was installed. */
    private fun update(): Boolean = try {
        val r = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel._STABLE)
        L.prefs(this).edit().putLong("updated", System.currentTimeMillis()).apply()
        r == YoutubeDL.UpdateStatus.DONE
    } catch (e: Exception) {
        false
    }

    private fun set(job: Job, state: State) {
        if (job.state == State.CANCELLED) return
        job.state = state
        publish(job)
    }

    private fun publish(job: Job) {
        Jobs.changed()
        getSystemService(NotificationManager::class.java).notify(NOTE, note(job))
    }

    private fun note(job: Job?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(L.t("වීඩියෝව බානවා", "Downloading video"))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (job?.state == State.DOWNLOADING && job.clip == null) {
            b.setContentText("${job.percent}%").setProgress(100, job.percent, false)
        } else {
            b.setProgress(0, 0, true)
        }
        return b.build()
    }

    companion object {
        private const val NOTE = 1

        fun add(c: Context, url: String, quality: Quality, clip: Clip?) {
            val job = Job(UUID.randomUUID().toString(), url, quality, clip)
            Jobs.list.add(0, job)
            Jobs.changed()
            c.startForegroundService(
                Intent(c, DownloadService::class.java).putExtra("id", job.id)
            )
        }

        fun cancel(job: Job) {
            job.state = State.CANCELLED
            Jobs.changed()
            Thread { YoutubeDL.getInstance().destroyProcessById(job.id) }.start()
        }

        fun needsLogin(message: String?): Boolean {
            val m = message.orEmpty().lowercase()
            return listOf("log in", "login", "registered users", "cookies", "private", "authentication").any { it in m }
        }
    }
}

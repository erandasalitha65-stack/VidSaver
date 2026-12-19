package lk.vidsaver.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private class Saved(val uri: Uri, val name: String, val mime: String, val size: Long, val added: Long)

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var input: EditText
    private lateinit var jobsBox: LinearLayout
    private lateinit var savedBox: LinearLayout
    private var quality = Quality.BEST
    private var doneSeen = 0
    private var clipOn = false
    private var from = ""
    private var to = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quality = Quality.entries.firstOrNull { it.key == L.prefs(this).getString("q", "") } ?: Quality.BEST
        build("")
        if (savedInstanceState == null) takeShared(intent)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    override fun onStart() {
        super.onStart()
        Jobs.onChange = { showJobs() }
        refresh()
    }

    override fun onStop() {
        Jobs.onChange = null
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun takeShared(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val link = Links.find(i.getStringExtra(Intent.EXTRA_TEXT))
        if (link == null) toast(L.t("මේකේ link එකක් නෑ", "No link in what was shared"))
        else input.setText(link)
    }

    // ---------- screen ----------

    private fun build(link: String) {
        val page = column().apply { setPadding(dp(20), dp(16), dp(20), dp(32)) }

        val top = row()
        top.addView(text("VidSaver", 26f, INK, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(button(if (L.si) "English" else "සිංහල", false) {
            L.toggle(this)
            refresh()
        })
        page.addView(top)

        input = EditText(this).apply {
            hint = L.t("Facebook / YouTube link එක", "Facebook or YouTube link")
            setText(link)
            textSize = 16f
            setTextColor(INK)
            setHintTextColor(SOFT)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            background = box(Color.WHITE, LINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val line = row()
        line.addView(input, LinearLayout.LayoutParams(0, dp(52), 1f))
        line.addView(button(L.t("Paste", "Paste"), false) { paste() }, lp(WRAP_CONTENT, 52, left = 8))
        page.addView(line, lp(MATCH_PARENT, top = 20))

        val chips = row()
        Quality.entries.forEachIndexed { n, q ->
            val label = when (q) {
                Quality.BEST -> L.t("හොඳම", "Best")
                Quality.P720 -> "720p"
                Quality.P360 -> "360p"
                Quality.AUDIO -> "MP3"
            }
            val on = q == quality
            val chip = text(label, 15f, if (on) Color.WHITE else INK, on).apply {
                gravity = Gravity.CENTER
                background = ripple(if (on) box(INK, INK) else box(Color.WHITE, LINE))
                isSelected = on
                setOnClickListener {
                    quality = q
                    L.prefs(this@MainActivity).edit().putString("q", q.key).apply()
                    refresh()
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (n > 0) leftMargin = dp(8) })
        }
        page.addView(chips, lp(MATCH_PARENT, top = 12))

        val times = row()
        times.addView(time(L.t("පටන් ගන්න තැන", "Start"), from) { from = it }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        times.addView(time(L.t("ඉවර වෙන තැන", "End"), to) { to = it },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        times.visibility = if (clipOn) View.VISIBLE else View.GONE
        page.addView(CheckBox(this).apply {
            text = L.t("කොටසක් විතරක් බාන්න", "Only a part of the video")
            textSize = 15f
            setTextColor(INK)
            minHeight = dp(48)
            isChecked = clipOn
            setOnCheckedChangeListener { _, on ->
                clipOn = on
                times.visibility = if (on) View.VISIBLE else View.GONE
            }
        }, lp(MATCH_PARENT, top = 4))
        page.addView(times, lp(MATCH_PARENT))

        page.addView(button(L.t("වීඩියෝව බාන්න", "Download"), true) { start() }, lp(MATCH_PARENT, 56, top = 12))

        page.addView(text(L.t(
            "ලේසිම විදිහ: Facebook හෝ YouTube එකේ වීඩියෝවේ Share ඔබලා VidSaver තෝරන්න. Public වීඩියෝ විතරයි බාන්න පුළුවන්.",
            "Easiest way: tap Share on the Facebook or YouTube video and pick VidSaver. Only public videos can be downloaded."
        ), 14f, SOFT), lp(MATCH_PARENT, top = 12))

        page.addView(link(
            if (Login.active()) L.t("Facebook logout වෙන්න", "Log out of Facebook")
            else L.t("Facebook login (18+ වීඩියෝ වලට විතරයි)", "Facebook login (only for 18+ videos)")
        ) { if (Login.active()) askLogout() else askLogin() }.apply {
            setPadding(0, 0, dp(12), 0)
        }, lp(WRAP_CONTENT))

        jobsBox = column()
        page.addView(jobsBox, lp(MATCH_PARENT, top = 8))

        page.addView(text(L.t("බාපු ඒවා", "Saved"), 18f, INK, true), lp(MATCH_PARENT, top = 24))
        savedBox = column()
        page.addView(savedBox, lp(MATCH_PARENT, top = 4))

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            isFillViewport = true
            addView(page)
        })
    }

    private fun time(label: String, value: String, changed: (String) -> Unit): View {
        val cell = column()
        cell.addView(text(label, 13f, SOFT))
        val edit = EditText(this).apply {
            hint = "0:00"
            setText(value)
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(INK)
            setHintTextColor(SOFT)
            isSingleLine = true
            // Number keyboards have no ":", so the app adds it while typing
            keyListener = DigitsKeyListener.getInstance("0123456789:")
            setRawInputType(InputType.TYPE_CLASS_NUMBER)
            contentDescription = label
            background = box(Color.WHITE, LINE)
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                val good = Clip.format(s.toString())
                if (good != s.toString()) {
                    edit.setText(good)
                    edit.setSelection(edit.text.length)
                } else changed(good)
            }
        })
        cell.addView(edit, lp(MATCH_PARENT, 52, top = 4))
        return cell
    }

    private fun askLogin() {
        AlertDialog.Builder(this)
            .setMessage(L.t(
                "Facebook එකේම login page එක ඇරෙනවා. Password එක VidSaver එකට පේන්නේ නෑ, login එක මේ phone එකේ විතරයි තියෙන්නේ. Login එක පාවිච්චි කරන්නේ එහෙම නැතුව බාන්න බැරි වීඩියෝ වලට විතරයි.\n\nගොඩක් වීඩියෝ බෑවොත් Facebook එක account එක ටික කාලෙකට block කරන්න පුළුවන්.",
                "Facebook's own login page opens. VidSaver doesn't see your password, and the login stays on this phone. It's used only for videos that can't be downloaded without it.\n\nFacebook may temporarily block an account that downloads a lot."
            ))
            .setPositiveButton(L.t("Login වෙන්න", "Log in")) { _, _ -> launch(Intent(this, LoginActivity::class.java)) }
            .setNegativeButton(L.t("එපා", "Cancel"), null).show()
    }

    private fun askLogout() {
        AlertDialog.Builder(this)
            .setMessage(L.t("VidSaver එකෙන් Facebook logout වෙන්නද?", "Log out of Facebook in VidSaver?"))
            .setPositiveButton(L.t("Logout", "Log out")) { _, _ -> Login.logout { refresh() } }
            .setNegativeButton(L.t("එපා", "Cancel"), null).show()
    }

    private fun refresh() {
        if (isDestroyed) return
        build(input.text.toString())
        showJobs()
        loadSaved()
    }

    private fun paste() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val link = Links.find(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString())
        if (link == null) toast(L.t("Copy කරපු link එකක් නෑ", "No copied link found")) else input.setText(link)
    }

    private fun start() {
        val link = Links.find(input.text.toString())
        if (link == null) {
            toast(L.t("මුලින් වීඩියෝ link එක දාන්න", "Add a video link first"))
            return
        }
        var clip: Clip? = null
        if (clipOn) {
            val start = Clip.seconds(from) ?: 0
            val end = Clip.seconds(to)
            if (start == 0 && end == null) {
                toast(L.t("ඕන කොටසේ වෙලාව දාන්න", "Enter the times you want"))
                return
            }
            if (end != null && end <= start) {
                toast(L.t("ඉවර වෙන තැන, පටන් ගන්න තැනට පස්සේ වෙන්න ඕන", "End must be after start"))
                return
            }
            clip = Clip(start, end)
        }
        if (Jobs.list.any { it.active && it.url == link && it.quality == quality && it.clip == clip }) {
            toast(L.t("ඒක දැනටමත් බානවා", "Already downloading"))
            return
        }
        DownloadService.add(this, link, quality, clip)
        input.setText("")
        clipOn = false
        from = ""
        to = ""
        refresh()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun showJobs() {
        val done = Jobs.list.count { it.state == State.DONE }
        if (done != doneSeen) {
            doneSeen = done
            loadSaved()
        }
        jobsBox.removeAllViews()
        Jobs.list.filter { it.active || it.state == State.FAILED }.forEach { job ->
            val card = column().apply {
                background = box(Color.WHITE, if (job.state == State.FAILED) BAD else LINE)
                setPadding(dp(16), dp(12), dp(8), dp(12))
            }
            val head = row()
            val words = when (job.state) {
                State.WAITING -> L.t("පෝලිමේ ඉන්නවා", "Waiting")
                State.PREPARING -> L.t("සූදානම් වෙනවා…", "Getting ready…")
                State.DOWNLOADING -> job.clip?.let { L.t("කොටස බානවා: ${it.label}", "Getting part: ${it.label}") }
                    ?: L.t("බානවා ${job.percent}%", "Downloading ${job.percent}%")
                State.SAVING -> L.t("Save කරනවා…", "Saving…")
                else -> reason(job)
            }
            head.addView(
                text(words, 15f, if (job.state == State.FAILED) BAD else INK, job.active),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            )
            if (job.active) {
                head.addView(link(L.t("නවත්තන්න", "Cancel")) { DownloadService.cancel(job) })
            } else {
                head.addView(link(L.t("ආයෙ", "Retry")) {
                    Jobs.list.remove(job)
                    DownloadService.add(this, job.url, job.quality, job.clip)
                })
                head.addView(link(L.t("අයින්", "Clear")) {
                    Jobs.list.remove(job)
                    Jobs.changed()
                })
            }
            card.addView(head)
            if (job.active) {
                val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    isIndeterminate = job.state != State.DOWNLOADING || job.clip != null
                    progress = job.percent
                }
                card.addView(bar, lp(MATCH_PARENT, top = 4))
            } else if (job.error.isNotBlank()) {
                card.setOnClickListener {
                    AlertDialog.Builder(this).setMessage(job.error.takeLast(1500))
                        .setPositiveButton("OK", null).show()
                }
            }
            jobsBox.addView(card, lp(MATCH_PARENT, top = 8))
        }
    }

    private fun reason(job: Job): String {
        val e = job.error.lowercase()
        val facebook = Links.isFacebook(job.url)
        return when {
            "resolve host" in e || "no address" in e || "name resolution" in e || "timed out" in e ||
                "network is unreachable" in e ->
                L.t("Internet එක බලලා ආයෙ උත්සාහ කරන්න.", "Check your internet, then retry.")
            "no space" in e || "enospc" in e ->
                L.t("Phone එකේ ඉඩ මදි. ටිකක් ඉඩ හදලා ආයෙ උත්සාහ කරන්න.", "Phone storage is full. Free some space, then retry.")
            e.startsWith("unplayable") -> L.t(
                "Save වුණා, ඒත් මේ phone එකේ player එකට අරින්න බෑ. VLC app එකෙන් බලන්න.",
                "Saved, but this phone's player can't open it. Try the VLC app."
            )
            "age-restricted" in e && facebook && !Login.active() -> L.t(
                "මේක 18+ වීඩියෝවක්. උඩින් Facebook login වෙලා \"ආයෙ\" ඔබන්න.",
                "This is an 18+ video. Log in to Facebook above, then tap Retry."
            )
            "not a bot" in e -> L.t(
                "YouTube එක දැනට block කරලා. ටික වෙලාවකින්, නැත්නම් WiFi / data මාරු කරලා ආයෙ උත්සාහ කරන්න.",
                "YouTube is blocking this for now. Retry later, or switch between WiFi and data."
            )
            "confirm your age" in e -> L.t(
                "මේක YouTube එකේ 18+ වීඩියෝවක්, ඒවා බාන්න බෑ.",
                "This is an 18+ YouTube video, which can't be downloaded."
            )
            "private video" in e || "members-only" in e || "join this channel" in e -> L.t(
                "මේක private / members වීඩියෝවක්, ඒ නිසා බාන්න බෑ.",
                "This video is private or members-only, so it can't be downloaded."
            )
            "registered users" in e && facebook && !Login.active() -> L.t(
                "Facebook එක login ඉල්ලනවා. උඩින් login වෙලා \"ආයෙ\" ඔබන්න.",
                "Facebook asks for a login. Log in above, then tap Retry."
            )
            else -> L.t(
                "බාන්න බැරි වුණා. විස්තර බලන්න මෙතන ඔබන්න.",
                "Couldn't download this. Tap for details."
            )
        }
    }

    // ---------- saved files ----------

    private fun loadSaved() {
        if (io.isShutdown) return
        io.execute {
            val all = (query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI) +
                query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI))
                .sortedByDescending { it.added }.take(50)
            val rows = all.map { f ->
                f to try {
                    if (f.mime.startsWith("video")) contentResolver.loadThumbnail(f.uri, Size(dp(72), dp(72)), null)
                    else null
                } catch (e: Exception) {
                    null
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                savedBox.removeAllViews()
                if (rows.isEmpty()) {
                    savedBox.addView(text(L.t(
                        "තාම මුකුත් නෑ. බාන වීඩියෝ මෙතනත් Gallery එකෙත් පේනවා.",
                        "Nothing yet. Downloads show up here and in your Gallery."
                    ), 14f, SOFT), lp(MATCH_PARENT, top = 4))
                }
                rows.forEach { (f, pic) ->
                    val r = row().apply {
                        background = ripple(box(Color.WHITE, LINE))
                        setPadding(dp(8), dp(8), dp(4), dp(8))
                        setOnClickListener { open(f) }
                    }
                    val image = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = box(LINE, LINE)
                        clipToOutline = true
                        if (pic != null) setImageBitmap(pic)
                    }
                    r.addView(image, LinearLayout.LayoutParams(dp(56), dp(56)))
                    val words = column()
                    words.addView(text(f.name.substringBeforeLast(" ["), 15f, INK).apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    words.addView(text("%.1f MB".format(f.size / 1048576.0), 13f, SOFT))
                    r.addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
                    r.addView(link(L.t("යවන්න", "Share")) { share(f) })
                    savedBox.addView(r, lp(MATCH_PARENT, top = 8))
                }
            }
        }
    }

    private fun query(table: Uri): List<Saved> {
        val out = ArrayList<Saved>()
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
        )
        try {
            contentResolver.query(
                table, cols, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/VidSaver/%"), null
            )?.use { c ->
                while (c.moveToNext()) out.add(
                    Saved(
                        ContentUris.withAppendedId(table, c.getLong(0)), c.getString(1).orEmpty(),
                        c.getString(2) ?: "video/mp4", c.getLong(3), c.getLong(4)
                    )
                )
            }
        } catch (e: Exception) {
            // No access to the list: show it as empty
        }
        return out
    }

    private fun open(f: Saved) = launch(
        Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, f.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )

    private fun share(f: Saved) = launch(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, f.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
        )
    )

    private fun launch(i: Intent) = try {
        startActivity(i)
    } catch (e: Exception) {
        toast(L.t("මේක අරින්න app එකක් නෑ", "No app can open this"))
    }

    // ---------- small view helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun lp(w: Int, h: Int = 0, top: Int = 0, left: Int = 0) =
        LinearLayout.LayoutParams(w, if (h > 0) dp(h) else WRAP_CONTENT).apply {
            topMargin = dp(top)
            leftMargin = dp(left)
        }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(s: String, main: Boolean, tap: () -> Unit) =
        text(s, if (main) 17f else 15f, if (main) Color.WHITE else BRAND, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), 0, dp(16), 0)
            background = ripple(if (main) box(BRAND, BRAND) else box(Color.WHITE, LINE))
            setOnClickListener { tap() }
        }

    private fun link(s: String, tap: () -> Unit) = text(s, 14f, BRAND, true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { tap() }
    }

    private fun box(fill: Int, line: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), line)
        cornerRadius = dp(12).toFloat()
    }

    private fun ripple(d: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(0x22000000), d, null)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private companion object {
        val INK = Color.parseColor("#14211E")
        val SOFT = Color.parseColor("#5A6B66")
        val LINE = Color.parseColor("#D5DDDA")
        val BRAND = Color.parseColor("#0B6E5F")
        val BAD = Color.parseColor("#B3261E")
    }
}

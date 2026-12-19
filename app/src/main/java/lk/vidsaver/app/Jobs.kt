package lk.vidsaver.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

enum class Quality(val key: String) { BEST("best"), P720("720"), P360("360"), AUDIO("audio") }

enum class State { WAITING, PREPARING, DOWNLOADING, SAVING, DONE, FAILED, CANCELLED }

class Job(val id: String, val url: String, val quality: Quality, val clip: Clip?) {
    @Volatile var state = State.WAITING
    @Volatile var percent = 0
    @Volatile var error = ""

    val active get() = state.ordinal < State.DONE.ordinal
}

/** The download list, shared by the screen and the background service. */
object Jobs {
    val list = CopyOnWriteArrayList<Job>()
    private val main = Handler(Looper.getMainLooper())
    var onChange: (() -> Unit)? = null

    fun changed() {
        main.post { onChange?.invoke() }
    }

    fun find(id: String?) = list.firstOrNull { it.id == id }
}

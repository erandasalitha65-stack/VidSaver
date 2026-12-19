package lk.vidsaver.app

import java.util.Locale

/** The wanted part of a video, in seconds. No end means "until the video ends". */
data class Clip(val start: Int, val end: Int?) {
    val section get() = "*$start-${end ?: "inf"}"
    val label get() = "${show(start)} – ${end?.let { show(it) } ?: L.t("අන්තිමට", "end")}"
    val fileLabel get() = (show(start) + "-" + (end?.let { show(it) } ?: "end")).replace(':', '.')

    companion object {
        /** Digits fill from the right, like a microwave clock: 115 is 1:15, 10230 is 1:02:30. */
        fun format(typed: String): String {
            val d = typed.filter { it in '0'..'9' }.trimStart('0').takeLast(6)
            if (d.isEmpty()) return if (typed == "0" || typed == "0:00") "0:00" else "" // "0:0" is a delete
            val p = d.padStart(3, '0')
            val sec = p.takeLast(2)
            val rest = p.dropLast(2)
            return if (rest.length <= 2) "$rest:$sec" else "${rest.dropLast(2)}:${rest.takeLast(2)}:$sec"
        }

        fun seconds(shown: String): Int? =
            if (shown.isBlank()) null else shown.split(":").fold(0) { t, x -> t * 60 + (x.toIntOrNull() ?: 0) }

        fun show(s: Int): String =
            if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60)
            else "%d:%02d".format(Locale.US, s / 60, s % 60)
    }
}

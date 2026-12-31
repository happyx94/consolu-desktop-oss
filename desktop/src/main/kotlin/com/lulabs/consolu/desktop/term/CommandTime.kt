package com.lulabs.consolu.desktop.term

import com.lulabs.consolu.desktop.i18n.tr

/** 1.11.0: how long a command ran, in words ("4s", "2m 14s", "1h 3m"), for its scrollbar mark and the finished notice. */
object CommandTime {
    fun short(ms: Long): String {
        val s = maxOf(0L, ms) / 1000
        return when {
            s < 60 -> tr("took.s", s)
            s < 3600 -> tr("took.ms", s / 60, s % 60)
            else -> tr("took.hm", s / 3600, (s % 3600) / 60)
        }
    }

    /** The scrollbar mark's tooltip: the prompt as shown, then the exit code of a failed command and how long it ran. */
    fun tip(shown: String, exit: Int?, ms: Long?): String = when {
        exit != null && ms != null -> tr("mark.tip.failed_took", shown, exit, short(ms))
        exit != null -> tr("mark.tip.failed", shown, exit)
        ms != null -> tr("mark.tip.took", shown, short(ms))
        else -> shown
    }

    /** A long command in a background tab finished: "Command finished in 2m 14s" / "Command failed after 40s (exit code 2)". */
    fun notice(ms: Long, exit: Int?): String =
        if (exit != null && exit != 0) tr("termx.notify.doneFailIn", short(ms), exit) else tr("termx.notify.doneIn", short(ms))
}

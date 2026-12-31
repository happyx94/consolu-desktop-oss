package com.lulabs.consolu.desktop.platform

/**
 * 1.10.0: Windows doesn't go to sleep while a file transfer is moving. A big upload or download used to die when the PC
 * slept on its idle timer; now Consolu asks Windows to stay awake (SetThreadExecutionState, the way Explorer does during
 * a copy) while any transfer runs, and lets go the moment none does. The screen can still turn off, and transfers that
 * only wait for a dropped connection don't hold it (a laptop on battery isn't kept up for nothing).
 * 1.11.0: rows that are only queued (their connection still opening, or waiting their turn) don't hold it either;
 * only bytes moving do.
 *
 * Called from [TaskbarProgress] on the Swing thread only: the request belongs to the thread that made it.
 */
object KeepAwake {
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001

    /** Whether the PC is held awake for [items]: only while one of them is actually running (pure, KeepAwakeTest). */
    fun wants(items: List<TaskbarProgress.Item>): Boolean =
        items.any { it.status == com.lulabs.consolu.desktop.sftp.SftpSession.Status.RUNNING }

    /** Held right now (tests). */
    @Volatile var held = false; private set
    /** Times a hold started (tests), and what Windows answered the last call (0 = refused, -1 = not asked: not Windows). */
    @Volatile var holds = 0; private set
    @Volatile var lastAnswer = -1; private set

    fun set(on: Boolean) {
        if (on == held) return
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            lastAnswer = try {
                com.sun.jna.platform.win32.Kernel32.INSTANCE.SetThreadExecutionState(if (on) ES_CONTINUOUS or ES_SYSTEM_REQUIRED else ES_CONTINUOUS)
            } catch (_: Throwable) { 0 }
            AppLog.info("keep awake ${if (on) "on" else "off"}: $lastAnswer")
        }
        if (on) holds++
        held = on
    }
}

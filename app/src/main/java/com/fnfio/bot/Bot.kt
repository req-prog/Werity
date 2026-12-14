package com.fnfio.bot

/** Общее состояние бота. */
object Bot {
    @Volatile var enabled = false
    @Volatile var showMarkers = false
    @Volatile var calibrator: Calibrator? = null
    @Volatile var configVersion = 0

    /** Вызывается при любом изменении настроек. */
    fun configChanged() {
        configVersion++
        BotAccessibilityService.instance?.refreshMarkers()
    }
}

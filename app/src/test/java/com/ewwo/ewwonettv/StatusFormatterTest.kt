package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.ui.PowerButtonMode
import com.ewwo.ewwonettv.ui.StatusFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusFormatterTest {

    @Test
    fun parseStatusAndFormatMetrics() {
        val json = """
            {
              "version": "2.10.268",
              "tun_running": true,
              "youtube_desync": true,
              "active_country_name": "Германия",
              "active_flag": "DE",
              "active_proto": "vless",
              "active_host": "198.51.100.1",
              "active_ping": 62,
              "active_speed": 42.5,
              "browser_nodes_count": 18,
              "ai_nodes_count": 9,
              "ready_browser": true,
              "ready_ai": true,
              "warmup_done": true,
              "warmup_progress": 100,
              "bytes_up": "12 MB",
              "bytes_down": "480 MB"
            }
        """.trimIndent()

        val st = StatusFormatter.parseStatus(json)
        assertEquals("2.10.268", st.version)
        assertTrue(st.tunRunning)
        assertEquals("DE Германия · VLESS", StatusFormatter.formatActiveNodeTitle(st, vpnOn = true, preparing = false))
        assertEquals("Идёт настройка...", StatusFormatter.formatActiveNodeTitle(st, vpnOn = false, preparing = true))
        assertEquals("Готов к запуску", StatusFormatter.formatActiveNodeTitle(st, vpnOn = false, preparing = false))
        assertEquals("Пинг: 62 мс · Скорость: 42.5 Мбит/с", StatusFormatter.formatActiveMetrics(st))
        assertEquals(PowerButtonMode.IDLE, StatusFormatter.resolvePowerButtonMode(vpnOn = false, preparing = false))
        assertEquals(PowerButtonMode.PREPARING, StatusFormatter.resolvePowerButtonMode(vpnOn = false, preparing = true))
        assertEquals(PowerButtonMode.ACTIVE, StatusFormatter.resolvePowerButtonMode(vpnOn = true, preparing = false))
    }
}

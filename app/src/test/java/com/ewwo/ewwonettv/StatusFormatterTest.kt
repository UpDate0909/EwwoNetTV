package com.ewwo.ewwonettv

import com.ewwo.ewwonettv.ui.PillTone
import com.ewwo.ewwonettv.ui.StatusFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusFormatterTest {

    @Test
    fun parseStatusAndFormatMetrics() {
        val json = """
            {
              "version": "2.10.266",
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
              "youtube_media_route": "desync",
              "youtube_4k_capable": false,
              "bytes_up": "12 MB",
              "bytes_down": "480 MB"
            }
        """.trimIndent()

        val st = StatusFormatter.parseStatus(json)
        assertEquals("2.10.266", st.version)
        assertTrue(st.tunRunning)
        assertEquals("DE Германия · VLESS", StatusFormatter.formatActiveNodeTitle(st))
        assertEquals("Пинг: 62 мс · Скорость: 42.5 Мбит/с", StatusFormatter.formatActiveMetrics(st))
        assertEquals("YouTube: Десинк", StatusFormatter.formatYouTubePill(st))
        assertEquals(PillTone.HEALTHY, StatusFormatter.classifyReadinessTone(st, st.readyBrowser, true))
        assertEquals(PillTone.NEUTRAL, StatusFormatter.classifyReadinessTone(st, st.readyBrowser, false))
    }

    @Test
    fun parseLogsLimitsTailLines() {
        val json = """{"logs":["l1","l2","l3","l4","l5"]}"""
        assertEquals("l4\nl5", StatusFormatter.parseLogs(json, maxLines = 2))
    }
}

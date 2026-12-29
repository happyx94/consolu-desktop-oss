package com.lulabs.consolu.desktop.net

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

/** netsh `wlan show interfaces` output: English and zh-TW Windows, UTF-8 (chcp 65001) and OEM code page bytes. */
class NetshParseTest {
    private val en = """
        There is 1 interface on the system:

            Name                   : Wi-Fi
            Description            : Intel(R) Wi-Fi 6E AX211 160MHz
            State                  : connected
            SSID                   : Cafe Wi-Fi
            AP BSSID               : 01:23:45:67:89:ab
            BSSID                  : 01:23:45:67:89:ab
            Profile                : Cafe Wi-Fi
    """.trimIndent()

    private val zh = """
        系統上有 1 個介面:

            名稱                   : Wi-Fi
            描述                   : Intel(R) Wi-Fi 6E AX211 160MHz
            狀態                   : 已連線
            SSID                   : 測試網路-5G
            AP BSSID               : 01:23:45:67:89:ab
            設定檔                 : 測試網路-5G
    """.trimIndent()

    @Test fun englishOutput() = assertEquals(listOf("Cafe Wi-Fi"), NetReader.WifiSsid.parseNetsh(en))

    @Test fun traditionalChineseWindows() = assertEquals(listOf("測試網路-5G"), NetReader.WifiSsid.parseNetsh(zh))

    @Test fun disconnectedHasNoName() =
        assertEquals(emptyList<String>(), NetReader.WifiSsid.parseNetsh("    State                  : disconnected\n"))

    @Test fun utf8BytesDecodeAsUtf8() {
        val s = NetReader.WifiSsid.decodeConsole(zh.toByteArray(Charsets.UTF_8)) { error("OEM not needed") }
        assertEquals(listOf("測試網路-5G"), NetReader.WifiSsid.parseNetsh(s))
    }

    @Test fun oemCodePageBytesFallBack() {
        val big5 = Charset.forName("x-IBM950")
        val s = NetReader.WifiSsid.decodeConsole(zh.toByteArray(big5)) { big5 }
        assertEquals(listOf("測試網路-5G"), NetReader.WifiSsid.parseNetsh(s))
    }

    @Test fun unknownOemStillReturnsText() {
        val s = NetReader.WifiSsid.decodeConsole(byteArrayOf(0x53, 0x53, 0x49, 0x44, 0xE9.toByte())) { null }
        assertEquals("SSID\u00e9", s)
    }
}

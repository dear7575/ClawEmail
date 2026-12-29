package com.norhaven.app

import com.norhaven.app.data.GB
import com.norhaven.app.data.deviceName
import com.norhaven.app.data.expiryDay
import com.norhaven.app.data.expiryText
import com.norhaven.app.data.expiryValue
import com.norhaven.app.data.gbText
import com.norhaven.app.data.installCommand
import com.norhaven.app.data.installTarget
import com.norhaven.app.data.isMirror
import com.norhaven.app.data.logText
import com.norhaven.app.data.trafficUsed
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class KomariTest {
    @Test
    fun `到期时间只换日期，公元 1 年是没有设置`() {
        assertNull(expiryDay("0001-01-01T00:00:00Z"))
        assertNull(expiryDay(null))
        val old = "2027-01-29T08:30:00+08:00"
        assertEquals(LocalDate.of(2027, 1, 29), expiryDay(old))
        assertEquals("2027-03-01T00:30:00Z", expiryValue(LocalDate.of(2027, 3, 1), old))
        assertEquals("2027-03-01T00:00:00Z", expiryValue(LocalDate.of(2027, 3, 1), "0001-01-01T00:00:00Z"))
        assertEquals(JSONObject.NULL, expiryValue(null, old))
        val today = LocalDate.of(2026, 12, 28)
        assertEquals(listOf("未设置", "长期", "2027 年 1 月 29 日"), listOf(null, today.plusYears(200), LocalDate.of(2027, 1, 29)).map { expiryText(it, today) })
    }

    @Test
    fun `流量按计算方式取值`() {
        assertEquals(listOf(5.0, 3.0, 2.0, 3.0, 2.0), listOf("sum", "max", "min", "up", "down").map { trafficUsed(it, 3.0, 2.0) })
        assertEquals(listOf("0", "1024", "1.5", "0.33"), listOf(0.0, 1024 * GB, 1.5 * GB, GB / 3).map(::gbText))
    }

    @Test
    fun `接入命令按系统带上选项`() {
        val linux = "wget -qO- https://raw.githubusercontent.com/k/install.sh | sudo bash -s -- -e https://a.example.com -t key{options}"
        assertEquals("https://a.example.com" to "key", installTarget(linux))
        assertEquals(linux.replace("{options}", ""), installCommand(linux, false, emptyList()))
        assertEquals("& 'install.ps1' '-t' 'key' '--ignore-unsafe-cert'\"", installCommand("& 'install.ps1' '-t' 'key'{options}\"", true, listOf("--ignore-unsafe-cert")))
        assertEquals(listOf(true, true, true, false, false), listOf("", "gh.example.com", "http://gh.example.com:8080/x/", "a.com;reboot", "https://a.com/\$(id)").map(::isMirror))
    }

    @Test
    fun `登录设备和日志换成中文`() {
        assertEquals("Edge · Windows", deviceName("Mozilla/5.0 (Windows NT 10.0) Chrome/140.0 Safari/537.36 Edg/140.0"))
        assertEquals("Safari · iPhone", deviceName("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Version/18.0 Safari/604.1"))
        assertEquals("curl/8.0", deviceName("curl/8.0"))
        assertEquals("退出全部设备：3 项", logText("Delete all sessions: count=3"))
        assertEquals("清理监控记录：(all clients)", logText("Clear all load and ping records (all clients)"))
        assertEquals("登录失败：guest, reason=invalid credentials", logText("Login failed (password): username=guest, reason=invalid credentials"))
        assertEquals("something new", logText("something new"))
    }
}

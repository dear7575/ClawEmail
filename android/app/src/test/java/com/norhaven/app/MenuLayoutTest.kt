package com.norhaven.app

import com.norhaven.app.data.MenuButton
import com.norhaven.app.data.layout
import com.norhaven.app.data.plain
import com.norhaven.app.data.splitMark
import com.norhaven.app.data.toMenuPage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 脚本页面的排版规则。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MenuLayoutTest {
    private val all = JSONObject(FakeHub::class.java.getResource("/menu.json")!!.readText())
    private fun page(name: String) = all.getJSONObject(name).put("messageId", 1).toMenuPage()

    @Test
    fun `开头的表情与文字分开`() {
        assertEquals("🛡" to "SSH 安全中心", splitMark("🛡 SSH 安全中心"))
        assertEquals("▶️" to "立即备份 服务器 A", splitMark("▶️ 立即备份 服务器 A"))
        assertEquals("⚠️" to "未登记", splitMark("⚠️ 未登记"))
        assertEquals("" to "24h 失败", splitMark("24h 失败"))
        assertEquals("" to "‹ 上一页", splitMark("‹ 上一页"))
        assertEquals("" to "", splitMark(""))
    }

    @Test
    fun `首页按钮都是入口`() {
        val shown = page("start").layout(root = true, inside = false)
        assertEquals("有 1 项等待确认", splitMark(shown.lead!!).second)
        assertTrue(shown.actions.isEmpty())
        assertEquals(listOf("安全状态", "在线终端", "已登记设备", "密钥指纹", "待登记", "取消登记", "登录历史", "磁盘状态", "异地备份"), shown.links.map { it.label })
    }

    @Test
    fun `带序号的按钮放进对应的卡片`() {
        val pending = page("remove").layout(root = false, inside = true)
        assertEquals(listOf(listOf("取消登记"), listOf("取消登记")), pending.sections.take(2).map { section -> section.buttons.map { it.plain } })
        assertEquals(listOf("table", "code"), pending.sections[0].blocks.map { it.type })
        assertTrue(pending.actions.isEmpty() && pending.links.isEmpty())
    }

    @Test
    fun `操作、确认和返回`() {
        val backup = page("backup")
        assertEquals("refresh_backup", backup.refresh?.data)
        val actions = backup.layout(root = false, inside = true).actions
        assertEquals(2, actions.size)
        assertTrue(actions.all { it.isRisky })
        val confirm = page("confirm")
        assertNull(confirm.refresh)
        assertTrue(confirm.cancel!!.data!!.startsWith("cancel:"))
        assertFalse("脚本已经是确认页，不再问第二次", confirm.layout(root = false, inside = true).actions.any { it.isRisky })
        assertTrue(MenuButton("下一页 ›", "history:5").stays)
        assertFalse(MenuButton("🗄 异地备份", "backup").isAction)
    }
}

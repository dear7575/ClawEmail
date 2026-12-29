package app.clawemail

import android.app.Application
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** 用后台地址接入 Sub-Store，以及它的各个页面。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class SubStoreScreenTest(theme: String) : ScreenCase(theme) {
    private val store get() = fake.hub.store
    private fun sent(route: String) = store.bodies.getValue(route) as JSONObject

    private fun open(text: String, vararg spots: Spot) {
        fake.hub.addSubStore()
        openPanel("substore", "剩余 312 GB", *spots)
        find(text)
        waitFor(text)
    }

    @Test
    fun `填写后台地址接入，路径不留在手机里`() {
        openPage(SettingsPage.SERVICES, "添加服务")
        tap("添加服务")
        waitFor("选择服务")
        tap("Sub-Store")
        waitFor("后台地址")
        type("https://sub.example.com/后台路径", "https://sub.example.com/wrong")
        waitFor("https://sub.example.com/•••••")
        shot("sub-login")
        confirm("连接", "请填写带后台路径的完整地址")
        rule.onNodeWithContentDescription("https://sub.example.com/后台路径").performTextReplacement("https://sub.example.com/secret-path")
        rule.onAllNodesWithText("连接").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.editingService == null }
        waitFor("正常")
        assertEquals("", fake.bodies.getValue("POST /api/hub/services/login").getString("shareUrl"))
        assertFalse("后台路径不能留在手机里", app.dataDir.walk().filter { it.isFile }.any { "secret-path" in it.readBytes().decodeToString() })

        rule.runOnIdle { model.hub.editingService = "s1" }
        waitFor("操作记录")
        type("https://sub.example.com", "https://share.example.com")
        rule.onAllNodesWithText("保存").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.editingService == null }
        val body = fake.bodies.getValue("POST /api/hub/services/login")
        assertEquals("https://share.example.com", body.getString("shareUrl"))
        assertEquals("没改后台地址时只提交域名", "https://sub.example.com", body.getString("baseUrl"))
    }

    @Test
    fun `主页显示流量，按标签筛选，刷新和清除缓存`() {
        fake.hub.addSubStore()
        start()
        waitFor("流量包 流量只剩 8%")
        switchTo("我的订阅")
        waitFor("剩余 312 GB")
        waitFor("已用 688 / 1000 GB")
        waitFor("自己的节点，没有流量信息")
        shot("sub-home")
        rule.onNodeWithContentDescription("刷新流量").performClick()
        waitFor("流量已更新")
        rule.onNodeWithContentDescription("搜索").performClick()
        type("搜索名称", "主力")
        gone("流量包")
        tap("取消")
        waitFor("流量包")
        press("常用")
        gone("流量包")
        waitFor("备用")
        rule.runOnIdle { model.panel.store.tag = null }
        rule.onNodeWithContentDescription("新增订阅").performClick()
        waitFor("机场的订阅链接，或自己的节点")
        shot("sub-new")
        rule.onNodeWithContentDescription("关闭").performClick()
        gone("机场的订阅链接，或自己的节点")
        dock(Tab.FILES)
        shot("sub-files")
        dock(Tab.STORE_MORE)
        shot("sub-more")
        press("全部同步")
        waitFor("同步完成")
        assertTrue("GET sync/artifacts" in store.requests)
        press("清除缓存")
        waitFor("缓存已清除")
    }

    @Test
    fun `订阅详情、复制链接和删除`() {
        open("主力", Spot("sub", "main"))
        waitFor("Pro 年付")
        shot("sub-detail")
        press("复制链接")
        waitFor("Quantumult X")
        shot("sub-copy")
        tap("sing-box")
        rule.onAllNodesWithText("复制链接").onLast().performScrollToIfNeeded().performClick()
        waitUntil { clipboard() == "https://sub.example.com/share/sub/main?token=new-token&target=sing-box" }
        val options = sent("POST token").getJSONObject("options")
        assertEquals("30d", options.getString("expiresIn"))
        assertEquals("day", options.getString("expiresUnit"))

        rule.runOnIdle { model.panel.go("collection", "all") }
        waitFor("包含的订阅")
        shot("sub-collection")
        val before = store.requests.count { it == "POST token" }
        press("复制链接")
        waitFor("Quantumult X")
        tap("长期")
        rule.onAllNodesWithText("复制链接").onLast().performScrollToIfNeeded().performClick()
        waitUntil { clipboard() == "https://sub.example.com/share/col/all?token=lasting-token" }
        assertEquals("已有长期链接时重复使用", before, store.requests.count { it == "POST token" })

        rule.runOnIdle { model.panel.backTo(1) }
        press("删除")
        waitFor("放进归档后可以随时恢复")
        shot("sub-delete")
        tap("放进归档")
        waitUntil { model.panel.pages.isEmpty() }
        assertEquals("archive", sent("DELETE sub/main").getString("mode"))
    }

    @Test
    fun `修改订阅时保留操作，能增加、修改和停用`() {
        open("处理节点", Spot("sub", "main"), Spot("edit", "sub/main"))
        find("来源")
        shot("sub-edit")
        find("添加操作")
        waitFor("改了 2 项")
        waitFor("New Operator")
        shot("sub-operations")
        press("正则过滤")
        waitFor("节点名称的正则")
        shot("sub-operation")
        rule.onAllNodesWithText("移除这个操作").onLast().performScrollToIfNeeded().performClick()
        gone("正则过滤")
        press("正则命名")
        waitFor("^香港 => HK")
        rule.onAllNodesWithContentDescription("原来的正则 => 新的文字\n每行一条").onLast().performTextReplacement("^香港 => HK\n没有箭头")
        confirm("确定", "每行要写成")
        rule.onAllNodesWithContentDescription("原来的正则 => 新的文字\n每行一条").onLast().performTextReplacement("^香港 => HK\nIPLC => ")
        rule.onAllNodesWithText("确定").onLast().performScrollToIfNeeded().performClick()
        gone("改名规则")
        press("添加操作")
        waitFor("按名称保留或去掉节点")
        shot("sub-add-operation")
        press("区域过滤")
        waitFor("香港")
        tap("香港")
        tap("日本")
        shot("sub-region")
        rule.onAllNodesWithText("确定").onLast().performScrollToIfNeeded().performClick()
        waitFor("保留 香港、日本")
        press("常用设置")
        waitFor("TCP Fast Open")
        shot("sub-quick")
        press("TCP Fast Open")
        waitFor("开启")
        rule.onAllNodesWithText("关闭").onLast().performClick()
        rule.onAllNodesWithText("确定").onLast().performScrollToIfNeeded().performClick()
        waitFor("改了 3 项")
        press("更多设置")
        find("不查询流量")
        shot("sub-edit-more")
        find("来源")
        rule.onAllNodesWithContentDescription("例如 主力").onLast().performTextReplacement("a/b")
        confirm("保存", "名称里不能有斜杠")
        find("来源")
        rule.onAllNodesWithContentDescription("例如 主力").onLast().performTextReplacement("first")
        confirm("保存", "已保存")
        val body = sent("PATCH sub/main")
        assertEquals("first", body.getString("name"))
        assertEquals("""["常用"]""", body.getJSONArray("tag").toString())
        assertFalse(body.has("tagText"))
        val process = (0 until body.getJSONArray("process").length()).map { body.getJSONArray("process").getJSONObject(it) }
        assertEquals(listOf("Quick Setting Operator", "Regex Rename Operator", "Script Operator", "New Operator", "Region Filter"), process.map { it.getString("type") })
        assertEquals("DISABLED", process[0].getJSONObject("args").getString("tfo"))
        assertEquals("""[{"expr":"^香港","now":"HK"},{"expr":"IPLC","now":""}]""", process[1].getJSONArray("args").toString())
        assertTrue(process[2].getBoolean("disabled"))
        assertEquals("不认识的操作原样保留", 3, process[3].getJSONObject("args").getInt("level"))
        assertEquals("""["HK","JP"]""", process[4].getJSONObject("args").getJSONArray("value").toString())
        // 改名后详情页跟着换。
        waitUntil { model.panel.pages == listOf(Spot("sub", "first")) }
        waitFor("主力")
    }

    @Test
    fun `新增组合订阅和文件，并预览结果`() {
        open("包含的订阅", Spot("edit", "collection/"))
        confirm("保存", "请填写名称")
        type("例如 主力", "mine")
        confirm("保存", "请选择订阅")
        press("流量包")
        press("主力")
        find("新增组合订阅")
        shot("sub-new-collection")
        find("预览节点")
        press("预览节点")
        waitFor("处理后 9")
        shot("sub-preview")
        assertEquals("""["pack","main"]""", sent("POST preview/collection").getJSONArray("subscriptions").toString())
        rule.onAllNodesWithText("原始 11").onLast().performClick()
        find("官网")
        rule.onAllNodesWithText("🇯🇵 日本 01").onLast().performScrollToIfNeeded()
        find("🇯🇵 日本 01")
        press("🇯🇵 日本 01")
        waitFor("日本 东京")
        shot("sub-node")
        rule.runOnIdle { model.panel.back() }
        confirm("保存", "已新增")
        waitUntil { model.panel.pages == listOf(Spot("collection", "mine")) }

        rule.runOnIdle { model.panel.backTo(0); model.panel.go("edit", "file/mihomo.yaml") }
        find("节点来自")
        waitFor("全部节点")
        shot("sub-file")
        press("添加操作")
        waitFor("把订阅里的节点写进配置")
        rule.runOnIdle { model.panel.backTo(0); model.panel.go("file", "mihomo.yaml") }
        press("查看内容")
        waitFor("MATCH,DIRECT")
        shot("sub-file-preview")
    }

    @Test
    fun `分享、归档、顺序和标签`() {
        open("主力", Spot("sub", "main"))
        press("已分享的链接")
        waitUntil { model.tab == Tab.SHARES && model.panel.pages.isEmpty() }
        waitFor("可以使用")
        waitFor("长期有效")
        shot("sub-shares")
        press("主力")
        waitFor("已到期")
        press("删除")
        waitFor("正在使用这个链接的客户端会更新失败")
        rule.onAllNodesWithText("删除").onLast().performClick()
        waitUntil { "DELETE token/old-token" in store.requests }

        rule.runOnIdle { model.panel.backTo(0); model.panel.go("archives") }
        press("去年的机场")
        waitFor("恢复后会回到原来的列表里")
        shot("sub-archive")
        confirm("恢复", "已恢复")
        waitFor("归档是空的")

        rule.runOnIdle { model.panel.backTo(0); model.panel.go("sort") }
        waitFor("按住右边的横线拖动")
        shot("sub-sort")
        shift("拖动自建节点", -3)
        confirm("保存", "顺序已保存")
        assertEquals("""["own","main","backup","pack"]""", (store.bodies.getValue("POST sort/subs") as JSONArray).toString())

        rule.runOnIdle { model.panel.backTo(0); model.panel.go("tags") }
        press("常用")
        rule.onAllNodesWithContentDescription("标签名称").onLast().performTextReplacement("每天用")
        confirm("改名", "已改名")
        assertEquals("""{"from":"常用","to":"每天用"}""", sent("POST tags/rename").toString())
    }

    @Test
    fun `同步任务、设置和日志`() {
        open("家里路由器", Spot("task", "clash.yaml"))
        waitFor("Mihomo")
        shot("sub-task")
        confirm("立即同步", "同步完成")
        rule.runOnIdle { model.panel.go("edit-task", "clash.yaml") }
        waitFor("定时同步")
        shot("sub-task-edit")
        rule.onAllNodesWithContentDescription("例如 clash.yaml").onLast().performScrollToIfNeeded().performTextReplacement("中文.yaml")
        confirm("保存", "文件名只能用字母")
        find("文件名")
        rule.onAllNodesWithContentDescription("例如 clash.yaml").onLast().performScrollToIfNeeded().performTextReplacement("home.yaml")
        confirm("保存", "已保存")
        waitUntil { model.panel.pages == listOf(Spot("task", "home.yaml")) }

        rule.runOnIdle { model.panel.go("settings") }
        waitFor("已设置，留空则不变")
        shot("sub-settings")
        confirm("保存", "没有修改")
        find("GitHub Token")
        rule.onAllNodesWithContentDescription("已设置，留空则不变").onLast().performTextInput("ghp_test")
        find("下载超时")
        rule.onAllNodesWithContentDescription("8000").onLast().performTextReplacement("12000")
        confirm("保存", "已保存")
        assertEquals("只提交改过的", """{"defaultTimeout":"12000","gistToken":"ghp_test"}""", sent("PATCH settings").toString())

        rule.runOnIdle { model.panel.go("logs") }
        waitFor("日志没有开启")
        store.logs = JSONArray("""[{"id":"1","level":"error","message":"主力 下载失败：timeout"},{"id":"2","level":"info","message":"开始处理 主力"}]""").also { for (i in 0 until it.length()) it.getJSONObject(i).put("time", Instant.now().minusSeconds(60L * i).toEpochMilli()) }
        confirm("开启日志", "已开启日志")
        waitFor("下载失败")
        shot("sub-logs")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}

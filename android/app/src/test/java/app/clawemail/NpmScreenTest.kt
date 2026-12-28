package app.clawemail

import android.app.Application
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** 登录接入服务，以及 Nginx Proxy Manager 的各个页面。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class NpmScreenTest(theme: String) : ScreenCase(theme) {
    private val npm get() = fake.hub.npm

    /** 打开服务，再依次进入 [spots] 这些页面。 */
    private fun open(text: String, vararg spots: Spot) {
        fake.hub.addNpm()
        start()
        waitFor("个新验证码")
        waitUntil { model.hub.services?.any { it.kind == "npm" && it.nodes != null } == true }
        rule.runOnIdle { model.panel.open(model.hub.services!!.first { it.kind == "npm" }) }
        waitFor("项需要留意")
        spots.forEach { spot ->
            rule.runOnIdle { model.panel.go(spot.page, spot.id) }
            rule.waitForIdle()
        }
        find(text)
        waitFor(text)
    }

    /** 列表里没有滚到的行还没有生成，先滚过去。 */
    private fun find(text: String) {
        rule.waitForIdle()
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true)) }
        rule.waitForIdle()
    }

    private fun press(text: String) {
        find(text)
        waitFor(text)
        rule.onAllNodesWithText(text).onLast().performClick()
        rule.waitForIdle()
    }

    /** 先滚到按钮，再提交并等结果。 */
    private fun confirm(button: String, message: String) {
        rule.waitForIdle()
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(button)) }
        submit(button, message)
    }

    private fun gone(text: String) = waitUntil { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
    private fun back() = rule.onAllNodesWithContentDescription("返回").onLast().performClick()
    private fun sent(route: String): JSONObject = npm.bodies.getValue(route)

    @Test
    fun `用账号登录，需要时输入验证码`() {
        openPage(SettingsPage.SERVICES, "添加服务")
        tap("添加服务")
        waitFor("选择服务")
        tap("NPM")
        waitFor("账号登录")
        shot("npm-login")
        type("https://npm.example.com", "https://npm.example.com")
        type("admin@example.com", "admin@example.com")
        type("密码", "wrong")
        confirm("登录", "邮箱或密码不正确")
        rule.onNodeWithContentDescription("密码").performTextReplacement("need-code")
        rule.onAllNodesWithText("登录").onLast().performClick()
        waitFor("输入 6 位验证码")
        rule.onNodeWithContentDescription("验证码").performTextInput("12a3")
        shot("npm-code")
        rule.onNodeWithContentDescription("验证码").performTextReplacement("000000")
        confirm("验证", "验证码不正确")
        rule.onNodeWithContentDescription("验证码").performTextReplacement("123456")
        rule.onAllNodesWithText("验证").onLast().performClick()
        waitUntil { model.hub.editingService == null }
        waitFor("反向代理")
        shot("npm-services")
        assertFalse("密码不能留在手机里", app.dataDir.walk().filter { it.isFile }.any { "need-code" in it.readBytes().decodeToString() })
    }

    @Test
    fun `没有开启加密或服务器太旧时先说明`() {
        fake.hub.encryption = false
        openPage(SettingsPage.SERVICES, "添加服务")
        tap("添加服务")
        waitFor("选择服务")
        tap("NPM")
        waitFor("先开启凭据加密")
        shot("npm-encryption")
        rule.onAllNodesWithText("登录").onLast().assertIsNotEnabled()
        tap("复制设置方法")
        waitUntil { "openssl rand -hex 32" in clipboard().orEmpty() }
        fake.hub.encryption = null
        model.hub.refreshServices()
        waitFor("先更新服务器")
    }

    @Test
    fun `登录失效后从总览重新登录，还能改名和看操作记录`() {
        fake.hub.addNpm()
        fake.hub.loginLost = true
        fake.hub.actions += JSONObject("""{"id":2,"action":"停用代理站点","target":"files.example.com","error":""}""").put("createdAt", Instant.now().toString())
        fake.hub.actions += JSONObject("""{"id":1,"action":"续期证书","target":"示例主证书","error":"域名没有解析到这台服务器"}""").put("createdAt", Instant.now().toString())
        start()
        waitFor("反向代理 需要重新登录")
        shot("npm-lost")
        tap("反向代理 需要重新登录")
        waitFor("操作记录")
        shot("npm-relogin")
        type("重新登录时填写", "right")
        rule.onAllNodesWithText("重新登录").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.editingService == null }
        waitFor("正常")
        tap("反向代理")
        waitFor("操作记录")
        type("例如 NPM", "1")
        confirm("保存", "已保存")
        gone("操作记录")
        assertFalse(fake.bodies.getValue("PUT /api/hub/services/n1").has("secret"))
        tap(model.hub.services!!.last().name)
        press("操作记录")
        waitFor("域名没有解析到这台服务器")
        shot("npm-actions")
    }

    @Test
    fun `主页显示需要留意的内容，能筛选、搜索和停用站点`() {
        fake.hub.addNpm()
        start()
        waitFor("示例主证书 证书还剩 3 天")
        shot("npm-attention")
        rule.onNodeWithContentDescription(Tab.SERVICES.label).performClick()
        waitFor("8 个站点")
        shot("npm-in-services")
        tap("反向代理")
        waitFor("2 项需要留意")
        waitFor("blog.example.net")
        shot("npm-home")
        press("出错")
        waitUntil { model.panel.npm.shown.map { it.title } == listOf("git.example.com") }
        rule.runOnIdle { model.panel.npm.filter = SiteFilter.All }
        rule.runOnIdle { model.panel.npm.keyword = "10.0.0.6" }
        waitUntil { model.panel.npm.shown.map { it.title } == listOf("music.example.com") }
        press("music.example.com")
        waitFor("运行中")
        waitFor("http://10.0.0.6:4533")
        shot("npm-site")
        press("停用")
        waitFor("停用后这个网址立刻打不开")
        shot("npm-disable")
        rule.onAllNodesWithText("停用").onLast().performClick()
        waitFor("已停用 music.example.com")
        waitFor("启用")
        press("启用")
        waitFor("已启用 music.example.com")
        press("删除")
        waitFor("不能恢复")
        rule.onAllNodesWithText("删除").onLast().performClick()
        waitUntil { model.panel.pages.isEmpty() }
        assertTrue("DELETE nginx/proxy-hosts/6" in npm.requests)
        back()
        waitUntil { model.panel.service == null }
    }

    @Test
    fun `App 正在使用的站点不能停用和删除`() {
        open("App 正通过这个站点连接服务器", Spot("proxy-hosts", "5"))
        shot("npm-own")
        rule.onAllNodesWithText("停用").onLast().assertIsNotEnabled()
        assertTrue(rule.onAllNodesWithText("删除").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `修改站点只提交能改的字段，并保留自定义路径`() {
        open("高级配置", Spot("proxy-hosts", "2"), Spot("edit", "proxy-hosts/2"))
        find("协议")
        shot("npm-edit")
        rule.onAllNodesWithContentDescription("8080").onLast().performTextReplacement("99999")
        confirm("保存", "端口要在 1 到 65535 之间")
        rule.onAllNodesWithContentDescription("8080").onLast().performScrollToIfNeeded().performTextReplacement("8444")
        press("/api")
        waitFor("删除这个路径")
        shot("npm-location")
        rule.onAllNodesWithContentDescription("8080").onLast().performTextReplacement("9001")
        rule.onAllNodesWithText("确定").onLast().performScrollToIfNeeded().performClick()
        waitFor("http://10.0.0.9:9001")
        find("高级配置")
        shot("npm-edit-more")
        confirm("保存", "已保存")
        val body = sent("PUT nginx/proxy-hosts/2")
        assertEquals(8444, body.getInt("forward_port"))
        assertEquals(9001, body.getJSONArray("locations").getJSONObject(0).getInt("forward_port"))
        assertEquals(1, body.getInt("access_list_id"))
        assertEquals("运行状态不提交", 0, body.getJSONObject("meta").length())
        assertTrue("服务会拒绝不认识的字段", listOf("id", "created_on", "owner_user_id", "enabled", "domains", "trust_forwarded_proto").none(body::has))
        assertEquals(listOf(Spot("proxy-hosts", "2")), model.panel.pages)
    }

    @Test
    fun `新增各种站点后直接打开`() {
        open("blog.example.net")
        rule.onNodeWithContentDescription("新增").performClick()
        waitFor("把域名转发到内网的服务")
        shot("npm-new")
        rule.onAllNodesWithText("代理站点").onLast().performClick()
        waitFor("新增代理站点")
        type("blog.example.com\n多个域名每行一个", "Photo.example.com, img.example.com")
        type("10.0.0.2", "10.0.0.7")
        type("8080", "2283")
        press("证书")
        waitFor("申请新的（Let's Encrypt）")
        shot("npm-choose-cert")
        tap("申请新的（Let's Encrypt）")
        waitFor("申请即表示同意 Let's Encrypt 的服务条款")
        press("强制 HTTPS")
        shot("npm-new-proxy")
        confirm("保存", "已新增")
        val body = sent("POST nginx/proxy-hosts")
        assertEquals("""["photo.example.com","img.example.com"]""", body.getJSONArray("domain_names").toString())
        assertEquals("new", body.getString("certificate_id"))
        assertTrue(body.getBoolean("ssl_forced"))
        waitUntil { model.panel.pages == listOf(Spot("proxy-hosts", "7")) }
        waitFor("全部域名")

        rule.runOnIdle { model.panel.go("edit", "streams/new") }
        waitFor("对外端口")
        type("例如 2222", "3022")
        type("10.0.0.2", "10.0.0.8")
        type("例如 22", "22")
        press("TCP")
        confirm("保存", "TCP 和 UDP 至少选一个")
        press("UDP")
        confirm("保存", "已新增")
        assertEquals(setOf("incoming_port", "forwarding_host", "forwarding_port", "tcp_forwarding", "udp_forwarding", "certificate_id", "meta"), sent("POST nginx/streams").keys().asSequence().toSet())
        waitFor("端口 3022")
    }

    @Test
    fun `查看、续期和申请证书`() {
        open("需要处理", Spot("certificates"))
        shot("npm-certs")
        press("示例主证书")
        waitFor("DNS（cloudflare）")
        shot("npm-cert")
        find("删除证书")
        waitFor("先让上面的站点改用其他证书")
        confirm("立即续期", "续期成功")
        back()
        gone("需要处理")
        rule.onAllNodesWithContentDescription("新增证书").onLast().performClick()
        waitFor("HTTP 验证")
        type("blog.example.com\n多个域名每行一个", "*.example.org")
        confirm("申请证书", "带 * 的域名只能用 DNS 验证")
        tap("DNS 验证")
        press("请选择")
        waitFor("DNSPod")
        tap("Cloudflare")
        waitUntil { rule.onAllNodesWithText("dns_cloudflare_api_token=0123456789", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("npm-new-cert")
        confirm("申请证书", "证书已签发")
        assertEquals("cloudflare", sent("POST nginx/certificates").getJSONObject("meta").getString("dns_provider"))
        assertEquals("较慢的操作要等到完成", 1, fake.requests.count { it == "GET /api/hub/jobs/slow" })
        rule.runOnIdle { model.panel.go("new-certificate") }
        waitFor("自己上传")
        tap("自己上传")
        waitFor("中间证书（可选）")
        shot("npm-upload")
        confirm("上传证书", "请填写名称")
    }

    @Test
    fun `访问控制、用户、默认站点和日志`() {
        open("仅自己", Spot("access-lists"))
        press("仅自己")
        waitFor("密码不变")
        shot("npm-access")
        press("添加账号")
        waitFor("用户名")
        type("用户名", "friend")
        type("密码", "pass-for-test")
        rule.onAllNodesWithText("确定").onLast().performClick()
        waitFor("新密码")
        confirm("保存", "已保存")
        val items = sent("PUT nginx/access-lists/1").getJSONArray("items")
        assertEquals("没改的密码留空，由服务保留", "", items.getJSONObject(0).getString("password"))
        assertFalse(items.getJSONObject(0).has("hint"))
        assertEquals("friend", items.getJSONObject(1).getString("username"))

        rule.runOnIdle { model.panel.backTo(0); model.panel.go("more") }
        waitFor("用户和权限")
        shot("npm-more")
        press("用户和权限")
        waitFor("guest@example.com")
        press("访客")
        find("保存权限")
        waitFor("只能查看")
        shot("npm-user")
        confirm("保存权限", "权限已保存")
        assertNull("只提交权限本身", sent("PUT users/2/permissions").opt("id"))

        rule.runOnIdle { model.panel.go("users", "1") }
        find("当前密码")
        waitFor("改完后服务器会用新密码重新登录")
        assertTrue(rule.onAllNodesWithText("删除用户").fetchSemanticsNodes().isEmpty())

        rule.runOnIdle { model.panel.go("default-site") }
        waitFor("404 页面")
        press("跳转到网址")
        type("https://www.example.com", "www.example.com")
        confirm("保存", "请填写完整的网址")
        shot("npm-default")

        rule.runOnIdle { model.panel.go("audit-log") }
        waitFor("停用代理站点")
        shot("npm-audit")
        rule.runOnIdle { model.panel.go("log", "proxy/1/access") }
        waitFor("GET https blog.example.net")
        shot("npm-log")
        npm.logs = false
        rule.runOnIdle { model.panel.go("log", "system") }
        waitFor("旧版 Nginx Proxy Manager 没有这个功能")
    }

    @Test
    fun `读取失败时说明原因并能重试`() {
        npm.failure = "连不上 Nginx Proxy Manager"
        fake.hub.addNpm()
        start()
        waitFor("个新验证码")
        waitUntil { model.hub.services?.any { it.kind == "npm" } == true }
        rule.runOnIdle { model.enter(model.hub.services!!.first { it.kind == "npm" }) }
        waitFor("连不上 Nginx Proxy Manager")
        shot("npm-failed")
        npm.failure = null
        tap("重试")
        waitFor("blog.example.net")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}

package app.clawemail.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.NpmModel
import app.clawemail.SiteFilter
import app.clawemail.Spot
import app.clawemail.data.Cert
import app.clawemail.data.Site
import app.clawemail.data.SiteKind
import app.clawemail.data.auditTarget
import app.clawemail.data.auditTitle
import app.clawemail.data.dateText
import app.clawemail.data.objects
import app.clawemail.data.on
import app.clawemail.data.parseTime
import app.clawemail.data.shortTime
import app.clawemail.data.strings
import app.clawemail.data.text
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneOffset

/** Nginx Proxy Manager 的页面；[spot] 为空时是主页。 */
@Composable
fun NpmPage(model: AppModel, spot: Spot?) {
    val panel = model.panel
    val npm = panel.npm
    val back = panel::back
    val id = spot?.id
    when (spot?.page) {
        null -> NpmHome(model, npm)
        "certificates" -> if (id == null) CertsPage(model, npm, back) else CertPage(model, npm, id.toIntOrNull() ?: 0, back)
        "new-certificate" -> CertForm(model, back)
        "edit" -> SiteForm(model, npm, id.orEmpty(), back)
        "access-lists" -> if (id == null) AccessPage(model, npm, back) else AccessForm(model, npm, id, back)
        "more" -> MorePage(model, back)
        "users" -> if (id == null) UsersPage(model, back) else UserForm(model, id, back)
        "default-site" -> DefaultSitePage(model, back)
        "audit-log" -> AuditPage(model, back)
        "log" -> LogPage(model, id.orEmpty(), back)
        else -> SitePage(model, npm, "${spot.page}/$id", back)
    }
}

// ---------- 主页 ----------

@Composable
private fun NpmHome(model: AppModel, npm: NpmModel) {
    val panel = model.panel
    val service = panel.service
    Repeat(service?.id, panel.version, everyMs = 60_000) { npm.load() }
    var adding by remember { mutableStateOf(false) }
    PageFrame(service?.name.orEmpty(), panel::close, action = { RoundButton(Glyph.Plus, "新增") { adding = true } }) {
        val sites = npm.sites
        if (sites == null) {
            item { npm.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() }
            return@PageFrame
        }
        // 概况每分钟更新一次，用它的提醒，和总览里显示的保持一致。
        val issues = model.hub.services.orEmpty().firstOrNull { it.id == service?.id }?.issues.orEmpty()
        npm.error?.let { block(14.dp) { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger, lines = 3) } }
        block(14.dp) {
            LeadCard(
                Glyph.Globe, if (issues.isEmpty()) Hue.PURPLE else if (issues.any { it.bad }) Hue.RED else Hue.AMBER,
                if (issues.isEmpty()) "全部正常" else "${issues.size} 项需要留意", "${sites.size} 个站点 · ${npm.certs.size} 张证书",
            ) {
                issues.forEach { issue ->
                    Divider(14.dp)
                    SettingRow(issue.title, note = issue.note.lines().first().ifEmpty { null }, go = Go.NEXT, tint = if (issue.bad) palette.danger else null) {
                        panel.go(issue.target.substringBefore('/'), issue.target.substringAfter('/'))
                    }
                }
            }
        }
        block(12.dp) {
            Group {
                SettingRow("证书", Glyph.Lock, value = "${npm.certs.size} 张", go = Go.NEXT) { panel.go("certificates") }
                Divider()
                SettingRow("访问控制", Glyph.Shield, value = if (npm.lists.isEmpty()) "未使用" else "${npm.lists.size} 个", go = Go.NEXT) { panel.go("access-lists") }
                Divider()
                SettingRow("用户、默认站点和日志", Glyph.Tune, go = Go.NEXT) { panel.go("more") }
            }
        }
        if (sites.isEmpty()) {
            item { EmptyState("还没有站点", "点右上角的加号，添加第一个代理站点。") }
            return@PageFrame
        }
        item { SiteChips(npm, sites) }
        if (sites.size > 8) block(4.dp) { Field(npm.keyword, { npm.keyword = it }, "搜索域名或转发地址", minHeight = 42.dp, leading = Glyph.Search, clearable = true) }
        val shown = npm.shown
        if (shown.isEmpty()) item { EmptyState("没有找到站点") } else block(10.dp) {
            Group {
                shown.forEachIndexed { index, site ->
                    if (index > 0) Divider(14.dp)
                    val state = siteState(site)
                    SettingRow(site.title, note = site.target, value = if (site.running) null else state.first, valueColor = state.second, dot = state.second, go = Go.NEXT) { panel.go(site.kind.path, "${site.id}") }
                }
            }
        }
    }
    if (adding) Sheet("新增", { adding = false }) {
        Card(radius = 16.dp) {
            val rows = SiteKind.entries.map { it to siteIcon(it) }
            rows.forEach { (kind, icon) ->
                SettingRow(kind.label, icon, note = siteNote(kind)) {
                    adding = false
                    panel.go("edit", "${kind.path}/new")
                }
                Divider()
            }
            SettingRow("证书", Glyph.Lock, note = "申请 Let's Encrypt 证书，或上传自己的") {
                adding = false
                panel.go("new-certificate")
            }
        }
    }
}

private fun siteIcon(kind: SiteKind) = when (kind) {
    SiteKind.PROXY -> Glyph.Globe
    SiteKind.REDIRECT -> Glyph.Reply
    SiteKind.STREAM -> Glyph.Swap
    SiteKind.DEAD -> Glyph.Close
}

private fun siteNote(kind: SiteKind) = when (kind) {
    SiteKind.PROXY -> "把域名转发到内网的服务"
    SiteKind.REDIRECT -> "访问这个域名时跳到另一个域名"
    SiteKind.STREAM -> "转发 TCP 或 UDP 端口"
    SiteKind.DEAD -> "访问这个域名时显示 404"
}

@Composable
private fun siteState(site: Site) = when {
    !site.enabled -> "已停用" to palette.faint
    site.failure != null -> "配置出错" to palette.danger
    else -> "运行中" to palette.good
}

@Composable
private fun SiteChips(npm: NpmModel, sites: List<Site>) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp),
) {
    @Composable
    fun chip(text: String, filter: SiteFilter, always: Boolean = false) {
        val count = sites.count { npm.matches(it, filter) }
        if (always || count > 0) Chip(text, npm.filter == filter, count) { npm.filter = filter }
    }
    chip("全部", SiteFilter.All, always = true)
    chip("运行中", SiteFilter.Running)
    chip("已停用", SiteFilter.Stopped)
    chip("出错", SiteFilter.Failed)
    if (sites.map { it.kind }.distinct().size > 1) SiteKind.entries.forEach { chip(it.short, SiteFilter.Kind(it)) }
}

// ---------- 站点 ----------

@Composable
private fun SitePage(model: AppModel, npm: NpmModel, key: String, onBack: () -> Unit) {
    val panel = model.panel
    val site = npm.site(key)
    val openUrl = rememberOpenUrl(model)
    var stopping by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val busy = remember { mutableStateOf(false) }
    PageFrame(site?.kind?.label ?: "站点", onBack, action = if (site == null) null else ({ RoundButton(Glyph.Edit, "编辑") { panel.go("edit", key) } })) {
        if (site == null) {
            item { if (npm.sites == null) npm.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() else EmptyState("这个站点已被删除") }
            return@PageFrame
        }
        val own = npm.isOwn(site)
        block(14.dp) {
            val state = siteState(site)
            LeadCard(siteIcon(site.kind), Hue.PURPLE, site.title, site.failure ?: state.first, if (site.failure != null) palette.danger else palette.text3)
        }
        if (site.domains.size > 1) block(12.dp) { Facts("全部域名", site.domains.map { Fact(it, "") }) }
        block { Facts("转发", forwardFacts(npm, site)) }
        if (site.kind != SiteKind.DEAD || site.certificateId > 0) block { Facts("HTTPS", secureFacts(model, npm, site)) }
        if (site.raw.optJSONArray("locations").let { it != null && it.length() > 0 }) block {
            Facts("自定义路径", site.raw.optJSONArray("locations")!!.objects().map { Fact(it.text("path").orEmpty(), "${it.text("forward_host")}:${it.optInt("forward_port")}") })
        }
        block {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    site.url?.let { AppButton("打开网站", Modifier.weight(1f), ButtonKind.PLAIN, Glyph.Outside) { openUrl(it) } }
                    if (site.enabled) AppButton("停用", Modifier.weight(1f), if (own) ButtonKind.PLAIN else ButtonKind.DANGER, enabled = !own) { stopping = true }
                    else Box(Modifier.weight(1f)) { SubmitButton("启用", busy = busy) { panel.send("POST", "nginx/$key/enable", done = "已启用 ${site.title}") } }
                }
                if (own) Label("App 正通过这个站点连接服务器，停用后就没法再从手机上恢复。", Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3, lines = 3)
            }
        }
        block {
            Group {
                val log = logTarget(site)
                SettingRow("访问日志", Glyph.File, go = Go.NEXT) { panel.go("log", "$log/access") }
                Divider()
                SettingRow("错误日志", Glyph.Alert, go = Go.NEXT) { panel.go("log", "$log/error") }
                if (!own) {
                    Divider()
                    SettingRow("删除", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true }
                }
            }
        }
    }
    if (site != null && stopping) ConfirmDialog("停用 ${site.title}？", if (site.kind == SiteKind.STREAM) "停用后这个端口立刻连不上，配置会保留，随时可以重新启用。" else "停用后这个网址立刻打不开，配置会保留，随时可以重新启用。", "停用", { stopping = false }) {
        panel.send("POST", "nginx/$key/disable", done = "已停用 ${site.title}")
    }
    if (site != null && deleting) ConfirmDialog("删除 ${site.title}？", "会从 Nginx Proxy Manager 里一起删除，不能恢复。如果只是暂时不用，可以先停用。", "删除", { deleting = false }) {
        panel.send("DELETE", "nginx/$key", done = "已删除 ${site.title}").also { if (it == null) onBack() }
    }
}

private fun logTarget(site: Site) = when (site.kind) {
    SiteKind.PROXY -> "proxy"
    SiteKind.REDIRECT -> "redirection"
    SiteKind.STREAM -> "stream"
    SiteKind.DEAD -> "dead"
} + "/${site.id}"

private fun yes(value: Boolean, on: String = "开", off: String = "关") = if (value) on else off

@Composable
private fun forwardFacts(npm: NpmModel, site: Site): List<Fact> {
    val raw = site.raw
    return when (site.kind) {
        SiteKind.PROXY -> listOf(
            Fact("转发到", "${raw.text("forward_scheme")}://${site.target}"),
            Fact("WebSocket", yes(raw.on("allow_websocket_upgrade"), "支持", "不支持")),
            Fact("访问限制", npm.accessName(site.accessListId)),
        )
        SiteKind.REDIRECT -> listOf(
            Fact("跳转到", raw.text("forward_domain_name").orEmpty()),
            Fact("状态码", "${raw.optInt("forward_http_code")}"),
            Fact("保留路径", yes(raw.on("preserve_path"), "是", "否")),
        )
        SiteKind.STREAM -> listOf(
            Fact("转发到", site.target),
            Fact("协议", listOfNotNull(if (raw.on("tcp_forwarding")) "TCP" else null, if (raw.on("udp_forwarding")) "UDP" else null).joinToString("、")),
        )
        SiteKind.DEAD -> listOf(Fact("内容", "404 页面"))
    }
}

@Composable
private fun secureFacts(model: AppModel, npm: NpmModel, site: Site): List<Fact> {
    if (site.certificateId == 0) return listOf(Fact("证书", "没有使用", palette.text3))
    val cert = npm.cert(site.certificateId)
    val open = cert?.let { { model.panel.go("certificates", "${it.id}") } }
    return listOfNotNull(
        Fact("证书", cert?.title ?: "已设置", onClick = open),
        cert?.let { Fact("到期时间", "${dateText(it.expires)}，${leftText(it)}", leftColor(it)) },
        if (site.kind == SiteKind.STREAM) null else Fact("强制 HTTPS", yes(site.raw.on("ssl_forced"))),
        if (site.kind == SiteKind.STREAM) null else Fact("HTTP/2", yes(site.raw.on("http2_support"))),
    )
}

// ---------- 证书 ----------

private const val WARN_DAYS = 14

private fun leftText(cert: Cert): String {
    val days = cert.daysLeft() ?: return "时间未知"
    return if (days < 0) "已过期" else if (days == 0L) "今天到期" else "还剩 $days 天"
}

@Composable
private fun leftColor(cert: Cert) = when (cert.daysLeft() ?: 999) {
    in Long.MIN_VALUE..3L -> palette.danger
    in 4L..WARN_DAYS.toLong() -> palette.warning
    else -> null
}

@Composable
private fun CertsPage(model: AppModel, npm: NpmModel, onBack: () -> Unit) {
    val panel = model.panel
    PageFrame("证书", onBack, action = { RoundButton(Glyph.Plus, "新增证书") { panel.go("new-certificate") } }) {
        if (npm.certs.isEmpty()) {
            item { EmptyState("还没有证书", "可以申请免费的 Let's Encrypt 证书，或上传自己的。", "新增证书") { panel.go("new-certificate") } }
            return@PageFrame
        }
        val due = npm.certs.filter { (it.daysLeft() ?: 999) <= WARN_DAYS }
        val rest = npm.certs - due.toSet()
        fun section(title: String, certs: List<Cert>, note: String? = null, top: Int = 20) {
            if (certs.isNotEmpty()) block(top.dp) {
                Group(title, note) {
                    certs.forEachIndexed { index, cert ->
                        if (index > 0) Divider(14.dp)
                        val color = leftColor(cert)
                        SettingRow(cert.title, note = "${dateText(cert.expires)}到期", value = if (color != null) leftText(cert) else "${cert.daysLeft() ?: "—"} 天", valueColor = color ?: palette.text2, go = Go.NEXT) { panel.go("certificates", "${cert.id}") }
                    }
                }
            }
        }
        section("需要处理", due, "Nginx Proxy Manager 平时会自动续期，这里显示快到期，多半是自动续期没有成功。自己上传的证书要换新的。", 14)
        section("自动续期", rest.filter { it.automatic }, top = if (due.isEmpty()) 14 else 20)
        section("自己上传的", rest.filter { !it.automatic })
    }
}

@Composable
private fun CertPage(model: AppModel, npm: NpmModel, id: Int, onBack: () -> Unit) {
    val panel = model.panel
    val cert = npm.cert(id)
    var deleting by remember { mutableStateOf(false) }
    PageFrame("证书", onBack) {
        if (cert == null) {
            item { if (npm.sites == null) npm.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() else EmptyState("这张证书已被删除") }
            return@PageFrame
        }
        val used = npm.usedBy(cert)
        block(14.dp) { LeadCard(Glyph.Lock, Hue.PURPLE, cert.title, "${dateText(cert.expires)}到期，${leftText(cert)}", leftColor(cert) ?: palette.text3) }
        block(12.dp) {
            val meta = cert.raw.optJSONObject("meta") ?: JSONObject()
            Facts(null, listOfNotNull(
                Fact("来源", if (cert.automatic) "Let's Encrypt" else "自己上传"),
                if (cert.automatic) Fact("验证方式", if (meta.on("dns_challenge")) "DNS（${meta.text("dns_provider").orEmpty()}）" else "HTTP") else null,
            ))
        }
        if (cert.domains.isNotEmpty()) block { Facts("域名", cert.domains.map { Fact(it, "") }) }
        block {
            if (used.isEmpty()) Group("用在") { SettingRow("还没有站点使用") }
            else Facts("用在", used.map { site -> Fact(site.title, site.kind.label, palette.text2) { panel.go(site.kind.path, "${site.id}") } })
        }
        if (cert.automatic) block {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SubmitButton("立即续期") { panel.send("POST", "nginx/certificates/$id/renew", done = "续期成功") }
                Label("可能要一两分钟，完成前请留在这个页面。", Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3)
            }
        } else block { UploadForm(model, "换成新的证书", id) {} }
        block {
            Group(note = if (used.isEmpty()) null else "先让上面的站点改用其他证书，再删除。") {
                SettingRow("删除证书", Glyph.Trash, tint = palette.danger, enabled = used.isEmpty(), feel = Feel.HEAVY) { deleting = true }
            }
        }
    }
    if (cert != null && deleting) ConfirmDialog("删除 ${cert.title}？", "会从 Nginx Proxy Manager 里一起删除，不能恢复。", "删除", { deleting = false }) {
        panel.send("DELETE", "nginx/certificates/$id", done = "已删除证书").also { if (it == null) onBack() }
    }
}

// ---------- 更多 ----------

@Composable
private fun MorePage(model: AppModel, onBack: () -> Unit) = PageFrame("更多", onBack) {
    val panel = model.panel
    block(14.dp) {
        Group {
            SettingRow("用户和权限", Glyph.User, go = Go.NEXT) { panel.go("users") }
            Divider()
            SettingRow("默认站点", Glyph.Home, note = "用没有配置的域名访问时显示什么", go = Go.NEXT) { panel.go("default-site") }
        }
    }
    block {
        Group("日志") {
            SettingRow("操作日志", Glyph.History, note = "谁在什么时候改了什么", go = Go.NEXT) { panel.go("audit-log") }
            Divider()
            SettingRow("运行日志", Glyph.File, go = Go.NEXT) { panel.go("log", "system") }
            Divider()
            SettingRow("证书申请日志", Glyph.Lock, go = Go.NEXT) { panel.go("log", "letsencrypt") }
        }
    }
}

@Composable
private fun AuditPage(model: AppModel, onBack: () -> Unit) {
    val load = rememberLoad(model.panel.version) { (model.panel.read("audit-log", mapOf("expand" to "user")) as? JSONArray)?.objects().orEmpty().take(200) }
    PageFrame("操作日志", onBack) {
        loaded(load) { entries ->
            if (entries.isEmpty()) item { EmptyState("还没有操作日志") } else block(14.dp) {
                Group(note = "显示最近 ${entries.size} 条。") {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Divider(14.dp)
                        val who = entry.optJSONObject("user")?.let { it.text("nickname")?.ifBlank { null } ?: it.text("name") }.orEmpty()
                        SettingRow(auditTitle(entry), note = listOf(auditTarget(entry), who).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }, value = shortTime(parseTime(entry.text("created_on"), ZoneOffset.UTC)))
                    }
                }
            }
        }
    }
}

/** [target] 为 system、letsencrypt，或“站点类型/编号/access 或 error”。 */
@Composable
private fun LogPage(model: AppModel, target: String, onBack: () -> Unit) {
    val parts = target.split('/')
    val query = if (parts.size == 1) mapOf("type" to target, "lines" to "300") else mapOf("type" to "host", "host_type" to parts[0], "host_id" to parts[1], "channel" to parts[2], "lines" to "300")
    val load = rememberLoad(target, model.panel.version) { (model.panel.read("logs/tail", query) as? JSONObject)?.strings("lines").orEmpty() }
    val title = when (parts.last()) {
        "system" -> "运行日志"
        "letsencrypt" -> "证书申请日志"
        "access" -> "访问日志"
        else -> "错误日志"
    }
    PageFrame(title, onBack, action = { RoundButton(Glyph.Sync, "刷新", onClick = load::again) }) {
        if (load.data == null && load.error != null) item { EmptyState("读不到日志", "${load.error}\n旧版 Nginx Proxy Manager 没有这个功能，更新后才能查看。", "重试", load::again) }
        else loaded(load) { lines ->
            if (lines.isEmpty()) item { EmptyState("还没有日志") } else block(14.dp) {
                Card(padding = CardPadding) {
                    SelectionContainer {
                        // 新的在前，一打开就能看到。
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { lines.asReversed().forEach { Label(it, Type.facts.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp), color = palette.text2, lines = 12) } }
                    }
                }
            }
        }
    }
}

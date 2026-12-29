package com.norhaven.app.ui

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
import com.norhaven.app.AppModel
import com.norhaven.app.NpmModel
import com.norhaven.app.SiteFilter
import com.norhaven.app.Spot
import com.norhaven.app.data.Cert
import com.norhaven.app.data.Site
import com.norhaven.app.data.SiteKind
import com.norhaven.app.data.auditTarget
import com.norhaven.app.data.auditTitle
import com.norhaven.app.data.dateText
import com.norhaven.app.data.objects
import com.norhaven.app.data.on
import com.norhaven.app.data.parseTime
import com.norhaven.app.data.shortTime
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONObject

/** Nginx Proxy Manager 的下级页面。 */
@Composable
fun NpmPage(model: AppModel, spot: Spot) {
    val panel = model.panel
    val npm = panel.npm
    val back = panel::back
    val id = spot.id
    when (spot.page) {
        "certificates" -> CertPage(model, npm, id?.toIntOrNull() ?: 0, back)
        "new-certificate" -> CertForm(model, back)
        "edit" -> SiteForm(model, npm, id.orEmpty(), back)
        "access-lists" -> AccessForm(model, npm, id.orEmpty(), back)
        "users" -> if (id == null) UsersPage(model, back) else UserForm(model, id, back)
        "default-site" -> DefaultSitePage(model, back)
        "audit-log" -> AuditPage(model, back)
        "log" -> LogPage(model, id.orEmpty(), back)
        else -> SitePage(model, npm, "${spot.page}/$id", back)
    }
}

// ---------- 站点列表 ----------

/** 反向代理的首页：几个站点、要处理的、最近改了什么，下面是全部站点。 */
@Composable
fun SitesPage(root: Root, npm: NpmModel) {
    val panel = root.model.panel
    val audit = rememberLoad(panel.service?.id, panel.version) { (panel.read("audit-log", mapOf("expand" to "user")) as? JSONArray)?.objects().orEmpty().take(2) }
    RootPage(root) {
        if (!state(npm.sites != null, npm.error, panel)) return@RootPage
        val sites = npm.sites.orEmpty()
        if (sites.isEmpty()) {
            item { EmptyState("还没有站点", "点右下角的加号，添加第一个代理站点。") }
            return@RootPage
        }
        if (npm.keyword.isBlank()) {
            val broken = sites.filter { it.enabled && it.failure != null }
            val due = npm.dueCerts
            item(key = "head") {
                Headline("${sites.size} 个站点") {
                    val facts = listOfNotNull(if (broken.isNotEmpty()) "${broken.size} 个出错" to palette.danger else null, if (due.isNotEmpty()) "${due.size} 张证书快到期" to palette.warning else null)
                    FactLine(*facts.ifEmpty { listOf("全部运行正常" to palette.text3) }.toTypedArray())
                }
            }
            item(key = "figures") {
                InCard { Figures(Figure("${sites.count { it.running }}", "运行中"), Figure("${sites.count { !it.enabled }}", "已停用"), Figure("${broken.size}", "出错", color = palette.danger.takeIf { broken.isNotEmpty() })) }
            }
            if (broken.isNotEmpty() || due.isNotEmpty()) item(key = "todo") {
                InCard {
                    CardHead("需要处理", "${broken.size + due.size}")
                    broken.forEach { site ->
                        Divider(14.dp)
                        CardRow(site.title, reasonOf(site), { IconTile(siteIcon(site.kind), Hue.PURPLE, 34.dp, palette.danger) }, onClick = { panel.go(site.kind.path, "${site.id}") }) {
                            AppButton("修改", compact = true, description = "修改 ${site.title}") { panel.go("edit", site.key) }
                        }
                    }
                    due.forEach { cert ->
                        Divider(14.dp)
                        val note = leftText(cert) + if (cert.automatic) "，自动续期可能没成功" else "，要换新的"
                        val open = { panel.go("certificates", "${cert.id}") }
                        CardRow(cert.title, note, { IconTile(Glyph.Lock, Hue.PURPLE, 34.dp, palette.warning) }, onClick = open) {
                            AppButton(if (cert.automatic) "续期" else "更换", compact = true, description = "续期 ${cert.title}", onClick = open)
                        }
                    }
                }
            }
            // 受限账号看不到操作日志，这时不显示。
            val recent = audit.data.orEmpty()
            if (recent.isNotEmpty()) item(key = "audit") {
                InCard {
                    CardHead("最近改动", "全部") { panel.go("audit-log") }
                    recent.forEach { entry ->
                        Divider(14.dp)
                        CardRow(listOf(auditTitle(entry), auditTarget(entry)).filter { it.isNotEmpty() }.joinToString(" "), listOf(auditWho(entry), shortTime(parseTime(entry.text("created_on"), ZoneOffset.UTC))).filter { it.isNotEmpty() }.joinToString(" · "))
                    }
                }
            }
        }
        item(key = "chips") { SiteChips(npm, sites) }
        val shown = npm.shown
        if (shown.isEmpty()) item { EmptyState("没有找到站点") }
        val kinds = shown.groupBy { it.kind }
        kinds.entries.forEachIndexed { index, (kind, list) ->
            block(if (index == 0) 12.dp else 20.dp) {
                Group(if (kinds.size > 1) kind.label else null) {
                    list.forEachIndexed { at, site ->
                        if (at > 0) Divider(14.dp)
                        val state = siteState(site)
                        val failed = site.enabled && site.failure != null
                        // 出错的直接写原因，不用点进去看。
                        SettingRow(
                            site.title, note = if (failed) reasonOf(site) else site.target, noteColor = if (failed) palette.danger else null,
                            value = if (site.running) null else state.first, valueColor = if (failed) palette.danger else palette.text3, dot = state.second, go = Go.NEXT,
                        ) { panel.go(site.kind.path, "${site.id}") }
                    }
                }
            }
        }
    }
}

private fun reasonOf(site: Site): String = site.failure?.lines()?.firstOrNull { it.isNotBlank() }?.trim() ?: site.target

private fun auditWho(entry: JSONObject) = entry.optJSONObject("user")?.let { it.text("nickname")?.ifBlank { null } ?: it.text("name") }.orEmpty()

/** 选择新增哪种站点。 */
@Composable
fun NewSiteSheet(model: AppModel, onDismiss: () -> Unit) = Sheet("新增站点", onDismiss) {
    Card(radius = 16.dp) {
        SiteKind.entries.forEachIndexed { index, kind ->
            if (index > 0) Divider()
            SettingRow(kind.label, siteIcon(kind), note = siteNote(kind)) {
                onDismiss()
                model.panel.go("edit", "${kind.path}/new")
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
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(8.dp),
) {
    @Composable
    fun chip(text: String, filter: SiteFilter, always: Boolean = false) {
        val count = sites.count { npm.matches(it, filter) }
        if (always || count > 0) Chip(text, npm.filter == filter, count, palette.card) { npm.filter = filter }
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

/** 快到期或已过期，需要留意的证书。 */
val NpmModel.dueCerts get() = certs.filter { (it.daysLeft() ?: 999) <= WARN_DAYS }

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
fun CertsPage(root: Root, npm: NpmModel) {
    val panel = root.model.panel
    RootPage(root) {
        if (!state(npm.sites != null, npm.error, panel)) return@RootPage
        if (npm.certs.isEmpty()) {
            item { EmptyState("还没有证书", "可以申请免费的 Let's Encrypt 证书，或上传自己的。", "新增证书") { panel.go("new-certificate") } }
            return@RootPage
        }
        val due = npm.dueCerts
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

// ---------- 日志 ----------

@Composable
private fun AuditPage(model: AppModel, onBack: () -> Unit) {
    val load = rememberLoad(model.panel.version) { (model.panel.read("audit-log", mapOf("expand" to "user")) as? JSONArray)?.objects().orEmpty().take(200) }
    PageFrame("操作日志", onBack) {
        loaded(load) { entries ->
            if (entries.isEmpty()) item { EmptyState("还没有操作日志") } else block(14.dp) {
                Group(note = "显示最近 ${entries.size} 条。") {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Divider(14.dp)
                        SettingRow(auditTitle(entry), note = listOf(auditTarget(entry), auditWho(entry)).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }, value = shortTime(parseTime(entry.text("created_on"), ZoneOffset.UTC)))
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

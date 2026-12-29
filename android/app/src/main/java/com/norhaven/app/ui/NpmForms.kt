package com.norhaven.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.NpmModel
import com.norhaven.app.data.SiteKind
import com.norhaven.app.data.objects
import com.norhaven.app.data.on
import com.norhaven.app.data.only
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import com.norhaven.app.domainText
import com.norhaven.app.splitDomains
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val SECURE = arrayOf("certificate_id", "ssl_forced", "http2_support", "hsts_enabled", "hsts_subdomains")

/** 各种站点能修改的字段；多带字段会被服务拒绝。 */
private fun fields(kind: SiteKind): Array<String> = when (kind) {
    SiteKind.PROXY -> arrayOf(
        "domain_names", "forward_scheme", "forward_host", "forward_port", "access_list_id", "caching_enabled", "block_exploits", "allow_websocket_upgrade",
        "advanced_config", "locations", "meta", "trust_forwarded_proto", *SECURE,
    )
    SiteKind.REDIRECT -> arrayOf("domain_names", "forward_scheme", "forward_http_code", "forward_domain_name", "preserve_path", "block_exploits", "advanced_config", "meta", *SECURE)
    SiteKind.STREAM -> arrayOf("incoming_port", "forwarding_host", "forwarding_port", "tcp_forwarding", "udp_forwarding", "certificate_id", "meta")
    SiteKind.DEAD -> arrayOf("domain_names", "advanced_config", "meta", *SECURE)
}

private fun blank(kind: SiteKind): JSONObject = JSONObject().put("certificate_id", 0).put("meta", JSONObject()).apply {
    if (kind != SiteKind.STREAM) SECURE.drop(1).forEach { put(it, false) }
    if (kind != SiteKind.STREAM) put("domain_names", JSONArray()).put("advanced_config", "")
    when (kind) {
        SiteKind.PROXY -> put("forward_scheme", "http").put("access_list_id", 0).put("caching_enabled", false).put("block_exploits", true).put("allow_websocket_upgrade", true).put("locations", JSONArray())
        SiteKind.REDIRECT -> put("forward_scheme", "auto").put("forward_http_code", 301).put("preserve_path", true).put("block_exploits", true)
        SiteKind.STREAM -> put("tcp_forwarding", true).put("udp_forwarding", false)
        SiteKind.DEAD -> Unit
    }
}

private fun validPort(value: Int?) = value != null && value in 1..65535

/** 新增或修改站点；[key] 为“类型/编号”，新增时编号是 new。 */
@Composable
fun SiteForm(model: AppModel, npm: NpmModel, key: String, onBack: () -> Unit) {
    val panel = model.panel
    val kind = SiteKind.entries.first { it.path == key.substringBefore('/') }
    val old = npm.site(key)
    val draft = rememberDraft(key) {
        val start = old?.raw?.only(*fields(kind)) ?: blank(kind)
        // 后来版本才有的选项，新增时按服务里已有的站点判断。
        if (old == null && kind == SiteKind.PROXY && npm.supports("trust_forwarded_proto")) start.put("trust_forwarded_proto", false)
        start.put("domains", domainText(start))
    }
    var editing by remember { mutableStateOf<Int?>(null) }
    val own = old != null && npm.isOwn(old)

    /** 整理成要提交的内容；有问题时返回说明。 */
    fun build(): Pair<JSONObject?, String?> {
        val body = draft.json().only(*fields(kind))
        if (kind != SiteKind.STREAM) {
            val domains = splitDomains(draft.text("domains"))
            if (domains.isEmpty()) return null to "请填写域名"
            body.put("domain_names", JSONArray(domains))
        }
        val ports = when (kind) {
            SiteKind.PROXY -> listOf("forward_port")
            SiteKind.STREAM -> listOf("incoming_port", "forwarding_port")
            else -> emptyList()
        }
        for (name in ports) {
            val port = draft.number(name)
            if (!validPort(port)) return null to "端口要在 1 到 65535 之间"
            body.put(name, port)
        }
        for (name in listOf("forward_host", "forwarding_host", "forward_domain_name")) if (name in fields(kind)) {
            if (draft.text(name).isBlank()) return null to "请填写转发到哪里"
            body.put(name, draft.text(name).trim())
        }
        if (kind == SiteKind.STREAM && !draft.on("tcp_forwarding") && !draft.on("udp_forwarding")) return null to "TCP 和 UDP 至少选一个"
        // 没有证书时，和 HTTPS 有关的选项都不生效。
        if (draft.text("certificate_id") == "0") SECURE.drop(1).forEach { if (body.has(it)) body.put(it, false) }
        // 运行状态由服务自己维护，不提交。
        body.put("meta", if (draft.text("certificate_id") == "new") JSONObject().put("dns_challenge", false) else JSONObject())
        return body to null
    }

    PageFrame(if (old == null) "新增${kind.label}" else "编辑", onBack) {
        if (own) block(14.dp) { Label("App 正通过这个站点连接服务器，域名、转发地址、访问控制和证书不能在手机上随意改动，请在网页上操作。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.warning, lines = 4) }
        block(14.dp) {
            Form {
                if (kind != SiteKind.STREAM) draft.Long("域名", "domains", "blog.example.com\n多个域名每行一个", height = 66.dp)
                when (kind) {
                    SiteKind.PROXY -> ForwardFields(draft)
                    SiteKind.REDIRECT -> {
                        draft.Text("跳转到", "forward_domain_name", "www.example.com", KeyboardType.Uri)
                        FieldGroup("协议") { Segments(listOf("auto" to "自动", "https" to "https", "http" to "http"), draft.text("forward_scheme")) { draft["forward_scheme"] = it } }
                        Choose("状态码", REDIRECTS, draft.text("forward_http_code")) { draft["forward_http_code"] = it.toInt() }
                    }
                    SiteKind.STREAM -> {
                        draft.Text("对外端口", "incoming_port", "例如 2222", KeyboardType.Number, max = 5)
                        draft.Text("转发到", "forwarding_host", "10.0.0.2", KeyboardType.Uri)
                        draft.Text("目标端口", "forwarding_port", "例如 22", KeyboardType.Number, max = 5)
                    }
                    SiteKind.DEAD -> Unit
                }
            }
        }
        if (kind == SiteKind.PROXY) block(12.dp) {
            val access = listOf("0" to "公开") + npm.lists.map { "${it.optInt("id")}" to it.text("name").orEmpty() }
            Options(null, null,
                { ChooseRow("访问限制", access, draft.text("access_list_id"), Glyph.Shield) { draft["access_list_id"] = it.toInt() } },
                { draft.Switch("支持 WebSocket", "allow_websocket_upgrade") },
                { draft.Switch("拦截常见攻击", "block_exploits") },
                { draft.Switch("缓存静态文件", "caching_enabled") },
            )
        }
        if (kind == SiteKind.REDIRECT) block(12.dp) { Options(null, null, { draft.Switch("保留原来的路径", "preserve_path") }, { draft.Switch("拦截常见攻击", "block_exploits") }) }
        if (kind == SiteKind.STREAM) block(12.dp) { Options(null, null, { draft.Switch("TCP", "tcp_forwarding") }, { draft.Switch("UDP", "udp_forwarding") }) }
        block { SecureFields(draft, npm, kind) }
        if (kind == SiteKind.PROXY) block { Locations(draft) { editing = it } }
        if (kind != SiteKind.STREAM) block { Form("直接写进 Nginx 的配置，写错会让这个站点打不开。") { draft.Long("高级配置", "advanced_config", "可以留空", code = true) } }
        block {
            SubmitButton("保存", onDone = {}) {
                val (body, problem) = build()
                if (body == null) return@SubmitButton problem
                var created: JSONObject? = null
                val error = if (old == null) panel.send("POST", "nginx/${kind.path}", body, "已新增") { created = it as? JSONObject }
                else panel.send("PUT", "nginx/$key", body, "已保存") { created = it as? JSONObject }
                // 配置有错时服务仍会保存，回到详情页能看到原因。
                if (error == null) created?.optInt("id")?.takeIf { old == null && it > 0 }?.let { npm.load(); panel.swap(kind.path, "$it") } ?: onBack()
                error
            }
        }
    }
    editing?.let { index -> LocationSheet(draft, index) { editing = null } }
}

private val REDIRECTS = listOf("301" to "301 永久跳转", "302" to "302 临时跳转", "303" to "303 查看其他", "307" to "307 临时，保留请求方式", "308" to "308 永久，保留请求方式", "300" to "300 多种选择")

@Composable
private fun ForwardFields(draft: Draft) {
    FieldGroup("协议") { Segments(listOf("http" to "http", "https" to "https"), draft.text("forward_scheme")) { draft["forward_scheme"] = it } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1.7f)) { draft.Text("转发到", "forward_host", "10.0.0.2", KeyboardType.Uri) }
        Column(Modifier.weight(1f)) { draft.Text("端口", "forward_port", "8080", KeyboardType.Number, max = 5) }
    }
}

@Composable
private fun SecureFields(draft: Draft, npm: NpmModel, kind: SiteKind) {
    val stream = kind == SiteKind.STREAM
    val certs = listOf("0" to "不使用") + (if (stream) emptyList() else listOf("new" to "申请新的（Let's Encrypt）")) + npm.certs.map { "${it.id}" to it.title }
    val chosen = draft.text("certificate_id").ifEmpty { "0" }
    val on = chosen != "0"
    Options(
        "HTTPS", if (chosen == "new") "保存时会申请证书，可能要一两分钟。域名要先解析到这台服务器，并能从公网访问 80 端口。申请即表示同意 Let's Encrypt 的服务条款。需要 DNS 验证时，请先到“证书”里申请。" else null,
        { ChooseRow("证书", certs, chosen, Glyph.Lock) { draft["certificate_id"] = if (it == "new") it else it.toInt() } },
        if (on && !stream) ({ draft.Switch("强制 HTTPS", "ssl_forced") }) else null,
        if (on && !stream) ({ draft.Switch("HTTP/2", "http2_support") }) else null,
        if (on && !stream) ({ draft.Switch("HSTS", "hsts_enabled", "浏览器会记住只用 HTTPS 访问", draft.on("ssl_forced")) }) else null,
        if (on && !stream && draft.on("hsts_enabled")) ({ draft.Switch("HSTS 包含子域名", "hsts_subdomains") }) else null,
        if (on && draft["trust_forwarded_proto"] != null) ({ draft.Switch("信任上层代理的协议", "trust_forwarded_proto", "前面还有一层代理时打开") }) else null,
    )
}

@Composable
private fun Locations(draft: Draft, onEdit: (Int) -> Unit) = Group("自定义路径", "让某个路径转发到别的服务，例如 /api。") {
    draft.list("locations").forEachIndexed { index, one ->
        SettingRow(one.text("path").orEmpty(), note = "${one.text("forward_scheme")}://${one.text("forward_host")}:${one.optInt("forward_port")}", go = Go.NEXT) { onEdit(index) }
        Divider(14.dp)
    }
    SettingRow("添加路径", Glyph.Plus) { onEdit(-1) }
}

@Composable
private fun LocationSheet(draft: Draft, index: Int, onDismiss: () -> Unit) = FormSheet(if (index < 0) "添加路径" else "修改路径", onDismiss) { _ ->
    val all = draft.list("locations")
    val one = rememberDraft(index) { all.getOrNull(index) ?: JSONObject().put("path", "").put("forward_scheme", "http").put("advanced_config", "") }
    fun save(list: List<JSONObject>) {
        draft["locations"] = JSONArray(list)
        onDismiss()
    }
    one.Text("路径", "path", "/api")
    ForwardFields(one)
    one.Long("高级配置", "advanced_config", "可以留空", code = true, height = 80.dp)
    SubmitButton("确定") {
        val port = one.number("forward_port")
        when {
            one.text("path").isBlank() -> "请填写路径"
            one.text("forward_host").isBlank() -> "请填写转发到哪里"
            !validPort(port) -> "端口要在 1 到 65535 之间"
            else -> null.also {
                val body = one.json().put("path", one.text("path").trim()).put("forward_host", one.text("forward_host").trim()).put("forward_port", port)
                save(if (index < 0) all + body else all.mapIndexed { at, item -> if (at == index) body else item })
            }
        }
    }
    if (index >= 0) AppButton("删除这个路径", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash) { save(all.filterIndexed { at, _ -> at != index }) }
}

// ---------- 证书 ----------

/** 申请或上传证书。 */
@Composable
fun CertForm(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    var way by remember { mutableStateOf("http") }
    val draft = rememberDraft { JSONObject().put("key_type", "ecdsa") }
    val providers = rememberLoad { (panel.read("nginx/certificates/dns-providers") as? JSONArray)?.objects().orEmpty() }
    PageFrame("新增证书", onBack) {
        block(14.dp) { Segments(listOf("http" to "HTTP 验证", "dns" to "DNS 验证", "upload" to "自己上传"), way) { way = it } }
        if (way == "upload") {
            block(12.dp) { UploadForm(model, "上传证书", null, onBack) }
            return@PageFrame
        }
        block(12.dp) {
            Form(
                if (way == "http") "域名要先解析到这台服务器，并能从公网访问 80 端口。申请即表示同意 Let's Encrypt 的服务条款。"
                else "通过域名服务商的 API 验证，可以申请 *.example.com。密钥只交给 Nginx Proxy Manager 保存。申请即表示同意 Let's Encrypt 的服务条款。",
            ) {
                draft.Long("域名", "domains", if (way == "http") "blog.example.com\n多个域名每行一个" else "*.example.com\nexample.com", height = 66.dp)
                if (way == "dns") {
                    val known = providers.data.orEmpty()
                    // 旧版没有服务商列表，只能手动填写。
                    if (known.isEmpty()) draft.Text("域名服务商", "dns_provider", "例如 cloudflare")
                    else Choose("域名服务商", known.map { it.text("id").orEmpty() to it.text("name").orEmpty() }, draft.text("dns_provider"), Glyph.Globe) { picked ->
                        draft["dns_provider"] = picked
                        draft["dns_provider_credentials"] = known.first { it.text("id") == picked }.text("credentials").orEmpty()
                    }
                    draft.Long("API 密钥", "dns_provider_credentials", "按服务商要求的格式填写", code = true)
                    draft.Text("等待生效的秒数", "propagation_seconds", "默认", KeyboardType.Number, max = 4)
                }
                FieldGroup("密钥类型") { Segments(listOf("ecdsa" to "ECDSA", "rsa" to "RSA"), draft.text("key_type")) { draft["key_type"] = it } }
            }
        }
        block {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 换了验证方式后，上一次的错误说明不再适用。
                key(way) { SubmitButton("申请证书", onDone = onBack) {
                    val domains = splitDomains(draft.text("domains"))
                    val dns = way == "dns"
                    val meta = JSONObject().put("dns_challenge", dns).put("key_type", draft.text("key_type"))
                    if (dns) meta.put("dns_provider", draft.text("dns_provider").trim()).put("dns_provider_credentials", draft.text("dns_provider_credentials"))
                    if (dns) draft.number("propagation_seconds")?.let { meta.put("propagation_seconds", it) }
                    when {
                        domains.isEmpty() -> "请填写域名"
                        !dns && domains.any { it.startsWith("*") } -> "带 * 的域名只能用 DNS 验证"
                        dns && draft.text("dns_provider").isBlank() -> "请选择域名服务商"
                        else -> panel.send("POST", "nginx/certificates", JSONObject().put("provider", "letsencrypt").put("domain_names", JSONArray(domains)).put("meta", meta), "证书已签发")
                    }
                } }
                Label("可能要一两分钟，完成前请留在这个页面。", Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3)
            }
        }
    }
}

/** 上传证书文件；[id] 为空时新建一张。 */
@Composable
fun UploadForm(model: AppModel, title: String, id: Int?, onDone: () -> Unit) {
    val panel = model.panel
    val draft = remember { Draft(JSONObject()) }
    Form("只支持 PEM 格式，私钥不能带密码。") {
        if (id == null) draft.Text("名称", "nice_name", "例如 内网证书")
        draft.PemField("证书", "certificate")
        draft.PemField("私钥", "certificate_key")
        draft.PemField("中间证书（可选）", "intermediate_certificate")
        SubmitButton(title, onDone = onDone) {
            val files = draft.json().only("certificate", "certificate_key", "intermediate_certificate")
            when {
                id == null && draft.text("nice_name").isBlank() -> "请填写名称"
                draft.text("certificate").isBlank() || draft.text("certificate_key").isBlank() -> "请选择证书和私钥"
                id != null -> panel.send("POST", "nginx/certificates/$id/upload", files, "已换成新的证书")
                else -> {
                    // 先检查文件，避免留下一张空的证书。
                    var made = 0
                    panel.send("POST", "nginx/certificates/validate", files)
                        ?: panel.send("POST", "nginx/certificates", JSONObject().put("provider", "other").put("nice_name", draft.text("nice_name").trim())) { made = (it as? JSONObject)?.optInt("id") ?: 0 }
                        ?: panel.send("POST", "nginx/certificates/$made/upload", files, "已上传").also { if (it != null) panel.send("DELETE", "nginx/certificates/$made") }
                }
            }
        }
    }
}

/** 选择文件或直接粘贴 PEM 内容。 */
@Composable
private fun Draft.PemField(title: String, name: String) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(MAX_PEM + 1) } }.getOrNull()
            problem = when {
                text == null -> "读不到这个文件"
                text.size > MAX_PEM || "-----BEGIN" !in text.decodeToString() -> "这不是 PEM 格式的文件"
                else -> null
            }
            if (problem == null && text != null) this[name] = text.decodeToString()
        }
    }
    FieldGroup(title) {
        val value = text(name)
        PickField(if (value.isEmpty()) "选择文件" else "已选择，${value.lines().size} 行") { pick.launch(arrayOf("*/*")) }
        problem?.let { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger) }
    }
}

private const val MAX_PEM = 100_000

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val count = read(buffer)
        if (count < 0) break
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}

// ---------- 访问控制 ----------

@Composable
fun AccessPage(root: Root, npm: NpmModel) {
    val panel = root.model.panel
    RootPage(root) {
        if (!state(npm.sites != null, npm.error, panel)) return@RootPage
        if (npm.lists.isEmpty()) item { EmptyState("还没有访问控制", "可以给站点加上账号密码，或只允许某些 IP 访问。", "新增") { panel.go("access-lists", "new") } }
        else block(14.dp) {
            Group(note = "在站点的“访问限制”里选用。") {
                npm.lists.forEachIndexed { index, list ->
                    if (index > 0) Divider(14.dp)
                    val id = list.optInt("id")
                    val used = npm.sites.orEmpty().count { it.accessListId == id }
                    SettingRow(list.text("name").orEmpty(), note = "${list.objects("items").size} 个账号 · ${list.objects("clients").size} 条 IP 规则", value = if (used > 0) "$used 个站点" else "未使用", go = Go.NEXT) { panel.go("access-lists", "$id") }
                }
            }
        }
    }
}

@Composable
fun AccessForm(model: AppModel, npm: NpmModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val old = npm.lists.firstOrNull { "${it.optInt("id")}" == id }
    val draft = rememberDraft(id) { old?.only("name", "satisfy_any", "pass_auth", "items", "clients") ?: JSONObject().put("satisfy_any", false).put("pass_auth", false) }
    var user by remember { mutableStateOf<Int?>(null) }
    var client by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val used = npm.sites.orEmpty().filter { "${it.accessListId}" == id }
    PageFrame(if (old == null) "新增访问控制" else "编辑访问控制", onBack) {
        block(14.dp) { Form { draft.Text("名称", "name", "例如 仅自己") } }
        block {
            Group("账号密码") {
                draft.list("items").forEachIndexed { index, item ->
                    SettingRow(item.text("username").orEmpty(), value = if (item.text("password").isNullOrEmpty()) "密码不变" else "新密码", go = Go.NEXT) { user = index }
                    Divider(14.dp)
                }
                SettingRow("添加账号", Glyph.Plus) { user = -1 }
            }
        }
        block {
            Group("IP 规则", "从上往下匹配。只要有规则，没有列出的 IP 都会被拒绝。") {
                draft.list("clients").forEachIndexed { index, item ->
                    val allow = item.text("directive") == "allow"
                    SettingRow(item.text("address").orEmpty(), value = if (allow) "允许" else "拒绝", valueColor = if (allow) palette.good else palette.danger, go = Go.NEXT) { client = index }
                    Divider(14.dp)
                }
                SettingRow("添加规则", Glyph.Plus) { client = -1 }
            }
        }
        block {
            Options(null, null,
                { draft.Switch("满足一项就放行", "satisfy_any", "关闭时，账号密码和 IP 都要符合") },
                { draft.Switch("把账号传给后面的服务", "pass_auth") },
            )
        }
        block {
            SubmitButton("保存", onDone = onBack) {
                val body = draft.json().put("name", draft.text("name").trim())
                    .put("items", JSONArray(draft.list("items").map { JSONObject().put("username", it.text("username")).put("password", it.text("password").orEmpty()) }))
                    .put("clients", JSONArray(draft.list("clients").map { it.only("address", "directive") }))
                when {
                    draft.text("name").isBlank() -> "请填写名称"
                    draft.list("items").isEmpty() && draft.list("clients").isEmpty() -> "请至少添加一个账号或一条 IP 规则"
                    old == null -> panel.send("POST", "nginx/access-lists", body, "已新增")
                    else -> panel.send("PUT", "nginx/access-lists/$id", body, "已保存")
                }
            }
        }
        if (old != null) block { Group { SettingRow("删除", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true } } }
    }
    user?.let { index ->
        ItemSheet("账号", draft, "items", index, { user = null }, JSONObject().put("username", "").put("password", ""), { one ->
            one.Text("用户名", "username")
            one.Secret("密码", "password", if (index >= 0) "留空则不变" else "密码")
        }) { one ->
            if (one.text("username").isBlank() || ':' in one.text("username")) "用户名不能为空，也不能有冒号" else if (index < 0 && one.text("password").isEmpty()) "请填写密码" else null
        }
    }
    client?.let { index ->
        ItemSheet("IP 规则", draft, "clients", index, { client = null }, JSONObject().put("address", "").put("directive", "allow"), { one ->
            FieldGroup("处理方式") { Segments(listOf("allow" to "允许", "deny" to "拒绝"), one.text("directive")) { one["directive"] = it } }
            one.Text("IP 或网段", "address", "192.168.0.0/24，全部写 all")
        }) { one -> if (one.text("address").isBlank()) "请填写 IP 或网段" else null }
    }
    if (deleting) ConfirmDialog(
        "删除 ${old?.text("name")}？", if (used.isEmpty()) "没有站点在使用，删除后不能恢复。" else "${used.joinToString("、") { it.title }} 正在使用，删除后任何人都能访问。", "删除", { deleting = false },
    ) { panel.send("DELETE", "nginx/access-lists/$id", done = "已删除").also { if (it == null) onBack() } }
}

/** 修改列表里的一项；[index] 小于 0 时是添加。 */
@Composable
fun ItemSheet(title: String, draft: Draft, name: String, index: Int, onDismiss: () -> Unit, blank: JSONObject, fields: @Composable (Draft) -> Unit, check: (Draft) -> String?) =
    FormSheet(if (index < 0) "添加$title" else "修改$title", onDismiss) { _ ->
        val all = draft.list(name)
        val one = rememberDraft(index) { all.getOrNull(index) ?: blank }
        fields(one)
        SubmitButton("确定") {
            check(one) ?: null.also {
                val item = one.json()
                draft[name] = JSONArray(if (index < 0) all + item else all.mapIndexed { at, old -> if (at == index) item else old })
                onDismiss()
            }
        }
        if (index >= 0) AppButton("移除", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash) {
            draft[name] = JSONArray(all.filterIndexed { at, _ -> at != index })
            onDismiss()
        }
    }

// ---------- 用户 ----------

@Composable
fun UsersPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { (panel.read("users") as? JSONArray)?.objects().orEmpty() }
    PageFrame("用户和权限", onBack, action = { RoundButton(Glyph.Plus, "新增用户") { panel.go("users", "new") } }) {
        loaded(load) { users ->
            block(14.dp) {
                Group {
                    users.forEachIndexed { index, user ->
                        if (index > 0) Divider(14.dp)
                        val role = if (user.on("is_disabled")) "已停用" else if ("admin" in user.strings("roles")) "管理员" else "普通用户"
                        SettingRow(user.text("name").orEmpty(), note = user.text("email"), value = role, go = Go.NEXT) { panel.go("users", "${user.optInt("id")}") }
                    }
                }
            }
        }
    }
}

private val AREAS = listOf(
    "proxy_hosts" to "代理站点", "redirection_hosts" to "重定向", "dead_hosts" to "404 站点", "streams" to "端口转发", "access_lists" to "访问控制", "certificates" to "证书",
)

@Composable
fun UserForm(model: AppModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val fresh = id == "new"
    val load = rememberLoad(id) {
        if (fresh) JSONObject() to null
        else ((panel.read("users/$id", mapOf("expand" to "permissions")) as? JSONObject) ?: JSONObject()) to (panel.read("users/me") as? JSONObject)?.optInt("id")
    }
    PageFrame(if (fresh) "新增用户" else "编辑用户", onBack) {
        loaded(load) { (user, me) -> UserFields(model, id, user, "$me" == id, onBack) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.UserFields(model: AppModel, id: String, user: JSONObject, self: Boolean, onBack: () -> Unit) {
    val panel = model.panel
    val fresh = id == "new"
    block(14.dp) {
        val draft = rememberDraft(id) { user.only("name", "nickname", "email", "is_disabled").put("admin", "admin" in user.strings("roles")) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Form {
                draft.Text("姓名", "name", "例如 小北")
                draft.Text("昵称", "nickname", "显示在网页右上角")
                draft.Text("邮箱", "email", "admin@example.com", KeyboardType.Email)
                if (fresh) draft.Secret("密码", "secret", "至少 8 位")
            }
            // 不能取消自己的管理员或停用自己，否则没有人能改回来。
            if (!self) Options(null, null, { draft.Switch("管理员", "admin", "可以管理全部内容和用户") }, if (fresh) null else ({ draft.Switch("停用这个用户", "is_disabled") }))
            SubmitButton("保存", onDone = onBack) {
                val body = JSONObject().put("name", draft.text("name").trim()).put("nickname", draft.text("nickname").trim().ifEmpty { draft.text("name").trim() }).put("email", draft.text("email").trim())
                if (!self) body.put("roles", JSONArray(if (draft.on("admin")) listOf("admin") else emptyList<String>())).put("is_disabled", draft.on("is_disabled"))
                when {
                    draft.text("name").isBlank() || draft.text("email").isBlank() -> "请填写姓名和邮箱"
                    fresh && draft.text("secret").length < 8 -> "密码至少 8 位"
                    fresh -> panel.send("POST", "users", body.put("auth", JSONObject().put("type", "password").put("secret", draft.text("secret"))), "已新增用户")
                    else -> panel.send("PUT", "users/$id", body, "已保存")
                }
            }
        }
    }
    if (fresh) return
    if (!self && "admin" !in user.strings("roles")) block {
        val rights = rememberDraft(id, "rights") { (user.optJSONObject("permissions") ?: JSONObject()).only("visibility", *AREAS.map { it.first }.toTypedArray()) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Group("权限") {
                ChooseRow("能看到", listOf("user" to "只有自己创建的", "all" to "全部内容"), rights.text("visibility")) { rights["visibility"] = it }
                AREAS.forEach { (name, label) ->
                    Divider(14.dp)
                    ChooseRow(label, listOf("hidden" to "不可见", "view" to "只能查看", "manage" to "可以管理"), rights.text(name)) { rights[name] = it }
                }
            }
            SubmitButton("保存权限", ButtonKind.PLAIN) { panel.send("PUT", "users/$id/permissions", rights.json(), "权限已保存") }
        }
    }
    block {
        val secret = remember { Draft(JSONObject()) }
        Form(if (self) "改完后服务器会用新密码重新登录。开了两步验证时，要到设置里再登录一次。" else null, "修改密码") {
            if (self) secret.Secret("当前密码", "current")
            secret.Secret("新密码", "secret", "至少 8 位")
            SubmitButton("修改密码", ButtonKind.SUBTLE) {
                if (secret.text("secret").length < 8) "密码至少 8 位"
                else panel.send("PUT", "users/$id/auth", secret.json().put("type", "password"), "密码已修改").also { if (it == null) listOf("current", "secret").forEach { name -> secret[name] = null } }
            }
        }
    }
    if (!self) block {
        var deleting by remember { mutableStateOf(false) }
        Group { SettingRow("删除用户", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true } }
        if (deleting) ConfirmDialog("删除 ${user.text("name")}？", "这个用户不能再登录，创建的站点会保留。", "删除", { deleting = false }) {
            panel.send("DELETE", "users/$id", done = "已删除用户").also { if (it == null) onBack() }
        }
    }
}

// ---------- 默认站点 ----------

internal val DEFAULT_SITES = listOf(
    "congratulations" to "Nginx Proxy Manager 欢迎页", "404" to "404 页面", "444" to "不回应，直接断开", "redirect" to "跳转到网址", "html" to "自己写的网页",
)

@Composable
fun DefaultSitePage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad { (panel.read("settings/default-site") as? JSONObject) ?: JSONObject() }
    PageFrame("默认站点", onBack) {
        loaded(load) { setting ->
            block(14.dp) {
                val draft = rememberDraft { JSONObject().put("value", setting.text("value")).put("redirect", setting.optJSONObject("meta")?.text("redirect").orEmpty()).put("html", setting.optJSONObject("meta")?.text("html").orEmpty()) }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Group(note = "用没有配置的域名或直接用 IP 访问时显示。", padding = PaddingValues()) {
                        DEFAULT_SITES.forEachIndexed { index, (value, text) ->
                            if (index > 0) Divider(14.dp)
                            SettingRow(text, trailing = { if (draft.text("value") == value) Glyph(Glyph.Check, 16.dp, "已选择", palette.control) }, feel = Feel.TICK) { draft["value"] = value }
                        }
                    }
                    if (draft.text("value") == "redirect") Form { draft.Text("跳转到", "redirect", "https://www.example.com", KeyboardType.Uri) }
                    if (draft.text("value") == "html") Form { draft.Long("网页内容", "html", "<h1>你好</h1>", code = true, height = 180.dp) }
                    SubmitButton("保存", onDone = onBack) {
                        val value = draft.text("value")
                        val meta = JSONObject().put("redirect", draft.text("redirect").trim()).put("html", draft.text("html"))
                        if (value == "redirect" && !panel.isWeb(draft.text("redirect").trim())) "请填写完整的网址，以 https:// 开头"
                        else panel.send("PUT", "settings/default-site", JSONObject().put("value", value).put("meta", meta), "已保存")
                    }
                }
            }
        }
    }
}

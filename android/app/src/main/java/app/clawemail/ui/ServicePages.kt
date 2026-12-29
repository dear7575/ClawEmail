package app.clawemail.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.HubModel
import app.clawemail.data.HubService
import app.clawemail.data.LoginForm
import app.clawemail.data.LoginReply
import app.clawemail.data.shortTime

@Composable
fun HubServicesPage(model: AppModel, onBack: () -> Unit) {
    val hub = model.hub
    val close = { hub.editingService = null }
    Nested(model, hub.editingService, close, { modifier ->
        PageFrame("服务管理", onBack, modifier) {
            block(14.dp) { Group { SettingRow("添加服务", Glyph.Plus, go = Go.NEXT) { hub.editingService = HubModel.NEW } } }
            val services = hub.services
            when {
                services == null -> item { hub.servicesError?.let { EmptyState("读取失败", it, "重试", hub::loadServices) } ?: Loading() }
                services.isNotEmpty() -> block {
                    Group("已接入", "这里显示能不能连上，节点离线、证书到期等情况在总览和各自的模块里查看。") {
                        services.forEachIndexed { index, service ->
                            if (index > 0) Divider(64.dp)
                            val (text, color) = when {
                                service.needsLogin -> (if (service.error.orEmpty().contains("验证码")) "需要验证码" else "需要登录") to palette.warning
                                service.error != null -> "连不上" to palette.danger
                                service.nodes == null -> "正在读取" to palette.text3
                                else -> "正常" to palette.good
                            }
                            TileRow(service.name, service.host, { IconTile(service.look.icon, service.look.hue) }, text, color) { hub.editingService = service.id }
                        }
                    }
                }
            }
        }
    }) { id -> ServicePage(model, hub.services.orEmpty().firstOrNull { it.id == id }, close) }
}

/** 添加或修改一个服务；[old] 为空时是添加。 */
@Composable
private fun ServicePage(model: AppModel, old: HubService?, onBack: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(old?.kind ?: "komari") }
    var code by remember { mutableStateOf<Pair<LoginForm, LoginReply>?>(null) }
    var history by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Nested(model, code?.first ?: if (history) old else null, { code = null; history = false }, { modifier ->
        PageFrame(if (old == null) "添加服务" else old.name, onBack, modifier) {
            if (old == null) block(14.dp) { KindPicker(kind) { kind = it } }
            block(if (old == null) 12.dp else 14.dp) {
                when (kind) {
                    "komari" -> KomariAccess(model, old, onBack) { form, reply -> code = form to reply }
                    "substore" -> StoreLogin(model, old, onBack)
                    else -> AccountForm(model, old, kind, onBack) { form, reply -> code = form to reply }
                }
            }
            if (old != null) block {
                Group {
                    if (!old.isKomari || old.signed) {
                        SettingRow("操作记录", Glyph.History, go = Go.NEXT) { history = true }
                        Divider()
                    }
                    SettingRow("移除服务", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true }
                }
            }
        }
    }) { target ->
        when (target) {
            is LoginForm -> CodePage(model, old, target, code?.second, { code = null }, onBack)
            is HubService -> ActionsPage(model, target) { history = false }
        }
    }
    if (deleting && old != null) ConfirmDialog("移除 ${old.name}？", "只是不再从这里查看，不影响 ${old.look.label} 本身。已收到的通知会保留。", "移除", { deleting = false }) {
        model.hub.deleteService(old).also { if (it == null) onBack() }
    }
}

@Composable
private fun KindPicker(kind: String, onPick: (String) -> Unit) = Group("选择服务", padding = PaddingValues(horizontal = 6.dp, vertical = 12.dp)) {
    Row(Modifier.fillMaxWidth()) {
        SERVICES.forEach { (id, look) ->
            val on = id == kind
            val press = rememberPress(0.94f)
            Column(
                Modifier.weight(1f).then(press.shrink).tap(press, Feel.TICK, shade = false) { onPick(id) }.semantics(mergeDescendants = true) { selected = on },
                Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
            ) {
                Box(Modifier.border(1.5.dp, if (on) palette.control else Color.Transparent, RoundedCornerShape(17.dp)).padding(4.dp)) { IconTile(look.icon, look.hue, 48.dp) }
                Label(look.short, Type.pill, color = if (on) palette.text else palette.text2, align = TextAlign.Center)
            }
        }
    }
}

/** Komari 可以不登录只查看，也可以用管理员账号登录后管理；换一种时，填好的名称和地址还在。 */
@Composable
private fun KomariAccess(model: AppModel, old: HubService?, onBack: () -> Unit, onCode: (LoginForm, LoginReply) -> Unit) {
    var login by rememberSaveable { mutableStateOf(old == null || old.signed) }
    val name = rememberSaveable { mutableStateOf(old?.name ?: "Komari") }
    val url = rememberSaveable { mutableStateOf(old?.baseUrl.orEmpty()) }
    val pick: @Composable () -> Unit = { Segments(listOf("view" to "只查看", "login" to "登录管理"), if (login) "login" else "view") { login = it == "login" } }
    if (login) AccountForm(model, old, "komari", onBack, name, url, pick, onCode) else KomariForm(model, old, name, url, pick, onBack)
}

@Composable
private fun KomariForm(model: AppModel, old: HubService?, nameState: MutableState<String>, urlState: MutableState<String>, pick: @Composable () -> Unit, onBack: () -> Unit) {
    var name by nameState
    var url by urlState
    var secret by remember { mutableStateOf("") }
    var checked by remember(url, secret) { mutableStateOf<Int?>(null) }
    val busy = remember { mutableStateOf(false) }
    Form(if (old?.signed == true) "改成只查看后，会退出 Komari 里的登录。" else "只能查看节点状态。密钥保存在你的服务器上，手机里不留。") {
        FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 Komari") }
        pick()
        AddressField("域名", url, "https://status.example.com") { url = it }
        FieldGroup("API Key") { SecretField(secret, { secret = it }, if (old?.hasSecret == true && !old.signed) "已设置，留空则不变" else "公开站点可以留空") }
        checked?.let {
            Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Glyph(Glyph.Check, 15.dp, tint = palette.good)
                Label("连接正常，读到 $it 个节点", Type.facts.digits, color = palette.good)
            }
        }
        // 已保存的密钥不会传回手机，没重新填写时由保存一并验证。
        if (old == null || secret.isNotEmpty()) SubmitButton("测试连接", ButtonKind.SUBTLE, url.isNotBlank(), busy) {
            val (count, error) = model.hub.test(url, secret)
            checked = count
            error
        }
        SubmitButton("保存", enabled = name.isNotBlank() && url.isNotBlank(), busy = busy, onDone = onBack) { model.hub.saveService(old, name, url, secret) }
    }
}

@Composable
private fun AddressField(title: String, value: String, hint: String, onChange: (String) -> Unit) =
    FieldGroup(title) { Field(value, onChange, hint, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)) }

/** Sub-Store 没有账号，地址里的后台路径相当于密码；保存后不会传回手机。 */
@Composable
private fun StoreLogin(model: AppModel, old: HubService?, onBack: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val ready = model.hub.encryption
    if (ready != true) EncryptionCard(model, old = ready == null)
    var name by rememberSaveable { mutableStateOf(old?.name ?: "Sub-Store") }
    var url by remember { mutableStateOf("") }
    val saved = old?.shareUrl?.takeIf { it != old.baseUrl }.orEmpty()
    var share by rememberSaveable { mutableStateOf(saved) }
    var shown by remember { mutableStateOf(false) }
    Box(Modifier.alpha(if (ready == true) 1f else 0.5f)) {
        Form("地址最后那段随机路径相当于密码，和部署时填的 SUB_STORE_FRONTEND_BACKEND_PATH 一致。它只加密保存在你的服务器上，保存后手机里只显示域名。") {
            old?.error?.let { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), if (old.needsLogin) palette.warning else palette.danger, lines = 4) }
            FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 Sub-Store") }
            FieldGroup("后台地址") {
                Field(
                    url, { url = it }, if (old == null) "https://sub.example.com/后台路径" else "已设置，留空则不变", keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), visual = if (shown) VisualTransformation.None else HidePath,
                    trailing = if (url.isEmpty()) null else ({ Box(Modifier.size(30.dp).clip(CircleShape).tap(feel = Feel.TICK) { shown = !shown }, Alignment.Center) { Glyph(Glyph.Eye, 17.dp, if (shown) "隐藏" else "显示", if (shown) palette.control else palette.text3) } }),
                )
            }
            AddressField("分享链接的域名（可选）", share, "https://sub.example.com") { share = it }
            Label("后台地址是内网地址时才需要填，客户端要能打开这个域名。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
            val renameOnly = old != null && url.isBlank() && share.trim() == saved
            if (renameOnly && !old.needsLogin) SubmitButton("保存", enabled = name.isNotBlank() && name != old.name, onDone = onBack) { model.hub.rename(old, name) }
            else SubmitButton(if (old == null) "连接" else "保存", enabled = ready == true && name.isNotBlank() && (url.isNotBlank() || old != null && !old.needsLogin), onDone = onBack) {
                model.hub.login(old, LoginForm("substore", name, url.ifBlank { old?.baseUrl.orEmpty() }, shareUrl = share)) {}
            }
        }
    }
}

/** 把域名后面的路径显示成圆点。 */
private val HidePath = VisualTransformation { text ->
    val at = text.text.indexOf('/', text.text.indexOf("://").let { if (it < 0) 0 else it + 3 })
    TransformedText(if (at < 0) text else AnnotatedString(text.text.take(at + 1) + "•".repeat(text.length - at - 1)), OffsetMapping.Identity)
}

/** 用账号或 Token 登录；密码只发给自己的服务器，不留在手机里。 */
@Composable
private fun AccountForm(
    model: AppModel, old: HubService?, kind: String, onBack: () -> Unit,
    nameState: MutableState<String> = rememberSaveable(kind) { mutableStateOf(old?.name ?: SERVICES[kind]?.label.orEmpty()) },
    urlState: MutableState<String> = rememberSaveable(kind) { mutableStateOf(old?.baseUrl.orEmpty()) },
    pick: (@Composable () -> Unit)? = null,
    onCode: (LoginForm, LoginReply) -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val look = SERVICES[kind]
    if (look == null) {
        EmptyState("这个版本还不认识这个服务", "更新 App 后就能使用。")
        return@Column
    }
    val ready = model.hub.encryption
    if (ready != true) EncryptionCard(model, old = ready == null)
    var name by nameState
    var url by urlState
    var account by rememberSaveable(kind) { mutableStateOf(old?.account.orEmpty()) }
    var method by rememberSaveable(kind) { mutableStateOf(old?.method?.takeIf { it.isNotEmpty() && kind != "komari" } ?: "account") }
    var password by remember(kind) { mutableStateOf("") }
    var token by remember(kind) { mutableStateOf("") }
    val busy = remember { mutableStateOf(false) }
    val byToken = method == "token"
    val renewlet = kind == "renewlet"
    val komari = kind == "komari"
    val savedShare = old?.shareUrl?.takeIf { it != old.baseUrl }.orEmpty()
    var share by rememberSaveable(kind) { mutableStateOf(savedShare) }
    // 只改名称时不用重新登录。
    val renameOnly = old != null && !old.needsLogin && password.isEmpty() && token.isEmpty() && url == old.baseUrl && method == old.method && share.trim() == savedShare
    // 服务器上已经有密码，地址和账号没变时不用再填。
    val passwordKept = (renewlet || komari) && old != null && old.method == "account" && url == old.baseUrl && account == old.account
    Box(Modifier.alpha(if (ready == true) 1f else 0.5f)) {
        Form(if (renewlet) RENEWLET_NOTE else if (komari) KOMARI_NOTE else if (byToken) TOKEN_NOTE else "密码只用来登录一次，不会保存；登录状态加密保存在你的服务器上，手机里不留。") {
            old?.error?.let { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), if (old.needsLogin) palette.warning else palette.danger, lines = 4) }
            FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 ${look.short}") }
            if (pick != null) pick() else Segments(listOf("account" to "账号登录", "token" to if (renewlet) "只读 Token" else "Token"), method) { method = it }
            AddressField("地址", url, if (komari) "https://status.example.com" else "https://${kind}.example.com") { url = it }
            if (byToken) FieldGroup("Token") { SecretField(token, { token = it }, if (old != null) "重新登录时填写" else if (renewlet) "以 rlt_ 开头" else "粘贴 Token") }
            else {
                if (komari) FieldGroup("用户名") { Field(account, { account = it }, "admin") } else FieldGroup("邮箱") { Field(account, { account = it }, "admin@example.com", keyboard = KeyboardOptions(keyboardType = KeyboardType.Email)) }
                FieldGroup("密码") { SecretField(password, { password = it }, if (passwordKept) "已保存，没改过就不用填" else if (old != null && (!komari || old.signed)) "重新登录时填写" else "密码") }
            }
            if (renewlet) {
                AddressField("对外的域名（可选）", share, "https://renewlet.example.com") { share = it }
                Label("上面填内网地址时才需要，日历订阅和公开状态页的链接会用这个域名。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
            }
            val filled = if (byToken) token.isNotBlank() else account.isNotBlank() && (password.isNotEmpty() || passwordKept)
            if (renameOnly) SubmitButton("保存", enabled = name.isNotBlank() && name != old.name, busy = busy, onDone = onBack) { model.hub.rename(old, name) }
            else {
                val form = LoginForm(kind, name, url, if (byToken) "" else account, if (byToken) "" else password, if (byToken) token else "", if (renewlet) share else null)
                var waiting by remember { mutableStateOf(false) }
                SubmitButton(if (old == null || komari && !old.signed) "登录" else "重新登录", enabled = ready == true && filled && name.isNotBlank() && url.isNotBlank(), busy = busy, onDone = { if (!waiting) onBack() }) {
                    waiting = false
                    model.hub.login(old, form) {
                        waiting = true
                        onCode(form, it)
                    }
                }
            }
        }
    }
}

private const val RENEWLET_NOTE = "用账号登录可以新增、修改和续费。只读 Token 只能查看，在 Renewlet 的设置里创建。\n密码只加密保存在你的服务器上，用来在登录到期后自动重新登录，手机里不留。"

private const val KOMARI_NOTE = "密码加密保存在你的服务器上，用来到期后自动重新登录，手机里不留。开了两步验证时，下一步输入验证码，以后大约每 30 天要再输一次。"

private const val TOKEN_NOTE = "粘贴已有的 Token，服务器会换成 30 天有效的，并每天自动续期。加密保存在你的服务器上，手机里不留。"

/** 服务器不能安全地保存登录信息时，先说明怎么设置。 */
@Composable
private fun EncryptionCard(model: AppModel, old: Boolean) = Card {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Glyph(Glyph.Alert, 20.dp, tint = palette.warning)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(if (old) "先更新服务器" else "先开启凭据加密", Type.row)
            Label(
                if (old) "服务器版本太旧，还不能用账号接入服务。更新后再回来登录。" else "服务器还没有设置加密密钥，登录信息会以明文存进数据库。设置后重启服务器，再回来登录。",
                Type.facts, color = palette.text2, lines = 5,
            )
        }
    }
    if (!old) {
        Divider(0.dp)
        Box(Modifier.fillMaxWidth(), Alignment.Center) { TextAction("复制设置方法", feel = Feel.DONE) { model.copy(ENCRYPTION_STEPS, "已复制设置方法") } }
    }
}

private val ENCRYPTION_STEPS = """
    1. 在服务器上生成一个密钥：
    openssl rand -hex 32

    2. 写进 docker-compose.yml 同目录的 .env 文件（没有就新建）：
    CREDENTIAL_ENCRYPTION_KEY=刚才生成的内容

    3. 重新启动：
    docker compose up -d

    请把密钥另外备份一份，丢失后已保存的账号都要重新登录。
""".trimIndent()

/** 输入两步验证的验证码。 */
@Composable
private fun CodePage(model: AppModel, old: HubService?, form: LoginForm, reply: LoginReply?, onBack: () -> Unit, onDone: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf(false) }
    // 关闭动画期间仍显示刚才的内容。
    val ticket = remember { reply?.ticket.orEmpty() }
    PageFrame("两步验证", onBack) {
        block(14.dp) {
            Group(note = "在身份验证器里查看。登录后由服务器保持，不用每次都输。", padding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Glyph.Shield, Hue.PURPLE, 50.dp)
                        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                            Label(if (backup) "输入恢复码" else "输入 6 位验证码", Type.row)
                            Label(form.account, Type.facts, color = palette.text3)
                        }
                    }
                    if (backup) Field(code, { code = it.trim().take(40) }, "恢复码") else CodeBoxes(code) { code = it }
                    SubmitButton("验证", enabled = code.length >= 6, onDone = onDone) { model.hub.enterCode(old, ticket, code) }
                    if (reply?.recovery == true) Box(Modifier.fillMaxWidth(), Alignment.Center) {
                        TextAction(if (backup) "改用验证码" else "没有手机？用恢复码") {
                            backup = !backup
                            code = ""
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBoxes(code: String, onChange: (String) -> Unit) = BasicTextField(
    code, { onChange(it.filter(Char::isDigit).take(6)) }, Modifier.fillMaxWidth().semantics { contentDescription = "验证码" },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), singleLine = true, cursorBrush = SolidColor(Color.Transparent),
    decorationBox = { _ ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(6) { index ->
                val shape = RoundedCornerShape(11.dp)
                val next = index == code.length
                Box(
                    Modifier.weight(1f).height(52.dp).clip(shape).background(palette.field).border(if (next) 1.5.dp else 0.5.dp, if (next) palette.control else palette.line, shape),
                    Alignment.Center,
                ) { Label(code.getOrNull(index)?.toString().orEmpty(), Type.hello.digits) }
            }
        }
    },
)

/** 在 App 里做过的修改。 */
@Composable
private fun ActionsPage(model: AppModel, service: HubService, onBack: () -> Unit) {
    val load = rememberLoad(service.id) { model.hub.actions(service) }
    PageFrame("操作记录", onBack) {
        loaded(load) { actions ->
            if (actions.isEmpty()) item { EmptyState("还没有记录", "在 App 里做过的修改会记在这里，保留 90 天。") }
            else block(14.dp) {
                Group(note = "保留 90 天。只记录做了什么，不记录填写的内容。") {
                    actions.forEachIndexed { index, action ->
                        if (index > 0) Divider(14.dp)
                        SettingRow(action.action, note = listOf(action.target, action.error).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null }, value = shortTime(action.at), trailing = { if (action.error.isNotEmpty()) Label("失败", Type.value, color = palette.danger) })
                    }
                }
            }
        }
    }
}

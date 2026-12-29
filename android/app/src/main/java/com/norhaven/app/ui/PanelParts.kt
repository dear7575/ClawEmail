package com.norhaven.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.norhaven.app.AppModel
import com.norhaven.app.PanelModel
import com.norhaven.app.Tab
import com.norhaven.app.data.readable
import java.io.IOException
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** 底栏上的一个页面：顶栏和底栏由外壳显示，这里只有内容。 */
class Root(val model: AppModel, val list: LazyListState, val top: Dp)

@Composable
fun RootPage(root: Root, content: LazyListScope.() -> Unit) = PullList(root.model, root.list, root.top, content = content)

/** 服务在底栏上的页面。 */
@Composable
fun PanelRoot(root: Root) {
    val panel = root.model.panel
    val npm = panel.npm
    val store = panel.store
    val renewlet = panel.renewlet
    // 几个页面共用一份内容，切换时不重新读取。
    when (root.model.tab.kind) {
        "npm" -> Repeat(panel.service?.id, panel.version, everyMs = 60_000) { npm.load() }
        "substore" -> {
            Repeat(panel.service?.id, panel.version, everyMs = 60_000) { store.load() }
            LaunchedEffect(panel.service?.id, panel.version) { store.loadFlows() }
        }
        "renewlet" -> Repeat(panel.service?.id, panel.version, everyMs = 120_000) { renewlet.load() }
        "mailpit" -> Repeat(panel.service?.id, panel.version, panel.mailpit.view, everyMs = 60_000) { panel.mailpit.load() }
        "komari" -> Repeat(panel.service?.id, panel.version, everyMs = 60_000) { panel.komari.load() }
    }
    when (root.model.tab) {
        Tab.SITES -> SitesPage(root, npm)
        Tab.CERTS -> CertsPage(root, npm)
        Tab.ACCESS -> AccessPage(root, npm)
        Tab.NPM_SET -> NpmSettings(root)
        Tab.SUBS -> SubsPage(root, store)
        Tab.FILES -> FilesPage(root, store)
        Tab.SHARES -> SharesPage(root, store)
        Tab.SYNC -> GistPage(root, store)
        Tab.STORE_SET -> StoreSettingsTab(root)
        Tab.RENEWALS -> RenewalsPage(root)
        Tab.CALENDAR -> CalendarPage(root)
        Tab.STATS -> SpendingPage(root)
        Tab.RENEW_SET -> RenewletSettingsTab(root)
        Tab.PIT_INBOX -> PitInboxPage(root, panel.mailpit)
        Tab.PIT_ADDRESSES -> PitAddressPage(root, panel.mailpit)
        Tab.PIT_SET -> MailpitSettings(root, panel.mailpit)
        Tab.PINGS -> PingsPage(root)
        Tab.KOMARI_SET -> KomariSettings(root)
        else -> Unit
    }
}

/** 内容还没读到时显示进度或失败原因；读到以后又出错的，把原因放在最上面。 */
fun LazyListScope.state(ready: Boolean, error: String?, panel: PanelModel): Boolean {
    if (!ready) item(key = "state") { error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() }
    else if (error != null) block(14.dp) { Label(error, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger, lines = 3) }
    return ready
}

/** 从底栏页面依次打开的页面，一层盖一层；[depth] 是第几层。 */
@Composable
fun PanelLayer(model: AppModel, push: PushMotion, modifier: Modifier = Modifier, backEnabled: Boolean, depth: Int = 0) {
    val panel = model.panel
    val spot = panel.pages.getOrNull(depth)
    // 关闭动画期间仍显示刚才的页面。
    var last by remember { mutableStateOf(spot) }
    if (spot != null) last = spot
    PushLayer(spot != null, push, { panel.backTo(depth) }, modifier, backEnabled = backEnabled && panel.pages.size == depth + 1) {
        val shown = last ?: return@PushLayer
        key(shown) {
            val covered = panel.pages.size > depth + 1
            val above = rememberPush(covered)
            Box(Modifier.beneath(above).then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
                when (panel.service?.kind) {
                    "npm" -> NpmPage(model, shown)
                    "substore" -> SubStorePage(model, shown)
                    "renewlet" -> RenewletPage(model, shown)
                    "mailpit" -> MailpitPage(model, shown)
                    "komari" -> KomariPage(model, shown)
                }
            }
            PanelLayer(model, above, backEnabled = backEnabled, depth = depth + 1)
        }
    }
}

// ---------- 读取 ----------

class Load<T>(private val retry: () -> Unit) {
    var data by mutableStateOf<T?>(null)
    var error by mutableStateOf<String?>(null)
    fun again() = retry()
}

/** 打开页面时读取内容，[keys] 变化时重新读取；重新读取期间保留原来的内容。 */
@Composable
fun <T> rememberLoad(vararg keys: Any?, read: suspend () -> T): Load<T> {
    var tries by remember { mutableIntStateOf(0) }
    val load = remember { Load<T> { tries++ } }
    LaunchedEffect(tries, *keys) {
        load.error = null
        try {
            load.data = read()
        } catch (error: IOException) {
            load.error = error.readable()
        }
    }
    return load
}

/** 还没读到时显示进度或失败原因。 */
fun <T> LazyListScope.loaded(load: Load<T>, content: LazyListScope.(T) -> Unit) {
    val data = load.data
    if (data != null) content(data) else item { load.error?.let { EmptyState("读取失败", it, "重试", load::again) } ?: Loading() }
}

// ---------- 展示 ----------

/** 页面顶部的卡片：大图标、标题和一行说明。 */
@Composable
fun LeadCard(icon: ImageVector, hue: Hue, title: String, note: String, noteColor: Color = palette.text3, content: @Composable () -> Unit = {}) = Card {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        IconTile(icon, hue, 50.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(title, Type.row.copy(fontSize = 17.sp), lines = 2)
            if (note.isNotEmpty()) Label(note, Type.facts.digits, color = noteColor, lines = 6)
        }
    }
    content()
}

/** 只用来看的一行：左边是名称，右边是内容。 */
class Fact(val name: String, val value: String, val color: Color? = null, val onClick: (() -> Unit)? = null)

@Composable
fun Facts(title: String?, facts: List<Fact>, note: String? = null) = Group(title, note) {
    facts.forEachIndexed { index, fact ->
        if (index > 0) Divider(14.dp)
        SettingRow(fact.name, value = fact.value, valueColor = fact.color ?: palette.text, go = if (fact.onClick != null) Go.NEXT else null, onClick = fact.onClick)
    }
}

/** 用浏览器打开网址。 */
@Composable
fun rememberOpenUrl(model: AppModel): (String) -> Unit {
    val context = LocalContext.current
    return { url ->
        if (!model.panel.isWeb(url)) model.show("这不是网页地址")
        else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }.onFailure { model.show("没有能打开这个链接的应用") }
    }
}

// ---------- 填写 ----------

/** 正在填写的内容，按字段名存取；旋转屏幕后仍然保留。 */
class Draft(start: JSONObject) {
    private val values = mutableStateMapOf<String, Any>()

    init {
        start.keys().forEach { values[it] = start.get(it) }
    }

    operator fun get(name: String): Any? = values[name].takeIf { it != JSONObject.NULL }

    operator fun set(name: String, value: Any?) {
        values[name] = value ?: JSONObject.NULL
    }

    fun text(name: String): String = this[name]?.toString().orEmpty()

    fun number(name: String): Int? = text(name).trim().toIntOrNull()

    fun on(name: String): Boolean = this[name].let { it == true || (it as? Number)?.toInt() == 1 }

    fun list(name: String): List<JSONObject> = (this[name] as? JSONArray)?.let { list -> (0 until list.length()).mapNotNull { list.optJSONObject(it) } }.orEmpty()

    fun json() = JSONObject().also { copy -> values.forEach { (name, value) -> copy.put(name, value) } }

    companion object {
        val Keep = Saver<Draft, String>({ it.json().toString() }, { Draft(JSONObject(it)) })
    }
}

@Composable
fun rememberDraft(vararg keys: Any?, start: () -> JSONObject): Draft = rememberSaveable(*keys, saver = Draft.Keep) { Draft(start()) }

@Composable
fun Draft.Text(title: String, name: String, hint: String = title, type: KeyboardType = KeyboardType.Text, suffix: String? = null, max: Int = 2000) =
    FieldGroup(title) { Field(text(name), { this[name] = it.take(max) }, hint, keyboard = KeyboardOptions(keyboardType = type), suffix = suffix) }

@Composable
fun Draft.Secret(title: String, name: String, hint: String = title) = FieldGroup(title) { SecretField(text(name), { this[name] = it }, hint) }

/** 多行内容；[code] 用等宽字体，适合配置和脚本。 */
@Composable
fun Draft.Long(title: String, name: String, hint: String = title, code: Boolean = false, height: Dp = 110.dp) = FieldGroup(title) {
    Field(
        text(name), { this[name] = it }, hint, singleLine = false, minHeight = height,
        style = if (code) Type.facts.copy(fontFamily = FontFamily.Monospace) else Type.body, keyboard = KeyboardOptions(autoCorrectEnabled = !code),
    )
}

@Composable
fun Draft.Switch(title: String, name: String, note: String? = null, enabled: Boolean = true) = SwitchRow(title, on(name), note = note, enabled = enabled) { this[name] = it }

/** 点开后单选的输入框；[options] 为值和名称。 */
@Composable
fun Choose(title: String, options: List<Pair<String, String>>, value: String, icon: ImageVector = Glyph.Layers, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FieldGroup(title) { PickField(options.firstOrNull { it.first == value }?.second ?: value.ifEmpty { "请选择" }) { open = true } }
    if (open) ChoiceSheet(title, null, icon, options.map { (id, text) -> Choice(id, text, null) }, value, { open = false }) { picked ->
        picked?.let(onPick)
        open = false
    }
}

/** 设置行里的单选，右侧显示当前值。 */
@Composable
fun ChooseRow(title: String, options: List<Pair<String, String>>, value: String, icon: ImageVector = Glyph.Layers, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, value = options.firstOrNull { it.first == value }?.second ?: value.ifEmpty { "未设置" }, go = Go.NEXT) { open = true }
    if (open) ChoiceSheet(title, null, icon, options.map { (id, text) -> Choice(id, text, null) }, value, { open = false }) { picked ->
        picked?.let(onPick)
        open = false
    }
}

/** 可以选择的时区。 */
@Composable
fun rememberZones(): List<Pair<String, String>> = remember { ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted().map { it to it } }

/** 页面最下面的一组开关或选项。 */
@Composable
fun Options(title: String? = null, note: String? = null, vararg rows: (@Composable () -> Unit)?) = Group(title, note) {
    rows.filterNotNull().forEachIndexed { index, row ->
        if (index > 0) Divider(14.dp)
        row()
    }
}

val CardPadding = PaddingValues(14.dp)

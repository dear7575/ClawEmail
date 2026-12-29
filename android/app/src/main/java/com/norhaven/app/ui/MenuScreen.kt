package com.norhaven.app.ui

import android.content.Intent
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.norhaven.app.AppModel
import com.norhaven.app.data.MenuBlock
import com.norhaven.app.data.MenuButton
import com.norhaven.app.data.MenuLayout
import com.norhaven.app.data.MenuSection
import com.norhaven.app.data.NoticeSource
import com.norhaven.app.data.layout
import com.norhaven.app.data.plain
import com.norhaven.app.data.splitMark

/** 脚本返回的菜单页，按内容自动排版。 */
@Composable
fun MenuScreen(model: AppModel, source: NoticeSource) {
    val menu = model.menu
    val page = menu.page
    var asking by remember { mutableStateOf<MenuButton?>(null) }
    Repeat(source.id, everyMs = FOLLOW_MS) { menu.follow() }
    val press = rememberPressMenu(model) { if (it.isRisky) asking = it else menu.press(it) }
    PageFrame(page?.let { splitMark(it.title).second } ?: source.name, menu::back) {
        if (page == null) {
            item { menu.error?.let { EmptyState("没能打开", it, "重试", menu::load) } ?: Loading() }
            return@PageFrame
        }
        val inside = menu.pages.size > 1
        val shown = page.layout(menu.atHome, inside)
        shown.lead?.let { block(14.dp) { Lead(page.title, it, if (page.refresh != null) menu.busy == "" else null, menu::refresh) } }
        shown.sections.forEachIndexed { index, section -> block(if (index == 0 && shown.lead == null) 14.dp else 20.dp) { SectionCard(model, section, menu.busy, press) } }
        if (shown.pagers.isNotEmpty() || shown.actions.isNotEmpty()) block { MenuActions(shown, menu.busy, press) }
        if (shown.links.isNotEmpty()) block { MenuLinks(shown.links, menu.busy, press) }
    }
    asking?.let { button ->
        ConfirmDialog("${button.label}？", "会交给“${source.name}”的脚本执行，执行后不能从这里撤回。", "执行", { asking = null }) {
            menu.press(button)
            null
        }
    }
}

private const val FOLLOW_MS = 4000L

/** 链接用浏览器打开，复制类按钮直接复制，其余交给 [onData]。 */
@Composable
private fun rememberPressMenu(model: AppModel, onData: (MenuButton) -> Unit): (MenuButton) -> Unit {
    val context = LocalContext.current
    return { button ->
        when {
            button.data != null -> onData(button)
            button.copy != null -> model.copy(button.copy, "已复制")
            button.url != null -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, button.url.toUri())) }.onFailure { model.show("没有能打开这个链接的应用") }
        }
    }
}

/** 开头的说明；[loading] 为 null 表示这一页不能刷新。 */
@Composable
private fun Lead(title: String, text: String, loading: Boolean?, onRefresh: () -> Unit) = Card(radius = 16.dp, padding = PaddingValues(14.dp)) {
    val (mark, words) = splitMark(text)
    val tone = toneOf(mark)
    val (icon, hue) = menuIcon(title)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, when (tone) { Tone.BAD -> Hue.RED; Tone.WARN -> Hue.AMBER; else -> hue }, 46.dp)
        Label(words, Type.row, Modifier.weight(1f), if (tone == Tone.BAD) palette.danger else palette.text, lines = 4)
        if (loading != null) Box(Modifier.size(40.dp), Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), palette.text3, 2.dp)
            else Box(Modifier.size(40.dp).clip(CircleShape).tap(onClick = onRefresh), Alignment.Center) { Glyph(Glyph.Sync, 19.dp, "刷新", palette.text3) }
        }
    }
}

@Composable
private fun SectionCard(model: AppModel, section: MenuSection, busy: String?, onPress: (MenuButton) -> Unit) =
    if (section.blocks.isEmpty() && section.buttons.isEmpty()) Label(section.note ?: section.title.orEmpty(), Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3, lines = 8)
    else Group(section.title?.let { splitMark(it).second }, section.note) {
        Blocks(model, section.blocks)
        if (section.buttons.isNotEmpty()) Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
            section.buttons.forEach { ActionButton(it, it.plain, busy, Modifier.weight(1f), onPress) }
        }
    }

/** 表格、段落和指纹依次排在一张卡片里。 */
@Composable
private fun Blocks(model: AppModel, blocks: List<MenuBlock>) {
    var first = true
    @Composable
    fun line(content: @Composable () -> Unit) {
        if (!first) Divider(14.dp)
        first = false
        content()
    }
    blocks.forEach { block ->
        when {
            block.type == "code" -> line { CodeLine(model, block.text) }
            block.type == "table" -> block.rows.forEach { row -> line { if (row.size == 1) CodeOrText(model, row[0]) else ValueLine(row[0], row.drop(1).filter { it.isNotEmpty() }.joinToString(" · ")) } }
            else -> line { CodeOrText(model, block.text) }
        }
    }
}

@Composable
private fun CodeOrText(model: AppModel, text: String) =
    if (text.startsWith("SHA256:")) CodeLine(model, text) else SelectionContainer { Text(text, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), palette.text, style = Type.body) }

@Composable
private fun ValueLine(name: String, value: String) {
    val (mark, words) = splitMark(value)
    val tone = toneOf(mark)
    val color = when (tone) { Tone.BAD -> palette.danger; Tone.WARN -> palette.warning; else -> palette.text2 }
    val dot = when (tone) { Tone.GOOD -> palette.good; Tone.BAD -> palette.danger; Tone.WARN -> palette.warning; Tone.IDLE -> palette.faint; null -> null }
    val label = splitMark(name).second.ifEmpty { name }
    if (words.length > LONG_VALUE) SettingRow(label, note = words, dot = dot) else SettingRow(label, value = words.ifEmpty { value }, valueColor = color, dot = dot)
    val share = PERCENT.matchEntire(words)?.groupValues?.get(1)?.toDoubleOrNull()?.div(100)
    if (share != null) Box(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 13.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(palette.track)) {
        Box(Modifier.fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).height(5.dp).clip(CircleShape).background(usageColor(share)))
    }
}

private const val LONG_VALUE = 24
private val PERCENT = Regex("(\\d+(?:\\.\\d+)?)\\s*%")

/** 指纹这类需要逐字核对的内容：完整显示，可以复制。 */
@Composable
private fun CodeLine(model: AppModel, text: String) = Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(if (text.startsWith("SHA256:")) "密钥指纹" else "内容", Type.row, Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).tap(feel = Feel.DONE, label = "复制") { model.copy(text, "已复制") }.padding(horizontal = 8.dp, vertical = 7.dp),
            Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
        ) {
            Glyph(Glyph.Copy, 15.dp, tint = palette.control)
            Label("复制", Type.buttonSmall, color = palette.control)
        }
    }
    SelectionContainer { Text(text, Modifier.padding(end = 6.dp), palette.text2, style = Type.facts.copy(fontFamily = FontFamily.Monospace)) }
}

@Composable
private fun ActionButton(button: MenuButton, text: String, busy: String?, modifier: Modifier, onPress: (MenuButton) -> Unit) {
    val drops = button.danger || Regex("取消登记|删除|移除|清空").containsMatchIn(button.label)
    val kind = when {
        drops -> ButtonKind.DANGER
        Regex("^(确认|登记|同意|立即|启动)").containsMatchIn(button.label) -> ButtonKind.SOLID
        else -> ButtonKind.SUBTLE
    }
    AppButton(text, modifier, kind, busy = busy != null && busy == button.data, enabled = busy == null || busy == button.data, feel = if (drops) Feel.HEAVY else Feel.TAP) { onPress(button) }
}

/** 整页的操作，一行两个；翻页放在最上面。 */
@Composable
private fun MenuActions(layout: MenuLayout, busy: String?, onPress: (MenuButton) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    (layout.pagers.chunked(2) + layout.actions.sortedBy { it.isCancel }.chunked(2)).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { ActionButton(it, it.label, busy, Modifier.weight(1f), onPress) } }
    }
}

/** 进入下一级的入口。 */
@Composable
private fun MenuLinks(links: List<MenuButton>, busy: String?, onPress: (MenuButton) -> Unit) = Group {
    links.forEachIndexed { index, button ->
        if (index > 0) Divider(50.dp)
        val (icon, hue) = menuIcon(button.text)
        SettingRow(
            button.label, leading = { IconTile(icon, hue, 30.dp) },
            trailing = if (busy != null && busy == button.data) ({ CircularProgressIndicator(Modifier.size(16.dp), palette.text3, 2.dp) }) else null,
            go = if (button.url != null) Go.OUTSIDE else if (button.copy != null) null else Go.NEXT,
        ) { if (busy == null || busy == "") onPress(button) }
    }
}

/** 通知里原本的表格和按钮；按下按钮后进入对应页面。 */
@Composable
fun NoticeContent(model: AppModel, layout: MenuLayout) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    layout.lead?.let {
        val (mark, words) = splitMark(it)
        Label(words, Type.body, Modifier.padding(horizontal = 6.dp), when (toneOf(mark)) { Tone.BAD -> palette.danger; Tone.WARN -> palette.warning; else -> palette.text }, lines = 6)
    }
    layout.sections.forEach { SectionCard(model, it.copy(buttons = emptyList()), null) {} }
}

@Composable
fun NoticeActions(model: AppModel, layout: MenuLayout, onPress: (MenuButton) -> Unit) {
    val press = rememberPressMenu(model, onPress)
    if (layout.actions.isNotEmpty()) MenuActions(layout, null, press)
    if (layout.links.isNotEmpty()) MenuLinks(layout.links, null, press)
}

/** 开头的表情代表的状态。 */
private enum class Tone { GOOD, WARN, BAD, IDLE }

private fun toneOf(mark: String): Tone? = when {
    mark.isEmpty() -> null
    listOf("🔴", "❌", "⛔", "🚨").any { it in mark } -> Tone.BAD
    listOf("🟡", "🟠", "⚠").any { it in mark } -> Tone.WARN
    listOf("🟢", "✅").any { it in mark } -> Tone.GOOD
    listOf("⚪", "⚫").any { it in mark } -> Tone.IDLE
    else -> null
}

/** 按文字给入口选图标，靠前的优先。 */
private val ICONS: List<Pair<Regex, Pair<ImageVector, Hue>>> = listOf(
    "取消|移除|删除" to (Glyph.Minus to Hue.GRAY),
    "待|确认|审批|pending" to (Glyph.Check to Hue.AMBER),
    "主菜单|菜单" to (Glyph.Apps to Hue.GRAY),
    "历史|日志|记录|log" to (Glyph.History to Hue.BLUE),
    "备份|backup" to (Glyph.Layers to Hue.TEAL),
    "磁盘|硬盘|存储|disk" to (Glyph.Database to Hue.TEAL),
    "指纹|密钥|key" to (Glyph.Key to Hue.PURPLE),
    "终端|会话|terminal" to (Glyph.Code to Hue.BLUE),
    "设备|登记|手机|device" to (Glyph.Phone to Hue.PURPLE),
    "安全|防护|封禁|security" to (Glyph.Shield to Hue.GREEN),
    "流量|统计|报表|traffic" to (Glyph.Chart to Hue.BLUE),
    "重启|更新|刷新|同步" to (Glyph.Sync to Hue.BLUE),
    "设置|配置" to (Glyph.Tune to Hue.GRAY),
    "域名|证书|网络|网站" to (Glyph.Globe to Hue.PURPLE),
    "登录|login" to (Glyph.Key to Hue.BLUE),
    "服务|主机|节点|状态|server|status" to (Glyph.Server to Hue.GREEN),
).map { (words, look) -> Regex(words, RegexOption.IGNORE_CASE) to look }

fun menuIcon(text: String): Pair<ImageVector, Hue> = ICONS.firstOrNull { it.first.containsMatchIn(text) }?.second ?: (Glyph.Apps to Hue.GRAY)

/** 脚本菜单的状态圆点。 */
@Composable
fun NoticeSource.menuDot(): Color = if (online) palette.good else palette.danger

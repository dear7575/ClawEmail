package com.norhaven.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppIcon
import com.norhaven.app.AppModel
import com.norhaven.app.Logo
import com.norhaven.app.data.NoticeLevel
import com.norhaven.app.data.NoticeSource
import com.norhaven.app.notify.Link
import kotlinx.coroutines.launch

/** 设置里再往下一层的页面，例如某个服务或某个来源；关闭动画期间仍显示刚才的内容。 */
@Composable
internal fun <T : Any> Nested(model: AppModel, target: T?, onBack: () -> Unit, under: @Composable (Modifier) -> Unit, over: @Composable (T) -> Unit) {
    var last by remember { mutableStateOf(target) }
    if (target != null) last = target
    val push = rememberPush(target != null)
    under(Modifier.beneath(push).then(if (target != null) Modifier.clearAndSetSemantics {} else Modifier))
    PushLayer(target != null, push, onBack, backEnabled = model.mail.detail == null) { last?.let { over(it) } }
}

@Composable
internal fun TileRow(title: String, note: String, tile: @Composable () -> Unit, value: String, color: Color = palette.text2, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().tap(role = null, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    tile()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(title, Type.row)
        if (note.isNotEmpty()) Label(note, Type.facts.digits, color = palette.text3)
    }
    trailing?.invoke()
    if (value.isNotEmpty()) Label(value, Type.value, color = color)
    Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}

// ---------- 脚本 ----------

@Composable
internal fun NameSheet(title: String, value: String, action: String, onDismiss: () -> Unit, onSave: suspend (String) -> String?) = FormSheet(title, onDismiss) { busy ->
    var name by rememberSaveable { mutableStateOf(value) }
    FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 SSH 登录提醒") }
    SubmitButton(action, enabled = name.isNotBlank(), busy = busy, onDone = onDismiss) { onSave(name) }
}

/** 脚本的设置：提醒方式、要填进脚本里的地址，以及菜单。 */
internal fun LazyListScope.sourceGroups(model: AppModel, source: NoticeSource) = item(key = "source") {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp), Arrangement.spacedBy(20.dp)) { SourceGroups(model, source) }
}

@Composable
private fun SourceGroups(model: AppModel, source: NoticeSource) {
    val hub = model.hub
    val work = rememberCoroutineScope()
    var webhook by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var chatting by rememberSaveable { mutableStateOf(false) }
    Group("提醒方式", source.level.note + "。", PaddingValues(10.dp)) {
        Segments(NoticeLevel.entries.map { it.value to it.label }, source.level.value) { hub.setLevel(source, NoticeLevel.of(it)) }
    }
    Group(note = if (source.telegram && model.server.telegram?.ready == false) "Telegram 还没有启用，要先在“设置 → 转发到 Telegram”里填好才会转发。" else null) {
        SwitchRow("夜间静音", source.nightMute, Glyph.Moon, "晚上 11 点到早上 8 点不响，告警除外", source.level == NoticeLevel.RING) { hub.change(source.copy(nightMute = it)) }
        Divider()
        SwitchRow("同时转发到 TG", source.telegram, Glyph.Send) { hub.change(source.copy(telegram = it)) }
    }
    val token = source.token
    if (token != null) {
        val host = model.session?.baseUrl.orEmpty()
        val masked = "${token.take(4)}···${token.takeLast(4)}"
        Form(
            if (webhook) "用 POST 发送 JSON：title 为标题，message 为内容；加上 \"alert\": true 按告警处理。也可以直接发送文字。"
            else "把脚本里的 https://api.telegram.org 换成接口地址，再换掉 Token，Chat ID 不用改。",
            "接收地址",
        ) {
            FieldGroup("格式") { Segments(listOf("tg" to "兼容 TG 机器人", "hook" to "Webhook"), if (webhook) "hook" else "tg") { webhook = it == "hook" } }
            if (webhook) CopyField("地址", "$host/api/notify/$masked") { model.copy("$host/api/notify/$token", "已复制地址，里面有 Token，不要公开", secret = true) }
            else {
                CopyField("接口地址", "$host/api/tg") { model.copy("$host/api/tg", "已复制接口地址") }
                CopyField("Token", masked) { model.copy(token, "已复制 Token", secret = true) }
            }
        }
    }
    Group(
        "菜单",
        if (source.menu) "菜单在左上角的模块列表和总览里打开，内容和按钮由脚本决定。"
        else "脚本如果带有 TG 机器人菜单，改好接口地址和 Token 并重启后，在左上角的模块列表和总览里就能打开它。",
    ) {
        SettingRow("连接状态", Glyph.Link, value = if (source.online) "已连上" else if (source.menu) "没有连上" else "没有菜单", dot = if (source.menu) source.menuDot() else null)
        Divider()
        SettingRow("Chat ID", Glyph.Send, note = "与脚本里填写的一致，收到通知后会自动填好", value = source.chatId ?: "未填写", go = Go.NEXT) { chatting = true }
    }
    Group {
        SettingRow("发送测试通知", Glyph.Bell) { work.launch { hub.testSource(source)?.let(model::show) } }
        Divider()
        SettingRow("修改名称", Glyph.Edit, go = Go.NEXT) { naming = true }
        Divider()
        SettingRow("重新生成 Token", Glyph.Sync) { asking = true }
    }
    if (chatting) FormSheet("Chat ID", { chatting = false }) { busy ->
        var chat by rememberSaveable { mutableStateOf(source.chatId.orEmpty()) }
        FieldGroup("Chat ID") { Field(chat, { text -> chat = text.filter { it.isDigit() || it == '-' }.take(19) }, "脚本里填写的数字", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) }
        SubmitButton("保存", enabled = Regex("-?\\d{1,18}").matches(chat), busy = busy, onDone = { chatting = false }) { hub.saveSource(source.copy(chatId = chat)) }
    }
    if (naming) NameSheet("修改名称", source.name, "保存", { naming = false }) { name -> hub.saveSource(source.copy(name = name.trim())) }
    if (asking) ConfirmDialog("重新生成 Token？", "原来的 Token 立即失效，用到它的脚本都要改。", "重新生成", { asking = false }) { hub.renewToken(source) }
}

/** 只读的一项内容，点一下复制。 */
@Composable
private fun CopyField(title: String, text: String, onCopy: () -> Unit) = FieldGroup(title) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(palette.field).border(0.5.dp, palette.line, shape)
            .tap(feel = Feel.DONE, label = "复制$title", onClick = onCopy).padding(horizontal = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, Type.value.digits, Modifier.weight(1f), lines = 2)
        Glyph(Glyph.Copy, 17.dp, "复制$title", palette.text3)
    }
}

// ---------- 图标 ----------

/** 每款图标有深浅两种；桌面、通知栏和 App 内一起换。 */
@Composable
fun IconPage(current: AppIcon, onPick: (AppIcon) -> Unit, onBack: () -> Unit) = PageFrame("图标", onBack) {
    listOf(false, true).forEach { chinese ->
        block(14.dp) {
            Group(if (chinese) "北港不夏" else "Norhaven", if (chinese) "桌面、通知栏和 App 里的标志会一起更换。桌面可能要几秒才更新，有的手机会把图标移到末尾。" else null) {
                Logo.entries.filter { it.chinese == chinese }.forEachIndexed { index, logo ->
                    if (index > 0) Divider(14.dp)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Label(logo.label, Type.row, Modifier.weight(1f))
                        listOf(false, true).forEach { light ->
                            val icon = AppIcon(logo, light)
                            Pick(if (light) "浅色" else "深色", icon == current, Modifier.width(86.dp), { if (icon != current) onPick(icon) }, icon.label) { BrandMark(58.dp, Modifier.padding(2.dp), icon) }
                        }
                    }
                }
            }
        }
    }
}

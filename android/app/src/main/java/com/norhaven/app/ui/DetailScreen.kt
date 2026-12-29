package com.norhaven.app.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.norhaven.app.AppModel
import com.norhaven.app.DetailState
import com.norhaven.app.data.Attachment
import com.norhaven.app.data.Mail
import com.norhaven.app.data.fullTime
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(model: AppModel, state: DetailState, onDelete: (Mail) -> Unit) {
    var replying by rememberSaveable(state.id) { mutableStateOf(false) }
    val mail = state.mail
    val detail = state.detail
    Surface(Modifier.fillMaxSize(), color = palette.page, contentColor = palette.text) {
        Box(Modifier.fillMaxSize()) {
            // 正文由网页组件显示，不参与毛玻璃模糊，避免部分手机上闪烁。
            PageFrame("邮件", model.mail::closeDetail, back = palette.page, glass = false, bottom = 90.dp) {
                // 合成一项，避免网页组件滚出屏幕后重新加载。
                item {
                    Column {
                        if (mail != null) {
                            Header(mail)
                            if (mail.code != null) CodeCard(mail.code) { model.copy(mail.code, "已复制 ${mail.code}", secret = true) }
                        }
                        when {
                            detail != null -> {
                                MailBody(state.id, detail.html, detail.text)
                                detail.attachments.forEach { AttachmentRow(it) { model.mail.download(state.id, it) } }
                            }
                            state.error != null -> EmptyState("打不开这封邮件", state.error, "重试") { model.mail.loadDetail(state.id) }
                            else -> Loading()
                        }
                    }
                }
            }
            if (mail != null) {
                Dock {
                    Row(Modifier.weight(1f).fillMaxHeight().glass(CircleShape, 10.dp).padding(5.dp)) {
                        // Mailpit 只能收信，不能回复。
                        if (!mail.fromMailpit) BarAction(Glyph.Reply, "回复") { replying = true }
                        BarAction(Glyph.Copy, "复制正文", Feel.DONE) {
                            val text = detail?.let { it.text.ifEmpty { htmlToText(it.html.orEmpty()) } }.orEmpty()
                            if (text.isEmpty()) model.show("正文没有可复制的文字") else model.copy(text, "已复制正文")
                        }
                    }
                    val press = rememberPress(0.91f)
                    Box(press.shrink.size(54.dp).glass(CircleShape, 10.dp).tap(press, Feel.HEAVY) { onDelete(mail) }, Alignment.Center) { Glyph(Glyph.Trash, 20.dp, "删除邮件", palette.danger) }
                }
            }
            Toast(model.toast)
        }
    }
    if (replying && mail != null) ReplySheet(model, mail) { replying = false }
}

private fun htmlToText(html: String) = androidx.core.text.HtmlCompat.fromHtml(
    html.replace(Regex("(?is)<(style|script|title)\\b.*?</\\1>"), ""), androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT,
).toString().trim()

@Composable
private fun RowScope.BarAction(icon: ImageVector, text: String, feel: Feel = Feel.TAP, onClick: () -> Unit) {
    val press = rememberPress()
    Row(
        Modifier.weight(1f).fillMaxHeight().clip(CircleShape).tap(press, feel, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(icon, 18.dp)
        Label(text, Type.button)
    }
}

@Composable
private fun Header(mail: Mail) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp), Arrangement.spacedBy(14.dp)) {
    SelectionContainer { Label(mail.subject, Type.hello.copy(fontSize = 22.sp, lineHeight = 28.sp), lines = 6) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(mail.sender)
        SelectionContainer(Modifier.weight(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(mail.sender, Type.row.copy(fontWeight = FontWeight.SemiBold))
                if (mail.senderAddress != mail.sender) Label(mail.senderAddress, Type.facts, color = palette.text3)
                Label("发给 ${mail.recipient}", Type.facts, color = palette.text3)
            }
        }
        Label(fullTime(mail.at).drop(5), Type.facts.digits, Modifier.align(Alignment.Top).padding(top = 2.dp), palette.text3)
    }
}

@Composable
private fun CodeCard(code: String, onCopy: () -> Unit) = Card(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), 18.dp, PaddingValues(14.dp)) {
    Label("验证码", Type.section, Modifier.align(Alignment.CenterHorizontally), palette.text3)
    BigCode(code, Modifier.padding(top = 4.dp, bottom = 12.dp))
    AppButton("复制验证码", Modifier.fillMaxWidth(), icon = Glyph.Copy, feel = Feel.DONE, onClick = onCopy)
}

/** 邮件正文；[side] 为网页内容左右的留白。 */
@Composable
fun MailBody(id: Any, html: String?, text: String, side: Dp = if (palette.dark) 12.dp else 6.dp) {
    if (html == null) {
        SelectionContainer {
            Text(
                text.ifEmpty { "这封邮件没有正文。" }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = palette.text, style = Type.body.copy(lineHeight = 25.sp),
            )
        }
        return
    }
    var images by rememberSaveable(id) { mutableStateOf(false) }
    val remote = remember(html) { Regex("(?i)(src|background)\\s*=\\s*[\"']?https?:|url\\(\\s*[\"']?https?:").containsMatchIn(html) }
    if (remote && !images) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label("图片未加载，避免发件人得知你已打开", Type.facts, Modifier.weight(1f), palette.text3, lines = 2)
            AppButton("显示图片", kind = ButtonKind.SUBTLE, compact = true) { images = true }
        }
    }
    // 邮件大多按白底设计，深色模式下也用白底显示，避免深色文字看不清。
    Box(
        Modifier.fillMaxWidth().padding(horizontal = side).clip(RoundedCornerShape(15.dp)).background(Color.White)
    ) { MailWeb(html, images) }
}

/** 显示 HTML 邮件：不执行脚本，不读取本地文件，链接交给浏览器打开。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MailWeb(html: String, images: Boolean) {
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                isVerticalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        // 只响应点按，邮件不能自己跳转到浏览器。
                        if (request.hasGesture() && request.url.scheme in listOf("http", "https", "mailto", "tel")) {
                            try {
                                view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: ActivityNotFoundException) {
                                // 手机上没有能打开该链接的 App。
                            }
                        }
                        return true
                    }
                }
            }
        },
        update = { view ->
            val key = html.hashCode() to images
            if (view.tag != key) {
                view.tag = key
                view.settings.blockNetworkLoads = !images
                view.loadDataWithBaseURL(null, PAGE_HEAD + html, "text/html", "utf-8", null)
            }
        },
        onRelease = WebView::destroy,
    )
}

private const val PAGE_HEAD =
    "<meta name=\"viewport\" content=\"width=device-width\"><style>body{margin:14px;font-family:sans-serif;line-height:1.6;overflow-wrap:anywhere}img{max-width:100%;height:auto}</style>"

@Composable
private fun AttachmentRow(attachment: Attachment, onClick: () -> Unit) = Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
    val size = attachment.size?.let { Formatter.formatShortFileSize(LocalContext.current, it) }
    SettingRow(attachment.name, Glyph.File, size, trailing = { Glyph(Glyph.Download, 16.dp, "下载", palette.faint) }, onClick = onClick)
}

@Composable
private fun ReplySheet(model: AppModel, mail: Mail, onDismiss: () -> Unit) {
    var text by rememberSaveable(mail.id) { mutableStateOf("") }
    var toAll by rememberSaveable(mail.id) { mutableStateOf(false) }
    var html by rememberSaveable(mail.id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val work = rememberCoroutineScope()
    Sheet("回复 ${mail.sender}", onDismiss) {
        Column(Modifier.imePadding(), Arrangement.spacedBy(10.dp)) {
            Label("发给 ${mail.senderAddress}", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 2)
            Field(text, { text = it }, "写点什么", singleLine = false, minHeight = 160.dp)
            Card {
                SwitchRow("回复全部收件人", toAll) { toAll = it }
                Divider(14.dp)
                SwitchRow("以 HTML 发送", html) { html = it }
            }
            error?.let { Label(it, Type.facts, color = palette.danger, lines = 4) }
            AppButton("发送", Modifier.fillMaxWidth(), ButtonKind.SOLID, busy = busy, enabled = text.isNotBlank()) {
                work.launch {
                    busy = true
                    error = model.mail.reply(mail.id, text.trim(), toAll, html)
                    busy = false
                    if (error == null) onDismiss()
                }
            }
        }
    }
}

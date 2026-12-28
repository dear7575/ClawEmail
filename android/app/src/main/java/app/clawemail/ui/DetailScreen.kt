package app.clawemail.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.clawemail.AppModel
import app.clawemail.DetailState
import app.clawemail.data.Attachment
import app.clawemail.data.Mail
import app.clawemail.data.fullTime
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(model: AppModel, state: DetailState, onDelete: (Mail) -> Unit) {
    var replying by rememberSaveable(state.id) { mutableStateOf(false) }
    val mail = state.mail
    Surface(Modifier.fillMaxSize(), color = palette.page, contentColor = palette.text) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                    RoundButton(Glyph.Back, "返回", onClick = model::closeDetail)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(PagePadding)) {
                    if (mail != null) {
                        Header(mail)
                        if (mail.code != null) CodeCard(mail.code) { model.copy(mail.code, "已复制 ${mail.code}", secret = true) }
                    }
                    val detail = state.detail
                    when {
                        detail != null -> {
                            Body(state.id, detail.html, detail.text)
                            detail.attachments.forEach { AttachmentRow(it) { model.download(state.id, it) } }
                        }
                        state.error != null -> EmptyState("打不开这封邮件", state.error, "重试") { model.loadDetail(state.id) }
                        else -> Loading()
                    }
                }
            }
            if (mail != null) {
                BottomFade()
                Row(
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 14.dp).widthIn(max = 460.dp)
                        .fillMaxWidth().height(60.dp).raised(CircleShape, palette.bar, 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Mailpit 只能收信，不能回复。
                    if (!mail.fromMailpit) {
                        BarAction(Glyph.Reply, "回复") { replying = true }
                        Separator()
                    }
                    BarAction(Glyph.Copy, "复制正文") {
                        val text = state.detail?.let { it.text.ifEmpty { htmlToText(it.html.orEmpty()) } }.orEmpty()
                        if (text.isEmpty()) model.show("正文没有可复制的文字") else model.copy(text, "已复制正文")
                    }
                    Separator()
                    BarAction(Glyph.Trash, "删除") { onDelete(mail) }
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
private fun Separator() = Spacer(Modifier.width(1.dp).height(26.dp).background(palette.line))

@Composable
private fun RowScope.BarAction(icon: ImageVector, text: String, onClick: () -> Unit) = Row(
    Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClick = onClick),
    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
) {
    Glyph(icon, 20.dp)
    Label(text, 15)
}

@Composable
private fun Header(mail: Mail) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 18.dp)) {
    SelectionContainer { Label(mail.subject, 24, weight = FontWeight.SemiBold, lines = 6) }
    Row(
        Modifier.padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(mail.sender)
        SelectionContainer(Modifier.weight(1f)) {
            Column {
                Label(mail.sender, 16, weight = FontWeight.SemiBold)
                if (mail.senderAddress != mail.sender) Label(mail.senderAddress, 13, color = palette.text2)
                Label("发给 ${mail.recipient}", 13, color = palette.text2)
            }
        }
        Label(fullTime(mail.at).drop(5), 13, Modifier.align(Alignment.Top).padding(top = 3.dp), palette.text3)
    }
}

@Composable
private fun CodeCard(code: String, onCopy: () -> Unit) = Card(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), 26.dp, 10.dp) {
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label("验证码", 14, color = palette.text2)
        BigCode(code, Modifier.padding(top = 8.dp, bottom = 16.dp))
        CopyCodeButton(onClick = onCopy)
    }
}

@Composable
private fun Body(id: Long, html: String?, text: String) {
    if (html == null) {
        SelectionContainer {
            Text(
                text.ifEmpty { "这封邮件没有正文。" }, Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                color = palette.text, fontSize = 16.sp, lineHeight = 27.sp,
            )
        }
        return
    }
    var images by rememberSaveable(id) { mutableStateOf(false) }
    val remote = remember(html) { Regex("(?i)(src|background)\\s*=\\s*[\"']?https?:|url\\(\\s*[\"']?https?:").containsMatchIn(html) }
    if (remote && !images) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label("图片未加载，避免发件人得知你已打开", 13, Modifier.weight(1f), palette.text3, lines = 2)
            TextAction("显示图片") { images = true }
        }
    }
    // 邮件大多按白底设计，深色模式下也用白底显示，避免深色文字看不清。
    Box(
        Modifier.fillMaxWidth().padding(horizontal = if (palette.dark) 12.dp else 6.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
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
private fun AttachmentRow(attachment: Attachment, onClick: () -> Unit) = Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), 18.dp) {
    val size = attachment.size?.let { Formatter.formatShortFileSize(LocalContext.current, it) }
    SettingRow(attachment.name, listOfNotNull(size, "点按下载").joinToString(" · "), onClick = onClick) { Glyph(Glyph.File, tint = palette.text3) }
}

@Composable
private fun ReplySheet(model: AppModel, mail: Mail, onDismiss: () -> Unit) {
    var text by rememberSaveable(mail.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val work = rememberCoroutineScope()
    Sheet("回复 ${mail.sender}", { if (!busy) onDismiss() }) {
        Column(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label("发给 ${mail.senderAddress}", 14, color = palette.text2, lines = 2)
            Field(text, { text = it }, "写点什么", singleLine = false, minHeight = 160.dp)
            error?.let { Label(it, 14, color = palette.danger, lines = 4) }
            BigButton("发送", busy = busy, enabled = text.isNotBlank()) {
                work.launch {
                    busy = true
                    error = model.reply(mail.id, text.trim())
                    busy = false
                    if (error == null) onDismiss()
                }
            }
        }
    }
}

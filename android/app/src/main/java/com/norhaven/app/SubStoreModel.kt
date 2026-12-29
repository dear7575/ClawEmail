package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.Flow
import com.norhaven.app.data.Share
import com.norhaven.app.data.StoreItem
import com.norhaven.app.data.StoreKind
import com.norhaven.app.data.objects
import com.norhaven.app.data.readable
import com.norhaven.app.data.segment
import com.norhaven.app.data.shareLink
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant

/** 正在预览的内容，可以是还没保存的。 */
class Preview(val kind: StoreKind, val title: String, val body: JSONObject)

/** Sub-Store 的订阅、组合订阅、文件和同步任务。 */
class SubStoreModel(private val model: AppModel, private val panel: PanelModel) {
    /** 为空时还没读到。 */
    var items by mutableStateOf<Map<StoreKind, List<StoreItem>>?>(null)
        private set
    var tasks by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var shares by mutableStateOf<List<Share>>(emptyList())
        private set
    var flows by mutableStateOf<Map<String, Flow>>(emptyMap())
        private set

    /** 上次读到流量的时间，读取中时 [flowBusy] 为真。 */
    var flowAt by mutableStateOf<Instant?>(null)
        private set
    var flowBusy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var tag by mutableStateOf<String?>(null)
    var keyword by mutableStateOf("")
    var preview by mutableStateOf<Preview?>(null)

    fun clear() {
        items = null
        tasks = emptyList()
        shares = emptyList()
        flows = emptyMap()
        flowAt = null
        flowBusy = false
        error = null
        tag = null
        keyword = ""
        preview = null
    }

    suspend fun load() {
        val from = panel.service?.id
        try {
            coroutineScope {
                val found = StoreKind.entries.map { kind -> kind to async { rows(kind.path).map { StoreItem(kind, it) } } }
                val artifacts = async { rows("artifacts") }
                val tokens = async { rows("tokens").map(::Share) }
                val all = found.associate { (kind, wait) -> kind to wait.await() }
                // 读取期间可能已经换了服务。
                if (panel.service?.id != from) return@coroutineScope
                items = all
                tasks = artifacts.await()
                shares = tokens.await()
                if (tag !in tags) tag = null
                error = null
            }
        } catch (failure: IOException) {
            if (panel.service?.id == from) error = failure.readable()
        }
    }

    /** 流量要逐个问机场，比较慢，单独读取；[fresh] 时不用服务器记住的结果。 */
    suspend fun loadFlows(fresh: Boolean = false): String? {
        val from = panel.service?.id
        flowBusy = true
        return try {
            val found = panel.read("flows", mapOf("fresh" to if (fresh) "true" else null)) as? JSONObject
            if (panel.service?.id == from && found != null) {
                flows = found.keys().asSequence().associateWith { Flow(found.getJSONObject(it)) }
                flowAt = Instant.now()
            }
            null
        } catch (failure: IOException) {
            failure.readable()
        } finally {
            flowBusy = false
        }
    }

    suspend fun refreshFlow(name: String): String? = try {
        (panel.read("sub/flow/${segment(name)}") as? JSONObject)?.let { flows = flows + (name to Flow(it)) }
        null
    } catch (failure: IOException) {
        failure.readable()
    }

    private suspend fun rows(path: String): List<JSONObject> = (panel.read(path) as? JSONArray)?.objects().orEmpty()

    fun of(kind: StoreKind): List<StoreItem> = items?.get(kind).orEmpty()
    fun item(kind: StoreKind, name: String?): StoreItem? = of(kind).firstOrNull { it.name == name }
    fun task(name: String?): JSONObject? = tasks.firstOrNull { it.optString("name") == name }
    fun titleOf(kind: StoreKind, name: String): String = item(kind, name)?.title ?: name

    /** 订阅、组合订阅和文件用到的标签。 */
    val tags: List<String> get() = items.orEmpty().values.flatten().flatMap { it.tags }.distinct()
    fun shown(kind: StoreKind): List<StoreItem> {
        val word = keyword.trim()
        return of(kind).filter { (tag == null || tag in it.tags) && (word.isEmpty() || it.title.contains(word, true) || it.name.contains(word, true)) }
    }

    fun link(share: Share, client: String): String = shareLink(panel.service?.shareUrl.orEmpty(), share.kind, share.name, share.token, client)

    /** 取得分享链接；长期有效的只建一个，重复使用。 */
    suspend fun share(item: StoreItem, days: Int?, client: String, use: (String) -> Unit): String? {
        shares.firstOrNull { days == null && it.kind == item.kind && it.name == item.name && it.lasting }?.let {
            use(link(it, client))
            return null
        }
        val options = JSONObject().put("mode", "duration").put("expiresUnit", if (days == null) "lifetime" else "day")
        if (days != null) options.put("expiresIn", "${days}d").put("expiresValue", days)
        val body = JSONObject().put("payload", JSONObject().put("type", item.kind.share).put("name", item.name)).put("options", options)
        return panel.send("POST", "token", body) { reply ->
            val token = (reply as? JSONObject)?.optString("token").orEmpty()
            use(shareLink(panel.service?.shareUrl.orEmpty(), item.kind, item.name, token, client))
        }
    }

    /** 流量是不是该重新读了。 */
    fun flowOld(now: Instant = Instant.now()) = flowAt?.let { Duration.between(it, now).toMinutes() >= FLOW_MINUTES } ?: true

    private companion object {
        const val FLOW_MINUTES = 10
    }
}

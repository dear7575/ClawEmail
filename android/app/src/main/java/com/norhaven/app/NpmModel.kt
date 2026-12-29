package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.Cert
import com.norhaven.app.data.Site
import com.norhaven.app.data.SiteKind
import com.norhaven.app.data.objects
import com.norhaven.app.data.readable
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** 站点列表的筛选。 */
sealed interface SiteFilter {
    data object All : SiteFilter
    data object Running : SiteFilter
    data object Stopped : SiteFilter
    data object Failed : SiteFilter
    data class Kind(val kind: SiteKind) : SiteFilter
}

/** Nginx Proxy Manager 的站点、证书和访问控制。 */
class NpmModel(private val model: AppModel, private val panel: PanelModel) {
    var sites by mutableStateOf<List<Site>?>(null)
        private set
    var certs by mutableStateOf<List<Cert>>(emptyList())
        private set

    /** 访问控制，编号和名称。 */
    var lists by mutableStateOf<List<JSONObject>>(emptyList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var filter by mutableStateOf<SiteFilter>(SiteFilter.All)
    var keyword by mutableStateOf("")

    fun clear() {
        sites = null
        certs = emptyList()
        lists = emptyList()
        error = null
        filter = SiteFilter.All
        keyword = ""
    }

    suspend fun load() {
        val from = panel.service?.id
        try {
            coroutineScope {
                val found = SiteKind.entries.map { kind -> async { rows("nginx/${kind.path}").map { Site(kind, it) } } }
                val certificates = async { rows("nginx/certificates").map(::Cert) }
                val access = async { rows("nginx/access-lists", "items,clients") }
                val all = found.flatMap { it.await() }
                // 读取期间可能已经换了服务。
                if (panel.service?.id != from) return@coroutineScope
                sites = all.sortedWith(compareBy({ it.kind }, { it.title.lowercase() }))
                certs = certificates.await().sortedBy { it.expires }
                lists = access.await()
                error = null
            }
        } catch (failure: IOException) {
            if (panel.service?.id == from) error = failure.readable()
        }
    }

    /** 受限账号没有权限的部分当作没有。 */
    private suspend fun rows(path: String, expand: String? = null): List<JSONObject> = try {
        (panel.read(path, mapOf("expand" to expand)) as? JSONArray)?.objects().orEmpty()
    } catch (failure: ApiException) {
        if ("没有权限" in failure.message.orEmpty()) emptyList() else throw failure
    }

    fun site(key: String): Site? = sites?.firstOrNull { it.key == key }
    fun cert(id: Int): Cert? = certs.firstOrNull { it.id == id }
    fun accessName(id: Int): String = if (id == 0) "公开" else lists.firstOrNull { it.optInt("id") == id }?.text("name") ?: "已设置"

    /** App 连接服务器、服务器连接这个服务时经过的站点，停用后就没法再从手机上恢复。 */
    fun isOwn(site: Site): Boolean {
        val hosts = listOfNotNull(model.session?.host, panel.service?.host?.substringBefore('/')?.substringBefore(':'))
        return site.kind != SiteKind.STREAM && hosts.any(site::covers)
    }

    fun usedBy(cert: Cert): List<Site> = sites.orEmpty().filter { it.certificateId == cert.id }

    fun matches(site: Site, by: SiteFilter): Boolean = when (by) {
        SiteFilter.All -> true
        SiteFilter.Running -> site.running
        SiteFilter.Stopped -> !site.enabled
        SiteFilter.Failed -> site.failure != null
        is SiteFilter.Kind -> site.kind == by.kind
    }

    val shown: List<Site>
        get() {
            val word = keyword.trim()
            return sites.orEmpty().filter { site ->
                matches(site, filter) && (word.isEmpty() || site.target.contains(word, true) || site.title.contains(word, true) || site.domains.any { it.contains(word, true) })
            }
        }

    /** 后来版本才有的字段，服务里已有的站点带着它时才显示。 */
    fun supports(field: String): Boolean = sites.orEmpty().any { it.raw.has(field) }
}

/** 新证书或站点表单里填的域名，可以用空格、逗号或换行分开。 */
fun splitDomains(text: String): List<String> = text.split(Regex("[\\s,，;；]+")).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()

fun domainText(raw: JSONObject): String = raw.strings("domain_names").joinToString("\n")

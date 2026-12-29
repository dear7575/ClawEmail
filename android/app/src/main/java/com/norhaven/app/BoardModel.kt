package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.Cert
import com.norhaven.app.data.Flow
import com.norhaven.app.data.HubService
import com.norhaven.app.data.PitHome
import com.norhaven.app.data.PitMail
import com.norhaven.app.data.RenewletHome
import com.norhaven.app.data.Site
import com.norhaven.app.data.SiteKind
import com.norhaven.app.data.objects
import com.norhaven.app.data.shownName
import com.norhaven.app.data.toPitMail
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 一张卡片上来自服务的内容。 */
sealed interface CardFacts {
    class Proxy(val sites: List<Site>, val certs: List<Cert>) : CardFacts

    /** 各条订阅的名称和流量，不提供流量的不在里面。 */
    class Subs(val flows: List<Pair<String, Flow>>) : CardFacts
    class Renewals(val home: RenewletHome) : CardFacts
    class Pit(val home: PitHome, val recent: List<PitMail>) : CardFacts
}

/** 总览上各个服务的数字。每个服务单独读取，一个读不到不影响别的，也不影响正在打开的服务。 */
class BoardModel(private val model: AppModel, private val scope: CoroutineScope) {
    /** 以服务编号为键；读取失败时保留上次的内容。 */
    var facts by mutableStateOf<Map<String, CardFacts>>(emptyMap())
        private set
    var errors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private val jobs = HashMap<String, Job>()

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        facts = emptyMap()
        errors = emptyMap()
    }

    /** 只读取看板上显示着的；上一次还没读完时不重复读取。 */
    fun load() {
        val api = model.api() ?: return
        val services = model.cards.filter { it.shown }.mapNotNull { it.module?.service }.filter { it.kind in PanelModel.KINDS && it.viewable }
        for (service in services) {
            if (jobs[service.id]?.isActive == true) continue
            jobs[service.id] = scope.launch {
                try {
                    val found = read(service) { path, query -> api.outside(service.id, "GET", path, query = query) }
                    facts = facts + (service.id to found)
                    errors = errors - service.id
                } catch (error: IOException) {
                    errors = errors + (service.id to model.failure(error))
                }
            }
        }
    }

    suspend fun join() = jobs.values.toList().forEach { it.join() }

    private suspend fun read(service: HubService, get: suspend (String, Map<String, String?>) -> Any?): CardFacts = coroutineScope {
        /** 受限账号没有权限的部分当作没有。 */
        suspend fun rows(path: String): List<JSONObject> = try {
            (get(path, emptyMap()) as? JSONArray)?.objects().orEmpty()
        } catch (error: ApiException) {
            if ("没有权限" in error.message.orEmpty()) emptyList() else throw error
        }
        when (service.kind) {
            "npm" -> {
                val sites = SiteKind.entries.map { kind -> async { rows("nginx/${kind.path}").map { Site(kind, it) } } }
                val certs = async { rows("nginx/certificates").map(::Cert) }
                CardFacts.Proxy(sites.awaitAll().flatten(), certs.await())
            }
            "substore" -> {
                val subs = async { rows("subs") }
                val flows = async { get("flows", emptyMap()) as? JSONObject ?: JSONObject() }
                val known = flows.await()
                CardFacts.Subs(subs.await().mapNotNull { sub -> known.optJSONObject(sub.optString("name"))?.let { shownName(sub) to Flow(it) } }.filter { it.second.share != null })
            }
            "mailpit" -> {
                val home = async { MailpitModel.readHome(get) }
                val recent = get("messages", emptyMap()) as? JSONObject ?: throw ApiException(0, "返回的内容无法识别")
                CardFacts.Pit(home.await(), recent.objects("items").map { it.toPitMail() })
            }
            else -> CardFacts.Renewals(RenewletHome(get("home", emptyMap()) as? JSONObject ?: throw ApiException(0, "返回的内容无法识别")))
        }
    }
}

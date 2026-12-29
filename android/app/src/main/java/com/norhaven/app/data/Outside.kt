package com.norhaven.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset

/** 服务里需要留意的一件事；[target] 是对应的页面，写成“页面/编号”。 */
data class Issue(val key: String, val title: String, val note: String, val target: String, val bad: Boolean)

/** 全部服务的状态；[encryption] 表示服务器能否保存账号登录信息，旧版服务器没有这一项时为 null。 */
data class Overview(val services: List<HubService>, val encryption: Boolean?)

/** 登录服务的结果：登录成功时有 [service]，还需要验证码时有 [ticket]。 */
data class LoginReply(val service: HubService?, val ticket: String?, val recovery: Boolean)

/** 在 App 里做过的一次修改。 */
data class ServiceAction(val id: Long, val action: String, val target: String, val error: String, val at: Instant?)

/** 登录服务时填写的内容。 */
data class LoginForm(val kind: String, val name: String, val url: String, val account: String = "", val password: String = "", val token: String = "", val shareUrl: String? = null)

fun JSONObject.toIssue() = Issue(getString("key"), getString("title"), text("note").orEmpty(), text("target").orEmpty(), optBoolean("bad"))

fun JSONObject.toLoginReply() = LoginReply(optJSONObject("service")?.toHubService(), text("ticket"), optBoolean("recovery"))

fun JSONObject.toServiceAction() =
    ServiceAction(getLong("id"), getString("action"), text("target").orEmpty(), text("error").orEmpty(), parseTime(text("createdAt"), ZoneOffset.UTC))

// ---------- 读取服务返回的内容；字段可能缺少，开关可能写成 0 和 1 ----------

fun JSONObject.on(name: String): Boolean = opt(name).let { it == true || (it as? Number)?.toInt() == 1 }

fun JSONObject.strings(name: String): List<String> = optJSONArray(name).orEmpty().let { list -> (0 until list.length()).map { list.optString(it) } }

fun JSONObject.objects(name: String): List<JSONObject> = optJSONArray(name).orEmpty().objects()

fun JSONArray?.orEmpty(): JSONArray = this ?: JSONArray()

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** 只留下写明的字段。 */
fun JSONObject.only(vararg names: String): JSONObject = JSONObject().also { copy -> names.forEach { if (has(it)) copy.put(it, get(it)) } }

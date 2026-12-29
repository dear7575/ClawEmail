package com.norhaven.app.data

import java.time.Instant
import java.time.ZoneOffset
import org.json.JSONObject

/** Mailpit 收到的一封邮件；编号是 Mailpit 自己的。 */
data class PitMail(
    val id: String,
    val sender: String,
    val senderAddress: String,
    val to: List<String>,
    val subject: String,
    val unread: Boolean,
    val at: Instant?,
    val code: String?,
) {
    val recipient get() = to.joinToString("、").ifEmpty { "未知地址" }
}

/** 收到过邮件的一个地址，[subject] 和 [at] 是最近一封的。 */
data class PitAddress(val address: String, val total: Int, val unread: Int, val subject: String, val at: Instant?)

data class PitHome(val total: Int, val unread: Int, val today: Int, val codes: List<PitMail>, val addresses: List<PitAddress>)

data class PitFile(val id: String, val name: String, val size: Long)

data class PitDetail(val mail: PitMail, val text: String, val html: String?, val files: List<PitFile>)

private fun subjectOf(value: String?) = value?.trim()?.ifEmpty { null } ?: "（无主题）"

fun JSONObject.toPitMail(): PitMail {
    val from = optJSONObject("from") ?: JSONObject()
    val address = from.text("address").orEmpty()
    val name = from.text("name")?.trim()?.trim('"')?.takeIf { it.isNotEmpty() && it != address }
    return PitMail(
        id = getString("id"),
        sender = name ?: address.substringBefore('@').ifEmpty { "未知发件人" },
        senderAddress = address,
        to = strings("to"),
        subject = subjectOf(text("subject")),
        unread = optBoolean("unread"),
        at = parseTime(text("at"), ZoneOffset.UTC),
        code = text("code")?.ifBlank { null },
    )
}

fun JSONObject.toPitHome() = PitHome(
    optInt("total"), optInt("unread"), optInt("today"), objects("codes").map { it.toPitMail() },
    objects("addresses").map { PitAddress(it.getString("address"), it.optInt("total"), it.optInt("unread"), subjectOf(it.text("subject")), parseTime(it.text("at"), ZoneOffset.UTC)) },
)

fun JSONObject.toPitDetail() = PitDetail(
    toPitMail(), text("text").orEmpty().trim(), text("html")?.ifBlank { null },
    objects("files").map { PitFile(it.getString("id"), it.text("name")?.ifBlank { null } ?: "附件", it.optLong("size")) },
)

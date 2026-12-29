package com.norhaven.app

import android.app.Application
import com.norhaven.app.data.CHANNELS
import com.norhaven.app.data.RenewletHome
import com.norhaven.app.data.channelBody
import com.norhaven.app.data.money
import com.norhaven.app.data.nearText
import com.norhaven.app.data.newRenewal
import com.norhaven.app.data.nextBilling
import com.norhaven.app.data.plannedDate
import com.norhaven.app.data.renewalBody
import com.norhaven.app.data.renewalProblem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Renewlet 的日期推算和提交内容。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RenewletTest {
    private val home = RenewletHome(FakeRenewlet().home)
    private val today = LocalDate.parse("2026-12-28")
    private fun next(start: String, cycle: String, count: Int? = null, unit: String = "day") = nextBilling(LocalDate.parse(start), cycle, count, unit, today)?.toString()
    private fun item(id: String) = home.items.first { it.id == id }.raw
    private fun edited(id: String, vararg changes: Pair<String, Any?>) = JSONObject(item(id).toString()).apply { changes.forEach { put(it.first, it.second ?: JSONObject.NULL) } }

    @Test
    fun `按周期推算下次日期`() {
        assertEquals("月底不会越推越早", "2026-12-31", next("2026-01-31", "monthly"))
        assertEquals("当天要付的算当天", "2026-12-28", next("2026-11-28", "monthly"))
        assertEquals("至少过一个周期", "2027-01-28", next("2026-12-28", "monthly"))
        assertEquals("还没开始的从开始时间算", "2027-04-01", next("2027-03-01", "monthly"))
        assertEquals("2028-02-29", nextBilling(LocalDate.parse("2024-02-29"), "annual", null, "", LocalDate.parse("2027-03-01"))?.toString())
        assertEquals("2026-12-31", next("2026-12-01", "custom", 10))
        assertEquals("2027-06-01", next("2024-06-01", "custom", 3, "year"))
        assertNull(next("2026-12-01", "custom", 0))
        assertNull(next("2026-12-01", "one-time"))
    }

    @Test
    fun `金额和日期的写法`() {
        assertEquals("¥1,234.50", money(1234.5, "CNY"))
        assertEquals("$8", money(8.0, "USD"))
        assertEquals("9.99 CHF", money(9.99, "CHF"))
        assertEquals(listOf("过期 3 天", "今天", "明天", "周五", "1 月 6 日").map { it }, listOf(-3L, 0, 1, 4, 9).map { nearText(today.plusDays(it), today).removePrefix("2027 年 ") })
    }

    @Test
    fun `修改时只提交变化的内容`() {
        assertEquals("没有改动", 0, renewalBody(item("vps"), edited("vps", "price" to "8.00")).length())
        val body = renewalBody(item("vps"), edited("vps", "price" to "9.5", "website" to ""))
        assertEquals(setOf("price", "website", "expectedUpdatedAt"), body.keys().asSequence().toSet())
        assertTrue(body.isNull("website"))
        val cycle = renewalBody(item("vps"), edited("vps", "billingCycle" to "custom", "customDays" to "45"))
        assertEquals("周期的几项要一起提交", setOf("billingCycle", "customDays", "customCycleUnit", "oneTimeTermCount", "oneTimeTermUnit", "expectedUpdatedAt"), cycle.keys().asSequence().toSet())
        assertEquals(45, cycle.getInt("customDays"))
        val balance = renewalBody(item("vps"), edited("vps", "balance" to "20"))
        assertEquals("USD", balance.getString("balanceCurrency"))
        val once = renewalBody(item("domain"), edited("domain", "billingCycle" to "one-time", "nextBillingDate" to "2023-01-01"))
        assertFalse("一次性付款不能自动续费", once.getBoolean("autoRenew"))
        val sharing = JSONObject("""{"enabled":true,"splitMode":"custom","members":[{"id":"m1","name":" 小王 ","customAmount":"3","note":""}],"collectionReminder":{"enabled":false,"reminderDays":-1}}""")
        assertEquals("""{"enabled":true,"splitMode":"custom","members":[{"id":"m1","name":"小王","customAmount":"3"}]}""", renewalBody(item("vps"), edited("vps", "costSharing" to sharing)).getJSONObject("costSharing").toString())
    }

    @Test
    fun `新增时提交全部内容并检查填写`() {
        val draft = newRenewal(home).put("name", "新项目").put("price", "1").put("tags", JSONArray(listOf("a", " a ")))
        assertNull(renewalProblem(draft))
        val body = renewalBody(null, draft)
        assertFalse(body.has("balance") || body.has("expectedUpdatedAt"))
        assertEquals("""["a"]""", body.getString("tags"))
        assertEquals("请填写名称", renewalProblem(JSONObject(draft.toString()).put("name", " ")))
        assertEquals("请填写价格，免费的填 0", renewalProblem(JSONObject(draft.toString()).put("price", "-1")))
        assertEquals("官网地址要以 http:// 或 https:// 开头", renewalProblem(JSONObject(draft.toString()).put("website", "example.com")))
        val term = draft.put("billingCycle", "one-time").put("oneTimeTermCount", "2").put("startDate", "2026-02-28")
        assertEquals("2028-02-28", plannedDate(term, today).toString())
        assertEquals("2026-02-28", plannedDate(term.put("oneTimeTermCount", JSONObject.NULL), today).toString())
    }

    @Test
    fun `渠道的密钥留空时不提交`() {
        val dingtalk = CHANNELS.first { it.id == "dingtalk" }
        val body = channelBody(dingtalk, JSONObject().put("dingtalkWebhookUrl", " ").put("dingtalkKeyword", " 续费 ").put("clear:dingtalkSecret", true), listOf("dingtalk"))
        assertEquals("""{"dingtalkKeyword":"续费","secretUpdates":{"dingtalkSecret":{"action":"clear"}},"enabledChannels":["dingtalk"]}""", body.toString())
    }
}

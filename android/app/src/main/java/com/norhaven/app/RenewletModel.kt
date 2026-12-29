package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.Renewal
import com.norhaven.app.data.RenewletHome
import com.norhaven.app.data.readable
import org.json.JSONObject
import java.io.IOException

/** Renewlet 的续费项目、统计和自定义内容。 */
class RenewletModel(private val panel: PanelModel) {
    /** 为空时还没读到。 */
    var home by mutableStateOf<RenewletHome?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clear() {
        home = null
        error = null
    }

    fun item(id: String): Renewal? = home?.items?.firstOrNull { it.id == id }

    suspend fun load() {
        val from = panel.service?.id
        val found = try {
            Result.success(RenewletHome(panel.read("home") as JSONObject))
        } catch (failure: IOException) {
            Result.failure(failure)
        }
        // 读取期间可能已经打开了别的服务。
        if (panel.service?.id != from) return
        found.onSuccess { home = it }
        error = (found.exceptionOrNull() as? IOException)?.readable()
    }
}

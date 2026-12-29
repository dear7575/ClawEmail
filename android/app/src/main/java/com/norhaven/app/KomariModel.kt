package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.objects
import com.norhaven.app.data.readable
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** 登录后才能管理的延迟监测。 */
class KomariModel(private val panel: PanelModel) {
    var tasks by mutableStateOf<List<JSONObject>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clear() {
        tasks = null
        error = null
    }

    fun task(id: String): JSONObject? = tasks?.firstOrNull { "${it.optInt("id")}" == id }

    suspend fun load() {
        val service = panel.service?.takeIf { it.isKomari } ?: return
        val found = try {
            Result.success((panel.read("tasks") as? JSONArray)?.objects().orEmpty())
        } catch (failure: IOException) {
            Result.failure(failure)
        }
        // 读取期间可能已经换了服务。
        if (panel.service?.id != service.id) return
        found.onSuccess { tasks = it }
        error = (found.exceptionOrNull() as? IOException)?.readable()
    }
}

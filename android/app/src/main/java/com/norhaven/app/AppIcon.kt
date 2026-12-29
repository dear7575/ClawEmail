package com.norhaven.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes

/** 可选的图标，[dark] 和 [light] 是两种底色上的图形，[notify] 用于通知栏；[chinese] 是按“北港不夏”设计的那一组。 */
enum class Logo(
    val label: String,
    @param:DrawableRes val dark: Int,
    @param:DrawableRes val light: Int,
    @param:DrawableRes val notify: Int,
    val chinese: Boolean = false,
) {
    H("N 指北", R.drawable.ic_mark_h_dark, R.drawable.ic_mark_h_light, R.drawable.ic_notify_h),
    F("N 港灯", R.drawable.ic_mark_f_dark, R.drawable.ic_mark_f_light, R.drawable.ic_notify_f),
    G("n 港湾", R.drawable.ic_mark_g_dark, R.drawable.ic_mark_g_light, R.drawable.ic_notify_g),
    J("N 海浪", R.drawable.ic_mark_j_dark, R.drawable.ic_mark_j_light, R.drawable.ic_notify_j),
    K("N+H 合字", R.drawable.ic_mark_k_dark, R.drawable.ic_mark_k_light, R.drawable.ic_notify_k),
    P("北字港", R.drawable.ic_mark_p_dark, R.drawable.ic_mark_p_light, R.drawable.ic_notify_p, chinese = true),
    B("低日", R.drawable.ic_mark_b_dark, R.drawable.ic_mark_b_light, R.drawable.ic_notify_b, chinese = true),
    C("灯塔", R.drawable.ic_mark_c_dark, R.drawable.ic_mark_c_light, R.drawable.ic_notify_c, chinese = true),
    D("港湾", R.drawable.ic_mark_d_dark, R.drawable.ic_mark_d_light, R.drawable.ic_notify_d, chinese = true),
    E("冰海", R.drawable.ic_mark_e_dark, R.drawable.ic_mark_e_light, R.drawable.ic_notify_e, chinese = true),
}

/** 选用的图标：哪一款，深色还是浅色。 */
data class AppIcon(val logo: Logo = Logo.H, val light: Boolean = false) {
    val id get() = "$logo-${if (light) "light" else "dark"}"
    val label get() = "${logo.label} · ${if (light) "浅色" else "深色"}"
    val mark get() = if (light) logo.light else logo.dark
    val tile get() = if (light) R.drawable.ic_tile_light else R.drawable.ic_tile_dark

    /** 清单文件里对应的桌面入口；默认的一款沿用 1.x 的名称，升级后桌面图标还在原位。 */
    private val entry get() = "com.norhaven.app.Icon${if (logo == Logo.H) "" else logo.name}${if (light) "Light" else "Dark"}"

    fun component(context: Context) = ComponentName(context, entry)

    /** 换上这个桌面图标；先启用新入口再停用其他的，桌面上始终有一个。 */
    fun apply(context: Context) {
        fun set(icon: AppIcon, state: Int) = context.packageManager.setComponentEnabledSetting(icon.component(context), state, PackageManager.DONT_KILL_APP)
        set(this, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
        ALL.filter { it != this }.forEach { set(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED) }
    }

    companion object {
        val ALL = Logo.entries.flatMap { listOf(AppIcon(it), AppIcon(it, true)) }

        /** 旧版默认的 A 款占用的桌面入口现在是新图标，因此按原来的深浅换成默认款。 */
        fun of(id: String) = ALL.firstOrNull { it.id == id } ?: AppIcon(light = id.endsWith("-light"))
    }
}

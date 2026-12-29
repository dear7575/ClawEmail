package com.norhaven.app

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** 长按桌面图标弹出的菜单，从上到下排列。 */
enum class Shortcut(val label: String, @param:DrawableRes val icon: Int) {
    CODE("复制最新验证码", R.drawable.ic_shortcut_code),
    UNREAD("未读邮件", R.drawable.ic_shortcut_mail),
    NOTICES("最近通知", R.drawable.ic_shortcut_bell),
    SERVERS("服务器状态", R.drawable.ic_shortcut_server);

    companion object {
        private const val EXTRA = "shortcut"

        fun of(intent: Intent): Shortcut? = intent.getStringExtra(EXTRA)?.let { name -> entries.firstOrNull { it.name == name } }

        /** 菜单挂在当前启用的桌面图标上，换图标后要重新发布。 */
        fun publish(context: Context, icon: AppIcon, shown: List<Shortcut>) {
            val items = shown.map {
                ShortcutInfoCompat.Builder(context, it.name)
                    .setShortLabel(it.label)
                    .setIcon(IconCompat.createWithResource(context, it.icon))
                    .setActivity(icon.component(context))
                    .setRank(it.ordinal)
                    .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA, it.name))
                    .build()
            }
            // 桌面不支持或系统暂时不接受时，只是没有菜单，不影响使用。
            runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, items) }
        }

        fun clear(context: Context) {
            runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(context) }
        }
    }
}

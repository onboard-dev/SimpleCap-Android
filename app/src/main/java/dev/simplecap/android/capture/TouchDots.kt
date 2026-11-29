package dev.simplecap.android.capture

import android.content.Context
import android.provider.Settings

/**
 * 録画にタップ・スワイプを写すには、端末の開発者向けオプション「タップを表示」を使う
 * (指の位置に白い丸が出て、録画に写る。スワイプは軌跡、2 本・3 本のスワイプは丸が 2 つ・3 つ)。
 * この設定は Android の仕様でアプリからは書き換えられないので、状態を見て、設定画面へ案内するだけにする。
 */
object TouchDots {
    fun isOn(ctx: Context): Boolean = try {
        Settings.System.getInt(ctx.contentResolver, "show_touches", 0) == 1
    } catch (_: Throwable) { false }

    /** 開発者向けオプションの「タップを表示」の行を開く(出ていない端末では、設定のトップ)。 */
    fun openSettings(ctx: Context) {
        // 「設定」アプリの、「タップを表示」の行までスクロールして強調してもらう
        val i = android.content.Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(":settings:fragment_args_key", "show_touches")
            .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", "show_touches") })
        try { ctx.startActivity(i) } catch (_: Throwable) {
            try { ctx.startActivity(android.content.Intent(Settings.ACTION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
        }
    }
}

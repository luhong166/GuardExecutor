package io.github.luhong166.routineguard.executor

import android.app.Application
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper

class GuardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 尽早注册 Shizuku 监听：进程一起来就先看一眼 binder 在不在
        ShizukuHelper.init(this)
    }
}

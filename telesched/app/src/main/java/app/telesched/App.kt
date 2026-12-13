package app.telesched

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.ctx = applicationContext
        Notif.ensure(this)
        if (Prefs.hasKeys) Tg.start(this)
    }
}

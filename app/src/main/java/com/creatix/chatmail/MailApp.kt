package com.creatix.chatmail

import android.app.Application

/** لغة التطبيق (عربي/إنجليزي) لازم تتقرا قبل أي نص يظهر للمستخدم */
class MailApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.creatix.chatmail.i18n.I18n.init(applicationContext)
        AccentPrefs.load(this)
        runCatching { AccentPrefs.startSync(this) }
    }
}

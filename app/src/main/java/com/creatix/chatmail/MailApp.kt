package com.creatix.chatmail

import android.app.Application

/** لغة التطبيق (عربي/إنجليزي) لازم تتقرا قبل أي نص يظهر للمستخدم */
class MailApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.creatix.chatmail.i18n.I18n.init(applicationContext)
        AccentPrefs.load(this)
        runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().addAuthStateListener { a ->
                if (a.currentUser != null) AccentPrefs.startSync(this)
            }
            if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) AccentPrefs.startSync(this)
        }
    }
}

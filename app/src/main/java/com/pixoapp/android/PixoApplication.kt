package com.pixoapp.android

import android.app.Application
import android.content.Context
import com.google.android.filament.Filament

class PixoApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(PixoLocaleManager.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        Filament.init()
    }
}

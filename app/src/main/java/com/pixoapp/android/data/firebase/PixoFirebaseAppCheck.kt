package com.pixoapp.android.data.firebase

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.pixoapp.android.BuildConfig
import java.util.IdentityHashMap

/**
 * Installs one App Check provider per FirebaseApp instance.
 *
 * Debug builds use the Firebase debug provider so local devices and emulators
 * can be allow-listed during development. Release builds always use Play Integrity.
 */
internal object PixoFirebaseAppCheck {
    private val instances = IdentityHashMap<FirebaseApp, FirebaseAppCheck>()

    @Synchronized
    fun getInstance(app: FirebaseApp): FirebaseAppCheck {
        return instances[app] ?: FirebaseAppCheck.getInstance(app).also { appCheck ->
            val providerFactory = if (BuildConfig.DEBUG) {
                DebugAppCheckProviderFactory.getInstance()
            } else {
                PlayIntegrityAppCheckProviderFactory.getInstance()
            }
            appCheck.installAppCheckProviderFactory(providerFactory)
            instances[app] = appCheck
        }
    }
}

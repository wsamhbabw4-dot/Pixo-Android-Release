package com.pixoapp.android.data.firebase

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import java.util.IdentityHashMap

/**
 * Installs the Play Integrity provider once per FirebaseApp instance.
 *
 * Veo generation and the security diagnostics panel share the same named
 * Firebase app. Keeping provider installation here prevents either feature
 * from attempting to install a second provider factory on that app.
 */
internal object PixoFirebaseAppCheck {
    private val instances = IdentityHashMap<FirebaseApp, FirebaseAppCheck>()

    @Synchronized
    fun getInstance(app: FirebaseApp): FirebaseAppCheck {
        return instances[app] ?: FirebaseAppCheck.getInstance(app).also { appCheck ->
            appCheck.installAppCheckProviderFactory(
                PlayIntegrityAppCheckProviderFactory.getInstance(),
            )
            instances[app] = appCheck
        }
    }
}

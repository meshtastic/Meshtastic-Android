package org.meshtastic.toolchain.android

import org.jetbrains.amper.plugins.Configurable

@Configurable
interface Settings {
    /** The product flavor this app module builds: fdroid or google. */
    val flavor: String

    /** The applicationId the module.yaml sets; BuildConfig.APPLICATION_ID must match it. */
    val applicationId: String

    /** settings.android.versionCode, repeated: the Toolchain passes the manifest a static value. */
    val versionCode: Int

    /** settings.android.versionName, repeated for the same reason. */
    val versionName: String
}

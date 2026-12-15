package org.meshtastic.toolchain.desktop

import org.jetbrains.amper.plugins.Configurable

/** Where the generated build config lives; the defaults are desktopApp's DesktopBuildConfig. */
@Configurable
interface Settings {
    val packageName: String get() = "org.meshtastic.desktop"
    val objectName: String get() = "DesktopBuildConfig"
    val applicationId: String get() = "org.meshtastic.MeshtasticDesktop"
}

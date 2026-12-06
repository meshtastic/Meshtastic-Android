/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.app.di

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.WorkManager
import com.hoho.android.usbserial.driver.UsbSerialProber
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.BuildConfigProvider
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.sdk.transport.serial.AndroidUsbSerialPorts

/** Android host bindings shared by both flavors; the [Application] itself comes from [AndroidAppGraph.Factory]. */
@ContributesTo(AppScope::class)
@BindingContainer
object AndroidAppBindings {
    @Provides
    @SingleIn(AppScope::class)
    @Named(PROCESS_LIFECYCLE)
    fun provideProcessLifecycle(): Lifecycle = ProcessLifecycleOwner.get().lifecycle

    @Provides
    @SingleIn(AppScope::class)
    fun provideBuildConfigProvider(): BuildConfigProvider = object : BuildConfigProvider {
        override val isDebug: Boolean = org.meshtastic.app.BuildConfig.DEBUG
        override val applicationId: String = org.meshtastic.app.BuildConfig.APPLICATION_ID
        override val versionCode: Int = org.meshtastic.app.BuildConfig.VERSION_CODE
        override val versionName: String = org.meshtastic.app.BuildConfig.VERSION_NAME
        override val absoluteMinFwVersion: String = org.meshtastic.app.BuildConfig.ABS_MIN_FW_VERSION
        override val minFwVersion: String = org.meshtastic.app.BuildConfig.MIN_FW_VERSION
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideWorkManager(context: Application): WorkManager = WorkManager.getInstance(context)

    @Provides
    @SingleIn(AppScope::class)
    fun provideUsbManager(application: Application): UsbManager? =
        application.getSystemService(Context.USB_SERVICE) as UsbManager?

    @Provides
    @SingleIn(AppScope::class)
    fun provideUsbSerialProber(): UsbSerialProber = AndroidUsbSerialPorts.prober
}

@ContributesTo(AppScope::class)
@BindingContainer
interface AndroidAppBinds {
    @Binds val Application.bindContext: Context
}

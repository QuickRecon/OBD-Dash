package com.obddash.car

import android.companion.CompanionDeviceService
import androidx.annotation.RequiresApi

/** Android binds here on stereo presence, starting ObdApp and its CarConnection
 * observer even after process reclaim. Only the projection observer starts OBD. */
@RequiresApi(31)
class HeadUnitPresenceService : CompanionDeviceService() {
    @Deprecated("Framework callback on Android 12")
    override fun onDeviceAppeared(address: String) = Unit

    @Deprecated("Framework callback on Android 12")
    override fun onDeviceDisappeared(address: String) = Unit
}

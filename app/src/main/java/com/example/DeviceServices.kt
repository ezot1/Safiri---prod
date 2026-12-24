package com.example

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight

// Check capabilities, not the device brand. Some Huawei phones include Play services.
internal fun Context.hasPlayServices(): Boolean = runCatching {
    GoogleApiAvailabilityLight.getInstance()
        .isGooglePlayServicesAvailable(applicationContext) == ConnectionResult.SUCCESS
}.getOrDefault(false)

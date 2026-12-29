package com.example.security

import android.content.Context
import android.content.Intent
import com.example.R
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

internal fun installVariantAppCheck(context: Context, intent: Intent?) {
    val siteKey = context.getString(R.string.recaptcha_site_key).trim()
    check(siteKey.isNotEmpty()) { "Missing Firebase App Check site key" }
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
}

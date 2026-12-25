package com.husny.autodroid

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/** Where Android Auto finds the app. The name stays: phones and cars have it stored. */
class YoutubeCarAppService : CarAppService() {
    override fun onCreate() {
        super.onCreate()
        Car.watch(this)
        Update.watch(this)
    }

    // Any car, also the ones that don't come with Google's own signature.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession() = object : Session() {
        override fun onCreateScreen(intent: Intent): CarScreen {
            Install.warn(this@YoutubeCarAppService)
            return CarScreen(carContext)
        }
    }
}

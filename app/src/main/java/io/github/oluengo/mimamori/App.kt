package io.github.oluengo.mimamori

import android.app.Application
import io.github.oluengo.mimamori.tor.Tor

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Tor.app = this
    }
}

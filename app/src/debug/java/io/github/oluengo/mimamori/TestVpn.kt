package io.github.oluengo.mimamori

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants

class TestVpn : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            // Android keeps the service bound while the tunnel is open, so stopService is not enough.
            tunnel?.close()
            tunnel = null
            stopSelf()
        } else if (tunnel == null) {
            tunnel = Builder().addAddress("100.87.0.1", 32).addRoute("100.64.0.0", 10)
                .allowFamily(OsConstants.AF_INET).allowFamily(OsConstants.AF_INET6)
                .setMtu(1280).setSession("test").establish()
        }
        return START_NOT_STICKY
    }

    companion object {
        const val STOP = "stop"
    }
}

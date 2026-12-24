package io.github.oluengo.mimamori

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants

class TestVpn : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (tunnel == null) {
            tunnel = Builder().addAddress("100.87.0.1", 32).addRoute("100.64.0.0", 10)
                .allowFamily(OsConstants.AF_INET).allowFamily(OsConstants.AF_INET6)
                .setMtu(1280).setSession("test").establish()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        tunnel?.close()
        super.onDestroy()
    }
}

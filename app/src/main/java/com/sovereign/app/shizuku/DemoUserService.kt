package com.sovereign.app.shizuku

import android.content.Context
import android.os.Binder
import android.os.Parcel
import android.os.Process

/**
 * Stage 3 P4 self-test user service.
 *
 * A minimal Shizuku user service that ships inside Sovereign itself.
 * When the server starts it (through the standard addUserService
 * path), this class is loaded from Sovereign's APK into a fresh
 * app_process running with the server's identity (shell), exactly
 * like any third-party app's user service. The self-test binds it,
 * sends TRANSACTION_PING, and expects the pong string back carrying
 * the service process's own uid - proof the whole user-service
 * round trip works, not just the newProcess path.
 *
 * The server-side loader (rikka.shizuku.server.UserService.create)
 * instantiates this class reflectively, trying a (Context)
 * constructor first - hence the constructor below. It must stay
 * public with a public (Context) constructor.
 */
class DemoUserService(@Suppress("UNUSED_PARAMETER") context: Context) : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == TRANSACTION_PING) {
            reply?.writeString(
                "pong - user service running as uid=" + Process.myUid() +
                    " pid=" + Process.myPid()
            )
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        const val TRANSACTION_PING = 1
    }
}

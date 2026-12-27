package com.leaf.installer.data.privilege

import android.content.Context

/**
 * Una sola instancia de PrivilegeManager para toda la app (v1.0: solo Shizuku).
 */
object PrivilegeHolder {
    @Volatile
    private var instance: PrivilegeManager? = null

    fun get(context: Context): PrivilegeManager =
        instance ?: synchronized(this) {
            instance ?: PrivilegeManager(context.applicationContext).also { instance = it }
        }
}

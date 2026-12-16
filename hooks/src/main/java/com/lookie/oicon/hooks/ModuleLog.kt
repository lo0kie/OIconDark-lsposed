package com.lookie.oicon.hooks

import android.util.Log
import com.lookie.oicon.contract.ModuleContract
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

object ModuleLog {
    private val loggedOnce =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    @Suppress("NOTHING_TO_INLINE")
    inline fun debug(message: String) {
        Log.d(ModuleContract.LOG_TAG, message)
    }

    fun info(message: String) {
        Log.i(ModuleContract.LOG_TAG, message)
    }

    fun warn(message: String, throwable: Throwable? = null) {
        if (throwable == null) {
            Log.w(ModuleContract.LOG_TAG, message)
        } else {
            Log.w(ModuleContract.LOG_TAG, message, throwable)
        }
    }

    fun error(message: String, throwable: Throwable? = null) {
        if (throwable == null) {
            Log.e(ModuleContract.LOG_TAG, message)
        } else {
            Log.e(ModuleContract.LOG_TAG, message, throwable)
        }
    }

    fun warnOnce(key: String, message: String, throwable: Throwable? = null) {
        if (loggedOnce.add(key)) warn(message, throwable)
    }

    fun errorOnce(key: String, message: String, throwable: Throwable? = null) {
        if (loggedOnce.add(key)) error(message, throwable)
    }
}

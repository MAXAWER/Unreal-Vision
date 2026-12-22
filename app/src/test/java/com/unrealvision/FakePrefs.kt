package com.unrealvision

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** Settings without a phone: [chosen] ones by their stored names, and all others at their defaults. */
fun fakePrefs(vararg chosen: Pair<String, Any>): Prefs {
    val store = fake(SharedPreferences::class.java, chosen.toMap())
    return Prefs(object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = store
    })
}

/** Answers with what is [stored], else with the default it is given; a chained call gets itself. */
private fun <T> fake(type: Class<T>, stored: Map<String, Any>): T = type.cast(
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
        when {
            method.name == "edit" -> fake(SharedPreferences.Editor::class.java, emptyMap())
            method.returnType == SharedPreferences.Editor::class.java -> self
            method.returnType == Void.TYPE -> null
            else -> stored[args?.firstOrNull()] ?: args?.lastOrNull()
        }
    },
)!!

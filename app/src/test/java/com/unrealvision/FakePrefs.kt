package com.unrealvision

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** Settings without a phone: [chosen] ones by their stored names, and all others at their defaults. */
fun fakePrefs(vararg chosen: Pair<String, Any>): Prefs = prefsOn(fake(SharedPreferences::class.java, chosen.toMap()))

/** Settings kept in [store]. */
fun prefsOn(store: SharedPreferences): Prefs = Prefs(object : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = store
})

/** Settings in memory that remember what is written: [values] is what they hold. */
fun memoryStore(values: MutableMap<String, Any?>): SharedPreferences {
    lateinit var editor: SharedPreferences.Editor
    editor = Proxy.newProxyInstance(
        SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java),
    ) { _, method, args ->
        when {
            method.name == "remove" -> values.remove(args[0])
            method.name.startsWith("put") -> values[args[0] as String] = args[1]
        }
        if (method.returnType == Boolean::class.javaPrimitiveType) true else if (method.returnType == Void.TYPE) null else editor
    } as SharedPreferences.Editor
    return Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java),
    ) { _, method, args ->
        when (method.name) {
            "edit" -> editor
            "contains" -> args[0] in values
            else -> values[args[0]] ?: args[1]
        }
    } as SharedPreferences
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

package dev.ely.gamepad

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** [short] is for the narrow status strip on the controller. */
enum class Mode(val label: String, val short: String = label) { WIFI("Wi-Fi"), USB("USB"), BLUETOOTH("Bluetooth", "BT") }
enum class Skin { CYBERPUNK, FLAT }

class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var layout by enum(Layout.XBOX)
    var haptics by value(true)
    var analogTriggers by value(false)

    var mode by enum(Mode.WIFI)
    var host by value("")
    var hostName by value("")
    var bluetoothAddress by value("")

    var skin by enum(Skin.CYBERPUNK)
    var background by value(Color.BLACK)
    var controls by value(Color.WHITE)
    var accent by value(Color.WHITE)

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> value(default: T) = object : ReadWriteProperty<Any, T> {
        override fun getValue(thisRef: Any, property: KProperty<*>) =
            prefs.all[property.name] as T? ?: default

        override fun setValue(thisRef: Any, property: KProperty<*>, value: T) = prefs.edit().run {
            when (value) {
                is Boolean -> putBoolean(property.name, value)
                is Int -> putInt(property.name, value)
                else -> putString(property.name, value as String)
            }
            apply()
        }
    }

    private inline fun <reified T : Enum<T>> enum(default: T) = object : ReadWriteProperty<Any, T> {
        override fun getValue(thisRef: Any, property: KProperty<*>) =
            enumValues<T>().find { it.name == prefs.getString(property.name, null) } ?: default

        override fun setValue(thisRef: Any, property: KProperty<*>, value: T) =
            prefs.edit().putString(property.name, value.name).apply()
    }
}

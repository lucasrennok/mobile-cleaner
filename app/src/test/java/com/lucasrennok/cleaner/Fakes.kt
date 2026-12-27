package com.lucasrennok.cleaner

import android.content.SharedPreferences
import com.lucasrennok.cleaner.core.vault.DeviceKey
import com.lucasrennok.cleaner.core.vault.InvalidVaultFileException
import com.lucasrennok.cleaner.core.vault.KdfCost

/** O Keystore só existe em um aparelho. Aqui um XOR no lugar mostra se a camada foi mesmo aplicada. */
class FakeDeviceKey : DeviceKey {
    override fun protect(data: ByteArray) = byteArrayOf(7) + data.xor()
    override fun reveal(data: ByteArray): ByteArray {
        if (data.isEmpty() || data[0] != 7.toByte()) throw InvalidVaultFileException("Outro aparelho.")
        return data.copyOfRange(1, data.size).xor()
    }

    private fun ByteArray.xor() = ByteArray(size) { (this[it].toInt() xor 0x5a).toByte() }
}

/** O menor custo aceito, para os testes não demorarem. */
val TEST_COST = KdfCost(memoryKib = 19 * 1024, iterations = 2)

class FakePreferences : SharedPreferences {
    private val values = HashMap<String, Any?>()

    override fun getAll(): Map<String, *> = values
    override fun getString(key: String, default: String?) = values[key] as String? ?: default
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, default: Set<String>?) = values[key] as Set<String>? ?: default
    override fun getInt(key: String, default: Int) = values[key] as Int? ?: default
    override fun getLong(key: String, default: Long) = values[key] as Long? ?: default
    override fun getFloat(key: String, default: Float) = values[key] as Float? ?: default
    override fun getBoolean(key: String, default: Boolean) = values[key] as Boolean? ?: default
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        override fun putString(key: String, value: String?) = set(key, value)
        override fun putStringSet(key: String, value: Set<String>?) = set(key, value)
        override fun putInt(key: String, value: Int) = set(key, value)
        override fun putLong(key: String, value: Long) = set(key, value)
        override fun putFloat(key: String, value: Float) = set(key, value)
        override fun putBoolean(key: String, value: Boolean) = set(key, value)
        override fun remove(key: String) = also { values.remove(key) }
        override fun clear() = also { values.clear() }
        override fun commit() = true
        override fun apply() = Unit
        private fun set(key: String, value: Any?) = also { values[key] = value }
    }
}

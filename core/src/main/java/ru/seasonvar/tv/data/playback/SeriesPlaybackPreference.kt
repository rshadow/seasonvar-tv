package ru.seasonvar.tv.data.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A missing series choice follows the default, even when it changes later. */
abstract class SeriesPlaybackPreference<T : Any>(
    private val key: String,
    initial: T,
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
    private val decode: (String?) -> T?,
    private val encode: (T) -> String,
) {
    private val mutableDefault = MutableStateFlow(decode(read(key)) ?: initial)
    protected val defaultValue = mutableDefault.asStateFlow()

    fun setDefault(value: T) {
        write(key, encode(value))
        mutableDefault.value = value
    }

    fun overrideFor(serialId: String?): T? = serialId?.takeIf { it.isNotBlank() }?.let {
        decode(read("${key}_serial_$it"))
    }

    fun effective(serialId: String?): T = overrideFor(serialId) ?: defaultValue.value

    fun setOverride(serialId: String, value: T?) {
        require(serialId.isNotBlank())
        write("${key}_serial_$serialId", value?.let(encode))
    }
}

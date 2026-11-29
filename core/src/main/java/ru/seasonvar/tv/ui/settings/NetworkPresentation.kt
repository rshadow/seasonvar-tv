package ru.seasonvar.tv.ui.settings

import ru.seasonvar.core.R
import ru.seasonvar.tv.data.network.*
import ru.seasonvar.tv.data.network.pac.PacCoordinator
import ru.seasonvar.tv.data.network.pac.PacManager
import ru.seasonvar.tv.data.network.pac.PacState
import ru.seasonvar.tv.data.settings.PacRefreshInterval

enum class ProxyChoice(val label: Int) {
    OFF(R.string.proxy_off), HTTP(R.string.proxy_http), SOCKS(R.string.proxy_socks5),
    PAC(R.string.proxy_pac), ANTIZAPRET(R.string.proxy_antizapret);

    val usesPac get() = this == PAC || this == ANTIZAPRET
    val usesServer get() = this == HTTP || this == SOCKS

    fun configuration(address: String, host: String, port: String, username: String, password: String): ProxyConfiguration =
        when (this) {
            OFF -> ProxyConfiguration.Disabled
            ANTIZAPRET -> ProxyConfiguration.AntiZapret
            PAC -> ProxyConfiguration.Pac(address.trim())
            HTTP, SOCKS -> ProxyConfiguration.Server(canonicalHost(host), port.toInt(), username, password,
                if (this == SOCKS) ProxyProtocol.SOCKS5 else ProxyProtocol.HTTP_CONNECT)
        }

    fun pacCandidate(address: String): ProxyConfiguration? = if (usesPac)
        runCatching { configuration(address, "", "", "", "") }.getOrNull() else null

    companion object {
        fun from(value: ProxyConfiguration) = when (value) {
            ProxyConfiguration.Disabled -> OFF
            ProxyConfiguration.Unavailable -> HTTP
            ProxyConfiguration.AntiZapret -> ANTIZAPRET
            is ProxyConfiguration.Pac -> PAC
            is ProxyConfiguration.Server -> if (value.protocol == ProxyProtocol.SOCKS5) SOCKS else HTTP
        }
    }
}

fun proxyLabel(value: ProxyConfiguration): Int =
    if (value == ProxyConfiguration.Unavailable) R.string.proxy_unavailable else ProxyChoice.from(value).label

fun connectionLabel(target: ConnectionTarget): Int = when (target) {
    ConnectionTarget.SITE -> R.string.connection_site
    ConnectionTarget.POSTERS -> R.string.connection_posters
    ConnectionTarget.VIDEO -> R.string.connection_video
}

fun connectionResultLabel(result: ConnectionResult): Int = when (result.status) {
    ConnectionStatus.CHECKING -> R.string.connection_checking
    ConnectionStatus.AVAILABLE -> R.string.connection_available
    ConnectionStatus.FAILED -> when (result.failure) {
        ConnectionFailure.TIMEOUT -> R.string.connection_timeout
        ConnectionFailure.TLS -> R.string.connection_tls_failure
        ConnectionFailure.HTTP -> R.string.connection_http_failure
        ConnectionFailure.CONTENT -> R.string.connection_content_failure
        ConnectionFailure.SOURCE -> R.string.connection_source_failure
        else -> R.string.connection_network_failure
    }
}

fun pacIntervalLabel(interval: PacRefreshInterval): Int = when (interval) {
    PacRefreshInterval.HOUR -> R.string.pac_hour
    PacRefreshInterval.SIX_HOURS -> R.string.pac_six_hours
    PacRefreshInterval.TWELVE_HOURS -> R.string.pac_twelve_hours
    PacRefreshInterval.DAY -> R.string.pac_day
    PacRefreshInterval.WEEK -> R.string.pac_week
}

fun pacStatusLabel(state: PacState): Int? = when {
    state.downloading -> R.string.pac_loading
    state.preparing -> R.string.pac_preparing
    state.failure != null -> R.string.pac_first_failed
    else -> null
}

suspend fun PacCoordinator.refreshPac(manager: PacManager, config: NetworkConfiguration): Boolean =
    try { manager.refresh(config) } finally { reschedule() }

suspend fun PacCoordinator.setPacInterval(manager: PacManager, interval: PacRefreshInterval) {
    manager.setInterval(interval)
    reschedule()
}

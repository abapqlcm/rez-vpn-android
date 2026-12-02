/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.strongswan.android.data.ManagedVpnProfile
import org.strongswan.android.data.VpnProfile
import org.strongswan.android.data.VpnProfileSource
import org.strongswan.android.data.VpnType
import org.strongswan.android.logic.CharonVpnService
import org.strongswan.android.logic.VpnStateService
import org.strongswan.android.ui.VpnProfileControlActivity
import org.strongswan.android.utils.Constants

/** Connection state as shown by the UI, derived from VpnStateService only */
enum class ConnState { NO_PROFILE, DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

/** A VPN profile as shown by the UI */
data class ProfileInfo(
    val uuid: String,
    val name: String,
    val gateway: String,
    val typeLabel: String,
    /** imported from a .sswan file/QR/link (false: created manually in the app) */
    val imported: Boolean,
    /** server location, only known for imported profiles */
    val location: ServerLocation?,
    val managed: Boolean,
    val id: Long
) {
    /** strongSwan only implements IKEv2 for this app */
    val protocol: String get() = "IKEv2"
}

data class VpnUiState(
    val conn: ConnState = ConnState.NO_PROFILE,
    /** active profile while a connection exists, otherwise the selected one */
    val profile: ProfileInfo? = null,
    val profiles: List<ProfileInfo> = emptyList(),
    /** error message of VpnStateService, if any */
    val errorText: String? = null,
    /** seconds until the next automatic retry, 0 if none */
    val retryIn: Int = 0,
    /** elapsedRealtime() when the connection was established, 0 if not connected */
    val connectedSince: Long = 0L,
    /** whether the state service is bound yet (state unknown before) */
    val ready: Boolean = false
)

/** Real traffic counters of the TUN device of the current connection */
data class TrafficSnapshot(
    /** false if the counters can't be read (no native library) */
    val available: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val rxPackets: Long,
    val txPackets: Long,
    /** smoothed throughput in bits per second, null before two samples exist */
    val rxBps: Double?,
    val txBps: Double?
) {
    companion object {
        val NONE = TrafficSnapshot(false, 0, 0, 0, 0, null, null)
    }
}

/**
 * Fixed size circular buffer of throughput samples (bits/s) used by the live
 * traffic graph.  Written on the main thread once per second, read while
 * drawing; no allocations after construction.
 */
class TrafficHistory(val capacity: Int) {
    private val rx = FloatArray(capacity)
    private val tx = FloatArray(capacity)
    private var head = 0
    var count = 0
        private set
    /** uptime in ms of the last sample, used to scroll the graph smoothly */
    var lastSampleAt = 0L
        private set

    fun push(rxBps: Float, txBps: Float) {
        rx[head] = rxBps
        tx[head] = txBps
        head = (head + 1) % capacity
        if (count < capacity) count++
        lastSampleAt = SystemClock.uptimeMillis()
    }

    fun clear() {
        rx.fill(0f)
        tx.fill(0f)
        head = 0
        count = 0
    }

    /** i = 0 is the oldest sample, capacity - 1 the newest; missing samples are 0 */
    fun rxAt(i: Int): Float = rx[(head + i) % capacity]
    fun txAt(i: Int): Float = tx[(head + i) % capacity]

    fun max(): Float {
        var m = 0f
        for (i in 0 until capacity) {
            if (rx[i] > m) m = rx[i]
            if (tx[i] > m) m = tx[i]
        }
        return m
    }
}

/**
 * Bridge between the strongSwan backend (VpnStateService, native traffic
 * counters) and the Compose UI.  Lives as long as the app process and is
 * initialized by StrongSwanApplication.
 */
object VpnRepository : VpnStateService.VpnStateListener {
    private const val TAG = "RezVpnRepository"
    private const val UI_PREFS = "rez_ui"
    private const val KEY_SELECTED = "selected_uuid"
    const val KEY_LOW_POWER = "low_power_animation"

    private lateinit var app: Context
    private var initialized = false
    private var service: VpnStateService? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(VpnUiState())
    val state: StateFlow<VpnUiState> = _state

    private val _traffic = MutableStateFlow(TrafficSnapshot.NONE)
    val traffic: StateFlow<TrafficSnapshot> = _traffic

    /** incremented whenever a sample is added to [history] */
    private val _historyVersion = MutableStateFlow(0L)
    val historyVersion: StateFlow<Long> = _historyVersion
    val history = TrafficHistory(60)

    /** round trip time in ms through the tunnel, null if unknown */
    private val _ping = MutableStateFlow<Int?>(null)
    val ping: StateFlow<Int?> = _ping

    private val _sessions = MutableStateFlow<List<SessionRecord>>(emptyList())
    val sessions: StateFlow<List<SessionRecord>> = _sessions

    private var samplerJob: Job? = null
    private var pingJob: Job? = null
    private var uiVisible = false
    private var lastConn = ConnState.NO_PROFILE
    private var sessionStartWall = 0L
    private var sessionProfileName: String? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val svc = (binder as VpnStateService.LocalBinder).getService()
            service = svc
            svc.registerListener(this@VpnRepository)
            update()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            update()
        }
    }

    private val profilesChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            /* a newly imported or created profile becomes the selected one */
            val single = intent.getStringExtra(Constants.VPN_PROFILES_SINGLE)
            if (single != null && intent.getBooleanExtra(EXTRA_SELECT, false)) {
                uiPrefs().edit().putString(KEY_SELECTED, single).apply()
            }
            reloadProfiles()
        }
    }

    /** extra of the VPN_PROFILES_CHANGED broadcast: select the profile */
    const val EXTRA_SELECT = "org.strongswan.android.rez.SELECT"

    @JvmStatic
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        app = context.applicationContext
        _sessions.value = SessionHistory.load(app)
        LocalBroadcastManager.getInstance(app)
            .registerReceiver(profilesChanged, IntentFilter(Constants.VPN_PROFILES_CHANGED))
        app.bindService(Intent(app, VpnStateService::class.java), connection, Context.BIND_AUTO_CREATE)
        reloadProfiles()
    }

    /* ------------------------------------------------------------------ */
    /* profiles                                                            */

    fun reloadProfiles() {
        if (!initialized) return
        scope.launch {
            val list = withContext(Dispatchers.IO) { loadProfiles() }
            _profiles = list
            update()
            resolveLocations(list, force = false)
        }
    }

    /**
     * Imported profiles without a location (e.g. the server is an IP
     * address): look the server up with GeoIP in the background.  Retried
     * through the tunnel once connected.
     */
    private fun resolveLocations(list: List<ProfileInfo>, force: Boolean) {
        for (p in list) {
            if (!p.imported || p.gateway.isBlank()) continue
            if (p.location != null && !p.location.countryOnly) continue
            if (!force && !GeoIp.shouldLookup(app, p.gateway)) continue
            if (!geoPending.add(p.gateway)) continue
            scope.launch {
                val before = p.location
                val found = try {
                    GeoIp.lookup(app, p.gateway, force)
                } catch (e: Exception) {
                    null
                } finally {
                    geoPending.remove(p.gateway)
                }
                if (found != null && found != before) {
                    Log.i(TAG, "server ${p.gateway} located in ${found.city}")
                    reloadProfiles()
                }
            }
        }
    }

    private val geoPending = HashSet<String>()

    private var _profiles: List<ProfileInfo> = emptyList()

    private fun loadProfiles(): List<ProfileInfo> {
        return try {
            val source = VpnProfileSource(app)
            source.open()
            try {
                source.getAllVpnProfiles().map { toInfo(it) }.sortedBy { it.name.lowercase() }
            } finally {
                source.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load profiles", e)
            emptyList()
        }
    }

    private fun toInfo(p: VpnProfile): ProfileInfo {
        val uuid = p.getUUID().toString()
        val imported = ProfileLocations.isImported(app, uuid)
        return ProfileInfo(
            uuid = uuid,
            name = p.getName() ?: "",
            gateway = p.getGateway() ?: "",
            typeLabel = typeLabel(p.getVpnType()),
            imported = imported,
            location = if (imported) {
                ProfileLocations.locationFor(app, uuid) ?: GeoIp.cached(app, p.getGateway() ?: "")
            } else null,
            managed = p is ManagedVpnProfile,
            id = p.getId()
        )
    }

    private fun typeLabel(type: VpnType?): String = when (type) {
        VpnType.IKEV2_EAP -> "IKEv2 EAP (Username/Password)"
        VpnType.IKEV2_CERT -> "IKEv2 Certificate"
        VpnType.IKEV2_CERT_EAP -> "IKEv2 Certificate + EAP"
        VpnType.IKEV2_EAP_TLS -> "IKEv2 EAP-TLS"
        VpnType.IKEV2_BYOD_EAP -> "IKEv2 EAP (BYOD)"
        null -> "IKEv2"
    }

    private fun uiPrefs() = app.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)

    fun select(uuid: String) {
        uiPrefs().edit().putString(KEY_SELECTED, uuid).apply()
        /* also used by the quick settings tile */
        PreferenceManager.getDefaultSharedPreferences(app).edit()
            .putString(Constants.PREF_MRU_VPN_PROFILE, uuid).apply()
        update()
    }

    private fun selectedProfile(): ProfileInfo? {
        val list = _profiles
        if (list.isEmpty()) return null
        val sel = uiPrefs().getString(KEY_SELECTED, null)
            ?: PreferenceManager.getDefaultSharedPreferences(app).getString(Constants.PREF_MRU_VPN_PROFILE, null)
        return list.firstOrNull { it.uuid == sel } ?: list.first()
    }

    fun deleteProfile(uuid: String) {
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val source = VpnProfileSource(app)
                    source.open()
                    try {
                        val p = source.getVpnProfile(java.util.UUID.fromString(uuid))
                        if (p != null) source.deleteVpnProfile(p)
                    } finally {
                        source.close()
                    }
                    ProfileLocations.forget(app, uuid)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete profile", e)
                }
            }
            reloadProfiles()
        }
    }

    var lowPowerAnimation: Boolean
        get() = if (initialized) uiPrefs().getBoolean(KEY_LOW_POWER, false) else false
        set(value) {
            uiPrefs().edit().putBoolean(KEY_LOW_POWER, value).apply()
        }

    /* ------------------------------------------------------------------ */
    /* connection control                                                  */

    /**
     * Start the real connection through strongSwan's control activity, which
     * asks for the VPN permission, passwords etc.  Ignored while a connection
     * attempt is already running.
     */
    fun connect(context: Context, uuid: String) {
        val c = _state.value.conn
        if (c == ConnState.CONNECTING || c == ConnState.CONNECTED || c == ConnState.DISCONNECTING) return
        val intent = Intent(context, VpnProfileControlActivity::class.java)
        intent.action = VpnProfileControlActivity.START_PROFILE
        intent.putExtra(VpnProfileControlActivity.EXTRA_VPN_PROFILE_UUID, uuid)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun disconnect() {
        service?.disconnect()
    }

    /** Toggle the connection of the profile shown on the home screen */
    fun toggle(context: Context) {
        val s = _state.value
        when (s.conn) {
            ConnState.CONNECTED, ConnState.CONNECTING -> disconnect()
            ConnState.ERROR -> {
                /* cancel the retry/failed connection */
                disconnect()
            }
            ConnState.DISCONNECTED -> s.profile?.let { connect(context, it.uuid) }
            else -> {}
        }
    }

    /* ------------------------------------------------------------------ */
    /* state                                                               */

    override fun stateChanged() {
        update()
    }

    private fun update() {
        val svc = service
        val profiles = _profiles
        var conn: ConnState
        var profile: ProfileInfo? = null
        var errorText: String? = null
        var retryIn = 0
        if (svc == null) {
            profile = selectedProfile()
            conn = if (profile == null) ConnState.NO_PROFILE else ConnState.DISCONNECTED
        } else {
            val st = svc.getState()
            val err = svc.getErrorState()
            val active = svc.getProfile()
            conn = when {
                err != VpnStateService.ErrorState.NO_ERROR -> ConnState.ERROR
                st == VpnStateService.State.CONNECTING -> ConnState.CONNECTING
                st == VpnStateService.State.CONNECTED -> ConnState.CONNECTED
                st == VpnStateService.State.DISCONNECTING -> ConnState.DISCONNECTING
                else -> ConnState.DISCONNECTED
            }
            if (conn == ConnState.ERROR) {
                errorText = app.getString(svc.getErrorText())
                retryIn = svc.getRetryIn()
            }
            profile = if (active != null && conn != ConnState.DISCONNECTED) {
                profiles.firstOrNull { it.uuid == active.getUUID().toString() } ?: toInfo(active)
            } else {
                selectedProfile()
            }
            if (profile == null && conn == ConnState.DISCONNECTED) conn = ConnState.NO_PROFILE
        }
        val prev = _state.value
        var since = prev.connectedSince
        if (conn == ConnState.CONNECTED && prev.conn != ConnState.CONNECTED) {
            since = SystemClock.elapsedRealtime()
        } else if (conn != ConnState.CONNECTED) {
            since = 0L
        }
        onTransition(lastConn, conn, profile)
        lastConn = conn
        _state.value = VpnUiState(conn, profile, profiles, errorText, retryIn, since, svc != null)
        runCatching { org.strongswan.android.rez.RezWidget.refresh(app, _state.value) }
    }

    private fun onTransition(from: ConnState, to: ConnState, profile: ProfileInfo?) {
        if (from == to) return
        val tunnel = to == ConnState.CONNECTING || to == ConnState.CONNECTED || to == ConnState.DISCONNECTING
        if (to == ConnState.CONNECTING && from != ConnState.CONNECTED) {
            /* new connection attempt: counters are reset by the backend */
            history.clear()
            _historyVersion.value++
            _traffic.value = TrafficSnapshot.NONE
        }
        if (tunnel && samplerJob == null) startSampler()
        if (!tunnel) stopSampler()
        if (to == ConnState.CONNECTED) {
            sessionStartWall = System.currentTimeMillis()
            sessionProfileName = profile?.name
            /* the GeoIP services may only be reachable through the tunnel */
            if (profile != null && (profile.location == null || profile.location.countryOnly)) {
                resolveLocations(listOf(profile), force = true)
            }
        }
        if (from == ConnState.CONNECTED && to != ConnState.CONNECTED) {
            val counters = readCounters()
            val record = SessionRecord(
                profile = sessionProfileName ?: "",
                start = sessionStartWall,
                end = System.currentTimeMillis(),
                rxBytes = counters?.getOrNull(0) ?: -1,
                txBytes = counters?.getOrNull(1) ?: -1,
                endReason = if (to == ConnState.ERROR) "error" else "disconnected"
            )
            _sessions.value = SessionHistory.append(app, record)
        }
        updatePingJob(to)
    }

    private fun readCounters(): LongArray? = try {
        CharonVpnService.getTrafficCounters()
    } catch (e: Throwable) {
        null
    }

    private fun startSampler() {
        samplerJob = scope.launch {
            var lastRx = -1L
            var lastTx = -1L
            var lastAt = 0L
            var rxRate: Double? = null
            var txRate: Double? = null
            while (isActive) {
                val c = readCounters()
                val now = SystemClock.elapsedRealtime()
                if (c == null || c.size < 4) {
                    _traffic.value = TrafficSnapshot.NONE
                } else {
                    if (lastRx >= 0 && now > lastAt && c[0] >= lastRx && c[1] >= lastTx) {
                        val dt = (now - lastAt) / 1000.0
                        val r = (c[0] - lastRx) * 8 / dt
                        val t = (c[1] - lastTx) * 8 / dt
                        /* exponential moving average against jitter */
                        rxRate = rxRate?.let { it + (r - it) * 0.5 } ?: r
                        txRate = txRate?.let { it + (t - it) * 0.5 } ?: t
                        if (_state.value.conn == ConnState.CONNECTED) {
                            history.push(rxRate!!.toFloat(), txRate!!.toFloat())
                            _historyVersion.value++
                        }
                    }
                    lastRx = c[0]
                    lastTx = c[1]
                    lastAt = now
                    _traffic.value = TrafficSnapshot(true, c[0], c[1], c[2], c[3], rxRate, txRate)
                }
                delay(1000)
            }
        }
    }

    private fun stopSampler() {
        samplerJob?.cancel()
        samplerJob = null
        _traffic.value = TrafficSnapshot.NONE
    }

    /* ------------------------------------------------------------------ */
    /* latency                                                             */

    /** Called by the UI so the latency is only measured while it is visible */
    fun setUiVisible(visible: Boolean) {
        if (!initialized) return
        uiVisible = visible
        updatePingJob(_state.value.conn)
    }

    private fun updatePingJob(conn: ConnState) {
        val want = uiVisible && conn == ConnState.CONNECTED
        if (want && pingJob == null) {
            pingJob = scope.launch {
                var smoothed: Double? = null
                var failures = 0
                while (isActive) {
                    val host = _state.value.profile?.gateway
                    val ms = if (host.isNullOrBlank()) null else Pinger.ping(host)
                    if (ms != null) {
                        failures = 0
                        smoothed = smoothed?.let { it + (ms - it) * 0.4 } ?: ms
                        _ping.value = Math.round(smoothed!!).toInt()
                    } else if (++failures >= 2) {
                        /* the server doesn't answer ICMP echo requests */
                        smoothed = null
                        _ping.value = null
                    }
                    delay(4000)
                }
            }
        } else if (!want) {
            pingJob?.cancel()
            pingJob = null
            if (conn != ConnState.CONNECTED) _ping.value = null
        }
    }
}

package com.obddash

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.SystemClock
import com.obddash.obd.Dtc
import com.obddash.obd.EcuNotRespondingException
import com.obddash.obd.Elm327
import com.obddash.obd.ObdParser
import com.obddash.obd.RangerPid
import com.obddash.obd.RangerSample
import com.obddash.obd.Pid
import com.obddash.obd.Readiness
import com.obddash.trips.DrivingScore
import com.obddash.trips.Fix
import com.obddash.trips.LocationTracker
import com.obddash.trips.Trip
import com.obddash.trips.TripLog
import com.obddash.trips.TripRecorder
import com.obddash.trips.TripStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class ConnState { Idle, Connecting, Connected, Error }

/** Sampling cadence for display history, independent of OBD polling. */
const val HISTORY_STEP_MS = 250L
private const val RETAINED_POINTS = 3600 // 15 minutes at 4 Hz
internal const val FUEL_FLOW_HISTORY = "FUEL_FLOW_HISTORY"
const val VOLTAGE_KEY = "VOLTAGE"
/** History/tile key for the current trip's average fuel economy. */
const val FUEL_AVG_KEY = "FUEL_AVG"
/** History/tile key for instant fuel economy right now. */
const val FUEL_INSTANT_KEY = "FUEL_INSTANT"
/** Tiles computed from the MAF fuel estimate, so they need a MAF sensor. */
val MAF_TILE_KEYS = setOf(FUEL_AVG_KEY, FUEL_INSTANT_KEY)

/** Maximum user-selected plots in the responsive car grid. */
const val MAX_CAR_TILES = 12

/** Tiles the car screen shows until the user picks their own, in display order. */
val DEFAULT_CAR_TILES = listOf(
    Pid.RPM.name, Pid.SPEED.name, RangerPid.SUMP.name, RangerPid.SLIP.name, RangerPid.DESIRED_SLIP.name,
    RangerPid.GEAR.name, Pid.COOLANT.name, FUEL_INSTANT_KEY, VOLTAGE_KEY, Pid.LOAD.name,
)

/** All numeric PIDs, raw PIDs, adapter fields and computed readings are selectable. */
val CAR_TILE_KEYS: List<String> =
    listOf(VOLTAGE_KEY) + Pid.entries.map { it.name } +
        FUEL_AVG_KEY + FUEL_INSTANT_KEY + EXTRA_TILE_KEYS + SENSOR_CODES.map(::rawTileKey)

data class PairedDevice(val name: String, val address: String, val likelyObd: Boolean)

data class CodesState(
    val loading: Boolean = false,
    val read: Boolean = false,
    val milOn: Boolean? = null,
    val storedCount: Int? = null,
    val stored: List<Dtc> = emptyList(),
    val pending: List<Dtc> = emptyList(),
    /** Emissions readiness monitors; null if the car didn't answer PID 01 in full. */
    val readiness: Readiness? = null,
    val error: String? = null,
    val info: String? = null,
)

/** Android Auto dashboard colours. [AUTO] follows the car's day/night signal (headlights / light sensor). */
enum class CarTheme(val label: String) { AUTO("Auto"), DAY("Day"), NIGHT("Night") }

/** Phone app colours. [SYSTEM] follows the phone's dark-mode setting. */
enum class AppTheme(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

data class UiState(
    val scanningFaults: Boolean = false,
    val parkedScanNote: String = "",
    val faultScanNote: String = "",
    val connectionLogs: List<File> = emptyList(),
    val faultReports: List<File> = emptyList(),
    val conn: ConnState = ConnState.Idle,
    val message: String? = null,
    val deviceName: String? = null,
    val protocol: String? = null,
    val demo: Boolean = false,
    val values: Map<Pid, Float> = emptyMap(),
    val supported: Set<Pid> = Pid.entries.filter { it.dashboard }.toSet(),
    /** Supported PIDs with no numeric decoder, shown as raw bytes on the Sensors tab. */
    val rawSupported: List<Int> = emptyList(),
    val rawValues: Map<Int, String> = emptyMap(),
    /** Monotonic timestamp of each successful PID response. */
    val sampledAt: Map<Int, Long> = emptyMap(),
    val instant: InstantFuel = InstantFuel(null, null, null),
    val dpf: Map<com.obddash.obd.Dpf, Float> = emptyMap(),
    val temperatures: Map<com.obddash.obd.TempProbe, Float> = emptyMap(),
    val transmission: Map<RangerPid, RangerSample> = emptyMap(),
    val adapterVersion: String? = null,
    val voltage: Float? = null,
    val readingsPerSec: Float = 0f,
    val imperial: Boolean = false,
    val carTheme: CarTheme = CarTheme.AUTO,
    val appTheme: AppTheme = AppTheme.DARK,
    /** Tile keys (see [CAR_TILE_KEYS]) shown on the Android Auto screen, in order. */
    val carTiles: List<String> = DEFAULT_CAR_TILES,
    val suspendOutsideAuto: Boolean = true,
    val projected: Boolean = false,
    val bluetoothAvailable: Boolean = true,
    val bluetoothOn: Boolean = false,
    val pairedDevices: List<PairedDevice> = emptyList(),
    val lastAddress: String? = null,
    val codes: CodesState = CodesState(),
    val trips: List<Trip> = emptyList(),
    val recordingTripId: Long? = null,
    val tripDistanceKm: Double = 0.0,
    /** Fuel integrated over valid logged intervals. */
    val tripFuelLiters: Double? = null,
    val tripEconomyKm: Double = tripDistanceKm,
    val tripEconomyLitres: Double? = tripFuelLiters,
    /** Recent samples keyed by Pid.name (or [VOLTAGE_KEY]); NaN marks a missing reading. */
    val historyTimes: LongArray = longArrayOf(),
    val history: Map<String, FloatArray> = emptyMap(),
    val profile: Profile = Profile(),
    /** VIN reported by the connected car (mode 09), if any. */
    val carVin: String? = null,
    val vinReading: Boolean = false,
) {
    fun tileHistory(key: String) = history[if (key == FUEL_INSTANT_KEY && instant.idle) FUEL_FLOW_HISTORY else key]

    val tripLitersPer100Km: Double?
        get() = tripEconomyLitres?.takeIf { tripEconomyKm >= 0.5 }?.let { 100 * it / tripEconomyKm }

    val instantLitersPer100Km: Double?
        get() = instant.per100

    val instantDisplay: Double? get() = if (instant.idle) {
        instant.lph?.let { if (imperial) it * 0.264172 else it }
    } else economyDisplay(instant.per100)

    fun economyDisplay(value: Double?): Double? =
        if (imperial) value?.takeIf { it > 0 }?.let { 235.215 / it } else value

}

/** App-wide OBD connection and state, shared by the phone UI and the Android Auto screen. */
class ObdController(app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val prefs = app.getSharedPreferences("obddash", Context.MODE_PRIVATE)
    private val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val reportsDir = File(app.filesDir, "fault-reports")
    private fun connectionFiles() = reportsDir.listFiles().orEmpty()
        .filter { it.name.startsWith("Connection_") && it.extension == "txt" }
        .sortedByDescending { it.lastModified() }

    private val logEvents = kotlinx.coroutines.channels.Channel<String>(256)

    private fun logEvent(message: String) {
        logEvents.trySend(java.time.OffsetDateTime.now().toString() + "  " + message)
    }

    // One writer keeps disk access off the adapter and UI threads. Publish only sealed logs.
    private fun startLoggingEvents() {
        scope.launch(Dispatchers.IO) {
            var file: File? = null
            for (line in logEvents) {
                runCatching {
                    reportsDir.mkdirs()
                    val target = file ?: File.createTempFile("Connection_" + java.time.LocalDate.now() + "-", ".txt", reportsDir)
                    target.appendText(line + "\n")
                    file = target
                    if (line.endsWith("Session closed") || line.endsWith("Scan ended") || target.length() >= 65536) {
                        file = null
                        val logs = connectionFiles()
                        _state.update { it.copy(connectionLogs = logs) }
                    }
                }
            }
        }
    }

    private fun reports() = reportsDir.listFiles().orEmpty().filter { it.extension == "txt" && !it.name.startsWith("Connection_") }.sortedByDescending { it.name }
    private val tripStore = TripStore(File(app.filesDir, "trips"))
    private val profileStore = ProfileStore(prefs)
    private val location = LocationTracker(app)

    private val _state = MutableStateFlow(
        UiState(
            imperial = prefs.getBoolean(KEY_IMPERIAL, false),
            appTheme = prefs.getString(KEY_APP_THEME, null)
                ?.let { name -> AppTheme.entries.firstOrNull { it.name == name } } ?: AppTheme.DARK,
            carTheme = prefs.getString(KEY_CAR_THEME, null)
                ?.let { name -> CarTheme.entries.firstOrNull { it.name == name } } ?: CarTheme.AUTO,
            carTiles = prefs.getString(KEY_CAR_TILES, null)
                ?.let { saved -> cleanCarTiles(saved.split(',')) }
                ?: prefs.getString("car_tiles", null)?.let { cleanCarTiles(it.split(',') + listOf("RPM", "SPEED")) }
                ?: DEFAULT_CAR_TILES,
            suspendOutsideAuto = prefs.getBoolean(KEY_SUSPEND, true),
            connectionLogs = connectionFiles(),
            faultReports = reports(),
            lastAddress = prefs.getString(KEY_LAST, null),
            bluetoothAvailable = adapter != null,
            trips = tripStore.load(),
            profile = profileStore.load(),
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var session: Job? = null
    private var faultJob: Job? = null
    private var codesJob: Job? = null
    private var elm: Elm327? = null
    private var recorder: TripRecorder? = null
    private var lastAutosave = 0L
    private var autoConnectTried = false
    private var demoCodesCleared = false

    init {
        startLoggingEvents()
        backfillTripSummaries()
    }

    // ---------------------------------------------------------------- devices

    @SuppressLint("MissingPermission")
    fun refreshDevices() {
        val devices = try {
            adapter?.bondedDevices.orEmpty()
                .map { d ->
                    val name = d.name ?: d.address
                    PairedDevice(name, d.address, looksLikeObd(name))
                }
                .sortedWith(compareByDescending<PairedDevice> { it.likelyObd }.thenBy { it.name.lowercase() })
        } catch (ignored: SecurityException) {
            emptyList()
        }
        _state.update { it.copy(pairedDevices = devices, bluetoothOn = runCatching { adapter?.isEnabled == true }.getOrDefault(false)) }
    }

    private var policy = BackgroundConnection(restricted = _state.value.suspendOutsideAuto)
    val sessionAllowed get() = policy.sessionAllowed

    private fun enforcePolicy() {
        if (!sessionAllowed && (_state.value.conn == ConnState.Connecting || _state.value.conn == ConnState.Connected)) {
            disconnect()
        }
    }

    fun setPhoneVisible(visible: Boolean) {
        if (!visible && parkedScanActive) faultJob?.cancel()
        policy = policy.copy(phoneVisible = visible)
        enforcePolicy()
    }

    fun setProjected(projected: Boolean) {
        if (projected == policy.projected) return
        policy = policy.copy(projected = projected, manual = false)
        _state.update { it.copy(projected = projected) }
        if (projected && policy.restricted) {
            val available = connectLastIfIdle()
            android.util.Log.i("ObdProjection", if (available) "Projected; adapter session requested" else "Projected; saved adapter unavailable")
        } else {
            enforcePolicy()
        }
    }

    fun setSuspendOutsideAuto(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SUSPEND, enabled).apply()
        policy = policy.copy(restricted = enabled)
        _state.update { it.copy(suspendOutsideAuto = enabled) }
        enforcePolicy()
    }

    /** Reconnects to the last used adapter once per app launch. */
    fun autoConnectOnce() {
        if (autoConnectTried || !policy.automaticAllowed) return
        autoConnectTried = true
        val s = _state.value
        val last = s.lastAddress ?: return
        if (s.conn == ConnState.Idle && s.pairedDevices.any { it.address == last }) connectLastIfIdle()
    }

    /** Connects to the last used adapter unless already connected/connecting. Used by Android Auto. */
    @SuppressLint("MissingPermission")
    fun connectLastIfIdle(): Boolean {
        if (!policy.automaticAllowed) return false
        val s = _state.value
        if (s.conn == ConnState.Connected || s.conn == ConnState.Connecting) return true
        val last = s.lastAddress ?: return false
        val available = runCatching {
            adapter?.isEnabled == true && adapter.bondedDevices.any { it.address == last }
        }.getOrDefault(false)
        if (!available) return false
        autoConnectTried = true
        beginConnection(last)
        return true
    }

    fun toggleUnits() = setImperial(!_state.value.imperial)

    fun setImperial(imperial: Boolean) {
        prefs.edit().putBoolean(KEY_IMPERIAL, imperial).apply()
        _state.update { it.copy(imperial = imperial) }
    }

    fun setAppTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_APP_THEME, theme.name).apply()
        _state.update { it.copy(appTheme = theme) }
    }

    fun setCarTheme(theme: CarTheme) {
        prefs.edit().putString(KEY_CAR_THEME, theme.name).apply()
        _state.update { it.copy(carTheme = theme) }
    }

    /** Auto → Day → Night → Auto, for the button on the car screen. */
    fun cycleCarTheme() {
        val next = _state.updateAndGet { it.copy(carTheme = CarTheme.entries[(it.carTheme.ordinal + 1) % CarTheme.entries.size]) }
        prefs.edit().putString(KEY_CAR_THEME, next.carTheme.name).apply()
    }

    /** Sets which tiles the car screen shows, in order. Unknown keys and extras past [MAX_CAR_TILES] are dropped. */
    fun setCarTiles(keys: List<String>) {
        val clean = cleanCarTiles(keys)
        prefs.edit().putString(KEY_CAR_TILES, clean.joinToString(",")).apply()
        _state.update { it.copy(carTiles = clean) }
    }

    private fun cleanCarTiles(keys: List<String>): List<String> =
        keys.filter { it in CAR_TILE_KEYS }.distinct().take(MAX_CAR_TILES)

    // ---------------------------------------------------------------- profile

    fun updateProfile(p: Profile) {
        profileStore.save(p)
        _state.update { it.copy(profile = p) }
    }

    /** Re-reads the VIN from the car (button on the profile screen). */
    fun readVinFromCar() {
        val s = _state.value
        if (s.conn != ConnState.Connected || s.vinReading) return
        if (s.demo) {
            _state.update { it.copy(carVin = DEMO_VIN) }
            return
        }
        val e = elm ?: return
        scope.launch { readVin(e, autofill = true) }
    }

    private suspend fun readVin(e: Elm327, autofill: Boolean) {
        _state.update { it.copy(vinReading = true) }
        val vin = try {
            e.readVin()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
        _state.update { it.copy(carVin = vin, vinReading = false) }
        if (vin != null && autofill) autofillFromVin(vin)
    }

    /** Fills empty VIN / make / year fields from the car's VIN; never overwrites what the user typed. */
    private fun autofillFromVin(vin: String) {
        val p = _state.value.profile
        val info = Vin.decode(vin)
        val updated = p.copy(
            vin = p.vin.ifBlank { vin },
            make = p.make.ifBlank { info?.manufacturer.orEmpty() },
            year = p.year.ifBlank { info?.modelYear?.toString().orEmpty() },
        )
        if (updated != p) updateProfile(updated)
    }

    // ---------------------------------------------------------------- live data

    /** Number of reconnect attempts made since the link last dropped (0 = not reconnecting). */
    private var reconnectAttempt = 0

    fun connect(address: String) {
        policy = policy.copy(manual = true)
        if (sessionAllowed) beginConnection(address)
    }

    private fun beginConnection(address: String) {
        stopSession()
        reconnectAttempt = 0
        startSession(address)
    }

    /**
     * Opens the adapter and polls until the link fails. If it fails after having worked
     * (a mid-drive Bluetooth drop, the adapter browning out during engine start, …) it retries
     * with backoff and keeps recording into the same trip, instead of ending the trip.
     */
    @SuppressLint("MissingPermission")
    private fun startSession(address: String) {
        val bt = adapter ?: return
        session = scope.launch {
            val device = bt.getRemoteDevice(address)
            val name = runCatching { device.name }.getOrNull() ?: address
            val reconnecting = reconnectAttempt > 0
            logEvent("Connecting, retry count $reconnectAttempt")
            _state.update {
                it.copy(
                    conn = ConnState.Connecting,
                    message = if (reconnecting) "Connection lost. Reconnecting ($reconnectAttempt/$MAX_RECONNECTS)…"
                    else "Connecting to $name…",
                    deviceName = name,
                    demo = false, dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), values = emptyMap(), voltage = null, protocol = null,
                    codes = if (reconnecting) it.codes else CodesState(),
                    rawValues = emptyMap(), sampledAt = emptyMap(), rawSupported = emptyList(), adapterVersion = null,
                    carVin = if (reconnecting) it.carVin else null,
                )
            }
            var reachedConnected = false
            try {
                val e = Elm327.connect(bt, device).also {
                    elm = it
                    it.onIssue = ::logEvent
                }
                _state.update { it.copy(message = "Talking to the car…") }
                val protocol = e.initialize()
                val supportedCodes = e.supportedPids()
                // If the car won't say what it supports, fall back to the dashboard set.
                val pids = if (supportedCodes.isEmpty()) Pid.entries.filter { it.dashboard }.toSet()
                else Pid.entries.filter { it.code in supportedCodes }.toSet()
                val rawCodes = supportedCodes
                    .filter { Pid.byCode[it] == null && !Pid.isBitmask(it) }
                    .sorted()

                prefs.edit().putString(KEY_LAST, address).apply()
                _state.update {
                    it.copy(
                        conn = ConnState.Connected, message = null, protocol = protocol,
                        supported = pids, rawSupported = rawCodes, adapterVersion = e.version,
                        lastAddress = address,
                    )
                }
                logEvent("Connected $protocol")
                reachedConnected = true
                reconnectAttempt = 0
                // After a reconnect, carry on with the same trip and keep the graphs (they show a gap).
                if (recorder == null) startTrip(demo = false)
                if (historyJob == null) startHistory()
                // VIN in parallel with polling; the adapter mutex interleaves the requests.
                if (_state.value.carVin == null) launch { readVin(e, autofill = true) }
                pollLoop(e, pids, rawCodes)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                logEvent("Link failure $t")
                elm?.close()
                elm = null
                faultJob?.cancel()
                val wasRecovering = reconnectAttempt > 0
                val startingDrive = policy.projected && policy.restricted && !policy.manual
                if ((reachedConnected || wasRecovering || startingDrive) && t !is SecurityException && reconnectAttempt < MAX_RECONNECTS) {
                    reconnectAttempt++
                    logEvent("Reconnect scheduled $reconnectAttempt")
                    _state.update {
                        it.copy(
                            conn = ConnState.Connecting, dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), values = emptyMap(),
                            message = "Connection lost. Reconnecting ($reconnectAttempt/$MAX_RECONNECTS)…",
                        )
                    }
                    delay(if (reconnectAttempt <= 3) 3_000L else 10_000L)
                    startSession(address)
                } else {
                    reconnectAttempt = 0
                    historyJob?.cancel()
                    historyJob = null
                    finishTrip()
                    logEvent("Session closed")
                    _state.update { it.copy(conn = ConnState.Error, message = friendlyError(t), dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), values = emptyMap()) }
                }
            }
        }
    }

    /**
     * Three priority tiers so the dashboard stays responsive however many PIDs the car offers:
     * fast PIDs every cycle, two dashboard PIDs and three background PIDs per cycle.
     */
    private suspend fun pollLoop(e: Elm327, pids: Set<Pid>, rawCodes: List<Int>) {
        val fast = pids.filter { it.fast }.map { it.code }
        val allCodes = (pids.map { it.code } + rawCodes).distinct().sorted()
        val values = HashMap<Pid, Float>()
        val raw = HashMap<Int, String>()
        val sampledAt = HashMap<Int, Long>()
        val transmission = mutableMapOf<RangerPid, RangerSample>()
        val nextAttempt = mutableMapOf<RangerPid, Long>()
        var voltage: Float? = null
        var cycle = 0
        var dashIndex = 0
        val rotation = com.obddash.obd.BackgroundRotation()
        var responses = 0
        var windowStart = SystemClock.elapsedRealtime()
        var rate = 0f
        var quietCycles = 0
        var exhaustReply = ""

        while (currentCoroutineContext().isActive) {
            // Selected car tiles get the same priority as dashboard sensors. Re-evaluate
            // every cycle so changing a tile doesn't require reconnecting the adapter.
            val state = _state.value
            val ranger = e.rangerAddressing && (state.carVin?.startsWith("MNAUMA") == true ||
                (state.profile.make.trim().equals("Ford", true) && state.profile.model.contains("Ranger", true)))
            val eligible = if (ranger && 0x78 !in allCodes) allCodes + 0x78 else allCodes
            val selected = _state.value.carTiles.mapNotNull(::tilePidCode).toSet()
            val dashboard = eligible.filter { it !in fast && (it in selected || Pid.byCode[it]?.dashboard == true) }
            val background = eligible.filter { it !in fast && it !in dashboard }
            val batch = ArrayList<Int>(fast)
            repeat(min(2, dashboard.size)) { batch += dashboard[dashIndex++ % dashboard.size] }
            batch += rotation.next(background, ranger)
            // Read engine RPM last so the next TCM turbine sample can be compared with it.
            val requests = if (quietCycles >= 2) listOf(0) else batch.distinct().sortedBy { it == Pid.RPM.code }
            var answered = false
            for (code in requests) {
                val command = "01%02X".format(java.util.Locale.US, code)
                val physical = ranger && code in com.obddash.obd.PcmMode01.longPids
                val wire = if (physical) e.readLongEnginePid(command) else e.send(command)
                if (code == 0x78) {
                    exhaustReply = wire.lineSequence().joinToString(" / ") { it.trim() }.take(256).ifBlank { "TIMEOUT" }
                }
                val reply = if (physical) com.obddash.obd.PcmMode01.message(wire, code).orEmpty() else wire
                val payload = ObdParser.rawValue(reply, code)
                if (payload != null) {
                    answered = true
                    if (code == 0) continue
                    raw[code] = payload
                    sampledAt[code] = SystemClock.elapsedRealtime()
                    responses++
                    Pid.byCode[code]?.let { pid ->
                        val decoded = ObdParser.value(pid, reply)
                        if (decoded != null) values[pid] = decoded else values.remove(pid)
                    }
                } else if (physical) {
                    logEvent("$command incomplete engine response " + wire.take(120))
                    raw.remove(code)
                    sampledAt.remove(code)
                }
            }
            if (!answered) {
                quietCycles++
                values.clear()
                raw.clear()
                sampledAt.clear()
                transmission.clear()
                _state.update { it.copy(values = emptyMap(), dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), rawValues = emptyMap(),
                    sampledAt = emptyMap(), readingsPerSec = 0f) }
                delay(min(quietCycles, 5) * 1000L)
                continue
            }
            val waking = quietCycles >= 2
            quietCycles = 0
            if (waking) continue
            if (ranger) {
                val started = SystemClock.elapsedRealtime()
                val due = RangerPid.entries.filter { started >= nextAttempt.getOrDefault(it, 0L) }
                    .sortedBy { it != RangerPid.TURBINE }
                val received = e.readRanger(due)
                for (field in due) {
                    val sample = received[field]
                    if (sample == null) transmission.remove(field) else transmission[field] = sample
                    nextAttempt[field] = SystemClock.elapsedRealtime() + if (sample == null) 60000 else field.periodMs
                }
                responses += received.size
            }
            if (cycle++ % 8 == 0) ObdParser.voltage(e.send("ATRV"))?.let { voltage = it }
            val now = SystemClock.elapsedRealtime()
            if (now - windowStart >= 1000) {
                rate = responses * 1000f / (now - windowStart)
                responses = 0
                windowStart = now
            }
            publish(values.toMap(), voltage, rate, raw.toMap(), sampledAt.toMap(), transmission.toMap(), exhaustReply)
            // Start only after telemetry is flowing. Consume the one-shot before any scan I/O.
            if (ranger && cycle >= 3 && !state.scanningFaults && !state.codes.loading &&
                prefs.getBoolean("fault_scan_115_pending", true)) {
                scanFaults()
            }
        }
    }

    /** Simulated drive so the app can be tried without a car. */
    fun startDemo() {
        policy = policy.copy(manual = true)
        if (!sessionAllowed) return
        stopSession()
        demoCodesCleared = false
        _state.update {
            it.copy(
                conn = ConnState.Connected, demo = true, dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), deviceName = "Demo", message = null,
                protocol = "Simulated data", voltage = 14.1f, codes = CodesState(),
                supported = Pid.entries.filter { p -> p.dashboard }.toSet() + DEMO_EXTRAS,
                rawSupported = DEMO_RAW.keys.sorted(), rawValues = DEMO_RAW, adapterVersion = "Demo adapter",
                carVin = DEMO_VIN,
            )
        }
        startTrip(demo = true)
        startHistory()
        session = scope.launch {
            val gearRatio = floatArrayOf(0f, 120f, 75f, 52f, 40f, 32f, 26f)
            var t = 0.0
            while (isActive) {
                t += 0.05
                val throttle = (35 + 30 * sin(t * 0.9) + 15 * sin(t * 2.3)).toFloat().coerceIn(0f, 100f)
                val speed = (70 + 55 * sin(t * 0.22) + 8 * sin(t * 0.9)).toFloat().coerceAtLeast(0f)
                val gear = when {
                    speed < 20 -> 1; speed < 40 -> 2; speed < 60 -> 3
                    speed < 80 -> 4; speed < 100 -> 5; else -> 6
                }
                val rpm = max(800f, speed * gearRatio[gear]) + throttle * 8
                val load = (throttle * 0.8f + 12).coerceAtMost(100f)
                val values = mapOf(
                    Pid.RPM to rpm,
                    Pid.SPEED to speed,
                    Pid.THROTTLE to throttle,
                    Pid.LOAD to load,
                    Pid.COOLANT to (88 + 3 * sin(t * 0.05)).toFloat(),
                    Pid.INTAKE_TEMP to (32 + 4 * sin(t * 0.03)).toFloat(),
                    Pid.MAP to (30 + load * 0.7f),
                    Pid.MAF to (rpm / 1000f * (2 + throttle / 12f)),
                    Pid.TIMING to (28 - throttle / 6f),
                    Pid.FUEL_LEVEL to (62 - (t * 0.01).toFloat()).coerceAtLeast(5f),
                    // Background sensors for the Sensors tab
                    Pid.STFT_B1 to (2.5 * sin(t * 3.1)).toFloat(),
                    Pid.LTFT_B1 to 3.1f,
                    Pid.O2_1 to (0.45 + 0.4 * sin(t * 6.0)).toFloat(),
                    Pid.O2_2 to (0.68 + 0.02 * sin(t * 0.5)).toFloat(),
                    Pid.BAROMETRIC to 101f,
                    Pid.AMBIENT_TEMP to 22f,
                    Pid.OIL_TEMP to (96 + 2 * sin(t * 0.04)).toFloat(),
                    Pid.CONTROL_VOLTAGE to (14.05 + 0.15 * sin(t * 0.4)).toFloat(),
                    Pid.COMMANDED_LAMBDA to if (throttle > 80) 0.92f else 1.0f,
                    Pid.RELATIVE_THROTTLE to throttle * 0.9f,
                    Pid.PEDAL_D to throttle * 0.85f + 15f,
                    Pid.CAT_TEMP_B1S1 to (520 + 120 * load / 100).toFloat(),
                    Pid.FUEL_RATE to (rpm / 1000f * (0.6f + throttle / 40f)),
                    Pid.RUN_TIME to (t * 1.0).toFloat() * 20f,
                    Pid.DISTANCE_SINCE_CLEAR to 1843f,
                    Pid.WARMUPS_SINCE_CLEAR to 37f,
                )
                publish(values, (14.1 + 0.15 * sin(t * 0.4)).toFloat(), 20f, DEMO_RAW)
                delay(50)
            }
        }
    }

    private fun publish(values: Map<Pid, Float>, voltage: Float?, rate: Float, raw: Map<Int, String>,
                        sampledAt: Map<Int, Long> = (raw.keys + values.keys.map { it.code }).associateWith { SystemClock.elapsedRealtime() },
                        transmission: Map<RangerPid, RangerSample> = emptyMap(), exhaustReply: String = "") {
        val instant = InstantFuel.sample(values, sampledAt, SystemClock.elapsedRealtime(), _state.value.profile.fuel)
        val temperatures = com.obddash.obd.Temperatures.decode(raw)
        val nowMs = SystemClock.elapsedRealtime()
        val dpf = com.obddash.obd.Dpf.decode(raw).filterKeys { field ->
            sampledAt[field.pid]?.let { nowMs - it in 0..20_000L } == true
        }
        val r = recorder
        var trips: List<Trip>? = null
        if (r != null) {
            val state = _state.value
            r.update(values, voltage, raw, sampledAt, mapOf(
                "vin_09_02" to state.carVin.orEmpty(), "adapter" to state.adapterVersion.orEmpty(),
                "protocol" to state.protocol.orEmpty(), "readings_per_s" to rate.toString(),
            ) + buildMap {
                val snapshot = SystemClock.elapsedRealtime()
                instant.lph?.let { put("instant_fuel_lph", it.toString()) }
                instant.per100?.let { put("instant_fuel_l_per_100km", it.toString()) }
                instant.source?.let { put("instant_fuel_source", it) }
                put("elm_01_78_reply", exhaustReply)
                for ((field, value) in dpf) put(field.column, value.toString())
                for ((probe, value) in temperatures) put(probe.column, value.toString())
                val turbine = transmission[RangerPid.TURBINE]
                val engineAt = sampledAt[Pid.RPM.code]
                val rpm = values[Pid.RPM]
                if (turbine != null && engineAt != null && rpm != null) {
                    val skew = turbine.at - engineAt
                    if (kotlin.math.abs(skew) <= 500 && snapshot - minOf(engineAt, turbine.at) <= 2000) {
                        put("converter_slip_est_rpm", (rpm - turbine.value).toString())
                        put("turbine_minus_engine_sample_ms", skew.toString())
                    }
                }
                for ((field, sample) in transmission) {
                    put(field.column, sample.value.toString())
                    put(field.rawColumn.replace("7e1", sample.header.lowercase()), sample.raw)
                    put(field.ageColumn.replace("7e1", sample.header.lowercase()), (snapshot - sample.at).toString())
                }
            })
            val now = SystemClock.elapsedRealtime()
            if (now - lastAutosave >= AUTOSAVE_MS) {
                lastAutosave = now
                trips = runCatching { tripStore.upsert(r.snapshot()) }.getOrNull()
            }
        }
        _state.update {
            it.copy(
                dpf = dpf, temperatures = temperatures, instant = instant, transmission = transmission, values = values, voltage = voltage, readingsPerSec = rate, rawValues = raw, sampledAt = sampledAt,
                tripDistanceKm = r?.distanceKm ?: 0.0, tripFuelLiters = r?.fuelLiters, tripEconomyLitres = r?.fuelTotals?.matchedLitres,
                tripEconomyKm = r?.fuelTotals?.matchedKm ?: 0.0, trips = trips ?: it.trips,
            )
        }
    }

    fun disconnect() {
        policy = policy.copy(manual = false)
        stopSession()
        _state.update {
            it.copy(
                conn = ConnState.Idle, message = null, demo = false, dpf = emptyMap(), temperatures = emptyMap(), instant = InstantFuel(null, null, null), transmission = emptyMap(), values = emptyMap(), voltage = null,
                protocol = null, history = emptyMap(), rawValues = emptyMap(), rawSupported = emptyList(),
                adapterVersion = null, carVin = null, vinReading = false,
            )
        }
    }

    // ---------------------------------------------------------------- running graphs

    private val history = HashMap<String, ArrayDeque<Float>>()
    private var historyJob: Job? = null

    /** Samples the latest values at a fixed rate so every graph has an even time axis. */
    private fun startHistory() {
        historyJob?.cancel()
        history.clear()
        _state.update { it.copy(history = emptyMap()) }
        historyJob = scope.launch {
            val times = ArrayDeque<Long>()
            var previousImperial = _state.value.imperial
            while (isActive) {
                delay(HISTORY_STEP_MS)
                val s = _state.value
                if (s.imperial != previousImperial) {
                    for (key in listOf(FUEL_AVG_KEY, FUEL_INSTANT_KEY, FUEL_FLOW_HISTORY)) history.remove(key)
                    previousImperial = s.imperial
                }
                times.addLast(SystemClock.elapsedRealtime())
                if (times.size > RETAINED_POINTS) times.removeFirst()
                for (pid in s.supported) pushSample(pid.name, s.values[pid])
                for (probe in com.obddash.obd.Temperatures.probes) {
                    if (probe in s.temperatures || probe.column in history) pushSample(probe.column, s.temperatures[probe])
                }
                for (field in RangerPid.entries) {
                    if (field in s.transmission || field.name in history) pushSample(field.name, s.transmission[field]?.value)
                }
                for (field in com.obddash.obd.Dpf.entries) {
                    if (field in s.dpf || field.column in history) pushSample(field.column, s.dpf[field])
                }
                pushSample(VOLTAGE_KEY, s.voltage)
                pushSample(FUEL_AVG_KEY, s.economyDisplay(s.tripLitersPer100Km)?.toFloat())
                pushSample(FUEL_INSTANT_KEY, s.economyDisplay(s.instant.per100)?.toFloat())
                pushSample(FUEL_FLOW_HISTORY, s.instant.lph?.let { if (s.imperial) it * 0.264172 else it }?.toFloat())
                val snapshot = history.mapValues { (_, q) -> q.toFloatArray() }
                _state.update { it.copy(history = snapshot, historyTimes = times.toLongArray()) }
            }
        }
    }

    private fun pushSample(key: String, value: Float?) {
        val q = history.getOrPut(key) { ArrayDeque() }
        q.addLast(value ?: Float.NaN)
        if (q.size > RETAINED_POINTS) q.removeFirst()
    }

    private fun stopSession() {
        if (session != null) logEvent("Session closed")
        faultJob?.cancel()
        historyJob?.cancel()
        historyJob = null
        codesJob?.cancel()
        codesJob = null
        session?.cancel()
        session = null
        elm?.close()
        elm = null
        finishTrip()
        _state.update { it.copy(codes = it.codes.copy(loading = false)) }
    }


    // ---------------------------------------------------------------- trips

    private fun startTrip(demo: Boolean) {
        val profile = _state.value.profile
        val r = runCatching {
            TripRecorder(
                tripStore, demo, profile.fuel, profile.redlineRpm, profile.pricePerLiter,
                location = if (demo) ::demoFix else location::current,
            )
        }.getOrNull() ?: return
        recorder = r
        if (!demo) location.start()
        lastAutosave = SystemClock.elapsedRealtime()
        _state.update { it.copy(recordingTripId = r.id, tripDistanceKm = 0.0, tripFuelLiters = null, tripEconomyKm = 0.0, tripEconomyLitres = null) }
    }

    private fun finishTrip() {
        location.stop()
        val r = recorder ?: return
        recorder = null
        val trip = r.finish()
        val trips = runCatching {
            if (trip != null) tripStore.upsert(trip) else tripStore.delete(r.id)
        }.getOrDefault(_state.value.trips)
        _state.update { it.copy(trips = trips, recordingTripId = null, tripDistanceKm = 0.0, tripFuelLiters = null, tripEconomyKm = 0.0, tripEconomyLitres = null) }
    }

    fun deleteTrip(id: Long) {
        if (id == _state.value.recordingTripId) return
        val trips = runCatching { tripStore.delete(id) }.getOrDefault(_state.value.trips)
        _state.update { it.copy(trips = trips) }
    }

    /** Call when location permission may have just been granted, so a running trip starts recording its route. */
    fun onLocationPermissionChanged() {
        val s = _state.value
        if (recorder != null && !s.demo) location.start()
    }

    /**
     * Demo trips drive a 9 km loop (through central London) so the trip map has something
     * to show. Position follows the simulated distance, so it matches the simulated speed.
     */
    private fun demoFix(): Fix {
        val km = recorder?.distanceKm ?: 0.0
        val loopKm = 9.0
        val radiusKm = loopKm / (2 * PI)
        val a = km / radiusKm
        val wobble = 1 + 0.18 * sin(5 * a) + 0.06 * sin(13 * a)
        val lat = 51.5074 + radiusKm * sin(a) * wobble / 111.0
        val lon = -0.1278 + radiusKm * 1.3 * cos(a) * wobble / (111.0 * cos(51.5074 * PI / 180))
        return Fix(lat, lon)
    }

    /** Scores trips recorded before driving scores existed, from their logs, off the main thread. */
    private fun backfillTripSummaries() {
        val todo = _state.value.trips.filter { (it.score == null || it.fuelSource == null) && it.id != _state.value.recordingTripId }
        if (todo.isEmpty()) return
        scope.launch {
            val redline = _state.value.profile.redlineRpm
            val scored = withContext(Dispatchers.IO) {
                todo.mapNotNull { t ->
                    val fuel = FuelType.entries.firstOrNull { it.label == t.fuelLabel } ?: FuelType.PETROL
                    val log = TripLog.read(tripStore.csvFile(t.id), fuel) ?: return@mapNotNull null
                    val totals = log.fuelTotals
                    val score = t.score ?: DrivingScore.from(log, redline)?.first
                    val updated = if (t.fuelSource == null && totals.measuredLitres != null)
                        t.copy(fuelLiters = totals.measuredLitres, economyKm = totals.matchedKm,
                            economyLitres = totals.matchedLitres, fuelSource = totals.source, score = score)
                    else t.copy(score = score)
                    updated.takeIf { it != t }
                }
            }
            if (scored.isEmpty()) return@launch
            // Don't overwrite a trip that changed (e.g. was deleted) while we were reading logs.
            val current = _state.value.trips.associateBy { it.id }
            val original = todo.associateBy { it.id }
            val still = scored.filter { current[it.id] == original[it.id] }
            if (still.isEmpty()) return@launch
            val trips = runCatching { tripStore.upsertAll(still) }.getOrNull() ?: return@launch
            _state.update { it.copy(trips = trips) }
        }
    }

    /** The trip's data log, whether or not it has been written yet. */
    fun tripLogFile(id: Long): File = tripStore.csvFile(id)

    fun tripCsv(id: Long): File? = tripStore.csvFile(id).takeIf { it.exists() && it.length() > 0 }

    // ---------------------------------------------------------------- trouble codes

    private var parkedScanActive = false

    fun scanParked(socketLabel: String) {
        val s = state.value
        val label = socketLabel.trim()
        if (label.isEmpty() || label.length > 40 || label.any(Char::isISOControl)) return
        if (!policy.phoneVisible || s.demo || s.scanningFaults || s.codes.loading || s.conn == ConnState.Connecting) return
        val live = if (s.conn == ConnState.Connected) elm ?: return else null
        if (live != null && !live.rangerAddressing) {
            _state.update { it.copy(parkedScanNote = "Parked scan requires 11-bit 500 kbit/s CAN.") }
            return
        }
        if (live == null && (adapter == null || s.lastAddress == null)) {
            _state.update { it.copy(parkedScanNote = "Connect to your OBD adapter once to save it.") }
            return
        }
        fun ensureStationary() {
            val current = state.value
            if (live != null && (current.values[Pid.SPEED] ?: 0f) > 0f)
                throw IOException("Vehicle speed indicates movement.")
        }
        parkedScanActive = true
        _state.update { it.copy(scanningFaults = true, parkedScanNote = "Checking modules on $label…") }
        faultJob = scope.launch {
            var note = "Parked scan interrupted."
            var dedicated: Elm327? = null
            try {
                ensureStationary()
                val link = live ?: Elm327.connect(adapter!!, adapter.getRemoteDevice(s.lastAddress!!)).also {
                    dedicated = it
                    it.onIssue = ::logEvent
                    it.initializeParked()
                }
                withContext(Dispatchers.IO) {
                    reportsDir.mkdirs()
                    val now = java.time.ZonedDateTime.now()
                    val stamp = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss.SSS"))
                    val file = File.createTempFile("Socket_$stamp-", ".txt", reportsDir)
                    file.bufferedWriter().use { writer ->
                        fun line(text: String) { writer.appendLine(text); writer.flush() }
                        line("Parked module inventory · $now")
                        line("Socket: $label")
                        line("11-bit CAN, 500 kbit/s. Read DTCs by status 19 02 AF. Missing rows were not tested.")
                        for (module in com.obddash.obd.ParkedModule.entries) {
                            delay(150)
                            ensureStationary()
                            line("\n${module.label} · TX ${module.tx} / RX ${module.rx}")
                            val raw = try {
                                link.inventory(module)
                            } catch (failure: Exception) {
                                line("Result\t" + module.label + "\tInterrupted · " + failure.message)
                                throw failure
                            }
                            val reply = com.obddash.obd.ModuleReply.parse(raw)
                            line("Raw: " + raw.lineSequence().joinToString(" | ").ifBlank { "Timeout" })
                            line("Result\t${module.label}\t${reply.outcome}")
                            reply.details.forEach(::line)
                        }
                        line("Inventory complete.")
                    }
                }
                note = "Parked inventory saved for $label."
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                note = "Parked scan stopped: ${e.localizedMessage}"
            } finally {
                logEvent(note)
                logEvent("Scan ended")
                dedicated?.close()
                parkedScanActive = false
                _state.update { it.copy(scanningFaults = false, parkedScanNote = note, faultReports = reports()) }
            }
        }
    }

    fun scanFaults() {
        val e = elm ?: return
        val s = state.value
        if (s.demo || s.conn != ConnState.Connected || s.scanningFaults || s.codes.loading) return
        if (!e.rangerAddressing) {
            _state.update { it.copy(faultScanNote = "This scan requires Ranger 11-bit CAN at 500 kbit/s.") }
            return
        }
        prefs.edit().putBoolean("fault_scan_115_pending", false).apply()
        _state.update { it.copy(scanningFaults = true, faultScanNote = "Reading PCM and TCM…") }
        faultJob = scope.launch {
            var note = "Scan interrupted. Any replies already saved are in the dated report."
            try {
                withContext(Dispatchers.IO) {
                    reportsDir.mkdirs()
                    val now = java.time.ZonedDateTime.now()
                    val stamp = now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss.SSS"))
                    val file = File.createTempFile("Ranger_$stamp-", ".txt", reportsDir)
                    file.bufferedWriter().use { writer ->
                        fun line(value: String) { writer.appendLine(value); writer.flush() }
                        line("Ranger powertrain diagnostic report · $now")
                        line("Protocol: ${s.protocol}. Trip: ${s.recordingTripId ?: "unknown"}.")
                        line("Partial report unless the final completion line is present.")
                        com.obddash.obd.FaultScan({ address, command ->
                            delay(150) // leave time for ordinary telemetry between diagnostic reads
                            e.faultRequest(address, command)
                        }, ::line).run()
                        line("Scan finished. Unavailable sections are identified above.")
                    }
                }
                note = "Dated fault report saved."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                note = "Scan interrupted: ${failure.localizedMessage}"
            } finally {
                logEvent(note)
                logEvent("Scan ended")
                _state.update { it.copy(scanningFaults = false, faultScanNote = note, faultReports = reports()) }
            }
        }
    }

    fun readCodes() {
        val s = _state.value
        if (s.conn != ConnState.Connected || s.codes.loading || s.scanningFaults) return
        if (s.demo) {
            _state.update { it.copy(codes = demoCodes()) }
            return
        }
        val e = elm ?: return
        codesJob = scope.launch {
            setCodes { it.copy(loading = true, error = null, info = null) }
            try {
                val fresh = readAllCodes(e)
                setCodes { fresh }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                setCodes { it.copy(loading = false, error = "Couldn't read codes: ${friendlyError(t)}") }
            }
        }
    }

    fun clearCodes() {
        val s = _state.value
        if (s.conn != ConnState.Connected || s.codes.loading || s.scanningFaults) return
        if (s.demo) {
            demoCodesCleared = true
            _state.update { it.copy(codes = demoCodes().copy(info = "Codes cleared.")) }
            return
        }
        val e = elm ?: return
        codesJob = scope.launch {
            setCodes { it.copy(loading = true, error = null, info = null) }
            try {
                val ok = e.clearDtcs()
                delay(1500) // give the ECU a moment before re-reading
                val fresh = readAllCodes(e)
                setCodes {
                    if (ok) fresh.copy(info = "Codes cleared. If a fault is still present, the code will come back.")
                    else fresh.copy(error = "The car refused to clear the codes. Try with the engine off and the ignition on.")
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                setCodes { it.copy(loading = false, error = "Couldn't clear codes: ${friendlyError(t)}") }
            }
        }
    }

    private suspend fun readAllCodes(e: Elm327): CodesState {
        val readiness = e.readiness()
        val stored = e.readDtcs(0x03).map(::Dtc)
        val pending = e.readDtcs(0x07).map(::Dtc).filterNot { it in stored }
        return CodesState(
            read = true, milOn = readiness?.milOn, storedCount = readiness?.dtcCount ?: stored.size,
            stored = stored, pending = pending, readiness = readiness,
        )
    }

    private fun demoCodes() = if (demoCodesCleared) {
        // Clearing codes resets the non-continuous monitors, as on a real car.
        CodesState(read = true, milOn = false, storedCount = 0, readiness = Readiness.parseHex(DEMO_READINESS_CLEARED))
    } else {
        CodesState(
            read = true, milOn = true, storedCount = 1,
            stored = listOf(Dtc("P0420")), pending = listOf(Dtc("P0171")),
            readiness = Readiness.parseHex(DEMO_READINESS),
        )
    }

    private inline fun setCodes(transform: (CodesState) -> CodesState) {
        _state.update { it.copy(codes = transform(it.codes)) }
    }

    // ---------------------------------------------------------------- helpers

    private fun friendlyError(t: Throwable): String = when (t) {
        is SecurityException -> "Bluetooth permission was denied."
        is EcuNotRespondingException -> t.message!!
        is IOException -> "Lost connection to the adapter. Make sure it's plugged in, the ignition is on, " +
            "and no other app is connected to it."
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun looksLikeObd(name: String): Boolean {
        val n = name.lowercase()
        return listOf("obd", "elm", "vlink", "v-link", "icar", "vgate", "veepeak", "konnwei", "carista", "scan")
            .any { it in n }
    }

    private companion object {
        const val KEY_IMPERIAL = "imperial"
        const val KEY_CAR_THEME = "car_theme"
        const val KEY_APP_THEME = "app_theme"
        const val KEY_CAR_TILES = "car_plot_tiles"
        const val KEY_SUSPEND = "suspend_outside_android_auto"
        const val KEY_LAST = "last_device"
        const val AUTOSAVE_MS = 30_000L

        /** ~3 minutes of retries (3 × 3 s, then 10 s apart) before a dropped link ends the trip. */
        const val MAX_RECONNECTS = 20

        val DEMO_EXTRAS = setOf(
            Pid.STFT_B1, Pid.LTFT_B1, Pid.O2_1, Pid.O2_2, Pid.BAROMETRIC, Pid.AMBIENT_TEMP, Pid.OIL_TEMP,
            Pid.CONTROL_VOLTAGE, Pid.COMMANDED_LAMBDA, Pid.RELATIVE_THROTTLE, Pid.PEDAL_D, Pid.CAT_TEMP_B1S1,
            Pid.FUEL_RATE, Pid.RUN_TIME, Pid.DISTANCE_SINCE_CLEAR, Pid.WARMUPS_SINCE_CLEAR,
        )
        /** Petrol car, MIL on with 1 code; catalyst, evap, O2 + heater supported; evap not finished. */
        const val DEMO_READINESS = "81 07 65 04"
        /** After clearing: every non-continuous monitor back to incomplete. */
        const val DEMO_READINESS_CLEARED = "00 07 65 65"
        val DEMO_RAW = mapOf(0x01 to DEMO_READINESS, 0x03 to "02 00", 0x1C to "06", 0x51 to "01")

        /** Made-up but well-formed VIN (Toyota, 2018) for demo mode. */
        const val DEMO_VIN = "JTDBR32E0J0123456"
    }
}

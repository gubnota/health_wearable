package com.example.healthwearable

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.liters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.random.Random

private val RequiredPermissions = setOf(
    HealthPermission.getReadPermission(HeartRateRecord::class),
    HealthPermission.getReadPermission(SleepSessionRecord::class),
    HealthPermission.getReadPermission(StepsRecord::class),
    HealthPermission.getReadPermission(HydrationRecord::class),
    HealthPermission.getWritePermission(HeartRateRecord::class),
    HealthPermission.getWritePermission(SleepSessionRecord::class),
    HealthPermission.getWritePermission(StepsRecord::class),
    HealthPermission.getWritePermission(HydrationRecord::class),
)

private const val DemoClientRecordPrefix = "health-wearable-demo"

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<HealthViewModel> {
        HealthViewModel.Factory(application)
    }

    private val requestPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract() as ActivityResultContract<Set<String>, Set<String>>,
    ) { granted ->
        viewModel.onPermissionResult(granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HealthWearableApp(
                viewModel = viewModel,
                requestPermissions = { requestPermissionLauncher.launch(RequiredPermissions) },
            )
        }
    }
}

data class HealthSnapshot(
    val averageHeartRate: Int? = null,
    val minimumHeartRate: Int? = null,
    val maximumHeartRate: Int? = null,
    val lastHeartRate: Int? = null,
    val sleepMinutes: Long? = null,
    val sleepSessions: Int = 0,
    val heartRateSamples: Int = 0,
    val steps: Long = 0,
    val waterLiters: Double = 0.0,
    val syncedAt: Instant? = null,
)

data class HealthDiagnostics(
    val checkedAt: Instant,
    val healthConnectStatus: String,
    val permissionsGranted: Boolean,
    val windows: List<DiagnosticWindow>,
    val error: String? = null,
)

data class DiagnosticWindow(
    val label: String,
    val heartRecords: Int,
    val heartSamples: Int,
    val sleepRecords: Int,
    val sleepMinutes: Long,
    val stepRecords: Int = 0,
    val steps: Long = 0L,
    val hydrationRecords: Int = 0,
    val waterLiters: Double = 0.0,
    val origins: List<String>,
)

data class HealthUiState(
    val healthConnectStatus: Int = HealthConnectClient.SDK_UNAVAILABLE,
    val permissionsGranted: Boolean = false,
    val isLoading: Boolean = false,
    val isDemoLoading: Boolean = false,
    val isDebugging: Boolean = false,
    val cache: HealthSnapshot? = null,
    val diagnostics: HealthDiagnostics? = null,
    val message: String? = null,
)

class HealthViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("health_cache", Context.MODE_PRIVATE)
    private val _uiState = MutableStateFlow(HealthUiState(cache = readCachedSnapshot()))
    val uiState: StateFlow<HealthUiState> = _uiState.asStateFlow()

    init {
        refreshEnvironment()
    }

    fun refreshEnvironment() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val status = HealthConnectClient.getSdkStatus(context)
            val granted = if (status == HealthConnectClient.SDK_AVAILABLE) {
                HealthConnectClient.getOrCreate(context)
                    .permissionController
                    .getGrantedPermissions()
                    .containsAll(RequiredPermissions)
            } else {
                false
            }

            _uiState.update {
                it.copy(
                    healthConnectStatus = status,
                    permissionsGranted = granted,
                    cache = readCachedSnapshot(),
                )
            }
        }
    }

    fun onPermissionResult(granted: Set<String>) {
        val hasRequiredPermissions = granted.containsAll(RequiredPermissions)
        _uiState.update {
            it.copy(
                permissionsGranted = hasRequiredPermissions,
                message = if (hasRequiredPermissions) {
                    "Permission granted. Tap Sync to fetch Health data."
                } else {
                    "Permission is needed before heart rate and sleep data can be read or demo data can be written."
                },
            )
        }
        if (hasRequiredPermissions) sync()
    }

    fun sync() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
                _uiState.update {
                    it.copy(message = "Health Connect is unavailable or needs an update on this device.")
                }
                return@launch
            }

            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            if (!granted.containsAll(RequiredPermissions)) {
                _uiState.update {
                    it.copy(
                        permissionsGranted = false,
                        isLoading = false,
                        message = "Please permit this app to fetch heart rate and sleep data.",
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(isLoading = true, message = null) }

            runCatching {
                val end = Instant.now()
                val start = end.minus(Duration.ofDays(14))
                val range = TimeRangeFilter.between(start, end)

                val snapshot = readHealthConnectSnapshot(
                    client = client,
                    range = range,
                    end = end,
                )
                saveSnapshot(snapshot)
                snapshot
            }.onSuccess { snapshot ->
                _uiState.update {
                    it.copy(
                        permissionsGranted = true,
                        isLoading = false,
                        cache = snapshot,
                        message = if (snapshot.isEmpty()) {
                            "Sync finished, but no heart, sleep, steps, or water records were found in the last 14 days."
                        } else {
                            "Sync complete."
                        },
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        message = error.localizedMessage ?: "Sync failed. Check Health Connect access.",
                    )
                }
            }
        }
    }

    fun debugHealthConnect() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val status = HealthConnectClient.getSdkStatus(context)
            if (status != HealthConnectClient.SDK_AVAILABLE) {
                _uiState.update {
                    it.copy(
                        diagnostics = HealthDiagnostics(
                            checkedAt = Instant.now(),
                            healthConnectStatus = status.toHealthConnectStatusLabel(),
                            permissionsGranted = false,
                            windows = emptyList(),
                            error = "Health Connect is unavailable or needs an update.",
                        ),
                        message = "Health Connect diagnostics finished.",
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(isDebugging = true, message = null) }

            runCatching {
                val client = HealthConnectClient.getOrCreate(context)
                val granted = client.permissionController.getGrantedPermissions()
                val hasRequiredPermissions = granted.containsAll(RequiredPermissions)
                val checkedAt = Instant.now()

                HealthDiagnostics(
                    checkedAt = checkedAt,
                    healthConnectStatus = status.toHealthConnectStatusLabel(),
                    permissionsGranted = hasRequiredPermissions,
                    windows = if (hasRequiredPermissions) {
                        listOf(
                            readDiagnosticWindow(client, checkedAt, Duration.ofDays(1), "24 hours"),
                            readDiagnosticWindow(client, checkedAt, Duration.ofDays(14), "14 days"),
                            readDiagnosticWindow(client, checkedAt, Duration.ofDays(90), "90 days"),
                            readDiagnosticWindow(client, checkedAt, Duration.ofDays(365), "365 days"),
                        )
                    } else {
                        emptyList()
                    },
                    error = if (hasRequiredPermissions) null else "Missing Health Connect heart rate and/or sleep permission.",
                )
            }.onSuccess { diagnostics ->
                _uiState.update {
                    it.copy(
                        isDebugging = false,
                        permissionsGranted = diagnostics.permissionsGranted,
                        diagnostics = diagnostics,
                        message = "Health Connect diagnostics finished.",
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isDebugging = false,
                        diagnostics = HealthDiagnostics(
                            checkedAt = Instant.now(),
                            healthConnectStatus = status.toHealthConnectStatusLabel(),
                            permissionsGranted = false,
                            windows = emptyList(),
                            error = error.localizedMessage ?: "Diagnostics failed.",
                        ),
                        message = "Health Connect diagnostics failed.",
                    )
                }
            }
        }
    }

    fun populateDemoData() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val client = healthConnectClientOrReport(context) ?: return@launch
            if (!hasRequiredPermissions(client)) return@launch

            _uiState.update { it.copy(isDemoLoading = true, message = null) }

            runCatching {
                val now = Instant.now()
                val version = now.toEpochMilli()
                val heartClientId = "$DemoClientRecordPrefix-heart-$version"
                val sleepClientId = "$DemoClientRecordPrefix-sleep-$version"
                val stepsClientId = "$DemoClientRecordPrefix-steps-$version"
                val hydrationClientId = "$DemoClientRecordPrefix-hydration-$version"
                val offset = ZoneId.systemDefault().rules.getOffset(now)

                val heartStart = now.minus(Duration.ofHours(2))
                val heartSamples = (0..24).map { index ->
                    val sampleTime = heartStart.plus(Duration.ofMinutes(index * 5L))
                    HeartRateRecord.Sample(
                        time = sampleTime,
                        beatsPerMinute = Random.nextInt(58, 118).toLong(),
                    )
                }
                val heartRecord = HeartRateRecord(
                    startTime = heartStart,
                    startZoneOffset = offset,
                    endTime = now,
                    endZoneOffset = offset,
                    samples = heartSamples,
                    metadata = Metadata(
                        clientRecordId = heartClientId,
                        clientRecordVersion = version,
                        recordingMethod = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
                    ),
                )

                val sleepEnd = now.minus(Duration.ofHours(7))
                val sleepStart = sleepEnd.minus(Duration.ofHours(7)).minus(Duration.ofMinutes(35))
                val sleepRecord = SleepSessionRecord(
                    startTime = sleepStart,
                    startZoneOffset = offset,
                    endTime = sleepEnd,
                    endZoneOffset = offset,
                    title = "Demo sleep",
                    notes = "Generated by Health Wearable demo data",
                    stages = listOf(
                        SleepSessionRecord.Stage(
                            sleepStart,
                            sleepStart.plus(Duration.ofHours(2)),
                            SleepSessionRecord.STAGE_TYPE_LIGHT,
                        ),
                        SleepSessionRecord.Stage(
                            sleepStart.plus(Duration.ofHours(2)),
                            sleepStart.plus(Duration.ofHours(4)),
                            SleepSessionRecord.STAGE_TYPE_DEEP,
                        ),
                        SleepSessionRecord.Stage(
                            sleepStart.plus(Duration.ofHours(4)),
                            sleepEnd,
                            SleepSessionRecord.STAGE_TYPE_REM,
                        ),
                    ),
                    metadata = Metadata(
                        clientRecordId = sleepClientId,
                        clientRecordVersion = version,
                        recordingMethod = Metadata.RECORDING_METHOD_MANUAL_ENTRY,
                    ),
                )

                val stepsStart = now.minus(Duration.ofHours(5))
                val stepsRecord = StepsRecord(
                    startTime = stepsStart,
                    startZoneOffset = offset,
                    endTime = now.minus(Duration.ofHours(4)),
                    endZoneOffset = offset,
                    count = Random.nextInt(1_500, 8_500).toLong(),
                    metadata = Metadata(
                        clientRecordId = stepsClientId,
                        clientRecordVersion = version,
                        recordingMethod = Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED,
                    ),
                )

                val hydrationStart = now.minus(Duration.ofHours(3))
                val hydrationRecord = HydrationRecord(
                    startTime = hydrationStart,
                    startZoneOffset = offset,
                    endTime = hydrationStart.plus(Duration.ofMinutes(5)),
                    endZoneOffset = offset,
                    volume = Random.nextDouble(0.35, 1.4).liters,
                    metadata = Metadata(
                        clientRecordId = hydrationClientId,
                        clientRecordVersion = version,
                        recordingMethod = Metadata.RECORDING_METHOD_MANUAL_ENTRY,
                    ),
                )

                client.insertRecords(listOf(heartRecord, sleepRecord, stepsRecord, hydrationRecord))
                syncAfterDemoMutation(client, clearCacheIfEmpty = false)
                4
            }.onSuccess { count ->
                _uiState.update {
                    it.copy(
                        isDemoLoading = false,
                        message = "Inserted $count demo Health Connect records.",
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isDemoLoading = false,
                        message = error.localizedMessage ?: "Could not insert demo data.",
                    )
                }
            }
        }
    }

    fun removeDemoData() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val client = healthConnectClientOrReport(context) ?: return@launch
            if (!hasRequiredPermissions(client)) return@launch

            _uiState.update { it.copy(isDemoLoading = true, message = null) }

            runCatching {
                val end = Instant.now().plus(Duration.ofDays(1))
                val range = TimeRangeFilter.between(end.minus(Duration.ofDays(400)), end)

                val heartRecords = client.readRecords(
                    ReadRecordsRequest(
                        recordType = HeartRateRecord::class,
                        timeRangeFilter = range,
                        pageSize = 5_000,
                    ),
                ).records.filter { it.metadata.clientRecordId?.startsWith(DemoClientRecordPrefix) == true }

                val sleepRecords = client.readRecords(
                    ReadRecordsRequest(
                        recordType = SleepSessionRecord::class,
                        timeRangeFilter = range,
                        pageSize = 5_000,
                    ),
                ).records.filter { it.metadata.clientRecordId?.startsWith(DemoClientRecordPrefix) == true }

                val stepRecords = client.readRecords(
                    ReadRecordsRequest(
                        recordType = StepsRecord::class,
                        timeRangeFilter = range,
                        pageSize = 5_000,
                    ),
                ).records.filter { it.metadata.clientRecordId?.startsWith(DemoClientRecordPrefix) == true }

                val hydrationRecords = client.readRecords(
                    ReadRecordsRequest(
                        recordType = HydrationRecord::class,
                        timeRangeFilter = range,
                        pageSize = 5_000,
                    ),
                ).records.filter { it.metadata.clientRecordId?.startsWith(DemoClientRecordPrefix) == true }

                if (heartRecords.isNotEmpty()) {
                    client.deleteRecords(
                        HeartRateRecord::class,
                        heartRecords.map { it.metadata.id },
                        heartRecords.mapNotNull { it.metadata.clientRecordId },
                    )
                }

                if (sleepRecords.isNotEmpty()) {
                    client.deleteRecords(
                        SleepSessionRecord::class,
                        sleepRecords.map { it.metadata.id },
                        sleepRecords.mapNotNull { it.metadata.clientRecordId },
                    )
                }

                if (stepRecords.isNotEmpty()) {
                    client.deleteRecords(
                        StepsRecord::class,
                        stepRecords.map { it.metadata.id },
                        stepRecords.mapNotNull { it.metadata.clientRecordId },
                    )
                }

                if (hydrationRecords.isNotEmpty()) {
                    client.deleteRecords(
                        HydrationRecord::class,
                        hydrationRecords.map { it.metadata.id },
                        hydrationRecords.mapNotNull { it.metadata.clientRecordId },
                    )
                }

                syncAfterDemoMutation(client, clearCacheIfEmpty = true)
                heartRecords.size + sleepRecords.size + stepRecords.size + hydrationRecords.size
            }.onSuccess { count ->
                _uiState.update {
                    it.copy(
                        isDemoLoading = false,
                        message = "Removed $count demo Health Connect records.",
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isDemoLoading = false,
                        message = error.localizedMessage ?: "Could not remove demo data.",
                    )
                }
            }
        }
    }

    private suspend fun healthConnectClientOrReport(context: Context): HealthConnectClient? {
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) {
            _uiState.update {
                it.copy(message = "Health Connect is unavailable or needs an update on this device.")
            }
            return null
        }
        return HealthConnectClient.getOrCreate(context)
    }

    private suspend fun hasRequiredPermissions(client: HealthConnectClient): Boolean {
        val granted = client.permissionController.getGrantedPermissions()
        val hasRequiredPermissions = granted.containsAll(RequiredPermissions)
        if (!hasRequiredPermissions) {
            _uiState.update {
                it.copy(
                    permissionsGranted = false,
                    isDemoLoading = false,
                    message = "Please grant read and write Health Connect permissions first.",
                )
            }
        }
        return hasRequiredPermissions
    }

    private suspend fun syncAfterDemoMutation(
        client: HealthConnectClient,
        clearCacheIfEmpty: Boolean,
    ) {
        val end = Instant.now()
        val snapshot = readHealthConnectSnapshot(
            client = client,
            range = TimeRangeFilter.between(end.minus(Duration.ofDays(14)), end),
            end = end,
        )
        if (clearCacheIfEmpty && snapshot.isEmpty()) {
            prefs.edit().clear().apply()
        } else {
            saveSnapshot(snapshot)
        }
        _uiState.update {
            it.copy(
                permissionsGranted = true,
                cache = snapshot.takeUnless { clearCacheIfEmpty && it.isEmpty() },
                diagnostics = null,
            )
        }
    }

    private suspend fun readDiagnosticWindow(
        client: HealthConnectClient,
        end: Instant,
        duration: Duration,
        label: String,
    ): DiagnosticWindow {
        val range = TimeRangeFilter.between(end.minus(duration), end)
        val heartRateRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = HeartRateRecord::class,
                timeRangeFilter = range,
                pageSize = 5_000,
            ),
        ).records

        val sleepRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = SleepSessionRecord::class,
                timeRangeFilter = range,
                pageSize = 5_000,
            ),
        ).records

        val stepRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = StepsRecord::class,
                timeRangeFilter = range,
                pageSize = 5_000,
            ),
        ).records

        val hydrationRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = HydrationRecord::class,
                timeRangeFilter = range,
                pageSize = 5_000,
            ),
        ).records

        val origins = (heartRateRecords.map { it.metadata.dataOrigin.packageName } +
            sleepRecords.map { it.metadata.dataOrigin.packageName } +
            stepRecords.map { it.metadata.dataOrigin.packageName } +
            hydrationRecords.map { it.metadata.dataOrigin.packageName })
            .distinct()
            .sorted()

        return DiagnosticWindow(
            label = label,
            heartRecords = heartRateRecords.size,
            heartSamples = heartRateRecords.sumOf { it.samples.size },
            sleepRecords = sleepRecords.size,
            sleepMinutes = sleepRecords.sumOf {
                Duration.between(it.startTime, it.endTime).toMinutes()
            },
            stepRecords = stepRecords.size,
            steps = stepRecords.sumOf { it.count },
            hydrationRecords = hydrationRecords.size,
            waterLiters = hydrationRecords.sumOf { it.volume.inLiters },
            origins = origins,
        )
    }

    private suspend fun readHealthConnectSnapshot(
        client: HealthConnectClient,
        range: TimeRangeFilter,
        end: Instant,
    ): HealthSnapshot {
        val heartRateRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = HeartRateRecord::class,
                timeRangeFilter = range,
            ),
        ).records

        val sleepRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = SleepSessionRecord::class,
                timeRangeFilter = range,
            ),
        ).records

        val stepRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = StepsRecord::class,
                timeRangeFilter = range,
            ),
        ).records

        val hydrationRecords = client.readRecords(
            ReadRecordsRequest(
                recordType = HydrationRecord::class,
                timeRangeFilter = range,
            ),
        ).records

        val samples = heartRateRecords.flatMap { it.samples }
        return HealthSnapshot(
            averageHeartRate = samples.takeIf { it.isNotEmpty() }
                ?.map { it.beatsPerMinute }
                ?.average()
                ?.roundToInt(),
            minimumHeartRate = samples.minOfOrNull { it.beatsPerMinute }?.toInt(),
            maximumHeartRate = samples.maxOfOrNull { it.beatsPerMinute }?.toInt(),
            lastHeartRate = samples.maxByOrNull { it.time }?.beatsPerMinute?.toInt(),
            sleepMinutes = sleepRecords.sumOf {
                Duration.between(it.startTime, it.endTime).toMinutes()
            },
            sleepSessions = sleepRecords.size,
            heartRateSamples = samples.size,
            steps = stepRecords.sumOf { it.count },
            waterLiters = hydrationRecords.sumOf { it.volume.inLiters },
            syncedAt = end,
        )
    }

    fun resetLocalCache() {
        prefs.edit().clear().apply()
        _uiState.update {
            it.copy(
                cache = null,
                diagnostics = null,
                message = "Local cache reset. The app is back in its no-data state.",
            )
        }
    }

    fun messageShown() {
        _uiState.update { it.copy(message = null) }
    }

    private fun saveSnapshot(snapshot: HealthSnapshot) {
        prefs.edit()
            .putInt("averageHeartRate", snapshot.averageHeartRate ?: -1)
            .putInt("minimumHeartRate", snapshot.minimumHeartRate ?: -1)
            .putInt("maximumHeartRate", snapshot.maximumHeartRate ?: -1)
            .putInt("lastHeartRate", snapshot.lastHeartRate ?: -1)
            .putLong("sleepMinutes", snapshot.sleepMinutes ?: -1L)
            .putInt("sleepSessions", snapshot.sleepSessions)
            .putInt("heartRateSamples", snapshot.heartRateSamples)
            .putLong("steps", snapshot.steps)
            .putFloat("waterLiters", snapshot.waterLiters.toFloat())
            .putString("syncedAt", snapshot.syncedAt?.toString())
            .apply()
    }

    private fun readCachedSnapshot(): HealthSnapshot? {
        if (!prefs.contains("syncedAt")) return null

        return HealthSnapshot(
            averageHeartRate = prefs.getPositiveInt("averageHeartRate"),
            minimumHeartRate = prefs.getPositiveInt("minimumHeartRate"),
            maximumHeartRate = prefs.getPositiveInt("maximumHeartRate"),
            lastHeartRate = prefs.getPositiveInt("lastHeartRate"),
            sleepMinutes = prefs.getPositiveLong("sleepMinutes"),
            sleepSessions = prefs.getInt("sleepSessions", 0),
            heartRateSamples = prefs.getInt("heartRateSamples", 0),
            steps = prefs.getLong("steps", 0L),
            waterLiters = prefs.getFloat("waterLiters", 0f).toDouble(),
            syncedAt = prefs.getString("syncedAt", null)?.let(Instant::parse),
        )
    }

    private fun android.content.SharedPreferences.getPositiveInt(key: String): Int? =
        getInt(key, -1).takeIf { it >= 0 }

    private fun android.content.SharedPreferences.getPositiveLong(key: String): Long? =
        getLong(key, -1L).takeIf { it >= 0L }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HealthViewModel(application) as T
        }
    }
}

@Composable
fun HealthWearableApp(
    viewModel: HealthViewModel,
    requestPermissions: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.messageShown()
    }

    MaterialTheme(
        colorScheme = healthColorScheme(),
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                HealthTopBar(
                    onSync = viewModel::sync,
                    onReset = viewModel::resetLocalCache,
                    syncEnabled = !state.isLoading && state.permissionsGranted,
                )
            },
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFFF7FBF8), Color(0xFFE8F3F1), Color(0xFFFFF7ED)),
                        ),
                    )
                    .padding(paddingValues),
            ) {
                HealthContent(
                    state = state,
                    requestPermissions = requestPermissions,
                    openHealthConnect = { context.openHealthConnect() },
                    openProvider = { context.openHealthConnectStorePage() },
                    onSync = viewModel::sync,
                    onReset = viewModel::resetLocalCache,
                    onDebug = viewModel::debugHealthConnect,
                    onPopulateDemoData = viewModel::populateDemoData,
                    onRemoveDemoData = viewModel::removeDemoData,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HealthTopBar(
    onSync: () -> Unit,
    onReset: () -> Unit,
    syncEnabled: Boolean,
) {
    TopAppBar(
        title = {
            Text(
                text = "Health Wearable",
                fontWeight = FontWeight.Bold,
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        actions = {
            TooltipIconButton(
                icon = Icons.Filled.Refresh,
                description = "Sync",
                enabled = syncEnabled,
                onClick = onSync,
            )
            TooltipIconButton(
                icon = Icons.Filled.Delete,
                description = "Reset local cache",
                enabled = true,
                onClick = onReset,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TooltipIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { Surface(shape = RoundedCornerShape(4.dp)) { Text(description, Modifier.padding(8.dp)) } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            enabled = enabled,
            onClick = onClick,
        ) {
            Icon(icon, contentDescription = description)
        }
    }
}

@Composable
private fun HealthContent(
    state: HealthUiState,
    requestPermissions: () -> Unit,
    openHealthConnect: () -> Unit,
    openProvider: () -> Unit,
    onSync: () -> Unit,
    onReset: () -> Unit,
    onDebug: () -> Unit,
    onPopulateDemoData: () -> Unit,
    onRemoveDemoData: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HeaderCard()

        when {
            state.healthConnectStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                PermissionCard(
                    title = "Health Connect needs an update",
                    body = "Health syncs through Health Connect. Install or update Health Connect, then return here.",
                    buttonText = "Open Health Connect",
                    onClick = openProvider,
                )
            }

            state.healthConnectStatus != HealthConnectClient.SDK_AVAILABLE -> {
                PermissionCard(
                    title = "Health Connect unavailable",
                    body = "This device cannot provide Health data through Health Connect right now.",
                    buttonText = "Open Health Connect",
                    onClick = openHealthConnect,
                )
            }

            !state.permissionsGranted -> {
                PermissionCard(
                    title = "Permit this app to fetch data",
                    body = "Allow read and write access for heart rate, sleep, steps, and water so the app can show synced data and create removable demo records.",
                    buttonText = "Grant permission",
                    onClick = requestPermissions,
                )
            }

            state.cache == null -> {
                EmptyStateCard(
                    onSync = onSync,
                    onReset = onReset,
                    onDebug = onDebug,
                    isLoading = state.isLoading,
                    isDebugging = state.isDebugging,
                )
            }

            else -> {
                Dashboard(
                    snapshot = state.cache,
                    isLoading = state.isLoading,
                    isDebugging = state.isDebugging,
                    onSync = onSync,
                    onReset = onReset,
                    onDebug = onDebug,
                )
            }
        }

        if (state.permissionsGranted) {
            DemoDataCard(
                isBusy = state.isLoading || state.isDebugging || state.isDemoLoading,
                onPopulate = onPopulateDemoData,
                onRemove = onRemoveDemoData,
            )
        }

        state.diagnostics?.let {
            DiagnosticsCard(diagnostics = it)
        }
    }
}

@Composable
private fun DemoDataCard(
    isBusy: Boolean,
    onPopulate: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Demo data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = "Populate Health Connect with tagged random heart, sleep, steps, and water records, then remove only those generated demo records.",
                color = Color(0xFF475569),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = onPopulate,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Populate")
                }
                OutlinedButton(
                    onClick = onRemove,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Remove")
                }
            }
        }
    }
}

@Composable
private fun HeaderCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0F766E)),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Shield,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = "Health Snapshot",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Reads heart, sleep, steps, and water records from Health Connect after you approve access.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFD8FFFA),
            )
        }
    }
}

@Composable
private fun PermissionCard(
    title: String,
    body: String,
    buttonText: String,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF475569))
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Text(buttonText)
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    onSync: () -> Unit,
    onReset: () -> Unit,
    onDebug: () -> Unit,
    isLoading: Boolean,
    isDebugging: Boolean,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(Color(0xFFFFEDD5), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color(0xFFC2410C))
            }
            Text(
                text = "No local data yet",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Tap Sync to fetch recent records. Reset keeps this exact empty state for testing onboarding and no-data UI.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF475569),
                textAlign = TextAlign.Center,
            )
            ActionRow(
                isLoading = isLoading,
                isDebugging = isDebugging,
                onSync = onSync,
                onReset = onReset,
                onDebug = onDebug,
            )
        }
    }
}

@Composable
private fun Dashboard(
    snapshot: HealthSnapshot,
    isLoading: Boolean,
    isDebugging: Boolean,
    onSync: () -> Unit,
    onReset: () -> Unit,
    onDebug: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.Favorite,
                label = "Heart rate",
                value = snapshot.averageHeartRate?.let { "$it bpm" } ?: "--",
                detail = buildHeartRateDetail(snapshot),
                tint = Color(0xFFE11D48),
            )
            MetricCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.Hotel,
                label = "Sleep time",
                value = snapshot.sleepMinutes?.let(::formatSleep) ?: "--",
                detail = "${snapshot.sleepSessions} sessions",
                tint = Color(0xFF2563EB),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.DirectionsWalk,
                label = "Steps",
                value = snapshot.steps.toString(),
                detail = "Last 14 days",
                tint = Color(0xFF16A34A),
            )
            MetricCard(
                modifier = Modifier.weight(1f),
                icon = Icons.Filled.LocalDrink,
                label = "Water",
                value = formatWater(snapshot.waterLiters),
                detail = "Last 14 days",
                tint = Color(0xFF0891B2),
            )
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Sync details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "Heart samples: ${snapshot.heartRateSamples}",
                    color = Color(0xFF475569),
                )
                Text(
                    text = "Last synced: ${snapshot.syncedAt?.formatForDevice() ?: "--"}",
                    color = Color(0xFF475569),
                )
            }
        }

        ActionRow(
            isLoading = isLoading,
            isDebugging = isDebugging,
            onSync = onSync,
            onReset = onReset,
            onDebug = onDebug,
        )
    }
}

@Composable
private fun DiagnosticsCard(diagnostics: HealthDiagnostics) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Health Connect debug", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Status: ${diagnostics.healthConnectStatus}", color = Color(0xFF475569))
            Text("Permissions: ${if (diagnostics.permissionsGranted) "granted" else "missing"}", color = Color(0xFF475569))
            Text("Checked: ${diagnostics.checkedAt.formatForDevice()}", color = Color(0xFF475569))

            diagnostics.error?.let {
                Text(it, color = Color(0xFFB91C1C), fontWeight = FontWeight.SemiBold)
            }

            diagnostics.windows.forEach { window ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF8FAFC), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(window.label, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Heart: ${window.heartRecords} records, ${window.heartSamples} samples",
                        color = Color(0xFF475569),
                    )
                    Text(
                        text = "Sleep: ${window.sleepRecords} records, ${formatSleep(window.sleepMinutes)}",
                        color = Color(0xFF475569),
                    )
                    Text(
                        text = "Steps: ${window.stepRecords} records, ${window.steps} steps",
                        color = Color(0xFF475569),
                    )
                    Text(
                        text = "Water: ${window.hydrationRecords} records, ${formatWater(window.waterLiters)}",
                        color = Color(0xFF475569),
                    )
                    Text(
                        text = "Origins: ${window.origins.ifEmpty { listOf("none") }.joinToString()}",
                        color = Color(0xFF64748B),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
    detail: String,
    tint: Color,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Column {
                Text(label, color = Color(0xFF64748B), style = MaterialTheme.typography.bodyMedium)
                Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(detail, color = Color(0xFF64748B), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ActionRow(
    isLoading: Boolean,
    isDebugging: Boolean,
    onSync: () -> Unit,
    onReset: () -> Unit,
    onDebug: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = onSync,
                enabled = !isLoading && !isDebugging,
                modifier = Modifier.weight(1f),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Sync")
            }
            OutlinedButton(
                onClick = onReset,
                enabled = !isLoading && !isDebugging,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Reset")
            }
        }
        OutlinedButton(
            onClick = onDebug,
            enabled = !isLoading && !isDebugging,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isDebugging) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
            }
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Debug Health Connect")
        }
    }
}

private fun buildHeartRateDetail(snapshot: HealthSnapshot): String {
    val min = snapshot.minimumHeartRate ?: return "${snapshot.heartRateSamples} samples"
    val max = snapshot.maximumHeartRate ?: return "${snapshot.heartRateSamples} samples"
    val last = snapshot.lastHeartRate ?: return "$min-$max bpm"
    return "Last $last, range $min-$max"
}

fun HealthSnapshot.isEmpty(): Boolean =
    heartRateSamples == 0 && sleepSessions == 0 && steps == 0L && waterLiters == 0.0

private fun formatSleep(minutes: Long): String {
    val hours = minutes / 60
    val remainingMinutes = minutes % 60
    return "${hours}h ${remainingMinutes}m"
}

private fun formatWater(liters: Double): String =
    if (liters >= 1.0) {
        "${String.format("%.1f", liters)} L"
    } else {
        "${(liters * 1000).roundToInt()} ml"
    }

private fun Instant.formatForDevice(): String {
    val formatter = DateTimeFormatter.ofPattern("MMM d, h:mm a")
        .withZone(ZoneId.systemDefault())
    return formatter.format(this)
}

private fun Context.openHealthConnect() {
    runCatching {
        startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
    }
}

private fun Context.openHealthConnectStorePage() {
    val packageName = "com.google.android.apps.healthdata"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        data = Uri.parse("market://details?id=$packageName")
        setPackage("com.android.vending")
    }
    runCatching { startActivity(intent) }
        .onFailure {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
                ),
            )
        }
}

private fun Int.toHealthConnectStatusLabel(): String =
    when (this) {
        HealthConnectClient.SDK_AVAILABLE -> "available"
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "update required"
        HealthConnectClient.SDK_UNAVAILABLE -> "unavailable"
        else -> "unknown ($this)"
    }

fun healthColorScheme() = androidx.compose.material3.lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    secondary = Color(0xFFE11D48),
    tertiary = Color(0xFFEA580C),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    background = Color(0xFFF7FBF8),
)

package dev.tessera.app

import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import dev.tessera.app.data.HealthAccess
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy

/** Answers from [records] in pages, and from [totals]. Everything else that Health Connect can do fails, above all writing. */
class FakeHealth : HealthConnectClient by nothing() {
    var allowed = emptySet<String>()
    var records = emptyList<Record>()
    var totals = emptyMap<AggregateRequest, AggregationResult>()
    var hours = emptyList<AggregationResultGroupedByDuration>()
    var failure: Exception? = null
    val asked = mutableListOf<Any>()

    override val permissionController = object : PermissionController {
        override suspend fun getGrantedPermissions() = allowed
        override suspend fun revokeAllPermissions() = error("Not used")
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
        asked += request
        failure?.let { throw it }
        val page = request.pageToken?.toInt() ?: 0
        val found = records.filter { request.recordType.isInstance(it) }
        // Whoever wants only the last few does not turn pages.
        val size = if (request.ascendingOrder) 1 else request.pageSize
        return ReadRecordsResponse(found.drop(page).take(size) as List<T>, if (page + size < found.size) "${page + size}" else "")
    }

    override suspend fun aggregate(request: AggregateRequest): AggregationResult {
        asked += request
        return totals[request] ?: AggregationResult(emptyMap(), emptyMap(), emptySet())
    }

    override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest) = hours

    companion object {
        private fun nothing() = Proxy.newProxyInstance(FakeHealth::class.java.classLoader, arrayOf(HealthConnectClient::class.java)) { _, method, _ ->
            error("${method.name} is not used")
        } as HealthConnectClient

        fun result(vararg values: Pair<AggregateMetric<*>, Number>, by: String? = "watch"): AggregationResult {
            val named = values.associate { (metric, value) -> metric.metricKey to value }
            return AggregationResult(
                named.filterValues { it is Long }.mapValues { it.value.toLong() }, named.filterValues { it is Double }.mapValues { it.value.toDouble() },
                setOfNotNull(by?.let(::DataOrigin)),
            )
        }

        /** The app that Health Connect is before Android 14. The first [version] that can also be read in the background is 171302. */
        fun install(app: Application, version: Long = 171302) {
            val packages = shadowOf(app.packageManager)
            packages.installPackage(PackageInfo().apply {
                packageName = HealthAccess.APP
                longVersionCode = version
                applicationInfo = ApplicationInfo().apply { packageName = HealthAccess.APP; enabled = true }
            })
            val service = ComponentName(HealthAccess.APP, "Service")
            packages.addServiceIfNotPresent(service)
            packages.addIntentFilterForService(service, IntentFilter("androidx.health.ACTION_BIND_HEALTH_DATA_SERVICE"))
        }
    }
}

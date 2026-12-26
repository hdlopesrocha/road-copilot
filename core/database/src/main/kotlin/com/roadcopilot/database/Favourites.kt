package com.roadcopilot.database

import com.roadcopilot.geo.GeoMath
import com.roadcopilot.geo.GeoPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.UUID

/** Result of saving a favourite; [created] is false when an existing nearby favourite was reused. */
data class FavouriteSaveResult(
    val favourite: FavouriteDestinationEntity,
    val created: Boolean,
)

/**
 * Pure matching/deduplication helpers shared by the UI and the persistence repository.
 * Favourites within [DUPLICATE_RADIUS_METERS] of an existing saved location are considered the
 * same destination to prevent accidental duplicates from repeated taps or GPS rounding.
 */
object FavouriteDestinationMatcher {
    const val DUPLICATE_RADIUS_METERS = 25.0

    fun distanceMeters(favourite: FavouriteDestinationEntity, point: GeoPoint): Double =
        GeoMath.haversineMeters(GeoPoint(favourite.latitude, favourite.longitude), point)

    fun distanceMeters(favourite: FavouriteDestinationEntity, latitude: Double, longitude: Double): Double =
        distanceMeters(favourite, GeoPoint(latitude, longitude))

    fun findMatch(
        favourites: List<FavouriteDestinationEntity>,
        point: GeoPoint,
        radiusMeters: Double = DUPLICATE_RADIUS_METERS,
    ): FavouriteDestinationEntity? = favourites
        .asSequence()
        .filter { it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
        .map { it to distanceMeters(it, point) }
        .filter { it.second <= radiusMeters }
        .minByOrNull { it.second }
        ?.first

    fun search(
        favourites: List<FavouriteDestinationEntity>,
        query: String,
    ): List<FavouriteDestinationEntity> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return favourites
        return favourites.filter { fav ->
            val coords = formatCoordinates(fav.latitude, fav.longitude).lowercase(Locale.ROOT)
            fav.name.lowercase(Locale.ROOT).contains(q) ||
                fav.placeName.lowercase(Locale.ROOT).contains(q) ||
                fav.address.lowercase(Locale.ROOT).contains(q) ||
                coords.contains(q)
        }
    }

    fun formatCoordinates(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
}

/**
 * Local favourites repository. Uses the existing Room database (schema 6) and also performs
 * proximity-based duplicate detection so repeated saves of the same place are idempotent.
 */
class FavouriteDestinationRepository(
    private val dao: FavouriteDestinationDao,
    private val nowMillis: () -> Long,
    private val duplicateRadiusMeters: Double = FavouriteDestinationMatcher.DUPLICATE_RADIUS_METERS,
) {
    private val writeMutex = Mutex()

    fun observeAll(): Flow<List<FavouriteDestinationEntity>> = dao.observeAll()

    suspend fun getAll(): List<FavouriteDestinationEntity> = dao.getAll()

    suspend fun getById(id: String): FavouriteDestinationEntity? = dao.getById(id)

    suspend fun findNear(latitude: Double, longitude: Double): FavouriteDestinationEntity? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        val point = GeoPoint(latitude.coerceIn(-90.0, 90.0), longitude.coerceIn(-180.0, 180.0))
        // Latitude/longitude delta large enough for the radius even at high latitudes.
        val latDelta = Math.toDegrees(duplicateRadiusMeters / GeoMath.EARTH_RADIUS_METERS) + 1e-6
        val cosLat = kotlin.math.cos(Math.toRadians(point.latitude)).coerceAtLeast(0.01)
        val lonDelta = Math.toDegrees(duplicateRadiusMeters / (GeoMath.EARTH_RADIUS_METERS * cosLat)) + 1e-6
        val candidates = dao.getInBoundingBox(
            (point.latitude - latDelta).coerceAtLeast(-90.0),
            (point.latitude + latDelta).coerceAtMost(90.0),
            (point.longitude - lonDelta).coerceAtLeast(-180.0),
            (point.longitude + lonDelta).coerceAtMost(180.0),
        )
        return candidates
            .map { it to FavouriteDestinationMatcher.distanceMeters(it, point) }
            .filter { it.second <= duplicateRadiusMeters }
            .minByOrNull { it.second }
            ?.first
    }

    /**
     * Saves a destination. If an existing favourite is within the duplicate radius, that existing
     * entry is returned (with [FavouriteSaveResult.created] = false) and no duplicate is inserted.
     */
    suspend fun save(
        name: String?,
        placeName: String,
        address: String,
        latitude: Double,
        longitude: Double,
    ): FavouriteSaveResult = writeMutex.withLock {
        require(latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0) {
            "Coordenadas inválidas para favorito."
        }
        findNear(latitude, longitude)?.let { existing -> return@withLock FavouriteSaveResult(existing, created = false) }
        val now = nowMillis()
        val cleanPlaceName = placeName.trim().ifBlank { defaultPlaceName(address, latitude, longitude) }
        val cleanAddress = address.trim()
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName(cleanPlaceName, cleanAddress, latitude, longitude)
        val entity = FavouriteDestinationEntity(
            id = "fav-$now-${UUID.randomUUID()}",
            name = cleanName.take(120),
            placeName = cleanPlaceName.take(240),
            address = cleanAddress.take(400),
            latitude = latitude,
            longitude = longitude,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsert(entity)
        FavouriteSaveResult(entity, created = true)
    }

    suspend fun rename(id: String, newName: String): FavouriteDestinationEntity? {
        val trimmed = newName.trim().take(120)
        if (trimmed.isEmpty()) return null
        val updatedAt = nowMillis()
        val changed = dao.rename(id, trimmed, updatedAt)
        if (changed <= 0) return null
        return dao.getById(id)
    }

    suspend fun remove(id: String): Boolean = dao.delete(id) > 0

    private fun defaultName(placeName: String, address: String, latitude: Double, longitude: Double): String =
        placeName.trim().ifBlank {
            address.split(",").firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: FavouriteDestinationMatcher.formatCoordinates(latitude, longitude)
        }

    private fun defaultPlaceName(address: String, latitude: Double, longitude: Double): String =
        address.trim().substringBefore(",").trim().takeIf { it.isNotEmpty() }
            ?: FavouriteDestinationMatcher.formatCoordinates(latitude, longitude)
}

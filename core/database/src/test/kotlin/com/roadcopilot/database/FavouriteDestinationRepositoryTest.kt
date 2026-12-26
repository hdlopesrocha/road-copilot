package com.roadcopilot.database

import com.roadcopilot.geo.GeoPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavouriteDestinationRepositoryTest {
    private class FakeFavouriteDao : FavouriteDestinationDao {
        private val items = MutableStateFlow<List<FavouriteDestinationEntity>>(emptyList())

        override fun observeAll(): Flow<List<FavouriteDestinationEntity>> = items.map { list ->
            list.sortedWith(
                compareBy<FavouriteDestinationEntity> { it.name.lowercase() }.thenBy { it.createdAt },
            )
        }

        override suspend fun getAll(): List<FavouriteDestinationEntity> = items.value

        override suspend fun getById(id: String): FavouriteDestinationEntity? = items.value.firstOrNull { it.id == id }

        override suspend fun getInBoundingBox(
            minLat: Double, maxLat: Double, minLon: Double, maxLon: Double,
        ): List<FavouriteDestinationEntity> = items.value.filter {
            it.latitude in minLat..maxLat && it.longitude in minLon..maxLon
        }

        override suspend fun upsert(favourite: FavouriteDestinationEntity) {
            items.value = items.value.filterNot { it.id == favourite.id } + favourite
        }

        override suspend fun rename(id: String, name: String, updatedAt: Long): Int {
            var changed = 0
            items.value = items.value.map {
                if (it.id == id) { changed = 1; it.copy(name = name, updatedAt = updatedAt) } else it
            }
            return changed
        }

        override suspend fun delete(id: String): Int {
            val before = items.value.size
            items.value = items.value.filterNot { it.id == id }
            return before - items.value.size
        }
    }

    @Test
    fun savesPersistsPreservesOriginalDataAndPreventsDuplicateLocations() = runBlocking {
        val dao = FakeFavouriteDao()
        var clock = 1_000L
        val repo = FavouriteDestinationRepository(dao, nowMillis = { clock++ })

        val first = repo.save(
            name = "Casa",
            placeName = "Praça do Comércio",
            address = "Praça do Comércio, Lisboa",
            latitude = 38.7075,
            longitude = -9.1364,
        )
        assertTrue(first.created)
        assertEquals("Casa", first.favourite.name)
        assertEquals("Praça do Comércio", first.favourite.placeName)
        assertEquals("Praça do Comércio, Lisboa", first.favourite.address)
        assertEquals(38.7075, first.favourite.latitude, 1e-9)
        assertEquals(-9.1364, first.favourite.longitude, 1e-9)

        // Survives as a normal local row for restart/persistence.
        assertEquals(listOf(first.favourite), repo.getAll())
        assertNotNull(repo.getById(first.favourite.id))

        // Same location (even with GPS rounding a few metres away) is not duplicated.
        val duplicate = repo.save(
            name = "Outro nome",
            placeName = "Praça do Comércio",
            address = "Praça do Comércio, Lisboa",
            latitude = 38.70753,
            longitude = -9.13642,
        )
        assertFalse(duplicate.created)
        assertEquals(first.favourite.id, duplicate.favourite.id)
        assertEquals(1, repo.getAll().size)

        // A genuinely different place is saved separately.
        val second = repo.save(
            name = null,
            placeName = "Mosteiro dos Jerónimos",
            address = "Praça do Império, Lisboa",
            latitude = 38.6979,
            longitude = -9.2063,
        )
        assertTrue(second.created)
        assertEquals("Mosteiro dos Jerónimos", second.favourite.name)
        assertEquals(2, repo.getAll().size)
    }

    @Test
    fun renameAndRemoveUpdatePersistedRows() = runBlocking {
        val dao = FakeFavouriteDao()
        val repo = FavouriteDestinationRepository(dao, nowMillis = { 5_000L })
        val saved = repo.save("Trabalho", "Rua A", "Rua A, Porto", 41.15, -8.61).favourite

        val renamed = repo.rename(saved.id, "  Escritório  ")
        assertNotNull(renamed)
        assertEquals("Escritório", renamed!!.name)
        assertEquals("Rua A", renamed.placeName)
        assertEquals("Rua A, Porto", renamed.address)
        assertNull(repo.rename(saved.id, "   "))

        assertTrue(repo.remove(saved.id))
        assertNull(repo.getById(saved.id))
        assertFalse(repo.remove(saved.id))
    }

    @Test
    fun searchMatchesNameOriginalPlaceAddressAndCoordinates() {
        val favourites = listOf(
            FavouriteDestinationEntity("1", "Casa", "Praça do Comércio", "1100-148 Lisboa", 38.7075, -9.1364, 1L, 1L),
            FavouriteDestinationEntity("2", "Trabalho", "Rua Aleatória", "4000-000 Porto", 41.15, -8.61, 2L, 2L),
        )
        assertEquals(listOf("1"), FavouriteDestinationMatcher.search(favourites, "casa").map { it.id })
        assertEquals(listOf("1"), FavouriteDestinationMatcher.search(favourites, "comércio").map { it.id })
        assertEquals(listOf("2"), FavouriteDestinationMatcher.search(favourites, "porto").map { it.id })
        assertEquals(listOf("2"), FavouriteDestinationMatcher.search(favourites, "41.15").map { it.id })
        assertEquals(favourites, FavouriteDestinationMatcher.search(favourites, "  "))

        val near = FavouriteDestinationMatcher.findMatch(favourites, GeoPoint(38.70752, -9.13638))
        assertNotNull(near)
        assertEquals("1", near!!.id)
        assertNull(FavouriteDestinationMatcher.findMatch(favourites, GeoPoint(40.0, -8.0)))
    }
}

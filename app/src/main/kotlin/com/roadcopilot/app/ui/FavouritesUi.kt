package com.roadcopilot.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.roadcopilot.app.AppViewModel
import com.roadcopilot.database.FavouriteDestinationEntity
import com.roadcopilot.database.FavouriteDestinationMatcher
import com.roadcopilot.design.SectionCard
import com.roadcopilot.geo.GeoPoint
import com.roadcopilot.network.Place

private val FavouriteStar = Color(0xFFFFB300)

/** Star toggle used on search results, map selection, place details and route creation. */
@Composable
fun FavouriteButton(
    vm: AppViewModel,
    favourites: List<FavouriteDestinationEntity>,
    point: GeoPoint,
    placeName: String,
    address: String,
    modifier: Modifier = Modifier,
) {
    val existing = remember(favourites, point) { FavouriteDestinationMatcher.findMatch(favourites, point) }
    var showDialog by remember { mutableStateOf(false) }
    val defaultName = remember(placeName, address, point) {
        placeName.trim().takeIf { it.isNotEmpty() }
            ?: address.trim().substringBefore(",").trim().takeIf { it.isNotEmpty() }
            ?: "Destino ${FavouriteDestinationMatcher.formatCoordinates(point.latitude, point.longitude)}"
    }
    IconButton(
        onClick = {
            if (existing != null) vm.removeFavourite(existing.id) else showDialog = true
        },
        modifier = modifier,
    ) {
        Icon(
            imageVector = if (existing != null) Icons.Filled.Star else Icons.Outlined.StarBorder,
            contentDescription = if (existing != null) "Remover dos favoritos" else "Guardar nos favoritos",
            tint = if (existing != null) FavouriteStar else LocalContentColor.current,
        )
    }
    if (showDialog) {
        FavouriteNameDialog(
            title = "Guardar nos favoritos",
            initialName = defaultName,
            originalName = placeName,
            address = address,
            onConfirm = { customName ->
                vm.saveFavourite(customName, placeName, address, point.latitude, point.longitude)
                showDialog = false
            },
            onDismiss = { showDialog = false },
        )
    }
}

/** Dialog that lets the user assign (or change) a custom name while preserving the original data. */
@Composable
fun FavouriteNameDialog(
    title: String,
    initialName: String,
    originalName: String,
    address: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome do favorito") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (originalName.isNotBlank() && originalName.trim() != initialName.trim()) {
                    Text("Local original: $originalName", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (address.isNotBlank()) {
                    Text("Endereço: $address", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onConfirm(name.trim()) }, enabled = name.isNotBlank()) {
                Text("Guardar")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Horizontal row of saved favourites for choosing an origin, destination or intermediate stop. */
@Composable
fun FavouriteQuickPick(
    favourites: List<FavouriteDestinationEntity>,
    label: String,
    modifier: Modifier = Modifier,
    onPick: (FavouriteDestinationEntity) -> Unit,
) {
    if (favourites.isEmpty()) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            favourites.forEach { favourite ->
                OutlinedButton(onClick = { onPick(favourite) }) {
                    Text("★ ${favourite.name}")
                }
            }
        }
    }
}

/** Place details with the original name/address, coordinates, route action and favourite action. */
@Composable
fun PlaceDetailsDialog(
    vm: AppViewModel,
    place: Place,
    favourites: List<FavouriteDestinationEntity>,
    onPlanRoute: () -> Unit,
    onDismiss: () -> Unit,
    planLabel: String = "Planear rota",
) {
    val placeName = place.displayName.substringBefore(",").trim().ifBlank { place.displayName.trim() }
    val address = place.displayName.substringAfter(",", "").trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(placeName, modifier = Modifier.weight(1f))
                FavouriteButton(
                    vm = vm,
                    favourites = favourites,
                    point = place.point,
                    placeName = placeName,
                    address = address,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (address.isNotBlank()) {
                    Text("Endereço: $address", style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    "Coordenadas: ${FavouriteDestinationMatcher.formatCoordinates(place.latitude, place.longitude)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (planeCategory(place).isNotBlank()) {
                    Text("Categoria: ${planeCategory(place)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(onClick = onPlanRoute) { Text(planLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fechar") } },
    )
}

private fun planeCategory(place: Place): String =
    listOfNotNull(place.category?.takeIf { it.isNotBlank() }, place.placeType?.takeIf { it.isNotBlank() }).joinToString(" · ")

@Composable
fun SearchResultRow(
    vm: AppViewModel,
    place: Place,
    favourites: List<FavouriteDestinationEntity>,
    onPlanRoute: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val placeName = place.displayName.substringBefore(",").trim().ifBlank { place.displayName.trim() }
    val address = place.displayName.substringAfter(",", "").trim()
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onPlanRoute, modifier = Modifier.weight(1f)) {
            Text(
                place.displayName.take(110),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        IconButton(onClick = onOpenDetails) {
            Icon(Icons.Outlined.Info, contentDescription = "Detalhes do local")
        }
        FavouriteButton(
            vm = vm,
            favourites = favourites,
            point = place.point,
            placeName = placeName,
            address = address,
        )
    }
}

@Composable
fun FavouritesScreen(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onOpenRouteOverview: () -> Unit = {},
    onOpenMap: () -> Unit = {},
) {
    val favourites by vm.favourites.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<FavouriteDestinationEntity?>(null) }
    val filtered = remember(favourites, query) { FavouriteDestinationMatcher.search(favourites, query) }

    ScreenColumn(modifier) {
        SectionCard(title = "Destinos favoritos (${favourites.size})") {
            Text(
                "Guarde destinos com um nome personalizado e reutilize-os como origem, destino ou paragem intermédia, mesmo sem Internet. O nome original, endereço e coordenadas ficam preservados.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Pesquisar favoritos (nome, endereço ou coordenadas)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (favourites.isEmpty()) {
                Text(
                    "Ainda não existem destinos favoritos. Toque na estrela nos resultados de pesquisa, no mapa, nos detalhes de um local ou ao criar uma rota.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (filtered.isEmpty()) {
                Text("Nenhum favorito corresponde à pesquisa.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        filtered.forEach { favourite ->
            SectionCard(title = favourite.name) {
                if (favourite.placeName.isNotBlank() && favourite.placeName != favourite.name) {
                    Text(favourite.placeName, style = MaterialTheme.typography.titleMedium)
                }
                if (favourite.address.isNotBlank()) {
                    Text(
                        favourite.address,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Coordenadas: ${FavouriteDestinationMatcher.formatCoordinates(favourite.latitude, favourite.longitude)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        vm.planRouteToFavourite(favourite)
                        onOpenRouteOverview()
                    }) { Text("Ir para aqui") }
                    OutlinedButton(onClick = { renameTarget = favourite }) { Text("Renomear") }
                    OutlinedButton(onClick = { vm.removeFavourite(favourite.id) }) { Text("Eliminar") }
                    OutlinedButton(onClick = onOpenMap) { Text("Abrir mapa") }
                }
            }
        }
    }

    renameTarget?.let { target ->
        FavouriteNameDialog(
            title = "Renomear favorito",
            initialName = target.name,
            originalName = target.placeName,
            address = target.address,
            onConfirm = { newName ->
                vm.renameFavourite(target.id, newName)
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }
}

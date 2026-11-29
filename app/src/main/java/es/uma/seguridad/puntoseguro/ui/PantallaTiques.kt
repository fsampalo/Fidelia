package es.uma.seguridad.puntoseguro.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import es.uma.seguridad.puntoseguro.datos.TiqueVista
import es.uma.seguridad.puntoseguro.modelo.EstadoTique

/**
 * «Mis tiques»: los tiques guardados en el dispositivo, lo que se ha leído de
 * cada uno y su estado. Desde aquí se envían al servidor para sumar puntos.
 *
 * Fíjate en lo que NO hay: ningún campo para escribir o corregir el total. Lo
 * que se envía es lo que se ha leído de la foto; si está mal, se repite.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaTiques(
    tiques: List<TiqueVista>?,
    trabajando: Boolean,
    onEnviar: (String) -> Unit,
    onBorrar: (String) -> Unit,
    onVolver: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Mis tiques", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary
                ),
                navigationIcon = {
                    TextButton(onClick = onVolver) {
                        Text("Volver", color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            )
        }
    ) { relleno ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(relleno)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Por cada tique enviado recibes el 5 % de lo que pagaste en puntos " +
                    "(1 punto = 1 céntimo). Cada tique sólo se puede usar una vez.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (trabajando) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            Spacer(Modifier.height(12.dp))

            when {
                tiques == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                tiques.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(
                        "No tienes tiques guardados",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(tiques, key = { it.registro.fichero }) { tique ->
                        TarjetaTique(tique, trabajando, onEnviar, onBorrar)
                    }
                }
            }
        }
    }
}

@Composable
private fun TarjetaTique(
    tique: TiqueVista,
    trabajando: Boolean,
    onEnviar: (String) -> Unit,
    onBorrar: (String) -> Unit
) {
    val r = tique.registro
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(14.dp)) {
            tique.miniatura?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "Foto del tique",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        r.totalCentimos?.let { euros(it) } ?: "Sin leer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Etiqueta(r.estado)
                }
                if (r.fecha != null) {
                    Text(
                        listOfNotNull(r.fecha, r.cif?.takeIf { it.isNotBlank() }?.let { "CIF $it" })
                            .joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val puntos = when (r.estado) {
                    EstadoTique.ACEPTADO -> "+${r.puntos} puntos sumados"
                    EstadoTique.PENDIENTE -> "Darían ${r.puntos} puntos"
                    else -> null
                }
                puntos?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                r.motivo?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (r.estado == EstadoTique.ACEPTADO) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    )
                }
                Row(Modifier.padding(top = 6.dp)) {
                    if (r.estado == EstadoTique.PENDIENTE) {
                        Button(
                            onClick = { onEnviar(r.fichero) },
                            enabled = !trabajando,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Enviar") }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (r.estado != EstadoTique.ACEPTADO) {
                        OutlinedButton(
                            onClick = { onBorrar(r.fichero) },
                            enabled = !trabajando,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Borrar") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Etiqueta(estado: EstadoTique) {
    val (texto, color) = when (estado) {
        EstadoTique.PENDIENTE -> "Pendiente" to Color(0xFFB26A00)
        EstadoTique.ACEPTADO -> "Aceptado" to Color(0xFF2E7D32)
        EstadoTique.RECHAZADO -> "Rechazado" to MaterialTheme.colorScheme.error
        EstadoTique.ILEGIBLE -> "No se pudo leer" to MaterialTheme.colorScheme.error
    }
    Text(
        texto,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

private fun euros(centimos: Int) = "%d,%02d €".format(centimos / 100, centimos % 100)

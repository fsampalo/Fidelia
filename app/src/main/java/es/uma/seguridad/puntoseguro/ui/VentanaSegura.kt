package es.uma.seguridad.puntoseguro.ui

/*
 * PASO 5a - La pantalla como fuga: vista de recientes y capturas
 *
 * Destino:  app/src/main/java/es/uma/seguridad/puntoseguro/ui/VentanaSegura.kt
 *           (si vuestro paquete es otro, cambiad la primera linea)
 *
 * Esto no se llama solo. Hay que anadir UNA LINEA en la pantalla que
 * quereis proteger, normalmente PantallaDetalle:
 *
 *     @Composable
 *     fun PantallaDetalle(...) {
 *         VentanaSegura()          // <-- esta, como primera linea
 *         ...
 *     }
 *
 * Lo que hace FLAG_SECURE:
 *   - el sistema no guarda miniatura de la pantalla en la vista de recientes
 *   - no se puede hacer captura de pantalla ni grabar video
 *   - la pantalla no se ve al duplicar en un proyector o en Chromecast
 *
 * Lo que NO hace:
 *   - no protege de una foto hecha con otro telefono
 *   - no protege de un servicio de accesibilidad que lee el arbol de la
 *     interfaz, porque eso no pasa por la imagen
 *   - no protege nada en un dispositivo con privilegios totales
 *
 * OJO: esto YA lo probasteis en el paso 7 de P2.3, poniendo la marca a mano
 * en la Activity para comparar dos capturas de la vista de recientes. Aquella
 * guia no pedia deshacerlo, asi que puede que la linea siga en MainActivity.
 * Si esta, borradla antes de usar este fichero: con las dos cosas puestas, la
 * aplicacion entera queda no capturable, que es justo lo que no se quiere.
 *
 * Por que solo en la pantalla de detalle y no en toda la aplicacion:
 * porque FLAG_SECURE tambien impide al usuario hacer capturas suyas, y eso
 * es una molestia real. Se pone donde hay algo que ocultar, no por defecto
 * en todas partes. Esa decision, con esa justificacion, es lo que se espera
 * en el documento de diseno.
 */

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

@Composable
fun VentanaSegura() {
    val contexto = LocalContext.current
    DisposableEffect(Unit) {
        val ventana = contexto.actividad()?.window
        ventana?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        // Al salir de la pantalla se quita, para que el resto de la
        // aplicacion siga permitiendo capturas.
        onDispose {
            ventana?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

/**
 * El contexto que da Compose no siempre es la Activity: puede venir
 * envuelto en varias capas. Esto las va desenvolviendo hasta encontrarla.
 */
private fun Context.actividad(): Activity? {
    var actual = this
    while (actual is ContextWrapper) {
        if (actual is Activity) return actual
        actual = actual.baseContext
    }
    return null
}

package es.uma.seguridad.puntoseguro

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import es.uma.seguridad.puntoseguro.datos.*
import es.uma.seguridad.puntoseguro.ui.Navegacion
import es.uma.seguridad.puntoseguro.ui.PuertaBiometrica
import es.uma.seguridad.puntoseguro.ui.theme.PuntoSeguroTheme

/* ==========================================================================
   PUNTO DE ENTRADA · versión consolidada del Bloque III

   Cambios respecto a la versión del Bloque II:

   1. FragmentActivity en lugar de ComponentActivity (P3.1, paso 4): el
      diálogo biométrico se apoya en el gestor de fragmentos.

   2. UNA sola instancia de SesionLocal, compartida por el repositorio y por
      la puerta biométrica. Con dos instancias habría dos copias del token.

   3. La navegación va envuelta en PuertaBiometrica: mientras la sesión
      guardada esté bloqueada, la navegación no llega a componerse.

   4. Se retira el FLAG_SECURE de toda la ventana que dejó P2.3. Ahora se
      aplica sólo en las pantallas con datos sensibles (VentanaSegura, P3.3
      paso 5a): detalle de un movimiento y pantalla de canjes.

   5. Resiliencia.comprobar(this): la medida del paso 8 de P3.3, detección de
      instrumentación. Sólo registra, no bloquea (ver documento de diseño).
   ========================================================================== */

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Resiliencia.comprobar(this)

        // Android 17: sin ACCESS_LOCAL_NETWORK las conexiones al backend de
        // laboratorio (direccion privada) se descartan y dan timeout.
        if (Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(PERMISO_RED_LOCAL) != PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
                .launch(PERMISO_RED_LOCAL)
        }

        val sesion = SesionLocal(applicationContext)
        val baseDatos = BaseDatos.obtener(applicationContext)
        val repositorio = Repositorio(
            api = ClienteRed.crear(),
            sesion = sesion,
            dao = baseDatos.movimientoDao(),
            tiques = AlmacenTiques(applicationContext),
            canjeDao = baseDatos.canjeDao(),
            lector = LectorTiques(applicationContext)
        )

        setContent {
            PuntoSeguroTheme {
                val vistaModelo: VistaModelo = viewModel(factory = FabricaVistaModelo(repositorio))

                PuertaBiometrica(actividad = this@MainActivity, sesion = sesion) {
                    // Se evalúa cada vez que la puerta vuelve a componer la
                    // navegación: tras desbloquear, se entra directamente en
                    // la lista en lugar de volver a pedir la contraseña.
                    Navegacion(vistaModelo, sesionAbierta = sesion.haySesion())
                }
            }
        }
    }
}

private const val PERMISO_RED_LOCAL = "android.permission.ACCESS_LOCAL_NETWORK"

class FabricaVistaModelo(private val repositorio: Repositorio) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        VistaModelo(repositorio) as T
}

package es.uma.seguridad.puntoseguro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import es.uma.seguridad.puntoseguro.datos.Repositorio
import es.uma.seguridad.puntoseguro.datos.ResumenTiques
import es.uma.seguridad.puntoseguro.datos.TiqueVista
import java.io.File
import es.uma.seguridad.puntoseguro.modelo.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Modelo de vista de la aplicación.
 *
 * Sostiene el estado de las pantallas y lanza el trabajo en viewModelScope, de
 * modo que las corrutinas se cancelan solas cuando la pantalla desaparece
 * (sesión 2.4.5, concurrencia estructurada). Si el usuario sale mientras una
 * descarga está en marcha, esa descarga se cancela: no termina después y
 * escribe datos de la sesión anterior.
 *
 * Está completo. En P2.2 sólo hay que leerlo.
 */
class VistaModelo(private val repositorio: Repositorio) : ViewModel() {

    private val _estadoLogin = MutableStateFlow<EstadoUi<RespuestaLogin>>(EstadoUi.Reposo)
    val estadoLogin: StateFlow<EstadoUi<RespuestaLogin>> = _estadoLogin.asStateFlow()

    private val _estadoLista = MutableStateFlow<EstadoUi<List<Movimiento>>>(EstadoUi.Reposo)
    val estadoLista: StateFlow<EstadoUi<List<Movimiento>>> = _estadoLista.asStateFlow()

    private val _estadoDetalle = MutableStateFlow<EstadoUi<Movimiento>>(EstadoUi.Reposo)
    val estadoDetalle: StateFlow<EstadoUi<Movimiento>> = _estadoDetalle.asStateFlow()

    private val _tiques = MutableStateFlow(ResumenTiques())
    val tiques: StateFlow<ResumenTiques> = _tiques.asStateFlow()

    /** Lista completa de tiques, para la pantalla «Mis tiques». */
    private val _listaTiques = MutableStateFlow<List<TiqueVista>?>(null)
    val listaTiques: StateFlow<List<TiqueVista>?> = _listaTiques.asStateFlow()

    /** true mientras se lee un tique recién fotografiado o se envía uno. */
    private val _trabajandoTique = MutableStateFlow(false)
    val trabajandoTique: StateFlow<Boolean> = _trabajandoTique.asStateFlow()

    /** Aviso puntual sobre un tique (p. ej. una foto de la galería no válida). */
    private val _avisoTique = MutableStateFlow<String?>(null)
    val avisoTique: StateFlow<String?> = _avisoTique.asStateFlow()

    /** Fichero que la cámara está escribiendo ahora mismo. */
    private var fotoEnCurso: File? = null

    // Puntos y canje
    private val _estadoSaldo = MutableStateFlow<EstadoUi<Int>>(EstadoUi.Reposo)
    val estadoSaldo: StateFlow<EstadoUi<Int>> = _estadoSaldo.asStateFlow()

    private val _estadoCatalogo = MutableStateFlow<EstadoUi<List<Recompensa>>>(EstadoUi.Reposo)
    val estadoCatalogo: StateFlow<EstadoUi<List<Recompensa>>> = _estadoCatalogo.asStateFlow()

    private val _estadoCanjes = MutableStateFlow<EstadoUi<List<Canje>>>(EstadoUi.Reposo)
    val estadoCanjes: StateFlow<EstadoUi<List<Canje>>> = _estadoCanjes.asStateFlow()

    /** Último resultado de un canje, para mostrarlo una vez en pantalla. */
    private val _resultadoCanje = MutableStateFlow<ResultadoCanje?>(null)
    val resultadoCanje: StateFlow<ResultadoCanje?> = _resultadoCanje.asStateFlow()

    fun entrar(usuario: String, clave: String) {
        viewModelScope.launch {
            _estadoLogin.value = EstadoUi.Cargando
            _estadoLogin.value = repositorio.iniciarSesion(usuario, clave)
        }
    }

    fun cargarElementos() {
        viewModelScope.launch {
            _estadoLista.value = EstadoUi.Cargando
            _estadoLista.value = repositorio.obtenerElementos()
        }
    }

    fun cargarSaldo() {
        viewModelScope.launch { _estadoSaldo.value = repositorio.obtenerSaldo() }
    }

    /** Carga todo lo que necesita la pantalla de canje. */
    fun cargarCanje() {
        viewModelScope.launch {
            _estadoCatalogo.value = EstadoUi.Cargando
            _estadoSaldo.value = repositorio.obtenerSaldo()
            _estadoCatalogo.value = repositorio.obtenerCatalogo()
            _estadoCanjes.value = repositorio.obtenerCanjes()
        }
    }

    fun canjear(recompensa: Int) {
        viewModelScope.launch {
            val resultado = repositorio.canjear(recompensa)
            _resultadoCanje.value = resultado
            if (resultado is ResultadoCanje.Hecho) {
                _estadoSaldo.value = repositorio.obtenerSaldo()
                _estadoCanjes.value = repositorio.obtenerCanjes()
            }
        }
    }

    fun olvidarResultadoCanje() {
        _resultadoCanje.value = null
    }

    fun cargarTiques() {
        viewModelScope.launch { _tiques.value = repositorio.resumenTiques() }
    }

    /** Prepara el fichero de la próxima foto y devuelve la dirección que se le pasa a la cámara. */
    fun nuevaFotoTique(): Uri {
        val (fichero, uri) = repositorio.nuevaFotoTique()
        fotoEnCurso = fichero
        return uri
    }

    /** La cámara ha terminado: se lee el tique. */
    fun fotoTiqueTerminada(hecha: Boolean) {
        val foto = fotoEnCurso ?: return
        fotoEnCurso = null
        viewModelScope.launch {
            _trabajandoTique.value = true
            _tiques.value = repositorio.procesarFotoTique(foto, hecha)
            _listaTiques.value = repositorio.listarTiques()
            _trabajandoTique.value = false
        }
    }

    /** El usuario ha elegido una foto en la galería: se copia y se lee el tique. */
    fun tiqueDeGaleria(origen: Uri) {
        viewModelScope.launch {
            _trabajandoTique.value = true
            _avisoTique.value = null
            val resumen = repositorio.importarTique(origen)
            if (resumen == null) _avisoTique.value = "Esa foto no se puede usar como tique"
            else _tiques.value = resumen
            _listaTiques.value = repositorio.listarTiques()
            _trabajandoTique.value = false
        }
    }

    fun cargarListaTiques() {
        viewModelScope.launch {
            _listaTiques.value = repositorio.listarTiques()
            _tiques.value = repositorio.resumenTiques()
        }
    }

    fun enviarTique(nombre: String) {
        viewModelScope.launch {
            _trabajandoTique.value = true
            repositorio.enviarTique(nombre)
            _listaTiques.value = repositorio.listarTiques()
            _estadoSaldo.value = repositorio.obtenerSaldo()
            // Un tique aceptado aparece como movimiento: se refresca el historial
            _estadoLista.value = repositorio.obtenerElementos()
            _trabajandoTique.value = false
        }
    }

    fun borrarTique(nombre: String) {
        viewModelScope.launch {
            repositorio.borrarTique(nombre)
            _listaTiques.value = repositorio.listarTiques()
            _tiques.value = repositorio.resumenTiques()
        }
    }

    fun cargarDetalle(id: Int) {
        viewModelScope.launch {
            _estadoDetalle.value = EstadoUi.Cargando
            _estadoDetalle.value = repositorio.obtenerMovimiento(id)
        }
    }

    /**
     * Cierre de sesión.
     *
     * Pide al repositorio que borre la sesión y devuelve las dos pantallas a
     * Reposo. Lo segundo no es decorativo: si el estado de acceso se quedara
     * en Exito, la navegación volvería a entrar sola en la lista.
     *
     * PARA EL CUADERNO: además del estado del modelo de vista y del token,
     * ¿qué otros rastros del usuario quedan en el dispositivo? Haz la lista
     * antes de seguir y compruébala en la sección 5.5.
     */
    fun salir() {
        // Se pone en Reposo ANTES de lanzar la corrutina: si no, la pantalla de
        // acceso todavía ve Exito y vuelve a navegar sola a la lista.
        _estadoLogin.value = EstadoUi.Reposo
        viewModelScope.launch {
            repositorio.cerrarSesion()
            _estadoLogin.value = EstadoUi.Reposo
            _estadoLista.value = EstadoUi.Reposo
            _estadoDetalle.value = EstadoUi.Reposo
            _tiques.value = ResumenTiques()
            _listaTiques.value = null
            _avisoTique.value = null
            _estadoSaldo.value = EstadoUi.Reposo
            _estadoCatalogo.value = EstadoUi.Reposo
            _estadoCanjes.value = EstadoUi.Reposo
            _resultadoCanje.value = null
        }
    }
}

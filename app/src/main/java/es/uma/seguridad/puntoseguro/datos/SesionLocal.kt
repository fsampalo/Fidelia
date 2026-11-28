package es.uma.seguridad.puntoseguro.datos

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.crypto.Cipher

/* ==========================================================================
   LA SESIÓN DEL USUARIO · versión consolidada (P3.1, paso 4)
   Teoría: sesión 3.3, diapositivas 19 y 20.

   La sesión se ABRE una vez por arranque, con la huella, y a partir de ahí
   vive en memoria mientras el proceso está vivo. En disco sólo hay un campo
   cifrado con la clave ligada a la biometría (Cripto.ALIAS_SESION).

   Precio asumido: el token descifrado está en la memoria del proceso mientras
   la aplicación está abierta (apartado 5 del documento de diseño).

   Token y usuario van en UN SOLO campo: una operación criptográfica, una
   autenticación.
   ========================================================================== */

class SesionLocal(contexto: Context) {

    private val preferencias: SharedPreferences =
        contexto.getSharedPreferences(NOMBRE_FICHERO, Context.MODE_PRIVATE)

    /** En qué situación está la sesión. PuertaBiometrica la observa. */
    enum class Estado {
        /** No hay nada guardado: hay que iniciar sesión. */
        SIN_SESION,

        /** Se acaba de iniciar sesión y falta confirmar con la huella para guardarla. */
        PENDIENTE_DE_GUARDAR,

        /** Hay sesión guardada pero todavía no se ha desbloqueado. */
        BLOQUEADA,

        /** Desbloqueada: el token está en memoria y la aplicación puede trabajar. */
        ABIERTA
    }

    private val _estado = MutableStateFlow(estadoInicial())
    val estado: StateFlow<Estado> = _estado.asStateFlow()

    @Volatile private var tokenEnMemoria: String? = null
    @Volatile private var usuarioEnMemoria: String? = null

    private fun estadoInicial(): Estado =
        if (preferencias.contains(CLAVE_DATOS)) Estado.BLOQUEADA else Estado.SIN_SESION

    /* ----------------------------------------------------------------------
       LO QUE VE EL RESTO DE LA APLICACIÓN (misma firma que en P2.2)
       ---------------------------------------------------------------------- */

    /**
     * Deja la sesión en memoria y marca que falta persistirla. No puede
     * cifrar todavía: cifrar exige autenticación y aquí no hay pantalla.
     */
    fun guardarSesion(token: String, usuario: String) {
        tokenEnMemoria = token
        usuarioEnMemoria = usuario
        _estado.value = Estado.PENDIENTE_DE_GUARDAR
    }

    fun obtenerToken(): String? = tokenEnMemoria

    fun obtenerUsuario(): String? = usuarioEnMemoria

    fun haySesion(): Boolean = tokenEnMemoria != null

    fun cerrarSesion() {
        tokenEnMemoria = null
        usuarioEnMemoria = null
        preferencias.edit().clear().apply()
        _estado.value = Estado.SIN_SESION
    }

    /* ----------------------------------------------------------------------
       LO QUE USA LA PUERTA BIOMÉTRICA
       ---------------------------------------------------------------------- */

    /** Cifrador para persistir la sesión recién iniciada. Va al diálogo. */
    fun cifradorParaGuardar(): Cipher = Cripto.cifradorParaCifrar()

    /** Cifrador para abrir la sesión guardada. Va al diálogo. */
    fun cifradorParaAbrir(): Cipher =
        Cripto.cifradorParaDescifrar(preferencias.getString(CLAVE_DATOS, null)!!)

    /** Termina de guardar con el cifrador que devuelve el diálogo (el único habilitado). */
    fun completarGuardado(cifrador: Cipher) {
        val token = tokenEnMemoria ?: return
        val usuario = usuarioEnMemoria ?: ""
        val paquete = Cripto.empaquetar(cifrador, "$token$SEPARADOR_CAMPOS$usuario")
        preferencias.edit().putString(CLAVE_DATOS, paquete).apply()
        _estado.value = Estado.ABIERTA
    }

    /**
     * Termina de abrir con el cifrador que devuelve el diálogo. Devuelve false
     * si los datos ya no se pueden recuperar, y en ese caso los descarta.
     */
    fun completarApertura(cifrador: Cipher): Boolean {
        val paquete = preferencias.getString(CLAVE_DATOS, null) ?: return false
        return try {
            val claro = Cripto.desempaquetar(cifrador, paquete)
            tokenEnMemoria = claro.substringBefore(SEPARADOR_CAMPOS)
            usuarioEnMemoria = claro.substringAfter(SEPARADOR_CAMPOS)
            _estado.value = Estado.ABIERTA
            true
        } catch (e: Exception) {
            // Sólo el tipo: el mensaje puede llevar detalles del almacén.
            Registro.w("SesionLocal", "Sesion irrecuperable: ${e.javaClass.simpleName}")
            descartarSesionIrrecuperable()
            false
        }
    }

    /**
     * Cuando la clave ya no sirve (huella nueva, bloqueo retirado, datos
     * corruptos): se borran los datos cifrados y la clave, y se vuelve a
     * empezar desde el acceso con usuario y contraseña.
     */
    fun descartarSesionIrrecuperable() {
        tokenEnMemoria = null
        usuarioEnMemoria = null
        preferencias.edit().clear().apply()
        try {
            Cripto.borrarClaveSesion()
        } catch (e: Exception) {
            Registro.w("SesionLocal", "No se ha podido borrar la clave: ${e.javaClass.simpleName}")
        }
        _estado.value = Estado.SIN_SESION
    }

    companion object {
        const val NOMBRE_FICHERO = "sesion"

        /** Un único campo: una operación criptográfica, una autenticación. */
        const val CLAVE_DATOS = "datos"

        /** Separa el token del usuario dentro del paquete cifrado. */
        private const val SEPARADOR_CAMPOS = "\u0000"
    }
}

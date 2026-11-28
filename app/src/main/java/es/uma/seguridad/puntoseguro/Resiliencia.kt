package es.uma.seguridad.puntoseguro

/*
 * ===========================================================================
 *  PASO 8 - MEDIDA 3 DE 3: detectar instrumentacion en ejecucion
 * ===========================================================================
 *
 *  Destino:  app/src/main/java/es/uma/seguridad/puntoseguro/Resiliencia.kt
 *            (se copia con ESE nombre, no con el de este fichero)
 *
 *  ELEGID UNA SOLA de las tres medidas. La linea que se anade en
 *  MainActivity es la misma para las tres:
 *
 *          Resiliencia.comprobar(this)
 *
 *  ---------------------------------------------------------------------------
 *  CONTRA QUE ADVERSARIO PROTEGE
 *  ---------------------------------------------------------------------------
 *  Contra el analista dinamico: quien no lee vuestro codigo, sino que lo
 *  ejecuta y lo observa, o lo modifica en memoria mientras corre. Es el
 *  adversario del Bloque IV, y es exactamente lo que vais a hacer vosotros
 *  con la aplicacion de otro grupo.
 *
 *  Un depurador conectado o un enganche en memoria permiten leer el token
 *  descifrado, saltarse la comprobacion de firma de la medida 1 y
 *  desactivar el anclaje de P3.2 sin tocar el artefacto.
 *
 *  ---------------------------------------------------------------------------
 *  COMO SE ELUDE
 *  ---------------------------------------------------------------------------
 *  Con la propia herramienta de instrumentacion: lo primero que hace un
 *  guion de enganche serio es interceptar precisamente estas funciones y
 *  hacer que devuelvan false. La medida se defiende de la herramienta
 *  usando la misma capa en la que la herramienta ya manda.
 *
 *  ---------------------------------------------------------------------------
 *  CUANTO CUESTA ELUDIRLA - rellenadlo vosotros
 *  ---------------------------------------------------------------------------
 *  Para quien ya sabe usar la herramienta: ________ minutos, y existen
 *  guiones publicos que lo hacen de serie. Para quien no, es una barrera
 *  real, y ahi esta todo su valor.
 *
 *  ---------------------------------------------------------------------------
 *  QUE PASA SI ALGUIEN LA ELUDE
 *  ---------------------------------------------------------------------------
 *  Que vuelve a estar donde estaba: con control total del proceso. Esta
 *  medida no guarda ninguna puerta; sube el precio de la entrada.
 * ===========================================================================
 */

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Debug
import android.util.Log
import java.io.File

object Resiliencia {

    private const val ETIQUETA = "RESILIENCIA"

    /** Nombres que dejan en memoria las herramientas de enganche mas usadas. */
    private val RASTROS = listOf(
        "frida", "gum-js-loop", "gmain", "linjector", "xposed"
    )

    fun comprobar(contexto: Context) {
        val indicios = mutableListOf<String>()

        // 1. Un depurador conectado ahora mismo.
        if (Debug.isDebuggerConnected()) {
            indicios += "hay un depurador conectado"
        }

        // 2. Alguien esta trazando el proceso. El propio sistema lo cuenta
        //    en /proc/self/status: TracerPid distinto de 0 significa que
        //    otro proceso esta enganchado a este.
        trazadorPid()?.let { pid ->
            if (pid != 0) indicios += "el proceso esta trazado por el pid $pid"
        }

        // 3. La aplicacion se ha construido como depurable. En el artefacto
        //    de publicacion esto NO debe salir: si sale, el paso 2 de la
        //    practica se hizo mal.
        val depurable = contexto.applicationInfo.flags and
                ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (depurable) {
            indicios += "la aplicacion es depurable (FLAG_DEBUGGABLE)"
        }

        // 4. Bibliotecas de enganche cargadas en el propio espacio de
        //    memoria. Se lee el mapa de memoria del proceso.
        rastrosEnMemoria().forEach { indicios += "en memoria: $it" }

        if (indicios.isEmpty()) {
            Log.w(ETIQUETA, "Sin indicios de instrumentacion")
        } else {
            Log.w(ETIQUETA, "INDICIOS DE INSTRUMENTACION (${indicios.size}):")
            indicios.forEach { Log.w(ETIQUETA, "  - $it") }

            // Que hacer aqui es una DECISION que hay que justificar en el
            // documento. Para la practica basta con el registro.
        }
    }

    private fun trazadorPid(): Int? = try {
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("TracerPid:") }
            ?.substringAfter(":")
            ?.trim()
            ?.toIntOrNull()
    } catch (e: Exception) {
        null
    }

    private fun rastrosEnMemoria(): List<String> = try {
        val mapa = File("/proc/self/maps").readText().lowercase()
        RASTROS.filter { mapa.contains(it) }
    } catch (e: Exception) {
        emptyList()
    }
}

/*
 * ---------------------------------------------------------------------------
 *  COMO COMPROBAR QUE FUNCIONA
 * ---------------------------------------------------------------------------
 *
 *  Opcion A, la facil: la variante de depuracion.
 *
 *      .\gradlew.bat installDebug          (Windows)
 *      ./gradlew installDebug              (Linux y macOS)
 *      adb logcat -c
 *      (abrid la aplicacion)
 *      adb logcat -d -s RESILIENCIA
 *
 *  Tiene que aparecer "la aplicacion es depurable (FLAG_DEBUGGABLE)".
 *  Y con el artefacto de publicacion del paso 1, NO debe aparecer: esa es
 *  la pareja de capturas que va al cuaderno.
 *
 *  Opcion B: conectar el depurador de verdad.
 *
 *      1. Instalad la variante de depuracion y abridla.
 *      2. En Android Studio: Run > Attach Debugger to Android Process,
 *         y elegid es.uma.seguridad.puntoseguro.
 *      3. Forzad que vuelva a pasar por onCreate girando la pantalla:
 *             adb shell settings put system user_rotation 1
 *             adb shell settings put system user_rotation 0
 *      4. Volved a leer el registro.
 *
 *  Tienen que aparecer DOS indicios: el depurador conectado y el TracerPid
 *  distinto de cero. El segundo es el interesante, porque lo cuenta el
 *  kernel y no la maquina virtual de Java.
 *
 *  ---------------------------------------------------------------------------
 *  Y la pregunta que cierra el paso
 *  ---------------------------------------------------------------------------
 *  Las cuatro comprobaciones de arriba estan en una funcion que se llama
 *  "comprobar", dentro de un objeto que se llama "Resiliencia". R8 lo va a
 *  renombrar, porque las reglas del paso 6 no lo conservan a proposito.
 *
 *  Decompilad el artefacto reducido y buscadla de todas formas. Pista: las
 *  cadenas de texto no se ofuscan, y ahi dentro hay una que dice
 *  "RESILIENCIA" y otra que dice "frida". Cuanto habeis tardado?
 *
 *  Esa es la medida real de lo que la ofuscacion compra: unos minutos de
 *  incomodidad a quien sabe por donde buscar.
 */

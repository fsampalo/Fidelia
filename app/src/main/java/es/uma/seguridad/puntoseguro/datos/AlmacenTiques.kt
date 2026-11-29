package es.uma.seguridad.puntoseguro.datos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import es.uma.seguridad.puntoseguro.modelo.RegistroTique
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File

/* ==========================================================================
   ALMACÉN DE TIQUES
   Guarda las fotos de los tiques que se escanean con la cámara o se suben
   desde la galería y, junto a cada una, un .json con lo que se ha leído y en
   qué estado está su envío.

   La foto se hace a RESOLUCIÓN COMPLETA: la cámara del sistema la escribe
   directamente en files/tiques/ a través de un FileProvider (ver el
   manifiesto). Con la miniatura de antes no se podía leer ni el total.

   SEGURIDAD: las fotos NO se cifran (riesgo asumido R4 del documento de
   diseño). Están en el directorio privado de la aplicación, excluidas de
   copias y transferencias (data_extraction_rules) y se borran al cerrar
   sesión. Una foto de un tique dice dónde, cuándo y qué compraste.
   ========================================================================== */

/** Lo que la pantalla principal necesita saber de los tiques guardados. */
data class ResumenTiques(val numero: Int = 0, val ultima: Bitmap? = null)

/** Un tique tal como lo muestra la lista: su registro y su miniatura. */
data class TiqueVista(val registro: RegistroTique, val miniatura: Bitmap?)

class AlmacenTiques(private val contexto: Context) {

    private val carpeta = File(contexto.filesDir, CARPETA).apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    /** Fichero vacío donde la cámara escribirá la próxima foto, y su dirección compartible. */
    fun nuevaFoto(): Pair<File, Uri> {
        val fichero = File(carpeta, "tique_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(contexto, "${contexto.packageName}.tiques", fichero)
        return fichero to uri
    }

    /**
     * Copia a files/tiques/ una foto elegida en la galería. Se copia (y no se
     * guarda sólo la dirección) porque el permiso para leer lo que devuelve el
     * selector de fotos es temporal: al cerrar la app la dirección deja de valer.
     *
     * Devuelve null si no es una imagen o pesa demasiado: la galería es una
     * entrada que viene de fuera, y no se copia a ciegas al disco de la app.
     */
    fun importar(origen: Uri): File? {
        val destino = File(carpeta, "tique_${System.currentTimeMillis()}.jpg")
        try {
            val copiados = contexto.contentResolver.openInputStream(origen)?.use { entrada ->
                destino.outputStream().use { salida ->
                    val bufer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val leidos = entrada.read(bufer)
                        if (leidos < 0) break
                        total += leidos
                        if (total > MAXIMO_IMPORTAR) return null.also { destino.delete() }
                        salida.write(bufer, 0, leidos)
                    }
                    total
                }
            } ?: return null
            // Comprobar que de verdad es una imagen que se puede decodificar
            val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(destino.absolutePath, medidas)
            if (copiados == 0L || medidas.outWidth <= 0) {
                destino.delete()
                return null
            }
            return destino
        } catch (e: Exception) {
            destino.delete()
            return null
        }
    }

    /** Las fotos guardadas, de la más reciente a la más antigua. */
    fun listar(): List<File> =
        carpeta.listFiles { f -> f.extension == "jpg" && f.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /** Busca una foto por nombre sin dejar salir de la carpeta de tiques. */
    fun foto(nombre: String): File? =
        File(carpeta, nombre).takeIf { it.parentFile == carpeta && it.isFile }

    /** Registro guardado junto a la foto, o null si todavía no se ha analizado. */
    fun registro(foto: File): RegistroTique? = try {
        ficheroRegistro(foto).takeIf { it.exists() }
            ?.let { json.decodeFromString(RegistroTique.serializer(), it.readText()) }
    } catch (e: Exception) {
        null
    }

    fun guardarRegistro(foto: File, registro: RegistroTique) {
        ficheroRegistro(foto).writeText(json.encodeToString(RegistroTique.serializer(), registro))
    }

    /** Borra la foto y su registro. */
    fun borrar(foto: File) {
        foto.delete()
        ficheroRegistro(foto).delete()
    }

    /** Miniatura reducida: no hace falta cargar una foto de 12 Mpx para un icono. */
    fun miniatura(foto: File, lado: Int = 160): Bitmap? = decodificar(foto, lado)

    fun ultimaMiniatura(): Bitmap? = listar().firstOrNull()?.let { miniatura(it) }

    /**
     * La foto que se envía al servidor como prueba: reducida a 1600 px como
     * máximo y recomprimida, para que pese unos cientos de KB y no varios MB.
     */
    fun fotoParaEnviar(foto: File): String? {
        val imagen = decodificar(foto, 1600) ?: return null
        var calidad = 80
        var bytes: ByteArray
        do {
            bytes = ByteArrayOutputStream().use { salida ->
                imagen.compress(Bitmap.CompressFormat.JPEG, calidad, salida)
                salida.toByteArray()
            }
            calidad -= 15
        } while (bytes.size > 1_000_000 && calidad > 20)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /**
     * Borra todos los tiques. Lo llama el cierre de sesión: es la lección de la
     * P2.2, cada sitio donde se guardan datos del usuario es un sitio que hay
     * que limpiar al salir.
     */
    fun borrarTodo() {
        carpeta.listFiles()?.forEach { it.delete() }
    }

    private fun ficheroRegistro(foto: File) = File(carpeta, foto.nameWithoutExtension + ".json")

    /** Decodifica reduciendo por potencias de 2 hasta que el lado mayor quepa en [lado]. */
    private fun decodificar(foto: File, lado: Int): Bitmap? {
        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(foto.absolutePath, medidas)
        if (medidas.outWidth <= 0) return null
        var muestreo = 1
        while (maxOf(medidas.outWidth, medidas.outHeight) / (muestreo * 2) >= lado) muestreo *= 2
        val imagen = BitmapFactory.decodeFile(
            foto.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = muestreo }
        ) ?: return null
        val escala = lado.toFloat() / maxOf(imagen.width, imagen.height)
        return if (escala >= 1f) imagen
        else Bitmap.createScaledBitmap(
            imagen, (imagen.width * escala).toInt(), (imagen.height * escala).toInt(), true
        )
    }

    companion object {
        const val CARPETA = "tiques"
        /** Tamaño máximo de una foto importada de la galería. */
        private const val MAXIMO_IMPORTAR = 20L * 1024 * 1024
    }
}

package es.uma.seguridad.puntoseguro.datos

import android.content.Context
import android.graphics.Rect
import android.net.Uri
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.time.DateTimeException
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/* ==========================================================================
   LECTOR DE TIQUES
   Lee el tique EN EL MÓVIL con ML Kit, en su versión incluida en la app:
   gratis, sin conexión, sin Google Play y sin gastar nada en el servidor.

   Saca cuatro datos:
     - el código de barras, que identifica el tique y evita usarlo dos veces;
     - el CIF del comercio;
     - la fecha;
     - el TOTAL pagado, que tiene que cuadrar con la suma de los artículos.

   No se usa IA para entender el tique: son reglas sencillas sobre el texto
   reconocido, agrupado por filas según su posición en la foto.

   LÍMITE DE SEGURIDAD: esta lectura ocurre en el dispositivo, así que quien
   modifique la aplicación puede mandar el total que quiera. El servidor no
   puede comprobarlo; sólo lo acota con topes. Es un riesgo asumido y va al
   apartado 5 del documento de diseño.
   ========================================================================== */

/** Resultado de leer un tique. */
sealed interface LecturaTique {
    data class Leido(
        val codigo: String,
        val cif: String,
        val fecha: String,          // ISO, AAAA-MM-DD
        val totalCentimos: Int
    ) : LecturaTique

    data class NoLeido(val motivo: String) : LecturaTique
}

class LectorTiques(private val contexto: Context) {

    suspend fun leer(foto: File): LecturaTique {
        val imagen = try {
            // fromFilePath aplica la rotación que la cámara guarda en el EXIF
            InputImage.fromFilePath(contexto, Uri.fromFile(foto))
        } catch (e: Exception) {
            return LecturaTique.NoLeido("No se ha podido abrir la foto")
        }

        val codigo = leerCodigos(imagen)
            ?: return LecturaTique.NoLeido(
                "No se ve el código de barras del tique. Repite la foto con el código entero y enfocado."
            )

        val texto = try {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { it.process(imagen).esperar() }
        } catch (e: Exception) {
            return LecturaTique.NoLeido("No se ha podido leer el texto del tique")
        }

        return analizarTexto(codigo, texto)
    }

    /** Identificador del tique y, si lleva QR de VeriFactu, el importe que declara. */
    private data class Codigos(val id: String, val importeQr: Int?)

    /**
     * Si el tique lleva el QR tributario de VeriFactu se usa ése: identifica el
     * tique de forma oficial (NIF del emisor + número de serie) y trae el
     * importe. Si no, el primer código de barras con al menos 8 letras o cifras.
     *
     * Preferir siempre el QR hace que dos fotos del mismo tique den el mismo
     * identificador aunque en una se vea también el código de barras.
     */
    private suspend fun leerCodigos(imagen: InputImage): Codigos? = try {
        val valores = BarcodeScanning.getClient().use { lector ->
            lector.process(imagen).esperar().mapNotNull { it.rawValue?.trim() }
        }
        valores.firstNotNullOfOrNull { verifactu(it) }
            ?: valores.firstOrNull { valor -> valor.count { it.isLetterOrDigit() } >= 8 }
                ?.let { Codigos(it, null) }
    } catch (e: Exception) {
        null
    }

    /** Lee un QR de VeriFactu: ...?nif=B12345678&numserie=A/123&fecha=dd-mm-aaaa&importe=5.00 */
    private fun verifactu(valor: String): Codigos? {
        if (!valor.contains("numserie=", ignoreCase = true)) return null
        val uri = try { Uri.parse(valor) } catch (e: Exception) { return null }
        val nif = uri.getQueryParameter("nif")?.uppercase()?.filter { it.isLetterOrDigit() } ?: return null
        val serie = uri.getQueryParameter("numserie")?.uppercase() ?: return null
        val importe = uri.getQueryParameter("importe")
            ?.let { Regex("""^(\d{1,6})(?:[.,](\d{1,2}))?$""").find(it.trim()) }
            ?.let { m -> m.groupValues[1].toInt() * 100 + m.groupValues[2].padEnd(2, '0').toInt() }
        return Codigos("VERIFACTU:$nif:$serie", importe)
    }

    private fun analizarTexto(codigos: Codigos, texto: Text): LecturaTique {
        val filas = agruparEnFilas(texto)
        if (filas.isEmpty()) return LecturaTique.NoLeido("No se ha reconocido texto en la foto")

        // ---------- El total ----------
        val candidatas = filas.withIndex().filter { (_, fila) ->
            val t = fila.texto.uppercase()
            Regex("""\bTOTAL\b""").containsMatchIn(t) &&
                !Regex("""SUBTOTAL|IVA|BASE|ENTREGAD|EFECTIVO|CAMBIO|DEVOL|AHORR|DESCUENTO|PUNTOS|ARTIC|UNIDAD""")
                    .containsMatchIn(t) &&
                importes(fila.texto).isNotEmpty()
        }
        // Si hay varias filas con TOTAL, la del total pagado suele ir en letra más grande
        val (posTotal, filaTotal) = candidatas.maxWithOrNull(
            compareBy<IndexedValue<Fila>> { it.value.altura }.thenBy { it.index }
        ) ?: return LecturaTique.NoLeido("No se encuentra la línea del TOTAL")
        val total = importes(filaTotal.texto).last()
        if (total <= 0) return LecturaTique.NoLeido("El total leído no es válido")
        if (codigos.importeQr != null && codigos.importeQr != total) {
            return LecturaTique.NoLeido(
                "El total leído (%s €) no coincide con el del QR tributario (%s €). Repite la foto."
                    .format(euros(total), euros(codigos.importeQr))
            )
        }

        // ---------- Comprobación: la suma de los artículos ----------
        // Artículos = filas entre la cabecera (Importe, Descripción...) y el TOTAL.
        // De cada fila se coge el importe más a la derecha, que es el de la línea
        // y no el precio unitario ("2 x 1,50   3,00").
        val inicio = filas.subList(0, posTotal).indexOfLast {
            // Raíces cortas: el OCR del papel térmico lee "Inpor te" o "Desctipcion"
            Regex("""IMPOR|INPOR|DESCR|CANTID|ARTIC|ARTÍC|CONCEPT|PRECIO""")
                .containsMatchIn(it.texto.uppercase())
        } + 1
        // Los artículos terminan donde empieza el desglose de impuestos
        // (Base / IVA / Cuota), que algunos tiques imprimen ANTES del total.
        val fin = (inicio until posTotal).firstOrNull { i ->
            Regex("""\bBASE\b|IMPONIBLE|DESGLOSE|\bCUOTA\b|C\.\s?IVA""").containsMatchIn(filas[i].texto.uppercase())
        } ?: posTotal
        val lineas = filas.subList(inicio, fin)
            .filterNot { Regex("""SUBTOTAL|\bIVA\b|BASE IMP""").containsMatchIn(it.texto.uppercase()) }
            .mapNotNull { importes(it.texto).lastOrNull() }
        if (lineas.isEmpty()) return LecturaTique.NoLeido("No se han podido leer los artículos del tique")
        if (abs(lineas.sum() - total) > 1) {
            return LecturaTique.NoLeido(
                "El total (%s €) no cuadra con la suma de los artículos (%s €). Repite la foto."
                    .format(euros(total), euros(lineas.sum()))
            )
        }

        val todo = filas.joinToString("\n") { it.texto }
        val fecha = leerFecha(todo) ?: return LecturaTique.NoLeido("No se encuentra la fecha del tique")
        return LecturaTique.Leido(codigos.id, leerCif(todo) ?: "", fecha, total)
    }

    /* ---------------------------------------------------------------------
       Filas: ML Kit devuelve líneas sueltas, y en un tique la palabra TOTAL y
       su importe suelen salir como líneas distintas. Se juntan las que están
       a la misma altura y se ordenan de izquierda a derecha.
       --------------------------------------------------------------------- */
    private data class Fila(val texto: String, val centroY: Int, val altura: Int)

    private fun agruparEnFilas(texto: Text): List<Fila> {
        val lineas = texto.textBlocks.flatMap { it.lines }
            .mapNotNull { linea -> linea.boundingBox?.let { linea.text to it } }
            .sortedBy { it.second.centerY() }

        val grupos = mutableListOf<MutableList<Pair<String, Rect>>>()
        for (linea in lineas) {
            val grupo = grupos.lastOrNull()
            val caja = linea.second
            if (grupo != null) {
                val ref = grupo.first().second
                val tolerancia = maxOf(ref.height(), caja.height()) * 0.6
                if (abs(ref.centerY() - caja.centerY()) <= tolerancia) {
                    grupo.add(linea); continue
                }
            }
            grupos.add(mutableListOf(linea))
        }
        return grupos.map { grupo ->
            val ordenado = grupo.sortedBy { it.second.left }
            Fila(
                texto = ordenado.joinToString("  ") { it.first },
                centroY = grupo.first().second.centerY(),
                altura = grupo.maxOf { it.second.height() }
            )
        }
    }

    /**
     * Importes de una fila, en céntimos, de izquierda a derecha. Acepta "0,96",
     * "12.50", "1.234,56" y "-0,50". Corrige el error típico del papel térmico
     * de leer una O en lugar de un 0 dentro de un número.
     */
    private fun importes(texto: String): List<Int> {
        val limpio = texto
            .replace(Regex("""(?<=[\d,.])[Oo]|[Oo](?=[,.]\d)"""), "0")
        return Regex("""(?<![\w.,])(-?)(\d{1,3}(?:\.\d{3})+|\d{1,5})[,.](\d{2})(?!\d)""")
            .findAll(limpio)
            .mapNotNull { m ->
                val euros = m.groupValues[2].replace(".", "").toIntOrNull() ?: return@mapNotNull null
                val centimos = euros * 100 + m.groupValues[3].toInt()
                if (m.groupValues[1] == "-") -centimos else centimos
            }
            .toList()
    }

    /** CIF o NIF del comercio; se prefiere el que va detrás de "CIF" o "NIF". */
    private fun leerCif(texto: String): String? {
        val t = texto.uppercase()
        val patron = """[ABCDEFGHJNPQRSUVW]\d{7}[0-9A-J]|\d{8}[A-Z]|[XYZ]\d{7}[A-Z]"""
        // Detrás de "CIF:" se toleran espacios y guiones sueltos dentro del número,
        // porque el OCR los mete donde la tinta se corta ("A830524 07").
        Regex("""(?:C\.?I\.?F|N\.?I\.?F)\W{0,3}([A-Z0-9][A-Z0-9 \-]{7,13})""").find(t)?.let { m ->
            val compacto = m.groupValues[1].filter { it.isLetterOrDigit() }
            Regex("""^($patron)""").find(compacto)?.let { return it.groupValues[1] }
        }
        return Regex("""\b($patron)\b""").find(t)?.groupValues?.get(1)
    }

    /** Primera fecha válida con formato dd/mm/aa o dd/mm/aaaa (también con - o .). */
    private fun leerFecha(texto: String): String? =
        Regex("""(?<!\d)(\d{1,2})[/.-](\d{1,2})[/.-](\d{4}|\d{2})(?!\d)""").findAll(texto)
            .firstNotNullOfOrNull { m ->
                val (d, mes, a) = m.destructured
                val anio = if (a.length == 2) 2000 + a.toInt() else a.toInt()
                try {
                    LocalDate.of(anio, mes.toInt(), d.toInt()).toString()
                } catch (e: DateTimeException) {
                    null
                }
            }

    private fun euros(centimos: Int) = "%d,%02d".format(centimos / 100, abs(centimos % 100))
}

/** Espera a que termine una tarea de ML Kit sin bloquear el hilo. */
private suspend fun <T> Task<T>.esperar(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

package es.uma.seguridad.puntoseguro.datos

import android.content.Context
import androidx.room.*

/* ==========================================================================
   LA BASE DE DATOS LOCAL
   Teoría: sesión 2.2.5 y 2.5.5.

   La aplicación guarda una copia local de los elementos descargados para poder
   mostrarlos cuando no hay conexión. Room es una capa sobre SQLite que escribe
   el SQL por ti y comprueba las consultas al compilar.

   El fichero de base de datos NO se cifra entero (decisión de grupo, P3.1):
   sólo el campo más sensible, el código canjeable, va cifrado. El historial
   de movimientos sigue legible para quien extraiga el fichero: riesgo asumido
   en el apartado 5 del documento de diseño de seguridad.
   ========================================================================== */

/**
 * Una fila de la tabla.
 *
 * Fíjate en el campo `propietario`, que no viene del backend: lo añadimos
 * nosotros para saber de qué usuario son los datos. Sin él, al entrar con otra
 * cuenta en el mismo dispositivo se verían mezclados los elementos de las dos.
 */
@Entity(tableName = "elementos")
data class MovimientoEntidad(
    @PrimaryKey val id: Int,
    val titulo: String,
    val contenido: String,
    val fecha: String,
    val propietario: String
)

/**
 * El DAO declara QUÉ consultas existen; Room genera el código que las ejecuta
 * y comprueba el SQL al compilar, no en ejecución.
 *
 * Las tres funciones son `suspend`: no se pueden llamar desde el hilo
 * principal y el compilador lo impone. Es la regla de la sesión 2.4.5
 * convertida en una restricción del lenguaje.
 */
@Dao
interface MovimientoDao {

    /** Los elementos de un propietario, del más reciente al más antiguo. */
    @Query("SELECT * FROM elementos WHERE propietario = :propietario ORDER BY fecha DESC")
    suspend fun obtenerDe(propietario: String): List<MovimientoEntidad>

    /** Inserta una lista; si ya existe una fila con ese id, la reemplaza. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardar(elementos: List<MovimientoEntidad>)

    /** Borra todo lo de un propietario. Existe; otra cosa es que alguien la llame. */
    @Query("DELETE FROM elementos WHERE propietario = :propietario")
    suspend fun borrarDe(propietario: String)
}

/**
 * Copia local de los códigos canjeados, para verlos sin conexión.
 *
 * P3.1 (grupo): el código se guarda CIFRADO (AES-GCM con la clave
 * Cripto.ALIAS_CANJES del almacén del sistema), con el formato nonce:cifrado
 * en base64. Como cada cifrado lleva un nonce nuevo, el código cifrado ya no
 * sirve de clave primaria: se usa un identificador autoincremental y la copia
 * se reemplaza entera en cada sincronización (reemplazarDe).
 */
@Entity(tableName = "canjes")
data class CanjeEntidad(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val codigoCifrado: String,
    val descripcion: String,
    val puntos: Int,
    val fecha: String,
    val propietario: String
)

@Dao
interface CanjeDao {

    @Query("SELECT * FROM canjes WHERE propietario = :propietario ORDER BY fecha DESC")
    suspend fun obtenerDe(propietario: String): List<CanjeEntidad>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardar(canjes: List<CanjeEntidad>)

    @Query("DELETE FROM canjes WHERE propietario = :propietario")
    suspend fun borrarDe(propietario: String)

    /** Sustituye la copia local de un propietario por la recibida del servidor. */
    @Transaction
    suspend fun reemplazarDe(propietario: String, canjes: List<CanjeEntidad>) {
        borrarDe(propietario)
        guardar(canjes)
    }
}

@Database(entities = [MovimientoEntidad::class, CanjeEntidad::class], version = 3, exportSchema = false)
abstract class BaseDatos : RoomDatabase() {

    abstract fun movimientoDao(): MovimientoDao

    abstract fun canjeDao(): CanjeDao

    companion object {

        /**
         * Abrir dos veces la misma base de datos corrompe los datos, así que se
         * guarda una única instancia. @Volatile y synchronized evitan que dos
         * hilos la construyan a la vez.
         */
        @Volatile private var instancia: BaseDatos? = null

        fun obtener(contexto: Context): BaseDatos =
            instancia ?: synchronized(this) {
                instancia ?: Room.databaseBuilder(
                    contexto.applicationContext,
                    BaseDatos::class.java,
                    NOMBRE_FICHERO
                )
                    // Versión 2 añade la tabla de canjes; la 3 cifra el código.
                    // Basta con rehacer la base de datos: es sólo una copia de lo
                    // del servidor. Rehacerla además elimina los códigos que la
                    // versión 2 dejó en claro (P3.1 paso 3: cifrar desde la N+1
                    // no protege lo que escribió la N).
                    .fallbackToDestructiveMigration(true)
                    .build().also { instancia = it }
            }

        /** El fichero acaba en /data/data/<tu.paquete>/databases/appbase.db */
        const val NOMBRE_FICHERO = "appbase.db"
    }
}

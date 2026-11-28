package es.uma.seguridad.puntoseguro.datos

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/* ==========================================================================
   LA CLAVE Y LAS OPERACIONES · versión consolidada del grupo (P3.1)
   Teoría: sesión 3.3, diapositivas 6, 9, 12, 19 y 20.

   Basado en el Cripto.kt del material de P3.1, con UNA ampliación acordada
   por el grupo: en lugar de una clave hay DOS, con condiciones de uso
   distintas, porque protegen datos con necesidades distintas.

     clave_sesion   Cifra el token y el usuario (shared_prefs/sesion.xml).
                    EXIGE AUTENTICACIÓN BIOMÉTRICA en cada uso y se invalida
                    si se registra una huella nueva. Se usa una vez por
                    arranque, a través de PuertaBiometrica.

     clave_canjes   Cifra los códigos canjeables guardados en Room. NO exige
                    autenticación: la base de datos se lee desde corrutinas
                    sin pantalla y una huella por consulta sería inusable.
                    Protege el fichero en reposo (extracción, copias), pero
                    NO frente a quien ya ejecuta código dentro del proceso.
                    Está documentado en el apartado 2 y 5 del documento de
                    diseño de seguridad.

   En ninguna línea aparece el material de una clave: la aplicación pide al
   almacén del sistema que la cree y recibe una referencia. El material no
   sale nunca del almacén.
   ========================================================================== */

object Cripto {

    /** Clave de la sesión: ligada a la biometría. No es la clave, es su nombre. */
    const val ALIAS_SESION = "clave_sesion"

    /** Clave de los códigos canjeables en la base de datos. Sin autenticación. */
    const val ALIAS_CANJES = "clave_canjes"

    private const val ALMACEN = "AndroidKeyStore"
    private const val TRANSFORMACION = "AES/GCM/NoPadding"

    /** Etiqueta GCM completa (128 bits): no se recorta. */
    private const val BITS_ETIQUETA = 128

    /** Separa el nonce del texto cifrado dentro de la misma cadena guardada. */
    private const val SEPARADOR = ":"

    /* ----------------------------------------------------------------------
       LAS CLAVES
       ---------------------------------------------------------------------- */

    /**
     * Devuelve la clave con ese alias, creándola la primera vez con las
     * condiciones indicadas. Las condiciones se fijan AL CREARLA: editar este
     * código no cambia las de una clave que ya existe (hay que borrar los
     * datos de la aplicación para que se regenere).
     */
    private fun obtenerOCrearClave(alias: String, conAutenticacion: Boolean): SecretKey {
        val almacen = KeyStore.getInstance(ALMACEN).apply { load(null) }

        val existente = almacen.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        if (existente != null) return existente.secretKey

        val especificacion = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply {
                if (conAutenticacion) {
                    // Paso 4 de P3.1: cada operación exige pasar por el
                    // diálogo biométrico, y registrar una huella nueva
                    // destruye la clave. Lo impone keystore2, no este código.
                    setUserAuthenticationRequired(true)
                    setInvalidatedByBiometricEnrollment(true)
                }
            }
            .build()

        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ALMACEN)
        generador.init(especificacion)
        return generador.generateKey()
    }

    private fun claveSesion() = obtenerOCrearClave(ALIAS_SESION, conAutenticacion = true)
    private fun claveCanjes() = obtenerOCrearClave(ALIAS_CANJES, conAutenticacion = false)

    /** Destruye la clave de sesión: lo cifrado con ella queda irrecuperable. */
    fun borrarClaveSesion() {
        KeyStore.getInstance(ALMACEN).apply { load(null) }.deleteEntry(ALIAS_SESION)
    }

    /* ----------------------------------------------------------------------
       CIFRADORES DE LA SESIÓN

       No se usan aquí: se entregan al diálogo biométrico y sólo vuelven
       utilizables si la autenticación sale bien (PuertaBiometrica.kt).
       ---------------------------------------------------------------------- */

    /** Un cifrador para cifrar la sesión. El sistema le asigna un nonce nuevo. */
    fun cifradorParaCifrar(): Cipher =
        Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.ENCRYPT_MODE, claveSesion())
        }

    /** Un cifrador para descifrar ese paquete concreto de la sesión. */
    fun cifradorParaDescifrar(paquete: String): Cipher =
        Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, claveSesion(), GCMParameterSpec(BITS_ETIQUETA, nonceDe(paquete)))
        }

    /* ----------------------------------------------------------------------
       LAS OPERACIONES
       ---------------------------------------------------------------------- */

    /**
     * Cifra y empaqueta: nonce y texto cifrado, en base64, separados por dos
     * puntos. El nonce lo genera el sistema en cada init(): nunca se fija,
     * se deriva ni se reutiliza (sesión 3.3, diapositiva 12).
     */
    fun empaquetar(cifrador: Cipher, texto: String): String {
        val cifrado = cifrador.doFinal(texto.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cifrador.iv, Base64.NO_WRAP) +
            SEPARADOR +
            Base64.encodeToString(cifrado, Base64.NO_WRAP)
    }

    /**
     * Deshace lo anterior. Si el texto cifrado se ha modificado, doFinal()
     * lanza AEADBadTagException: es el modo autenticado haciendo su trabajo.
     */
    fun desempaquetar(cifrador: Cipher, paquete: String): String {
        val cifrado = Base64.decode(paquete.substringAfter(SEPARADOR), Base64.NO_WRAP)
        return String(cifrador.doFinal(cifrado), Charsets.UTF_8)
    }

    private fun nonceDe(paquete: String): ByteArray =
        Base64.decode(paquete.substringBefore(SEPARADOR), Base64.NO_WRAP)

    /* ----------------------------------------------------------------------
       CÓDIGOS CANJEABLES (clave sin autenticación)
       ---------------------------------------------------------------------- */

    fun cifrarCanje(texto: String): String {
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.ENCRYPT_MODE, claveCanjes())
        }
        return empaquetar(cifrador, texto)
    }

    fun descifrarCanje(paquete: String): String {
        val cifrador = Cipher.getInstance(TRANSFORMACION).apply {
            init(Cipher.DECRYPT_MODE, claveCanjes(), GCMParameterSpec(BITS_ETIQUETA, nonceDe(paquete)))
        }
        return desempaquetar(cifrador, paquete)
    }
}

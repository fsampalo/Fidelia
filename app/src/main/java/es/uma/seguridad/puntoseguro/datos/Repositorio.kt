package es.uma.seguridad.puntoseguro.datos

import android.graphics.Bitmap
import es.uma.seguridad.puntoseguro.modelo.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
/* ==========================================================================
   EL REPOSITORIO
   Teoría: sesión 2.5.4 (arquitectura por capas) y 2.4.5 (corrutinas).

   Es la ÚNICA puerta de acceso a los datos. La interfaz no sabe si la
   información viene de la red o de la base de datos local, y no debe saberlo.
   Cuando en el Bloque III se añada cifrado o anclaje de certificados se hará
   aquí y en el cliente de red, nunca en las pantallas.

   Fíjate en que todo el trabajo va dentro de withContext(Dispatchers.IO): es
   la regla de la sesión 2.4.5, nada de red ni de disco en el hilo principal.
   ========================================================================== */

class Repositorio(
    private val api: ApiServicio,
    private val sesion: SesionLocal,
    private val dao: MovimientoDao,
    private val tiques: AlmacenTiques,
    private val canjeDao: CanjeDao
) {

    /**
     * Inicia sesión contra el backend y guarda el token si todo va bien.
     *
     * Devuelve un EstadoUi en lugar de lanzar excepciones: el fallo es un
     * estado más del flujo normal, como se vio en la sesión 2.4.5.
     */
    suspend fun iniciarSesion(usuario: String, clave: String): EstadoUi<RespuestaLogin> =
        withContext(Dispatchers.IO) {
            try {
                val respuesta = api.login(PeticionLogin(usuario, clave))

                // P3.1 paso 2a: antes se registraba el objeto entero, y su
                // toString() generado incluía el token. Ahora sólo el hecho,
                // y sólo en depuración (Registro, P3.3 paso 5b).
                Registro.d("Repositorio", "Login correcto")

                sesion.guardarSesion(respuesta.token, respuesta.usuario)
                EstadoUi.Exito(respuesta)

            } catch (e: HttpException) {
                /*
                 * El servidor ha respondido, pero con un código de error.
                 * 401 es contraseña incorrecta y 404 usuario inexistente: los
                 * tratamos IGUAL a propósito, para no confirmar qué cuentas
                 * existen. Es la idea de la sesión 2.4.5 sobre los mensajes
                 * que cuentan de más.
                 */
                when (e.code()) {
                    401, 404 -> EstadoUi.Error(MotivoError.CredencialesNoValidas)
                    else -> EstadoUi.Error(MotivoError.Desconocido)
                }
            } catch (e: IOException) {
                // No ha habido respuesta: red caída, backend apagado, dirección mal puesta
                EstadoUi.Error(MotivoError.SinConexion)
            } catch (e: Exception) {
                // P3.1 paso 4a: no se silencia. En depuración se ve el tipo y
                // la causa; en publicación Registro.w no escribe nada.
                Registro.w("Repositorio", "Fallo: ${e.javaClass.simpleName}: ${e.message}" +
                    " / causa: ${e.cause?.javaClass?.simpleName}: ${e.cause?.message}")
                /*
                 * Cualquier otra cosa. Fíjate en lo que NO se hace: no se
                 * devuelve e.message a la interfaz. Esos mensajes llevan rutas,
                 * consultas y direcciones de servidor.
                 */
                EstadoUi.Error(MotivoError.Desconocido)
            }
        }

    /**
     * Descarga los elementos del usuario, guarda una copia local y los devuelve.
     * Si la red falla, devuelve la copia local en lugar de un error.
     */
    suspend fun obtenerElementos(): EstadoUi<List<Movimiento>> =
        withContext(Dispatchers.IO) {

            /*
             * El operador ?: de la sesión 2.4.2 en su uso más típico: si no hay
             * token se sale de la función con un estado de error. No hay !!, no
             * hay comprobación que se pueda olvidar, y el compilador no deja
             * continuar con un valor que podría faltar.
             */
            val token = sesion.obtenerToken()
                ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
            val propietario = sesion.obtenerUsuario() ?: ""

            try {
                val respuesta = api.elementos("Bearer $token")

                // Copia local, marcada con su propietario
                dao.guardar(
                    respuesta.elementos.map { elemento ->
                        MovimientoEntidad(
                            id = elemento.id,
                            titulo = elemento.titulo,
                            contenido = elemento.contenido,
                            fecha = elemento.fecha,
                            propietario = propietario
                        )
                    }
                )
                EstadoUi.Exito(respuesta.elementos)

            } catch (e: Exception) {
                /*
                 * Si la red falla recurrimos a la copia local. Éste es el
                 * motivo por el que existe la base de datos, y también el
                 * motivo por el que los datos del usuario están en el disco del
                 * dispositivo, sin cifrar, hasta que alguien los borre.
                 */
                val copiaLocal = dao.obtenerDe(propietario)
                if (copiaLocal.isEmpty()) {
                    EstadoUi.Error(MotivoError.SinConexion)
                } else {
                    EstadoUi.Exito(
                        copiaLocal.map { fila ->
                            Movimiento(fila.id, fila.titulo, fila.contenido, fila.fecha)
                        }
                    )
                }
            }
        }

    suspend fun obtenerPerfil(): EstadoUi<Perfil> = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
        try {
            EstadoUi.Exito(api.perfil("Bearer $token"))
        } catch (e: Exception) {
            EstadoUi.Error(MotivoError.Desconocido)
        }
    }

    /**
     * Pide un movimiento concreto (P2.3). La línea del ?: es la ÚNICA
     * comprobación de sesión de todo el recorrido hasta la pantalla de detalle.
     */
    suspend fun obtenerMovimiento(id: Int): EstadoUi<Movimiento> =
        withContext(Dispatchers.IO) {
            val token = sesion.obtenerToken()
                ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
            try {
                EstadoUi.Exito(api.elemento("Bearer $token", id))
            } catch (e: IOException) {
                EstadoUi.Error(MotivoError.SinConexion)
            } catch (e: Exception) {
                EstadoUi.Error(MotivoError.Desconocido)
            }
        }

    /* ---------------------------------------------------------------------
       PUNTOS Y CANJE
       El saldo y los códigos los decide el servidor (servidor_fidelia.py).
       Con el backend común estas rutas no existen y devuelven 404: la
       aplicación lo trata como un error y sigue funcionando.
       --------------------------------------------------------------------- */

    suspend fun obtenerSaldo(): EstadoUi<Int> = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
        try {
            EstadoUi.Exito(api.saldo("Bearer $token").puntos)
        } catch (e: IOException) {
            EstadoUi.Error(MotivoError.SinConexion)
        } catch (e: Exception) {
            EstadoUi.Error(MotivoError.Desconocido)
        }
    }

    suspend fun obtenerCatalogo(): EstadoUi<List<Recompensa>> = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
        try {
            EstadoUi.Exito(api.catalogo("Bearer $token").recompensas)
        } catch (e: IOException) {
            EstadoUi.Error(MotivoError.SinConexion)
        } catch (e: Exception) {
            EstadoUi.Error(MotivoError.Desconocido)
        }
    }

    /** Códigos del usuario. Guarda una copia local y la usa si la red falla. */
    suspend fun obtenerCanjes(): EstadoUi<List<Canje>> = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext EstadoUi.Error(MotivoError.SesionCaducada)
        val propietario = sesion.obtenerUsuario() ?: ""
        try {
            val canjes = api.canjes("Bearer $token").canjes
            canjeDao.reemplazarDe(propietario, canjes.map { it.aEntidad(propietario) })
            EstadoUi.Exito(canjes)
        } catch (e: Exception) {
            val copiaLocal = leerCopiaLocalDeCanjes(propietario)
            if (copiaLocal.isEmpty()) EstadoUi.Error(MotivoError.SinConexion)
            else EstadoUi.Exito(copiaLocal)
        }
    }

    /** Pide al servidor que canjee una recompensa. Es el servidor quien comprueba el saldo. */
    suspend fun canjear(recompensa: Int): ResultadoCanje = withContext(Dispatchers.IO) {
        val token = sesion.obtenerToken()
            ?: return@withContext ResultadoCanje.Fallo(MotivoError.SesionCaducada)
        val propietario = sesion.obtenerUsuario() ?: ""
        try {
            val canje = api.canjear("Bearer $token", PeticionCanje(recompensa))
            canjeDao.guardar(listOf(canje.aEntidad(propietario)))
            ResultadoCanje.Hecho(canje)
        } catch (e: HttpException) {
            if (e.code() == 409) ResultadoCanje.SaldoInsuficiente
            else ResultadoCanje.Fallo(MotivoError.Desconocido)
        } catch (e: IOException) {
            ResultadoCanje.Fallo(MotivoError.SinConexion)
        } catch (e: Exception) {
            ResultadoCanje.Fallo(MotivoError.Desconocido)
        }
    }

    /*
     * P3.1 (grupo): el código canjeable se guarda CIFRADO con la clave
     * Cripto.ALIAS_CANJES. El resto de campos (descripción, puntos, fecha) no
     * permiten gastar nada y quedan en claro: riesgo asumido en el apartado 5.
     */
    private fun Canje.aEntidad(propietario: String) =
        CanjeEntidad(
            codigoCifrado = Cripto.cifrarCanje(codigo),
            descripcion = descripcion,
            puntos = puntos,
            fecha = fecha,
            propietario = propietario
        )

    /**
     * Lee la copia local. Si un código no se puede descifrar (clave perdida o
     * fila manipulada: AEADBadTagException) se descarta la copia entera, que
     * sólo es una caché de lo que tiene el servidor.
     */
    private suspend fun leerCopiaLocalDeCanjes(propietario: String): List<Canje> = try {
        canjeDao.obtenerDe(propietario).map {
            Canje(Cripto.descifrarCanje(it.codigoCifrado), it.descripcion, it.puntos, it.fecha)
        }
    } catch (e: Exception) {
        Registro.w("Repositorio", "Copia local de canjes irrecuperable: ${e.javaClass.simpleName}")
        canjeDao.borrarDe(propietario)
        emptyList()
    }

    /** Guarda la foto de un tique en el dispositivo y devuelve el resumen actualizado. */
    suspend fun guardarTique(foto: Bitmap): ResumenTiques = withContext(Dispatchers.IO) {
        tiques.guardar(foto)
        ResumenTiques(tiques.listar().size, tiques.ultimaMiniatura())
    }

    /** Cuántos tiques hay guardados y la miniatura del último. */
    suspend fun resumenTiques(): ResumenTiques = withContext(Dispatchers.IO) {
        ResumenTiques(tiques.listar().size, tiques.ultimaMiniatura())
    }

    /**
     * Cierra la sesión.
     *
     * Borra el token y el usuario de las preferencias, que es lo que hace que
     * la aplicación deje de estar autenticada.
     *
     * PARA EL CUADERNO: ¿basta con esto para que no quede nada del usuario en
     * el dispositivo? Escribe tu respuesta ANTES de seguir y compruébala en la
     * sección 5.5 de la práctica. Fíjate en qué funciones ofrece el DAO y en
     * cuáles se están llamando de verdad.
     */
    suspend fun cerrarSesion() {
        withContext(Dispatchers.IO + NonCancellable) {
            val propietario = sesion.obtenerUsuario()
            if (propietario != null) {
                dao.borrarDe(propietario)
                canjeDao.borrarDe(propietario)
            }
            tiques.borrarTodo()
            sesion.cerrarSesion()
        }
    }
}

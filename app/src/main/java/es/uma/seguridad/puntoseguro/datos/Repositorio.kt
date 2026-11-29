package es.uma.seguridad.puntoseguro.datos

import android.net.Uri
import es.uma.seguridad.puntoseguro.modelo.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.File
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
    private val canjeDao: CanjeDao,
    private val lector: LectorTiques
) {

    companion object {
        /**
         * Porcentaje de lo pagado que se devuelve en puntos (1 punto = 1 céntimo).
         * Aquí sólo sirve para ENSEÑAR una estimación antes de enviar: quien
         * decide los puntos de verdad es el servidor.
         */
        const val PORCENTAJE_PUNTOS = 5
    }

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

    /* ---------------------------------------------------------------------
       TIQUES
       La foto se lee en el móvil (LectorTiques) y lo leído se envía al
       servidor, que comprueba que el tique no se haya usado y suma el 5 %
       de lo pagado en puntos.
       --------------------------------------------------------------------- */

    /** Fichero donde la cámara escribirá la próxima foto, y su dirección para la cámara. */
    fun nuevaFotoTique(): Pair<File, Uri> = tiques.nuevaFoto()

    /**
     * La cámara ha terminado. Si no hay foto (se canceló), se borra el fichero
     * vacío; si la hay, se lee el tique y se guarda lo leído junto a la foto.
     */
    suspend fun procesarFotoTique(foto: File, hecha: Boolean): ResumenTiques =
        withContext(Dispatchers.IO) {
            if (!hecha || foto.length() == 0L) tiques.borrar(foto)
            else analizar(foto)
            resumenTiques()
        }

    /**
     * Añade un tique desde la galería: se copia la foto y se lee igual que si
     * se hubiera hecho con la cámara. Devuelve null si la foto no es válida.
     */
    suspend fun importarTique(origen: Uri): ResumenTiques? = withContext(Dispatchers.IO) {
        val foto = tiques.importar(origen) ?: return@withContext null
        analizar(foto)
        resumenTiques()
    }

    /** Todos los tiques guardados. Los que no se habían analizado se analizan ahora. */
    suspend fun listarTiques(): List<TiqueVista> = withContext(Dispatchers.IO) {
        tiques.listar().map { foto ->
            TiqueVista(tiques.registro(foto) ?: analizar(foto), tiques.miniatura(foto))
        }
    }

    suspend fun borrarTique(nombre: String) = withContext(Dispatchers.IO) {
        tiques.foto(nombre)?.let { tiques.borrar(it) }
    }

    /**
     * Envía un tique al servidor. Devuelve el registro actualizado.
     *
     * Sólo se envía lo que se ha LEÍDO de la foto: el usuario no puede escribir
     * ni corregir el total. Si la lectura está mal, se repite la foto.
     */
    suspend fun enviarTique(nombre: String): RegistroTique = withContext(Dispatchers.IO) {
        val foto = tiques.foto(nombre)
            ?: return@withContext RegistroTique(nombre, EstadoTique.ILEGIBLE, motivo = "La foto ya no existe")
        val registro = tiques.registro(foto) ?: analizar(foto)
        if (registro.estado != EstadoTique.PENDIENTE) return@withContext registro

        val token = sesion.obtenerToken()
            ?: return@withContext registro.copy(motivo = "La sesión ha caducado: vuelve a entrar")
        val imagen = tiques.fotoParaEnviar(foto)
            ?: return@withContext registro.copy(motivo = "No se ha podido preparar la foto")

        val actualizado = try {
            val respuesta = api.enviarTique(
                "Bearer $token",
                PeticionTique(
                    codigo = registro.codigo!!,
                    cif = registro.cif ?: "",
                    fecha = registro.fecha!!,
                    totalCentimos = registro.totalCentimos!!,
                    foto = imagen
                )
            )
            registro.copy(estado = EstadoTique.ACEPTADO, puntos = respuesta.puntos, motivo = null)
        } catch (e: HttpException) {
            val explicacion = mensajeDelServidor(e)
            when (e.code()) {
                // Rechazos definitivos: este tique no va a valer nunca
                409, 422 -> registro.copy(estado = EstadoTique.RECHAZADO, motivo = explicacion)
                // Rechazos temporales: se puede volver a intentar más tarde
                429 -> registro.copy(motivo = explicacion ?: "Máximo de tiques por día alcanzado")
                401 -> registro.copy(motivo = "La sesión ha caducado: vuelve a entrar")
                else -> registro.copy(motivo = "El servidor no ha podido procesar el tique")
            }
        } catch (e: IOException) {
            Registro.w("Repositorio", "Envío de tique: ${e.javaClass.simpleName}")
            registro.copy(motivo = "Sin conexión con el servidor")
        } catch (e: Exception) {
            Registro.w("Repositorio", "Envío de tique: ${e.javaClass.simpleName}")
            registro.copy(motivo = "No se ha podido enviar el tique")
        }
        tiques.guardarRegistro(foto, actualizado)
        actualizado
    }

    /** Cuántos tiques hay guardados y la miniatura del último. */
    suspend fun resumenTiques(): ResumenTiques = withContext(Dispatchers.IO) {
        ResumenTiques(tiques.listar().size, tiques.ultimaMiniatura())
    }

    /** Lee el tique de la foto y guarda el resultado junto a ella. */
    private suspend fun analizar(foto: File): RegistroTique {
        val registro = when (val lectura = lector.leer(foto)) {
            is LecturaTique.Leido -> RegistroTique(
                fichero = foto.name,
                estado = EstadoTique.PENDIENTE,
                codigo = lectura.codigo,
                cif = lectura.cif,
                fecha = lectura.fecha,
                totalCentimos = lectura.totalCentimos,
                puntos = lectura.totalCentimos * PORCENTAJE_PUNTOS / 100
            )
            is LecturaTique.NoLeido -> RegistroTique(foto.name, EstadoTique.ILEGIBLE, motivo = lectura.motivo)
        }
        tiques.guardarRegistro(foto, registro)
        return registro
    }

    /**
     * El texto del campo "error" de la respuesta, si lo hay. Lo escribe nuestro
     * servidor y no lleva detalles internos, así que se puede mostrar tal cual.
     */
    private fun mensajeDelServidor(e: HttpException): String? = try {
        e.response()?.errorBody()?.string()
            ?.let { Json { ignoreUnknownKeys = true }.decodeFromString(RespuestaError.serializer(), it).error }
            ?.takeIf { it.isNotBlank() }
    } catch (ex: Exception) {
        null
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

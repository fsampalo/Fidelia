package es.uma.seguridad.puntoseguro.datos

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import es.uma.seguridad.puntoseguro.BuildConfig
import es.uma.seguridad.puntoseguro.modelo.*
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.http.*

/* ==========================================================================
   EL ACCESO AL BACKEND
   Teoría: sesión 2.5.5 (red) y 2.4.5 (corrutinas).

   P3.2: el backend se sirve por HTTPS. La política de red (tráfico en claro
   prohibido, anclas de confianza y anclaje) está en
   res/xml/network_security_config.xml, no en el código.
   ========================================================================== */

/**
 * La interfaz describe la API: una función por endpoint. Retrofit genera en
 * tiempo de ejecución la clase que hace las peticiones de verdad, así que aquí
 * no hay ni una línea de código de red.
 *
 * Todas son `suspend`, de modo que sólo pueden llamarse desde una corrutina y
 * nunca bloquean el hilo de la interfaz.
 */
interface ApiServicio {

    /** El cuerpo se serializa a JSON a partir de la clase de datos. */
    @POST("api/login")
    suspend fun login(@Body peticion: PeticionLogin): RespuestaLogin

    /**
     * La cabecera de autorización viaja como parámetro: quien llame tiene que
     * componer el valor "Bearer <token>". Lo hace el Repositorio.
     */
    @GET("api/elementos")
    suspend fun elementos(@Header("Authorization") autorizacion: String): RespuestaMovimientos

    /** Un movimiento concreto por su identificador (P2.3). */
    @GET("api/elementos/{id}")
    suspend fun elemento(
        @Header("Authorization") autorizacion: String,
        @Path("id") id: Int
    ): Movimiento

    /* ---------- Rutas propias de Fidelia (backend/servidor_fidelia.py) ---------- */

    @GET("api/saldo")
    suspend fun saldo(@Header("Authorization") autorizacion: String): Saldo

    @GET("api/catalogo")
    suspend fun catalogo(@Header("Authorization") autorizacion: String): RespuestaCatalogo

    @GET("api/canjes")
    suspend fun canjes(@Header("Authorization") autorizacion: String): RespuestaCanjes

    @POST("api/canjes")
    suspend fun canjear(
        @Header("Authorization") autorizacion: String,
        @Body peticion: PeticionCanje
    ): Canje

    /** Envía un tique leído en el móvil. El servidor decide si suma puntos. */
    @POST("api/tiques")
    suspend fun enviarTique(
        @Header("Authorization") autorizacion: String,
        @Body peticion: PeticionTique
    ): RespuestaTique

    @GET("api/perfil")
    suspend fun perfil(@Header("Authorization") autorizacion: String): Perfil
}

object ClienteRed {

    /**
     * Dirección del backend (P3.2, versión consolidada del grupo).
     *
     * HTTPS en el 8443. Se usa 10.0.2.2, el alias fijo con el que el emulador
     * llega a su ordenador anfitrión, y no la IP de la red local de un
     * miembro concreto: así el artefacto funciona igual en el ordenador de
     * cualquier miembro del grupo y en el del grupo auditor, sin recompilar.
     * El certificado del backend incluye 10.0.2.2 entre sus nombres
     * alternativos y la configuración de red ancla ese mismo dominio.
     *
     * Si se intercepta con un proxy en el ordenador (P3.2 paso 1), 10.0.2.2
     * no sirve en el tramo proxy-backend: habría que cambiar esta constante Y
     * el <domain> de res/xml/network_security_config.xml por la IP local, y
     * regenerar el certificado con EXTRA=<IP>. Son tres sitios.
     *
     * Esta dirección queda escrita en el artefacto (se recupera con jadx).
     * Es una dirección, no un secreto: se asume.
     */
    const val BASE_URL = "https://10.0.2.2:8443/"

    fun crear(): ApiServicio {

        val constructor = OkHttpClient.Builder()

        /*
         * P3.1 paso 2c: el interceptor pasó de BODY a BASIC (ni cuerpos ni
         * cabeceras: ni contraseña, ni token, ni códigos).
         * P3.3 paso 5b: y además sólo existe en la variante de depuración.
         * En la de publicación ni se construye, así que no depende de que
         * nadie se acuerde de bajarlo antes de publicar.
         *
         * El anclaje de certificados NO está aquí: es declarativo, en
         * res/xml/network_security_config.xml, y por eso no hay ningún
         * CertificatePinner en este fichero (ni vivo ni comentado).
         */
        if (BuildConfig.DEBUG) {
            constructor.addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BASIC
                }
            )
        }

        val cliente = constructor.build()

        /*
         * ignoreUnknownKeys = true evita que la aplicación se caiga si el
         * servidor añade un campo que nosotros no conocemos.
         */
        val json = Json { ignoreUnknownKeys = true }

        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(cliente)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ApiServicio::class.java)
    }
}

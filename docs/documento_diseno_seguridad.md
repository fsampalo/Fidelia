# Documento de diseño de seguridad · Fidelia

**Grupo C** · Seguridad en Entornos Móviles · Bloque III (P3.1, P3.2 y P3.3)

Fernando Sampalo Gómez · Pablo Anguita Pérez · Eric García Pedrosa · Pablo Rodríguez Gómez

Paquete `es.uma.seguridad.puntoseguro` · minSdk 26 · targetSdk 37 · versión 1.0 (versionCode 1)

> **A quien lo lea.** Este documento acompaña al artefacto firmado `app-release.apk` que recibe el grupo auditor. Está escrito para alguien que no nos conoce y no puede preguntarnos. Cada medida dice qué protege, contra quién, cómo la hemos comprobado y qué deja fuera. Lo que hemos decidido no proteger está en el apartado 5: si algo aparece ahí, es una decisión, no un descuido.

---

## 1. La aplicación y su modelo de amenazas

### 1.1 Qué hace

Fidelia es una cartera de puntos de fidelización. El usuario entra con usuario y contraseña, consulta su saldo y el historial de movimientos, fotografía tiques de compra con la cámara y canjea puntos por **códigos de descuento**. El backend (`backend/servidor_fidelia.py`, que amplía el común sin modificarlo) es quien decide el saldo y genera los códigos.

Desde la versión del Bloque III también **suma puntos por tiques de compra**: el usuario fotografía el tique o lo elige de la galería, la aplicación lo lee **en el propio móvil** (ML Kit, sin conexión) y envía lo leído con una foto reducida a `POST /api/tiques`. El servidor comprueba que ese tique no se haya usado nunca, por ningún usuario, aplica topes y abona el 5 % de lo pagado (1 punto = 1 céntimo).

### 1.2 Activos, por orden de valor

| Activo | Por qué importa |
|---|---|
| Códigos canjeables | Equivalen a dinero: quien tiene el código lo gasta, sin ser el titular |
| Saldo de puntos | Se convierte en códigos: inflarlo con tiques falsos o repetidos es fraude directo |
| Token de sesión | Permite actuar como el usuario ante la API (consultar, canjear) |
| Credenciales (usuario y contraseña) | Dan el token y, si se reutilizan, otras cuentas |
| Historial de movimientos y fotos de tiques | Dicen dónde, cuándo y qué compra el usuario |
| Datos personales (`/api/perfil`: DNI, correo) | Identifican a la persona. La aplicación no los guarda ni los muestra |

### 1.3 Adversarios (sesión 3.1)

| Adversario | ¿Lo consideramos? | Qué hacemos frente a él |
|---|---|---|
| Ladrón con el terminal (bloqueado o recién desbloqueado) | Sí | Sesión cifrada con clave ligada a biometría; códigos cifrados; copias de seguridad cerradas (apartados 2 y 4) |
| Aplicación maliciosa en el mismo dispositivo | Sí | Componentes cerrados, enlace profundo tras la puerta biométrica, sin registros en publicación, sin portapapeles (apartado 4) |
| Atacante de red (wifi compartida, proxy) | Sí | TLS obligatorio y anclaje de clave pública (apartado 3) |
| Usuario con privilegios totales en su propio terminal | En parte | No podemos impedirle nada; la biometría impide que use la clave de sesión sin la persona y una medida de resiliencia lo *registra* (apartado 4.4). Ver apartado 5 |
| Analista que decompila el artefacto | Sí, como coste | R8 encarece el análisis; no oculta cadenas ni la superficie (apartado 4.3) |
| Otro cliente legítimo con su propia cuenta | Sí | La autorización se comprueba en el servidor (`servidor_fidelia.py`): cada usuario sólo ve sus movimientos y sólo el rol administrador lista cuentas (apartados 1.5 y 3.5) |

### 1.4 Escenarios concretos

1. **Alguien se lleva el móvil.** Abre Fidelia: la sesión guardada pide la huella y, sin ella, no se compone ninguna pantalla con datos. Si extrae los ficheros, el token está cifrado con una clave que no sale del almacén y que exige autenticación; los códigos, cifrados con otra clave del almacén.
2. **Alguien en la misma wifi.** No hay tráfico en claro (la plataforma lo bloquea antes de abrir el socket) y un proxy con su autoridad instalada en el terminal falla con `Pin verification failed`.
3. **Un enlace preparado** `fidelia://detalle/…` abre la aplicación, pero siempre pasa por la puerta biométrica y el argumento sólo se acepta si es un entero.
4. **Otro cliente** que cambia el identificador de `/api/elementos/{id}` recibe `404`: `servidor_fidelia.py` sólo busca entre los movimientos del titular del token (apartado 1.5).
5. **Alguien que quiere puntos gratis** reenvía el mismo tique, o uno de internet, o modifica la aplicación para mandar un total inventado. Lo frenan el servidor (huella única del tique, topes) y el apartado 5 dice hasta dónde.

### 1.5 Quién puede escribir qué, y dónde se comprueba

La aplicación escribe en el servidor en dos rutas propias. **Todas las comprobaciones están en el servidor**, porque quien audite no usa nuestra pantalla, usa la API:

| Ruta | Quién | Qué comprueba el servidor |
|---|---|---|
| `POST /api/canjes` | Sólo el titular del token: el usuario sale del token, nunca del cuerpo | Que la recompensa exista y que haya saldo, dentro de un bloqueo (dos canjes simultáneos no gastan el mismo saldo). El código lo genera el servidor con `secrets` |
| `POST /api/tiques` | Ídem | Tamaño de la petición antes de leerla (≤ ~2 MB); código del tique (≥ 8 caracteres), fecha (no futura, ≤ 90 días), total (entero, > 0, ≤ 200 €), foto (JPEG válido, ≤ 1,5 MB); **huella SHA-256 del código, global y persistente** (`estado_fidelia.json`, junto con saldos, canjes y movimientos, para que sigan cuadrando tras un reinicio): un tique sólo puntúa una vez en todo el sistema; máximo 3 tiques por usuario y día. Comprobar y anotar la huella va dentro del mismo bloqueo |

Lo que el servidor **no** puede comprobar es que el total leído sea real: lo lee la aplicación, y un cliente modificado o una llamada directa a la API pueden enviar cualquier total. Lo comprobamos nosotros mismos (un tique fabricado de 200 € abona 1000 puntos sin usar la app). No es corregible dentro del alcance de la práctica —exigiría validar el tique contra el comercio o la Agencia Tributaria—, así que se declara y se acota con topes y revisión manual de la foto. Ver **R17**.

**Quién puede leer qué.** Las lecturas también se comprueban en el servidor, no en la pantalla. `GET /api/saldo`, `/api/canjes` y `/api/elementos` devuelven sólo lo del titular del token; `GET /api/elementos/{id}` sólo encuentra movimientos propios (uno ajeno responde `404`, igual que uno inexistente); `GET /api/admin/usuarios` exige rol administrador (`403` en otro caso). `servidor_fidelia.py` reemplaza para ello la autenticación del común: el token es aleatorio (`secrets`, 256 bits) y caduca, en lugar de `base64(usuario:hora)`, y el login responde lo mismo exista o no el usuario, comparando la contraseña en tiempo constante. Las sesiones viven en memoria: reiniciar el servidor las cierra.

**Disponibilidad del backend.** En la versión anterior el saludo TLS se hacía al aceptar la conexión, en el hilo principal: dos conexiones abiertas que no saludaban (un escaneo de puertos basta) dejaban el servidor sin responder a nadie. Ahora el saludo se hace en el hilo de cada conexión (`do_handshake_on_connect=False`) y cada conexión tiene un tiempo máximo de 15 s. Comprobado: con siete conexiones mudas abiertas sigue respondiendo.

---

## 2. Datos en reposo (P3.1)

**Trabajo realizado en P3.1.** Se partió del inventario de datos sensibles del cierre del Bloque II (documento de alcance) y se cifró lo que podía gastarse o suplantar: el token de sesión y los códigos canjeables, con AES-256-GCM y claves del almacén del sistema (`Cripto.kt`). Se añadió la puerta biométrica (`PuertaBiometrica.kt`), se migró la base de datos destruyendo los códigos en claro de la versión anterior, y se retiraron los registros sensibles del arranque. Este apartado documenta el resultado.

### 2.1 Qué se cifra, con qué clave y bajo qué condiciones

Toda la criptografía está en `datos/Cripto.kt`. El material de las claves **no aparece en el código**: la aplicación pide al almacén del sistema (`AndroidKeyStore`) que genere la clave y recibe una referencia. Hay dos claves, con condiciones distintas porque protegen datos con necesidades distintas.

| Dato | Dónde | Clave (alias) | Algoritmo | Condiciones de uso de la clave |
|---|---|---|---|---|
| Token + usuario de la sesión | `shared_prefs/sesion.xml`, campo único `datos` | `clave_sesion` | AES-256-GCM, etiqueta de 128 bits, nonce de 12 bytes generado por el sistema en cada cifrado | `setUserAuthenticationRequired(true)` y `setInvalidatedByBiometricEnrollment(true)`: cada operación exige pasar por el diálogo biométrico y registrar una huella nueva destruye la clave |
| Código canjeable | Tabla `canjes`, columna `codigoCifrado` de `appbase.db` | `clave_canjes` | AES-256-GCM, mismo formato | Sin autenticación (ver 2.3) |

**Formato guardado:** `base64(nonce):base64(cifrado+etiqueta)`. El nonce no es secreto y va junto al dato porque sin él no se descifra; lo que no puede pasar es que se repita, y por eso no se fija ni se deriva: lo genera el sistema en cada `init()`.

**El token y el usuario van en un solo campo**: una operación criptográfica, una autenticación.

### 2.2 Cómo se abre la sesión (la puerta biométrica)

`ui/PuertaBiometrica.kt` envuelve la navegación. El cifrador **no se usa donde se crea**: se entrega a `BiometricPrompt` dentro de un `CryptoObject` y sólo se usa el que devuelve `onAuthenticationSucceeded`, que es el único que el almacén ha habilitado. Si alguien parchea la pantalla y la salta, al otro lado no hay datos descifrados esperando: la condición la impone keystore2 (`KEY_USER_NOT_AUTHENTICATED` sin token de autenticación), no un `if` nuestro.

Estados de la sesión (`SesionLocal.Estado`):

| Estado | Qué ve el usuario |
|---|---|
| `SIN_SESION` | Pantalla de acceso |
| `PENDIENTE_DE_GUARDAR` | Tras un acceso correcto, se pide la huella para guardar la sesión cifrada |
| `BLOQUEADA` | Hay sesión guardada: se pide la huella; la navegación no se compone |
| `ABIERTA` | Token en memoria; la aplicación entra directamente en la lista |

### 2.3 Caminos no felices (P3.1 paso 5)

| Situación | Qué ocurre | Qué hace la aplicación |
|---|---|---|
| Se registra una huella nueva | La clave se invalida | No llega a mostrarse el diálogo: se descartan los datos cifrados y la clave y se vuelve al acceso con contraseña |
| Se retira el bloqueo de pantalla | La clave se destruye | Se descarta la sesión guardada y se vuelve al acceso. Sin biometría registrada no se puede crear la clave nueva: al pulsar *Confirmar* en «Proteger tu sesión» la creación lanza `InvalidAlgorithmParameterException` («At least one biometric must be enrolled»), que la puerta no captura. Comportamiento del material sin modificar: riesgo asumido R11 |
| El usuario cancela el diálogo | No hay operación | Se queda en la puerta con un aviso, sin datos en pantalla, y permite reintentar. Al cancelar en *Proteger*, la sesión queda en memoria sin guardarse y la puerta sigue pidiendo la huella |
| Copia local de canjes ilegible (`AEADBadTagException`, clave perdida) | El descifrado falla | Se borra la copia local; los códigos se vuelven a pedir al servidor |

**Qué se pierde si la clave se invalida:** sólo la sesión guardada y la caché local de códigos. Todo vive en el servidor, así que el coste para el usuario es volver a escribir la contraseña. En nuestro dominio es aceptable.

### 2.4 Qué queda fuera, y por qué

- **La clave de canjes no exige autenticación.** La base de datos se lee desde corrutinas sin pantalla; una huella por consulta haría la aplicación inusable. Protege el fichero extraído o copiado, **no** frente a quien ejecuta código dentro de nuestro proceso o tiene privilegios totales con el terminal encendido (puede pedir a la aplicación que descifre). La alternativa estudiada, una clave con ventana de validez de unos segundos tras la huella, queda como mejora.
- **El resto de la base de datos no se cifra**: historial de movimientos (título, contenido, fecha) y la descripción, puntos y fecha de cada canje. Con ellos no se puede gastar nada; revelan hábitos de compra. Cifrar la base de datos entera (SQLCipher) queda fuera del alcance.
- **Las fotos de los tiques** (`files/tiques/*.jpg`, ahora a resolución completa) y el `.json` que acompaña a cada una (código, CIF, fecha, total, estado) no se cifran. Están excluidas de copias y transferencias (apartado 4), no se comparten salvo con la cámara mientras escribe (`FileProvider` no exportado) y se borran al cerrar sesión.
- **La estructura sigue visible**: `sesion.xml` existe y su campo se llama `datos`; la tabla `canjes` existe. Se protege el valor, no la forma.
- **El token descifrado vive en memoria** mientras el proceso está abierto. Es inevitable (hay que enviarlo al servidor).
- **Migración:** la base de datos pasa a la versión 3 con migración destructiva, lo que elimina los códigos que la versión del Bloque II dejó en claro. La sesión antigua (`token` en claro) sólo desaparece al cerrar sesión o borrar datos; cifrar desde la versión N+1 no protege retroactivamente lo que escribió la N.

### 2.5 Registros (parte de P3.1 y P3.3)

- Retirado el `Log.d("Repositorio", "Login correcto: $respuesta")`, cuyo `toString()` generado incluía el token.
- Interceptor de OkHttp de `BODY` a `BASIC` y, además, **sólo en la variante de depuración** (`if (BuildConfig.DEBUG)` en `ClienteRed`).
- Todas las llamadas a `Log` pasan por `datos/Registro.kt`, que sólo escribe en depuración. Los mensajes de error registran el tipo de excepción, no su contenido.
- Comprobación sobre el artefacto: en `classes.dex` del release no aparecen ni `okhttp3/logging` ni el texto `Login correcto`; R8 elimina el código detrás de `BuildConfig.DEBUG`, que es una constante `false`.

### 2.6 Comprobaciones (P3.1 paso 6)

| Comprobación | Antes (Bloque II) | Después |
|---|---|---|
| `adb shell run-as es.uma.seguridad.puntoseguro cat shared_prefs/sesion.xml` | `token` y `usuario` en claro | Un campo `datos` con `nonce:cifrado` |
| `sqlite3 despues.db "SELECT codigoCifrado FROM canjes;"` (con `-wal` y `-shm`) | Códigos `FID-XXXX-XXXX-XXXX` legibles | `nonce:cifrado` |
| `adb logcat \| Select-String "Repositorio\|okhttp"` en publicación | Contraseña, token, `Authorization`, contenido | Nada |

---

## 3. Datos en tránsito (P3.2)

**Trabajo realizado en P3.2.** Se pasó todo el tráfico a HTTPS obligatorio y se añadió el anclaje de clave pública con pin de recambio y caducidad (`network_security_config.xml`), dejando las excepciones de laboratorio sólo en la variante de depuración. Se montó el backend en modo TLS, se generó la autoridad de laboratorio y los certificados, y se escribió el procedimiento de rotación. Este apartado documenta el resultado.

### 3.1 Política de red declarada

Fichero `app/src/main/res/xml/network_security_config.xml` (publicación), declarado en el manifiesto con `android:networkSecurityConfig`. La variante de depuración lo sustituye por `app/src/debug/res/xml/network_security_config.xml`, idéntico más el bloque `debug-overrides`. El atributo `usesCleartextTraffic="true"` del Bloque II **se ha retirado** (no puesto a `false`): con una configuración de red declarada se ignoraría, y dos fuentes de la misma política, una inerte, es un control que parece estar y no está.

| Bloque | Alcance | Qué declara |
|---|---|---|
| `base-config` | Todo el tráfico del proceso, incluidas bibliotecas de terceros | `cleartextTrafficPermitted="false"`; sólo autoridades del **sistema** |
| `domain-config` | Sólo `10.0.2.2` (backend) | Hereda las anclas del sistema. Anclaje de dos claves públicas, caducidad `2027-12-31` |
| `debug-overrides` | Sólo variante de depuración (fichero de `src/debug`) | Añade la autoridad del **laboratorio** (`@raw/cert_laboratorio`, en `src/debug/res/raw`) y el almacén del **usuario**, para usar el backend de prácticas e interceptar con mitmproxy mientras se desarrolla |

El backend se sirve por HTTPS en el puerto 8443 con una hoja firmada por una autoridad de laboratorio (`backend/generar_certificado.sh`). La dirección es `https://10.0.2.2:8443/`, el alias fijo del anfitrión desde el emulador, para que el artefacto funcione en cualquier ordenador sin recompilar (también en el del grupo auditor).

**Las dos excepciones de laboratorio sólo existen en depuración (P3.2, 6.1).** El artefacto de publicación confía únicamente en las autoridades del sistema y ni siquiera contiene el certificado del laboratorio: está en `src/debug/res/raw`, que no se empaqueta en el release. Consecuencia buscada: para usar el artefacto publicado contra el backend de prácticas hay que instalar `ca.pem` como **autoridad del sistema** en el emulador; la nota de puesta en marcha explica cómo (imagen «Google APIs» API 33, `-writable-system`). Es la misma situación que en producción con una autoridad real: el cliente no lleva anclas propias y el anclaje se aplica encima. Coste asumido: la política está en dos ficheros y los pines hay que mantenerlos en los dos (riesgo R6).

### 3.2 Decisión sobre el anclaje en producción

**Sí aplicaríamos anclaje en producción, sobre la clave pública de la hoja, con una clave de recambio siempre preparada y caducidad declarada.** Lo que viaja por este canal son códigos que equivalen a dinero y el token que permite canjear puntos: una intercepción convierte puntos ajenos en descuentos propios, y el atacante típico (proxy en una wifi pública o una autoridad instalada mediante engaño o un perfil de empresa) es justo el que el anclaje descarta. El certificado lo administraría el mismo equipo que publica la aplicación, así que el aviso entre servidor y aplicación es interno; renovaríamos manteniendo el par de claves, y como el pin es de la clave pública y no del certificado, la renovación anual no obliga a publicar. El coste está en el día que haya que cambiar de clave: una versión de emergencia tarda días en revisión y semanas en adopción, y nuestro público (clientes de comercio, no técnicos) no actualiza rápido. Por eso hay dos pines, el de recambio ya firmado y guardado, y una caducidad que convierte un error de planificación en una pérdida temporal de anclaje en lugar de en una aplicación inservible. Si el equipo no pudiera garantizar el procedimiento del apartado 3.3, renunciaríamos al anclaje y nos quedaríamos con TLS y las autoridades del sistema.

### 3.3 Procedimiento de rotación del certificado

| | |
|---|---|
| Aplicación | Fidelia (`es.uma.seguridad.puntoseguro`) |
| Dominio anclado | `10.0.2.2` (backend de prácticas, `https://10.0.2.2:8443/`) |
| Caducidad declarada en la política | 2027-12-31 |
| Validez de la hoja actual | hasta 2029-03-02 |
| Responsable del certificado del servidor | Eric García Pedrosa (API remota) |
| Responsable de publicar la aplicación | Fernando Sampalo Gómez (custodio de la clave de firma, ver 4.6) |

1. **Antelación.** Mínimo **90 días** antes de que la hoja en uso o la caducidad del `pin-set` venzan: 1–2 semanas para preparar y probar, hasta 7 días de revisión en tienda, y unas 6–8 semanas para que la mayoría de usuarios actualice. La versión nueva siempre lleva **dos pines: el de la clave en uso y el de la siguiente**, ya generada y guardada. Nunca se retira un pin de una versión publicada sin que exista otra con el recambio.
2. **Quién avisa a quién.** El responsable del servidor abre una incidencia en el repositorio con la clave nueva y su resumen; el responsable de publicación confirma por escrito en la incidencia que la versión con el pin nuevo está publicada y con qué porcentaje de adopción. **El servidor no cambia de clave hasta esa confirmación.** Orden: (1) se genera el par de recambio, (2) se publica la aplicación con ambos pines, (3) se espera adopción, (4) se cambia la clave en el servidor, (5) en la siguiente versión el pin antiguo se sustituye por un nuevo recambio.
3. **Usuarios que no actualizan.** Con un pin de reserva vigente no les pasa nada: la hoja de recambio ya está anclada en su versión. Si el servidor cambiara a una clave que su versión no conoce, **no podrían conectarse** (`Pin verification failed`) hasta actualizar. Se mitiga manteniendo la clave antigua en servicio mientras haya versiones sin el pin nuevo con uso significativo, y con la caducidad del punto 5.
4. **Detección.** Antes de cambiar la clave, prueba con el artefacto de publicación contra el servidor nuevo en un entorno de preproducción. Después, seguimiento de la tasa de fallos de conexión por versión de la aplicación en el servidor (caída brusca de peticiones de una versión) y de los informes de fallo de los clientes; no se espera a las reseñas.
5. **Si nadie interviene.** El día siguiente a 2027-12-31 el anclaje deja de aplicarse y la aplicación sigue funcionando con la validación normal contra la autoridad del dominio. No se rompe, pero **pierde la protección del anclaje sin avisar**: por eso la fecha está en el calendario del responsable de publicación y la versión siguiente la renueva.

**Recordatorio práctico de laboratorio:** si se regeneran los certificados con `generar_certificado.sh` (por ejemplo, para otra IP), la autoridad se reutiliza pero **las claves de las hojas cambian** y hay que actualizar los dos `<pin>` **en los dos ficheros de configuración** (`src/main` y `src/debug`). Es exactamente el procedimiento anterior a escala reducida.

### 3.4 Comprobaciones (P3.2 pasos 2 a 6)

| Situación | ¿Intercepta el proxy? | Evidencia esperada |
|---|---|---|
| Tráfico en claro (Bloque II) | Sí | Contraseña, token y códigos en mitmproxy |
| HTTP con la política actual | No llega a salir | `CLEARTEXT communication ... not permitted by network security policy` |
| HTTPS, variante de **depuración**, autoridad de mitmproxy en el almacén del usuario | Sí | `debug-overrides` confía en el usuario y desactiva el anclaje para esa cadena: es lo que permite depurar |
| HTTPS, variante de **publicación**, mismo proxy | No | `SSLHandshakeException: Trust anchor for certification path not found` (el almacén del usuario no está entre las anclas). Aunque la autoridad del proxy se instale como autoridad del sistema, `Pin verification failed` |

### 3.5 Lo que el canal no protege

| Aspecto | Antes de P3.2 | Después de P3.2 | Qué sigue sin proteger |
|---|---|---|---|
| Credenciales en tránsito | Visibles en el proxy | Cifradas y ancladas | Visibles si se modifica la app o se instrumenta el proceso |
| Token de sesión | Visible en cada petición | Cifrado en el canal | Nada: `servidor_fidelia.py` reemplaza el token predecible del común por uno aleatorio de 256 bits con caducidad |
| Códigos canjeables y saldo | Visibles en las respuestas | Cifrados en el canal | En claro en memoria y en pantalla |
| Metadatos de la conexión | Visibles | Visibles | Destino, momentos y tamaños de cada petición (análisis de tráfico) |
| Autorización del servidor | Sin comprobar la propiedad | **Corregida en `servidor_fidelia.py`** | `/api/elementos/{id}` sólo devuelve movimientos del propio usuario; `/api/admin/usuarios` exige rol administrador |
| Cabeceras del servidor | `Access-Control-Allow-Origin: *`, `Server` con versión de Python | **Corregido en `servidor_fidelia.py`** (R3) | Se retira el CORS abierto y se oculta la versión del servidor |

---

## 4. Superficie y endurecimiento (P3.3)

**Trabajo realizado en P3.3.** Se auditó el manifiesto fusionado del artefacto, se retiró el permiso de cámara sobrante de la fase anterior y se desactivaron las copias de seguridad; se cerraron las cinco fugas (recientes, registros, copias, portapapeles, notificaciones), se activó R8 para toda la aplicación con sus reglas, se eligió y midió una medida de resiliencia, se inventariaron las dependencias y se firmó con la clave del grupo. Este apartado documenta el resultado, con su lista de verificación.

### 4.1 Lista de verificación

| Punto | Estado | Justificación o riesgo asumido |
|---|---|---|
| El artefacto se firma con la clave del grupo, no con la de depuración | Cumplido | `signingConfigs.publicacion` lee `claves.properties` (fuera de git). Se verifica con `apksigner verify --print-certs -v`: el `Signer #1 certificate DN` es el del grupo y no `CN=Android Debug` |
| El artefacto publicado no declara `android:debuggable` | Cumplido | No aparece en `aapt2 dump xmltree` del release. Confirmado también desde dentro: la medida de resiliencia no informa `FLAG_DEBUGGABLE` en publicación |
| El artefacto publicado no lleva anclas de confianza de laboratorio | Cumplido | La autoridad del laboratorio y el almacén del usuario sólo están en la configuración de `src/debug`, dentro de `debug-overrides`. En el release, `aapt2 dump resources` no lista ningún recurso `raw/`: el certificado del laboratorio no viaja en el artefacto |
| Ningún componente innecesario está exportado | Cumplido | Exportados: `MainActivity` (lanzador y enlace profundo, necesaria) y `androidx.profileinstaller.ProfileInstallReceiver` (de una dependencia, protegido por `android.permission.DUMP`, que sólo tiene el sistema). `InitializationProvider` y `MultiInstanceInvalidationService` de Room tienen `exported=false`. Los tiques añaden nuestro `FileProvider` y, desde ML Kit, `MlKitInitProvider`, `MlKitComponentDiscoveryService`, `GoogleApiActivity` y tres componentes de `datatransport` (`TransportBackendDiscovery`, `JobInfoSchedulerService` con `BIND_JOB_SERVICE` y `AlarmManagerSchedulerBroadcastReceiver`): **todos** `exported=false` (informe de fusión de la variante de depuración) |
| Cada permiso tiene justificación en una frase | Cumplido | Ver 4.2 |
| El manifiesto fusionado del artefacto se ha revisado entero | Cumplido | `aapt2 dump xmltree --file AndroidManifest.xml app-release.apk` e informe `manifest-merger-release-report.txt` |
| Las entradas por Intent y enlace profundo se validan y se han probado con datos anómalos | Cumplido | Argumento `NavType.IntType` (descarta no enteros y desbordamientos) y puerta biométrica antes de cualquier pantalla. Rango y propiedad no se validan en el cliente: el `-1` llega al repositorio y muestra un error genérico. Ver 4.5 |
| Ningún componente reenvía Intents sin comprobar destino | No aplica | La aplicación no reenvía Intents recibidos. Lanza dos Intents del sistema: la cámara (`TakePicture`, que recibe permiso temporal de escritura sobre **un** fichero vía `FileProvider` no exportado y limitado a `files/tiques/`) y el selector de fotos (`PickVisualMedia`, sin permisos: sólo llega la foto elegida, que se copia con tope de 20 MB y se comprueba que sea una imagen) |
| Los testigos de acción (`PendingIntent`) son inmutables y con destino explícito | No aplica | La aplicación no crea `PendingIntent` (no hay notificaciones, alarmas ni widgets) |
| Las copias de seguridad están controladas, en las dos versiones de las reglas | Cumplido | `allowBackup="false"` (copia en la nube). `data_extraction_rules.xml` (Android 12+) excluye `sharedpref`, `database` y `file/tiques/` en `<cloud-backup>` **y** `<device-transfer>`; `backup_rules.xml` (Android 11 y anteriores) lo mismo. Declarado y verificado en el manifiesto del artefacto (`@0x7f120000`/`@0x7f120001` resuelven a `xml/backup_rules` y `xml/data_extraction_rules`); **no verificado mediante una restauración real** |
| No hay registros con información sensible en la versión publicada | Cumplido | `Registro` y el interceptor sólo existen con `BuildConfig.DEBUG`. La medida de resiliencia sí escribe en publicación (etiqueta `RESILIENCIA`), a propósito: ver 4.4 |
| Las pantallas sensibles no aparecen en la vista de recientes | Cumplido | `VentanaSegura()` en la pantalla de detalle, en la de canjes (códigos) y en «Mis tiques» (fotos y datos de compras). Se retiró el `FLAG_SECURE` global de `MainActivity` que dejó P2.3 |
| El portapapeles y las notificaciones se han revisado | No aplica | La aplicación no escribe en el portapapeles (no hay `ClipboardManager` ni `setPrimaryClip`) y no hay ningún `SelectionContainer`, así que tampoco el usuario puede seleccionar un código para copiarlo. No emite notificaciones |
| Las dependencias tienen versión fija y están inventariadas | Cumplido | Ver 4.7 |
| La reducción de código está activa y cada regla de conservación tiene su motivo escrito | Cumplido | `optimization { enable = true }` sin `packageScope`. Cuatro reglas en `app/src/main/keepRules/reglas.keep`, cada una con su motivo. Ver 4.3 |
| La medida de resiliencia está documentada con su límite y con el tiempo medido | Cumplido | Ver 4.4: contra quién protege, cómo se elude, 25 minutos medidos por nosotros y qué pasa si se elude |

### 4.2 Permisos

| Permiso | Origen | Justificación |
|---|---|---|
| `INTERNET` | Nuestro | Sin backend no hay saldo, historial ni canje |
| `ACCESS_LOCAL_NETWORK` | Nuestro | Desde Android 17, una aplicación con `targetSdk 37` no puede conectar con direcciones privadas (el backend de laboratorio vive en `10.0.2.2`) sin este permiso de ejecución: las conexiones se descartan y dan *timeout*. Se pide al arrancar, sólo en Android 17+. Pertenece al grupo «Dispositivos cercanos» |
| `CAMERA` | Nuestro | Se usa para fotografiar el tique; se pide en contexto al pulsar el botón y, si se deniega, el resto sigue funcionando. `uses-feature camera required="false"` |
| `ACCESS_NETWORK_STATE` | `com.google.android.datatransport` (vía ML Kit) | La usa la biblioteca que envía las métricas de uso de ML Kit a Google para enviarlas sólo con red (ver R20). No da acceso a ningún dato del usuario |
| `USE_BIOMETRIC` | `androidx.biometric` | Diálogo biométrico de la puerta de sesión |
| `USE_FINGERPRINT` | `androidx.biometric` | Predecesor obsoleto de `USE_BIOMETRIC`, necesario en Android 8–9 (minSdk 26). Retirarlo dejaría sin biometría a esos terminales |
| `es.uma.seguridad.puntoseguro.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | `androidx.core` | Permiso de firma que AndroidX declara con nuestro nombre de paquete para proteger receptores registrados en tiempo de ejecución. Lo publicamos sin haberlo escrito |

Declarados por nosotros: 3. En el artefacto: 7 (incluido el permiso personalizado declarado y usado).

### 4.3 Reducción y ofuscación (R8)

- Activada para **toda** la aplicación. La plantilla de Android Studio traía `optimization { enable = true; packageScope = androidx/kotlin }`: decía *enable* y dejaba nuestro código sin ofuscar. Se verifica el artefacto, no la configuración.
- Tamaño medido del APK de publicación (universal, firmado): **66,3 MB**. R8 reduce y ofusca el código y los recursos propios, pero el peso lo dominan los modelos de ML Kit incluidos en la app (reconocimiento de texto y de códigos, para funcionar sin conexión) y las librerías nativas de las cuatro arquitecturas del APK universal, que R8 no recorta. Un App Bundle (.aab) con reparto por arquitectura y densidad entregaría a cada dispositivo una fracción de ese tamaño, pero la entrega pide un APK.
- Reglas propias (`reglas.keep`): (1) atributos de firma genérica para Retrofit, (2) clases del paquete `modelo` con sus nombres, porque kotlinx.serialization serializa por nombre, (3) subclases de `RoomDatabase` (usamos Room: `BaseDatos`), (4) una regla que **no** se pone, para `Resiliencia`. R8 aplicó en total unas 120 directivas `-keep/-if`, casi todas de las propias bibliotecas (`configuration.txt`).
- **Lo que la ofuscación no hace** (comprobado en `mapping.txt`, `seeds.txt` y en las cadenas de `classes.dex`):
  - `MainActivity`, `BaseDatos` y `BaseDatos_Impl` conservan su nombre: el sistema y Room los instancian por nombre. La superficie del manifiesto no se oculta.
  - Todo el paquete `modelo` (`RespuestaLogin`, `Canje`, `Perfil` con su `dni`…) se lee con sus nombres reales.
  - Las cadenas siguen en claro: `https://10.0.2.2:8443/`, `fidelia://detalle/{id}`, los alias `clave_sesion` y `clave_canjes`, los textos de la interfaz y la etiqueta `RESILIENCIA`.
  - Ofuscar encarece entender el código; no encontrar la puerta. Estimamos que añade minutos, no horas, a un analista con jadx.

### 4.4 Medida de resiliencia: detección de instrumentación

Fichero `Resiliencia.kt`, llamado en la primera línea de `MainActivity.onCreate`. Comprueba cuatro indicios: depurador conectado (`Debug.isDebuggerConnected`), `TracerPid` distinto de cero en `/proc/self/status` (lo cuenta el kernel), `FLAG_DEBUGGABLE` en la aplicación en ejecución, y bibliotecas de enganche conocidas (`frida`, `xposed`…) en `/proc/self/maps`.

| | |
|---|---|
| Por qué ésta y no las otras dos | La comprobación de firma depende de una constante con el resumen del certificado del grupo y la de privilegios totales da falso positivo en los emuladores; ésta funciona igual en cualquier terminal y tiene un control positivo gratuito (la variante de depuración) |
| Contra quién | El analista dinámico del Bloque IV: depurador conectado o enganche en memoria para leer el token descifrado o desactivar el anclaje sin tocar el artefacto |
| Qué hace al detectar | **Sólo registra** (`Log.w` con etiqueta `RESILIENCIA`). No bloquea: bloquear es lo más fácil de parchear y deja fuera a usuarios legítimos |
| Validación | Publicación: «Sin indicios de instrumentacion». Depuración: «INDICIOS DE INSTRUMENTACION (1): la aplicacion es depurable (FLAG_DEBUGGABLE)». |
| Cómo se elude | Enganchando estas mismas funciones con la herramienta que se quiere detectar, o renombrando el servidor de Frida; o quitando la llamada y volviendo a firmar |
| Tiempo que nos llevó eludirla | 25 minutos: localizar la clase buscando la cadena `RESILIENCIA` con jadx, desmontar el APK con apktool, borrar la llamada en `MainActivity.onCreate`, volver a montar, firmar con otra clave y comprobar que el registro ya no aparece. Sin herramientas, instalar la variante de depuración la deja en evidencia en menos de 5 minutos |
| Estimación para alguien con práctica | Menos de 10 minutos: hay guiones públicos que neutralizan estas comprobaciones de serie |
| Si se elude | Vuelve a estar donde estaba: control total del proceso. No guarda ningún secreto; sube el precio |
| Coste que asumimos | Escribe también en publicación, así que anuncia que existe, su etiqueta y qué ha visto. Para encontrarla basta buscar `RESILIENCIA` en las cadenas del artefacto |

### 4.5 Entrada desde fuera: enlace profundo (P3.3 paso 4)

Llamadas probadas con `adb shell am start -a android.intent.action.VIEW -d "fidelia://detalle/<valor>" es.uma.seguridad.puntoseguro`, con los valores `2`, `999999`, `../../etc/passwd`, `-1` y `99999999999999999999`.

- **Sin sesión abierta:** las cinco terminan en la puerta biométrica o en el acceso. El enlace no salta la autenticación.
- **Con sesión:** `2` abre el detalle; `999999` y `-1` llegan a nuestro código y muestran un **error genérico** (no distingue «no existe» de «es de otro usuario», para no permitir enumerar identificadores); `../../etc/passwd` y el desbordamiento los descarta la navegación por ser `IntType`. El título muestra el valor recibido (`Movimiento -1`): es texto y no se interpreta, pero es dato de fuera que llega a pantalla sin validar.
- `ActivityTaskManager` registra `START ... from uid 2000 (com.android.shell)`: la puerta es invocable por cualquier proceso del dispositivo.

### 4.6 Custodia de la clave de firma

| Pregunta | Respuesta |
|---|---|
| Quién guarda el almacén `claves-grupo.jks` y dónde | Fernando Sampalo Gómez, en su equipo, en una carpeta cifrada fuera del repositorio. Una copia cifrada en la unidad compartida del grupo de la universidad |
| Qué pasa si esa persona no viene el día de la entrega | Pablo Anguita Pérez tiene acceso a la copia cifrada y a la contraseña (ver fila siguiente) y puede firmar |
| Dónde está la contraseña | En el gestor de contraseñas de dos miembros (custodio y suplente). No está en el repositorio, ni en el chat del grupo, ni en `claves.properties` versionado (ese fichero está en `.gitignore`; en el repositorio sólo hay `claves.properties.ejemplo`) |
| Claves privadas del backend | `ca-clave.pem` (autoridad del laboratorio) la guarda el responsable del servidor y no sale del grupo. `clave.pem` y `clave_reserva.pem` (hojas) no están en git; `clave.pem` viaja en el paquete de entrega para que el grupo auditor pueda arrancar el backend. Son claves de laboratorio sin valor fuera del aula |

### 4.7 Dependencias (P3.3 paso 7)

La aplicación declara **21** dependencias (líneas `implementation`/`ksp` en `app/build.gradle.kts`, versiones en `gradle/libs.versions.toml`) y en `releaseRuntimeClasspath` se resuelven **unas 312** distintas: **~293 no las elegimos**, dieciséis veces lo que decidimos. Todas las versiones son fijas (no hay `+`, `latest.release` ni rangos en el catálogo). El recuento es un orden de magnitud: cuenta líneas de restricción y puede repetir un artefacto resuelto a dos versiones.

Las que nos han hecho mirar dos veces:

| Dependencia | Quién la trae | Qué hace | Decisión |
|---|---|---|---|
| `androidx.profileinstaller:profileinstaller:1.4.0` | Compose / `activity` | Añade `ProfileInstallReceiver`, un componente **exportado** que no escribimos | Se queda: protegido por `DUMP`; riesgo asumido R8 |
| `androidx.startup:startup-runtime:1.1.1` | `lifecycle`, `emoji2`, `profileinstaller` | `InitializationProvider` ejecuta código de bibliotecas antes de nuestro `onCreate` | Se queda: no exportado |
| `com.google.mlkit:text-recognition:16.0.1` y `barcode-scanning:17.3.0` | Nosotros (tiques) | Leen el tique en el móvil, sin conexión. Arrastran `play-services-*`, componentes de Firebase y `com.google.android.datatransport`, que **envía métricas de uso de la API a Google** | Se quedan: riesgo asumido R20. Alternativa sin telemetría: OCR en el servidor |
| `androidx.biometric:biometric:1.1.0` | Nosotros (P3.1) | Arrastra `USE_FINGERPRINT` | Se queda: necesario en Android 8–9 |

Ninguna dependencia de publicidad ni identidad del dispositivo. **Sí hay telemetría**: la de ML Kit (R20). Las cifras de 19 declaradas y ~312 resueltas son anteriores a ML Kit; con él se declaran 21.

---

## 5. Riesgos asumidos

| # | Riesgo | Por qué se asume | Quién podría explotarlo |
|---|---|---|---|
| R1 | ~~**Autorización del servidor**: `/api/elementos/{id}` devolvía movimientos de otros usuarios con cualquier token válido~~ | **Resuelto en `servidor_fidelia.py`**: `/api/elementos/{id}` sólo busca entre los movimientos del titular del token (un movimiento ajeno responde `404`) y `/api/admin/usuarios` exige rol administrador (`403`). `POST /api/elementos` está desactivado. Ver apartados 1.5 y 3.5 | — |
| R2 | ~~**Token predecible**: `base64(usuario:marca_de_tiempo)` se fabricaba sin interceptar nada, y los mensajes de login delataban qué cuentas existían~~ | **Resuelto en `servidor_fidelia.py`**: token aleatorio de 256 bits (`secrets`) con caducidad de 8 h, válido sólo si lo emitió el servidor; login con la misma respuesta (`401`) exista o no el usuario y contraseña comparada en tiempo constante | — |
| R3 | ~~`Access-Control-Allow-Origin: *` y cabecera `Server` con la versión de Python~~ | **Resuelto en `servidor_fidelia.py`**: no se emite `Access-Control-Allow-Origin` (sin CORS abierto) y `version_string` oculta el software del `Server` | — |
| R4 | **Historial de movimientos y fotos de tiques sin cifrar** en el dispositivo | No permiten gastar nada y cifrar la base de datos entera o los ficheros queda fuera del alcance. Excluidos de copias y transferencias, borrados al cerrar sesión | Quien extraiga los ficheros con privilegios |
| R5 | **Clave de canjes sin autenticación**: con el terminal encendido y control del proceso, se pueden descifrar los códigos | Una huella por consulta haría la aplicación inusable. Protege el fichero en reposo, no el proceso | Usuario con privilegios totales, instrumentación |
| R6 | **Política de red duplicada en dos ficheros** (`src/main` y `src/debug`) y artefacto de publicación inutilizable contra el backend sin instalar la autoridad del laboratorio en el sistema | Es el precio de que el release no lleve ninguna excepción de laboratorio. Si en una rotación se actualiza un fichero y no el otro, una variante falla con `Pin verification failed` | — (mantenimiento) |
| R7 | **Datos en memoria**: token descifrado mientras la sesión está abierta; códigos en claro mientras se muestran | Inevitable para usarlos | Instrumentación, volcado de memoria con privilegios |
| R8 | **Componentes de dependencias** (`ProfileInstallReceiver` exportado con `DUMP`; `InitializationProvider`) | No se pueden quitar sin romper bibliotecas | Sólo el sistema o `adb shell` |
| R9 | **Lo que la ofuscación no oculta**: superficie del manifiesto, modelo de datos con sus nombres, URL del backend, alias de las claves, etiqueta de la medida de resiliencia | Se conservan por necesidad técnica (sistema, Room, serialización) o son cadenas | Cualquier analista con jadx |
| R10 | **La medida de resiliencia sólo registra** y se elude en minutos | Bloquear se parchea igual de rápido y castiga a usuarios legítimos | Analista dinámico |
| R11 | **Terminal sin bloqueo de pantalla ni huella**: la sesión no se puede proteger y el error de creación de la clave no se captura en la puerta | Una aplicación cuya clave exige autenticación necesita un terminal con bloqueo; mantenemos el código del material y lo declaramos. La alternativa sería capturarlo y avisar | — (disponibilidad en ese tipo de terminal) |
| R12 | **Metadatos de red** (destino, horas, tamaños) siguen visibles con TLS | El cifrado del canal no los oculta | Atacante de red |
| R13 | **Sesión antigua del Bloque II** (`token` en claro en `sesion.xml`) en terminales que actualicen sin cerrar sesión | Cifrar desde la versión N+1 no limpia lo que escribió la N; se elimina al cerrar sesión o borrar datos | Quien extraiga el fichero |
| R14 | **Caducidad del anclaje** el 2027-12-31: si nadie renueva, se pierde el anclaje sin aviso | Es la válvula que evita dejar la aplicación inservible | Atacante de red, a partir de esa fecha |
| R15 | **Copias de seguridad** comprobadas sólo en el manifiesto, no con una restauración real | `adb backup` está desactivado desde Android 12 y la copia real exige una cuenta de Google | — |
| R16 | **No se usa** `tools:replace="android:allowBackup"`: ninguna dependencia declara `allowBackup` y la línea sería inerte (Gradle avisa de ello). Si una dependencia lo declarase en el futuro, la fusión del manifiesto fallaría y nos obligaría a decidir | Preferimos el aviso a una sustitución silenciosa | — |
| R17 | **El servidor se fía del total que envía la aplicación**: quien modifique el APK o llame a la API directamente puede mandar el total que quiera. **Detectado y demostrado por el grupo**: con una sesión válida, un `POST /api/tiques` con un código inventado y `totalCentimos` = 20000 abona 1000 puntos sin usar la app ni fotografiar nada real | **No se puede corregir en el alcance de esta práctica**: comprobar que el total es el que figura en un tique de papel exigiría integración con el sistema del comercio o con la facturación de la Agencia Tributaria (validar el QR de VeriFactu contra su servicio), que no forma parte de un proyecto de clase. **Desventaja asumida**: un usuario puede inflar su saldo con tiques falsos. **Se acota el daño**, no se elimina: 200 € por tique, 3 por día y usuario (máx. ≈ 3000 pts/día), 90 días de antigüedad, huella global de un solo uso, foto guardada en el servidor para **revisión manual** y lista opcional de comercios adheridos (`COMERCIOS_ADHERIDOS`) | Cualquier usuario con cuenta |
| R18 | **Un tique con dos códigos** (QR de VeriFactu y código de barras) da dos identificadores si en una foto se tapa el QR, y podría puntuar dos veces | La aplicación prefiere siempre el QR. Mejora prevista: segunda huella con CIF + fecha + total | Usuario con cuenta |
| R19 | **Tiques ajenos**: la galería facilita usar fotos de tiques que no son del usuario (de internet, de otra persona) | La huella global impide que el mismo tique puntúe dos veces, lo use quien lo use; no se puede saber quién pagó | Usuario con cuenta |
| R20 | **ML Kit** (versión incluida) añade dependencias de Google, componentes al manifiesto y **envía métricas de uso de la API a Google** | Es el precio de leer el tique gratis y sin conexión. No envía la imagen ni el texto leído | Google (privacidad) |
| R21 | **Fotos de tiques en claro en el servidor** (`backend/tiques_recibidos/`), con datos personales de compra | Son la prueba para revisión manual. No viajan en el paquete ni en git (`.gitignore`) | Quien acceda al servidor |

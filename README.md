# Fidelia

## Equipo

**Grupo C** · Dominio: **Cartera** (cartera de fidelización)

| Miembro | Responsable de |
|---|---|
| Fernando Sampalo Gómez | Autenticación |
| Pablo Anguita Pérez | Almacenamiento local |
| Eric García Pedrosa | API remota |
| Pablo Rodríguez Gómez | Permiso de cámara |

## Descripción

Fidelia permite al usuario acumular puntos de fidelización fotografiando sus tiques de compra, consultar su saldo e historial y canjear los puntos por códigos de descuento.

El dato más sensible son los **códigos canjeables**, porque equivalen a dinero: quien los obtenga puede gastarlos sin ser el titular.

## Requisitos técnicos mínimos

- **Autenticación**: inicio de sesión con usuario y contraseña.
- **Almacenamiento local de datos sensibles**: saldo, historial de compras y códigos canjeables guardados en el dispositivo.
- **API remota**: consulta del saldo y validación del canje de códigos contra un servidor.
- **Permiso peligroso**: cámara, para fotografiar el tique de compra.

## Convenciones

| Decisión | Acuerdo |
|---|---|
| Nombre de paquete | `es.uma.seguridad.puntoseguro` |
| minSdk | 26 (Android 8.0) |
| targetSdk | 37 |
| Ramas | `main` siempre compila. Una rama por tarea y revisión de un compañero antes de fusionar. |

**Justificación del targetSdk**: se declara la versión estable más reciente para que el sistema aplique a la aplicación las restricciones de seguridad y privacidad más actuales.

## Capturas

| Saldo, tiques e historial | Mis tiques | Canje de puntos |
|---|---|---|
| <img src="imgs/historial_movimientos.png" width="260"> | <img src="imgs/tickets_prueba.png" width="260"> | <img src="imgs/puntos.png" width="260"> |
| Los tiques aceptados aparecen como movimientos | Dos tiques aceptados y uno con el total retocado, rechazado en el propio móvil | Los puntos se canjean por códigos de un solo uso |

Los tres tiques de prueba están en [`imgs/`](imgs/): `ticket1.jpeg` (Comic Stores, con QR tributario de VeriFactu), `ticket2.jpeg` (Mercadona, con código de barras) y `ticket3_editada.jpeg` (el mismo de Mercadona con el total **manipulado** a 11 010,65 €, que debe rechazarse).

## Puesta en marcha desde cero (tras clonar)

Lo necesario: Android Studio, Python 3 y **Git Bash** (viene con Git para Windows; trae `openssl`). En el repositorio **no hay ninguna clave privada ni contraseña** (lo exige la práctica): cada uno genera las suyas en el paso 2.

1. **Abrir el proyecto.** `git clone` **en una ruta sin acentos, tildes ni caracteres no ASCII** (por ejemplo `C:\Dev\Fidelia`, y **no** algo como `Escritorio\Seguridad en Entornos Móviles\...`): en Windows, Gradle falla al sincronizar si la ruta del proyecto los contiene (`Your project path contains non-ASCII characters`). Luego, en Android Studio **File → Open** sobre la carpeta raíz. Esperar a que termine la sincronización de Gradle (descarga ML Kit).

2. **Generar los certificados del backend** y llevarlos a la app. En **Git Bash**:
   ```bash
   cd backend
   ./generar_certificado.sh --actualizar-app
   ```
   Crea una autoridad de laboratorio y dos certificados con sus claves privadas (que `.gitignore` deja fuera), copia la autoridad a la variante de depuración y escribe los dos resúmenes nuevos en los `<pin>` de las dos `network_security_config.xml`. **No subáis esos cambios**: con `git restore app/src/*/res` se vuelve a los del grupo.

3. **Arrancar el backend en HTTPS** (PowerShell, en `backend/`):
   ```powershell
   $env:PUERTO=8443; $env:CERT="cert.pem"; $env:CLAVE="clave.pem"; py servidor_fidelia.py
   ```
   Debe decir `MODO TLS` y `... /api/canjes y /api/tiques`. En Linux o macOS: `PUERTO=8443 CERT=cert.pem CLAVE=clave.pem python3 servidor_fidelia.py`.

4. **Preparar el emulador**: imagen con API 33 o superior, **PIN y una huella registrada** (Ajustes → Seguridad). Sin bloqueo de pantalla la sesión no se puede guardar cifrada.

5. **Ejecutar la app** con ▶ (variante de depuración). En Android 17 pide **«Dispositivos cercanos / red local»**: hay que permitirlo, o la conexión al backend da *timeout*.

6. **Entrar** con `ana` / `Practica2024` (también `luis` / `Practica2024` y `admin` / `Administrador`). Para la huella del emulador: `adb -e emu finger touch 1`.

7. **Probar los tiques.** Primero hay que meter las fotos de `imgs/` en el emulador. Arrastrarlas sobre la ventana a veces no funciona y el selector de fotos no las ve; lo fiable es `adb` (PowerShell, con el emulador arrancado y desde la raíz del proyecto):
   ```powershell
   adb push imgs\ticket1.jpeg /sdcard/Pictures/
   adb push imgs\ticket2.jpeg /sdcard/Pictures/
   adb push imgs\ticket3_editada.jpeg /sdcard/Pictures/
   ```
   Y avisar a Android de que hay fotos nuevas para que el selector las muestre:
   ```powershell
   adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/ticket1.jpeg
   adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/ticket2.jpeg
   adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/ticket3_editada.jpeg
   ```
   Si el selector sigue vacío, `adb reboot` fuerza un reescaneo completo. Después, en la app: **«Subir tique desde la galería»**, elegir la foto, ir a **Mis tiques** y **Enviar**. Resultado esperado con `ana` (1500 pts): `ticket1` **+25**, `ticket2` **+53**, `ticket3_editada` **«No se pudo leer: el total no cuadra con la suma de los artículos»**. Enviar dos veces el mismo tique: **«Este tique ya se ha usado»**.

La variante de **publicación** no confía en la autoridad de laboratorio (sólo en las del sistema) y necesita la clave de firma del grupo, que no está en el repositorio: el APK firmado y las claves del backend con las que funciona van en el paquete de entrega, con su [nota de puesta en marcha](docs/puesta_en_marcha.md).

Versiones usadas: Kotlin 2.2.10, AGP 9.4.1, KSP 2.2.10-2.0.2, ML Kit text-recognition 16.0.1 y barcode-scanning 17.3.0.

### Si algo no funciona (emulador)

- **`SDK location not found` al dar a Run o al sincronizar**: falta `local.properties`, que está en `.gitignore` y por eso no viene en el clon (Android Studio suele regenerarlo, pero a veces no). Crearlo en la raíz del proyecto apuntando a tu SDK. En PowerShell: `$sdk = "$env:LOCALAPPDATA\Android\Sdk" -replace '\\','/'; "sdk.dir=$sdk" | Set-Content C:\Dev\Fidelia\local.properties -Encoding ascii` (si tu SDK está en otra ruta, pon la tuya; la ves en File → Settings → Languages & Frameworks → Android SDK). Luego **File → Sync Project with Gradle Files**. No se sube: está ignorado.
- **`Failed to connect to /10.0.2.2:8081`**: al emulador le quedó el proxy de mitmproxy de la P3.2. `adb shell settings put global http_proxy :0`
- **`SocketTimeoutException` hacia `10.0.2.2:8443` con el backend arrancado** (Android 17): falta el permiso de red local. Concederlo en el diálogo o con `adb shell pm grant es.uma.seguridad.puntoseguro android.permission.ACCESS_LOCAL_NETWORK`. Se pierde al desinstalar.
- **`Pin verification failed`**: los certificados del backend no son los anclados en la app. Repetir el paso 2 y recompilar.
- **«La sesión ha caducado» o «Saldo no disponible» tras reiniciar el backend**: las sesiones viven en memoria. Salir y volver a entrar.
- **El selector de fotos sale vacío**: tiene su propia caché. Reiniciar el emulador (`adb reboot`).
- **El backend deja de responder**: comprobar que sólo hay un proceso en el puerto (`netstat -ano | findstr :8443`).

## Backend

En `backend/` hay dos ficheros:

- `servidor.py`: el backend común de la asignatura, **sin modificar**. Contiene debilidades intencionadas (contraseñas en claro, token `base64(usuario:hora)`, `/api/elementos/{id}` sin comprobar propietario, `/api/admin/usuarios` sin comprobar rol y mensajes de login que distinguen «usuario inexistente» de «contraseña incorrecta»). **No se usa suelto**: Fidelia arranca siempre `servidor_fidelia.py`, que lo importa y corrige esas debilidades sin tocar el fichero.
- `servidor_fidelia.py`: **amplía** el común sin tocarlo y añade `GET /api/saldo`, `GET /api/catalogo`, `GET /api/canjes`, `POST /api/canjes` y `POST /api/tiques`. El servidor decide siempre: comprueba el saldo antes de canjear, genera los códigos y, en los tiques, aplica una huella de un solo uso por tique (global), un máximo de 200 € por tique y 3 tiques por usuario y día. Vacía el historial de ejemplo del común: en él aparecen los tiques aceptados. Guarda saldos, canjes, tiques usados y movimientos en `estado_fidelia.json` (fuera de git; para empezar de cero, borrarlo y reiniciar). **Sustituye además la autenticación y autorización del común**: token aleatorio de 256 bits con caducidad (8 h), login con la misma respuesta exista o no el usuario, `/api/admin/usuarios` sólo para el rol administrador, `/api/elementos/{id}` sólo para los movimientos propios y `POST /api/elementos` desactivado (los movimientos sólo los crea el servidor al aceptar un tique). Las sesiones viven en memoria: al reiniciar el servidor hay que volver a entrar.

Los usuarios y contraseñas son de prueba. No debe usarse fuera del aula.

## Estado actual de la aplicación

Versión consolidada del **Bloque III** (P3.1, P3.2 y P3.3):

- **Funcionalidad:** acceso con usuario y contraseña, saldo, historial de movimientos, canje de puntos por códigos, enlace profundo `fidelia://detalle/{id}` y **tiques de compra que suman puntos**: se fotografían o se eligen de la galería, se leen en el móvil con ML Kit (código de barras o QR de VeriFactu, CIF, fecha, total cotejado con la suma de los artículos) y el servidor abona el 5 %.
- **Datos en reposo (P3.1):** sesión cifrada (AES-256-GCM) con una clave del almacén del sistema que exige huella (`ui/PuertaBiometrica.kt`); códigos canjeables cifrados en Room con una segunda clave.
- **Datos en tránsito (P3.2):** HTTPS obligatorio y anclaje de clave pública con recambio y caducidad. Las excepciones de laboratorio sólo existen en la variante de depuración (`app/src/debug/res/`).
- **Endurecimiento (P3.3):** firma de publicación con la clave del grupo, copias de seguridad cerradas, `FLAG_SECURE` en detalle, canjes y tiques, registros sólo en depuración, R8 activo y detección de instrumentación.

Todo está explicado, con lo que queda fuera, en el [documento de diseño de seguridad](docs/documento_diseno_seguridad.md).

### Construir la variante de publicación (custodio de la clave)

1. Copiar `claves.properties.ejemplo` como `claves.properties` en la raíz y poner la contraseña del almacén del grupo (`claves-grupo.jks`, también en la raíz). Ninguno de los dos va a git.
2. `.\gradlew.bat assembleRelease` y comprobar la firma con `apksigner verify --print-certs -v app\build\outputs\apk\release\app-release.apk`.

Sin esos dos ficheros el proyecto compila igual en depuración.

## Inventario de datos sensibles

Columna de protección completada en P3.1 (dato en reposo) y ampliada en P3.2 y P3.3.

| Dato | Dónde está | Control aplicado | Contra quién protege | Qué queda fuera |
|---|---|---|---|---|
| Token de sesión | `shared_prefs/sesion.xml` | Cifrado AES-256-GCM con `clave_sesion` del almacén, que exige huella y se invalida con una huella nueva | Ladrón con el terminal; extracción del fichero; incluso privilegios totales sin la persona | En memoria mientras la sesión está abierta; el nombre del fichero y del campo siguen visibles |
| Token de sesión | logcat | Retirado el `Log.d` del objeto; interceptor sólo en depuración y en `BASIC` | Quien lee el registro (adb, informes de errores) | — |
| Token de sesión | Tráfico | HTTPS con anclaje | Atacante de red | Aleatorio de 256 bits y con caducidad: `servidor_fidelia.py` reemplaza el token predecible del común |
| Usuario y contraseña | Tráfico y logcat | HTTPS con anclaje; sin cuerpos en el registro | Atacante de red; quien lee el registro | Visibles con instrumentación del proceso |
| Nombre de usuario | `sesion.xml` y columna `propietario` | Cifrado dentro del paquete de sesión; en la base de datos, en claro | Extracción de `sesion.xml` | Columna `propietario` legible en la base de datos |
| Historial de movimientos | `databases/appbase.db` | Excluido de copia en la nube y transferencia; borrado al cerrar sesión | Copias de seguridad | **Sin cifrar** en el dispositivo (riesgo asumido R4) |
| Historial de movimientos | Tráfico | HTTPS con anclaje | Atacante de red | El servidor sólo entrega los movimientos del titular del token (R1, corregido) |
| Saldo de puntos | Tráfico | HTTPS con anclaje | Atacante de red | En pantalla |
| Códigos canjeables | Tabla `canjes` de `appbase.db` | Columna `codigoCifrado` con AES-256-GCM y `clave_canjes`; excluida de copias; `FLAG_SECURE` en la pantalla de canjes | Extracción del fichero y copias; vista de recientes y capturas | La clave no exige huella: con control del proceso se descifran (R5) |
| Códigos canjeables | Tráfico | HTTPS con anclaje | Atacante de red | — |
| Fotos de los tiques | `files/tiques/*.jpg` | Excluidas de copia y transferencia; borradas al cerrar sesión | Copias de seguridad | **Sin cifrar** en el dispositivo (R4) |
| Datos personales (DNI, correo) | Tráfico de `/api/perfil` | HTTPS con anclaje. La aplicación no los guarda ni los muestra | Atacante de red | — |

## Reconocimiento de una aplicación real

Aplicación analizada: **Google Fotos** (`com.google.android.apps.photos`, versión 7.99.0).
El emulador no permitía iniciar sesión en Google Play, así que no pudimos instalar una aplicación de fidelización. Como permite el enunciado, analizamos una aplicación del sistema ya instalada. Elegimos esta porque, como Fidelia, usa la cámara y maneja imágenes del usuario.

| Qué mirar | Con qué | Observación |
|---|---|---|
| Permisos declarados | `aapt2 dump permissions` | Declara 57 permisos. Muchos son peligrosos y se piden en ejecución: cámara, micrófono, ubicación precisa y aproximada, contactos, calendario (lectura y escritura), estado del teléfono, cuentas y multimedia (`READ_MEDIA_*`, `ACCESS_MEDIA_LOCATION`). Otros, como `MANAGE_MEDIA`, `WRITE_MEDIA_STORAGE` o `WRITE_SETTINGS`, solo se conceden porque es una aplicación preinstalada del sistema. Además define dos permisos propios: `C2D_MESSAGE` y `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` |
| Componentes exportados | `apktool` + lectura del manifiesto | **120** componentes con `exported="true"`, entre Activities, *activity-alias*, *receivers* y *services*. Entre ellos hay Activities de enlace profundo (`ArchivedPhotosDeepLinkActivity`), diálogos como `PermanentDeleteConfirmationActivity` y varios servicios de copia de seguridad expuestos por gRPC (`PhotosBackupGrpcService`, `PhotosBackupApiService`) |
| Esquemas de firma | `apksigner verify --print-certs` | Se verifican v3 y v3.1; v1, v2 y v4 no. Hay **dos firmantes**: un certificado antiguo (`CN=Unknown, O=Google, Inc`) para Android 7.0–12L (SDK 24–32) y uno nuevo (`CN=Android, O=Google Inc.`) para Android 13 en adelante (SDK 33+). Es una **rotación de clave** mediante v3.1. Incluye también un *Source Stamp*, que identifica la tienda de origen |
| minSdk y targetSdk | `aapt2 dump badging` | minSdk 32 (Android 12L) y targetSdk 37, compilada contra el SDK 37 |
| Número de piezas instaladas | `adb shell pm path` | 4 piezas: `base.apk` y tres *splits* de configuración, uno de idioma (`en`), otro de arquitectura (`x86_64`) y otro de densidad de pantalla (`xxhdpi`) |

**Notas**
- **¿Algún permiso difícil de justificar?** Para una galería de fotos cuesta justificar la **lectura y escritura del calendario**, el **estado del teléfono** (`READ_PHONE_STATE`) y la **superposición sobre otras aplicaciones** (`SYSTEM_ALERT_WINDOW`). La ubicación y los contactos se explican por funciones concretas, como ver las fotos en el mapa o compartirlas con otras personas, pero amplían mucho lo que la aplicación puede saber del usuario. Fidelia hace lo contrario: un solo permiso peligroso (la cámara), pedido en contexto y con `required="false"`.
- **¿Cuántos componentes exportados?** **120**, frente a la única Activity exportada de Fidelia. Cada uno es una puerta de entrada que otra aplicación puede invocar. Que un componente esté exportado no significa que esté desprotegido, porque muchos estarán protegidos con `android:permission`, pero cada uno hay que revisarlo. Es justo lo que hará el grupo auditor en el Bloque IV con nuestra aplicación.
- **Algo que aplicar a nuestro proyecto:** la rotación de clave con v3.1 permite cambiar la clave de firma sin que las actualizaciones dejen de instalarse. Lo tendremos en cuenta en el Bloque III.

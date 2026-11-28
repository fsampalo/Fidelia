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

## Cómo compilar y ejecutar

1. Clonar el repositorio y abrir la carpeta raíz en Android Studio (**File → Open**). Esperar a que termine la sincronización de Gradle.
2. Arrancar el backend de Fidelia, que está en la carpeta `backend/` (sólo necesita Python 3, sin dependencias):
   ```
   cd backend
   python servidor_fidelia.py
   ```
   Así arranca en HTTP (8080), que la aplicación ya no acepta. Para usarla, arrancarlo en modo TLS como se explica en «Arrancar en modo TLS».
3. Ejecutar la aplicación en un emulador con el botón ▶ de Android Studio.
4. Entrar con `ana` / `Practica2024`. Otros usuarios de prueba: `luis` / `Practica2024` y `admin` / `Administrador`.

Desde el Bloque III la aplicación sólo habla HTTPS con `https://10.0.2.2:8443/` (10.0.2.2 es el ordenador visto desde el emulador): ver «Arrancar en modo TLS» más abajo. El emulador necesita PIN y una huella registrada para guardar la sesión cifrada.

Versiones usadas: Kotlin 2.2.10, AGP 9.4.1, KSP 2.2.10-2.0.2.

### Sobre el backend

En `backend/` hay dos ficheros:

- `servidor.py`: el backend común de la asignatura, **sin modificar**. Sirve por HTTP sin cifrar y tiene debilidades intencionadas (contraseñas en claro, tokens predecibles, sin comprobación de propietario), que son material de estudio para los Bloques III y IV.
- `servidor_fidelia.py`: **amplía** el común sin tocarlo. Lo importa y añade las rutas del dominio: `GET /api/saldo`, `GET /api/catalogo`, `GET /api/canjes` y `POST /api/canjes`. Todas las rutas del común siguen igual, y admite el mismo modo TLS (`CERT` y `CLAVE`) para la P3.2.

La app funciona con cualquiera de los dos; con `servidor.py` el saldo y el canje aparecen como no disponibles. Los usuarios y contraseñas son de prueba, no credenciales reales. No debe usarse fuera del aula.

## Estado actual de la aplicación

Versión consolidada del **Bloque III** (P3.1, P3.2 y P3.3). Sobre la funcionalidad del Bloque II (acceso, saldo, historial, canje de códigos, enlace profundo `fidelia://detalle/{id}` y escaneo de tiques):

- **Datos en reposo (P3.1):** la sesión se guarda cifrada (AES-256-GCM) con una clave del almacén del sistema que exige huella; al abrir la aplicación se pide desbloquearla (`ui/PuertaBiometrica.kt`). Los códigos canjeables se guardan cifrados en Room con una segunda clave. Sin registros sensibles en logcat.
- **Datos en tránsito (P3.2):** HTTPS obligatorio (`res/xml/network_security_config.xml`), anclaje de clave pública con recambio y caducidad. Las excepciones de laboratorio (autoridad del laboratorio y almacén del usuario) sólo existen en la variante de depuración (`app/src/debug/res/`); el release confía sólo en autoridades del sistema.
- **Endurecimiento (P3.3):** firma de publicación con la clave del grupo, copias de seguridad cerradas, `FLAG_SECURE` sólo en detalle y canjes, registros sólo en depuración, R8 activo para toda la aplicación y detección de instrumentación.

Todo está explicado, con lo que queda fuera, en el [documento de diseño de seguridad](docs/documento_diseno_seguridad.md). La [nota de puesta en marcha](docs/puesta_en_marcha.md) es la que recibe el grupo auditor.

### Arrancar en modo TLS

Los certificados del backend se generan **una vez** con `backend/generar_certificado.sh` (desde Git Bash, no PowerShell). La autoridad (`ca.pem`) ya está copiada en `app/src/debug/res/raw/cert_laboratorio.pem` (sólo depuración) y los dos resúmenes en las dos configuraciones de red (`src/main` y `src/debug`). Para probar la variante de **publicación** hay que instalar `ca.pem` como autoridad del sistema en el emulador: ver [docs/puesta_en_marcha.md](docs/puesta_en_marcha.md), apartado 2. Las claves privadas (`*clave*.pem`) no están en git: pedídselas al responsable del servidor.

```
cd backend
$env:PUERTO=8443; $env:CERT="cert.pem"; $env:CLAVE="clave.pem"; py servidor_fidelia.py
```

La aplicación apunta a `https://10.0.2.2:8443/`. **Si se regeneran los certificados, hay que actualizar los dos `<pin>`** de los dos `network_security_config.xml` (procedimiento de rotación, apartado 3.3 del documento de diseño).

### Construir la variante de publicación

1. Copiar `claves.properties.ejemplo` como `claves.properties` en la raíz y poner la contraseña del almacén del grupo (`claves-grupo.jks`, también en la raíz). Ninguno de los dos va a git.
2. `.\gradlew.bat assembleRelease` y comprobar la firma con `apksigner verify --print-certs -v appuild\outputspk
eleasepp-release.apk`.

Sin esos dos ficheros el proyecto compila igual en depuración.

## Inventario de datos sensibles

Columna de protección completada en P3.1 (dato en reposo) y ampliada en P3.2 y P3.3.

| Dato | Dónde está | Control aplicado | Contra quién protege | Qué queda fuera |
|---|---|---|---|---|
| Token de sesión | `shared_prefs/sesion.xml` | Cifrado AES-256-GCM con `clave_sesion` del almacén, que exige huella y se invalida con una huella nueva | Ladrón con el terminal; extracción del fichero; incluso privilegios totales sin la persona | En memoria mientras la sesión está abierta; el nombre del fichero y del campo siguen visibles |
| Token de sesión | logcat | Retirado el `Log.d` del objeto; interceptor sólo en depuración y en `BASIC` | Quien lee el registro (adb, informes de errores) | — |
| Token de sesión | Tráfico | HTTPS con anclaje | Atacante de red | Es predecible (`base64(usuario:hora)`): problema del servidor |
| Usuario y contraseña | Tráfico y logcat | HTTPS con anclaje; sin cuerpos en el registro | Atacante de red; quien lee el registro | Visibles con instrumentación del proceso |
| Nombre de usuario | `sesion.xml` y columna `propietario` | Cifrado dentro del paquete de sesión; en la base de datos, en claro | Extracción de `sesion.xml` | Columna `propietario` legible en la base de datos |
| Historial de movimientos | `databases/appbase.db` | Excluido de copia en la nube y transferencia; borrado al cerrar sesión | Copias de seguridad | **Sin cifrar** en el dispositivo (riesgo asumido R4) |
| Historial de movimientos | Tráfico | HTTPS con anclaje | Atacante de red | El servidor entrega movimientos ajenos (R1) |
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

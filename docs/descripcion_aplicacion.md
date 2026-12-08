# Descripción de la aplicación · Fidelia

**Grupo C** · Seguridad en Entornos Móviles · Bloque III

Fernando Sampalo Gómez · Pablo Anguita Pérez · Eric García Pedrosa · Pablo Rodríguez Gómez

Paquete `es.uma.seguridad.puntoseguro` · minSdk 26 (Android 8.0) · targetSdk 37 · versión 1.0

> Este documento da al grupo auditor la visión de conjunto de Fidelia: qué hace, cómo está construida y cómo funciona por dentro. Las decisiones de seguridad, con lo que protegen y lo que dejan fuera, están en el [documento de diseño de seguridad](documento_diseno_seguridad.md); la instalación, en la [nota de puesta en marcha](puesta_en_marcha.md).

---

## 1. Qué es y qué hace

Fidelia es una **cartera de puntos de fidelización** para móvil Android: la tarjeta de puntos de un comercio, pero en el teléfono. El usuario entra con su cuenta y, a partir de ahí:

- **Consulta su saldo** de puntos y su **historial de movimientos**, y abre el detalle de cualquiera.
- **Suma puntos enviando tiques de compra**: los fotografía con la cámara o los elige de la galería; la aplicación los lee **en el propio móvil** (ML Kit) y envía lo leído al servidor, que abona el **5 %** de lo pagado (1 punto = 1 céntimo).
- **Canjea puntos por códigos de descuento** de un solo uso (`FID-XXXX-XXXX-XXXX`), que se guardan en la aplicación.

El activo más delicado son los **códigos canjeables**, porque equivalen a dinero: quien obtiene uno lo gasta sin ser el titular. Detrás van el token de sesión, las credenciales, el historial de compras y las fotos de los tiques.

## 2. Características

| Característica | Detalle |
|---|---|
| Interfaz | Jetpack **Compose**, un único `Activity` (`MainActivity`, `FragmentActivity`) |
| Navegación | **Navigation Compose**, con enlace profundo `fidelia://detalle/{id}` |
| Sesión | Guardada **cifrada** (AES-256-GCM); se reabre con **huella** (`BiometricPrompt`) |
| Datos locales | **Room** (SQLite) para historial y códigos; códigos **cifrados** en la base de datos |
| Red | **Retrofit** + **OkHttp** + **kotlinx.serialization**, sólo **HTTPS** con anclaje de clave pública |
| Lectura de tiques | **ML Kit** incluido en la app (texto + código de barras), sin conexión |
| Cámara/galería | `TakePicture` con `FileProvider`; selector de fotos del sistema (`PickVisualMedia`) |
| Endurecimiento | R8 (reducción + ofuscación), copias desactivadas, `FLAG_SECURE` en pantallas sensibles, detección de instrumentación |

## 3. Arquitectura

### 3.1 Capas de la aplicación

La aplicación sigue una arquitectura por capas: la interfaz no sabe de dónde salen los datos.

```
  UI (Jetpack Compose)                  ← Navegacion.kt, Pantalla*.kt, PuertaBiometrica, VentanaSegura
        │  observa estado (StateFlow)
        ▼
  VistaModelo (ViewModel)               ← estado de cada pantalla; lanza trabajo en viewModelScope
        │  llama a funciones suspend
        ▼
  Repositorio                           ← ÚNICA puerta a los datos; decide red o copia local
        ├── ApiServicio (Retrofit/OkHttp)   → backend HTTPS con anclaje
        ├── BaseDatos (Room)                → historial y códigos (códigos cifrados)
        ├── SesionLocal                     → token+usuario, cifrados y tras huella
        ├── AlmacenTiques                   → fotos de tiques y su estado
        ├── LectorTiques (ML Kit)           → lee código, CIF, fecha y total del tique
        └── Cripto                          → AES-256-GCM con claves del almacén del sistema
```

### 3.2 Módulos y responsabilidades

**Interfaz (`ui/`)**
- `Navegacion.kt`: grafo de navegación (`login`, `lista`, `detalle/{id}`, `canjes`, `tiques`) y el enlace profundo.
- `PantallaLogin`, `PantallaLista`, `PantallaDetalle`, `PantallaCanjes`, `PantallaTiques`: las cinco pantallas.
- `PuertaBiometrica.kt`: envuelve la navegación; mientras la sesión guardada está bloqueada, **no se compone ninguna pantalla con datos**. Pide la huella y entrega al `Cipher` descifrado.
- `VentanaSegura.kt`: aplica `FLAG_SECURE` sólo en las pantallas con datos sensibles (detalle, canjes, «Mis tiques»), para que no salgan en la vista de recientes ni en capturas.
- `Marca.kt`, `theme/`: identidad visual.

**Estado (`VistaModelo.kt`)**
Expone el estado de cada pantalla como `StateFlow` y lanza el trabajo en `viewModelScope` (concurrencia estructurada: si la pantalla desaparece, el trabajo se cancela).

**Datos (`datos/`)**
- `Repositorio.kt`: orquesta todo. Todas las operaciones van en `withContext(Dispatchers.IO)`. Si la red falla, recurre a la copia local de Room.
- `ApiServicio.kt`: interfaz Retrofit y construcción del `OkHttpClient`. El interceptor de registro **sólo existe en depuración** (`BuildConfig.DEBUG`). El anclaje de certificados lo aplica la plataforma vía `network_security_config.xml`.
- `BaseDatos.kt`: Room, versión 3, entidades `MovimientoEntidad` (tabla `elementos`) y `CanjeEntidad` (tabla `canjes`, con el código cifrado). Migración destructiva, para eliminar los códigos en claro de la versión del Bloque II.
- `SesionLocal.kt`: guarda token y usuario. En memoria hasta pasar la puerta biométrica; después, cifrados con `clave_sesion` en `shared_prefs`. Se borran al cerrar sesión.
- `Cripto.kt`: dos claves del `AndroidKeyStore`. `clave_sesion` (AES-256-GCM) **exige autenticación** en cada uso y se invalida con una huella nueva; `clave_canjes` cifra los códigos sin exigir huella (se leen desde corrutinas sin pantalla). Nonce aleatorio del sistema en cada cifrado; etiqueta AEAD de 128 bits.
- `AlmacenTiques.kt`: guarda las fotos de los tiques (`files/tiques/`) y un `.json` por foto con lo leído y su estado. Importa de la galería con tope de tamaño y comprobación de imagen.
- `LectorTiques.kt`: lee el tique con ML Kit. Saca el identificador (QR de VeriFactu si lo hay, si no el código de barras), el CIF, la fecha y el total, y comprueba que el total cuadre con la suma de los artículos. Corrige la inclinación de la foto antes de agrupar las filas.
- `Registro.kt`: registro que **sólo escribe en depuración**. Sustituye a `Log` en toda la aplicación.
- `Resiliencia.kt`: medida de resiliencia (detección de instrumentación). Sólo registra, no bloquea.

**Modelo (`modelo/Modelo.kt`)**
Tipos de datos y DTOs (`Movimiento`, `Canje`, `Recompensa`, `RegistroTique`, `PeticionTique`…), el envoltorio de estado `EstadoUi` y los resultados de operación.

### 3.3 El backend

En `backend/` hay dos ficheros:

- **`servidor.py`** — el backend común de la asignatura, **sin modificar**. Tiene debilidades intencionadas (contraseñas en claro, token predecible, rutas sin comprobación de propiedad), material de estudio del Bloque IV.
- **`servidor_fidelia.py`** — **amplía** el común sin tocarlo (lo importa) y añade el dominio de Fidelia. **Además sustituye la autenticación y la autorización del común**, que no se deben usar tal cual:
  - **Token aleatorio** (`secrets`, 256 bits) **con caducidad** (8 h), en lugar de `base64(usuario:hora)`.
  - **Login sin enumeración**: misma respuesta (401) exista o no el usuario, con comparación en tiempo constante.
  - **`GET /api/elementos/{id}`**: sólo devuelve movimientos del **propio** usuario.
  - **`GET /api/admin/usuarios`**: exige rol administrador.
  - **`POST /api/elementos`**: desactivado (los movimientos los crea sólo el servidor al aceptar un tique).
  - Tope de tamaño en los cuerpos de `login` y `canjes` (evita agotar memoria).

**Rutas** (todas exigen `Authorization: Bearer <token>` salvo `login` y `salud`):

| Ruta | Qué hace |
|---|---|
| `POST /api/login` | Autentica y entrega un token aleatorio |
| `GET /api/saldo` | Saldo de puntos del usuario |
| `GET /api/elementos` · `/api/elementos/{id}` | Historial de movimientos y su detalle (propiedad comprobada) |
| `GET /api/catalogo` | Recompensas canjeables |
| `GET /api/canjes` · `POST /api/canjes` | Códigos del usuario y canje de una recompensa |
| `POST /api/tiques` | Recibe un tique leído en el móvil y abona el 5 % |
| `GET /api/perfil` | Datos personales (la app no los guarda) |

El servidor es siempre quien decide: comprueba el saldo antes de canjear, genera los códigos con `secrets`, y en los tiques aplica una **huella SHA-256 de un solo uso** por tique (global), un máximo de **200 € por tique** y **3 tiques por usuario y día**. El estado (saldos, canjes, tiques usados, movimientos) se guarda en `estado_fidelia.json` para sobrevivir a un reinicio.

## 4. Funcionamiento: los recorridos principales

**Acceso y desbloqueo.** Al abrir, si hay sesión guardada, `PuertaBiometrica` pide la huella y descifra el token con `clave_sesion`; sin huella no se compone ninguna pantalla con datos. Si no hay sesión, se entra con usuario y contraseña (`POST /api/login`), y al confirmar con la huella la sesión se guarda cifrada.

**Saldo e historial.** `cargarSaldo` y `cargarElementos` piden `GET /api/saldo` y `GET /api/elementos`; el historial se cachea en Room (por si falla la red) y se marca con su propietario. El detalle se abre por pantalla o por el enlace profundo `fidelia://detalle/{id}` (el argumento se valida como entero y siempre pasa por la puerta biométrica).

**Canje.** `PantallaCanjes` muestra el catálogo; al canjear, `POST /api/canjes` descuenta el saldo **en el servidor** (bajo bloqueo) y devuelve el código, que se guarda cifrado en Room.

**Tiques (recorrido completo).**
1. El usuario fotografía el tique (`TakePicture`, a resolución completa vía `FileProvider`) o lo elige de la galería.
2. `LectorTiques` lo lee en el móvil: identificador, CIF, fecha y total, cotejando el total con la suma de los artículos. El resultado queda como *Pendiente*, *No se pudo leer*, *Aceptado* o *Rechazado* en «Mis tiques».
3. Al pulsar **Enviar**, `POST /api/tiques` manda lo leído y una foto reducida. El servidor comprueba que el tique no se haya usado nunca (huella global), aplica los topes y abona el 5 %.
4. El tique aceptado aparece además como un **movimiento** en el historial.

## 5. Variantes de compilación

- **Depuración (`debug`)**: confía también en la autoridad de laboratorio y en los certificados de usuario (`debug-overrides`, sólo en `src/debug`), para poder interceptar y depurar. Lleva el interceptor de registro.
- **Publicación (`release`)**: firmada con la clave del grupo, R8 activo, **sólo confía en autoridades del sistema** más el anclaje de clave pública. Sin registros. Es el artefacto que se entrega.

# Fidelia · Puntos por tiques de compra

Registro completo de los cambios que añaden a Fidelia la opción de **sumar puntos enviando tiques de compra**: se fotografían con la cámara o se suben desde la galería, se leen en el propio móvil y el servidor devuelve un **5 % de lo pagado en puntos**, sin aceptar nunca el mismo tique dos veces.

Este documento está pensado para **volver a aplicar los cambios** sobre una versión anterior del proyecto, a mano o con ayuda de una IA. Las secciones 1 a 7 explican qué se hizo y por qué. Los **anexos A y B** contienen el código exacto: los ficheros nuevos completos y el diff de cada fichero modificado.

---

## 0. Instrucciones para quien aplique estos cambios (persona o IA)

1. **Versión de partida:** el commit `5c3c97a` ("Update README.md") de la rama `main`, que es la versión del Bloque II (etiqueta `v1.0-bloque2`). Todos los diffs del anexo B están hechos contra ese commit.
2. **Si el proyecto está exactamente en ese commit**, lo más fiable es aplicar el anexo B como parche:
   - copiar el bloque del anexo B (sin las líneas ```` ```diff ```` ni ```` ``` ````) a un fichero `tiques.patch` en la raíz del proyecto;
   - ejecutar `git apply --check tiques.patch` y, si no da error, `git apply tiques.patch`;
   - crear los tres ficheros nuevos del anexo A con su contenido exacto.
3. **Si el proyecto es otra versión** (por ejemplo, con P3.1 o P3.2 ya aplicadas), el parche puede no encajar. En ese caso:
   - aplicar los cambios **en el orden de la sección 3**, fichero por fichero;
   - usar el anexo B como referencia de qué líneas añadir, quitar o cambiar, buscando el código por su contenido y no por el número de línea;
   - respetar lo que tenga la otra versión (por ejemplo, si `ApiServicio.kt` ya usa HTTPS o `Registro` en lugar de `Log`, se mantiene y solo se añade lo de los tiques);
   - **no copiar `Repositorio.kt` ni `PantallaLista.kt` enteros** del anexo: llevan código de otras funciones que en otra versión puede ser distinto.
4. **Nombre de paquete:** el código usa `es.uma.seguridad.puntoseguro`. Si el proyecto usa otro, cambiar la primera línea `package ...` y los `import es.uma.seguridad.puntoseguro...` de los ficheros nuevos.
5. **Comprobar al final** con las pruebas de la sección 5. Si algo no da el resultado esperado, mirar la sección 6.

---

## 1. Qué hace la funcionalidad

1. El usuario **fotografía el tique** con la cámara (botón "Escanear tique de compra") o **lo elige de la galería** (botón "Subir tique desde la galería").
2. La app **lee el tique en el móvil** con ML Kit de Google, en su versión incluida en la app (gratis, sin conexión, sin Google Play y sin coste en el servidor). Saca:
   - el **identificador del tique**: el QR tributario de VeriFactu si lo hay y, si no, el código de barras;
   - el **CIF/NIF** del comercio;
   - la **fecha**;
   - el **TOTAL pagado**, que tiene que cuadrar con la suma de los artículos y, si hay QR de VeriFactu, con el importe del QR.
3. El tique queda guardado en el móvil con su estado: **Pendiente**, **No se pudo leer**, **Aceptado** o **Rechazado**. Se ve en la pantalla nueva **"Mis tiques"**.
4. Al pulsar **Enviar**, la app manda al servidor lo leído y la foto reducida (`POST /api/tiques`).
5. El servidor comprueba que el tique **no se haya usado nunca** (por ningún usuario), aplica unos **topes antifraude** y suma `floor(céntimos × 5 / 100)` puntos.

---

## 2. Decisiones de diseño (y por qué)

| Decisión | Valor | Motivo |
|---|---|---|
| Puntos | 5 % de lo pagado, **redondeando hacia abajo** | En el catálogo, 500 puntos = 5 €, así que 1 punto = 1 céntimo. Ejemplos: 0,96 € → 4,8 → **4 puntos**; 5,00 € → **25 puntos**; 40 € → 200 puntos. |
| Dónde se lee el tique | **En el móvil**, con ML Kit incluido en la app | 0 € y nada de cómputo en el servidor. |
| ML Kit "incluido" (bundled) | `com.google.mlkit:text-recognition:16.0.1` y `com.google.mlkit:barcode-scanning:17.3.0` | Funciona sin Google Play y sin conexión. Inconveniente: el APK crece mucho (sección 6). |
| Cómo se detecta el total | Reglas sobre el texto, sin IA | Se busca la fila con `TOTAL` (descartando SUBTOTAL, IVA, BASE, ENTREGADO, CAMBIO...) y se coge su importe más a la derecha. |
| Validación del total | Debe cuadrar con la suma de artículos (±1 céntimo) y, si hay QR de VeriFactu, con su importe | Evita confundir el total con otro importe y descarta lecturas malas. |
| El usuario **no** puede escribir ni corregir el total | — | Si pudiera escribirlo, el sistema no serviría para nada. Si la lectura está mal, se repite la foto. |
| Tiques sin código | Se rechazan | Sin código no hay forma fiable de evitar que se use dos veces. |
| Identificador del tique | QR VeriFactu → `VERIFACTU:<NIF>:<numserie>`; si no hay, el código de barras | El QR es oficial y lleva NIF + número de factura. Se prefiere siempre para que dos fotos del mismo tique den el mismo identificador. |
| Huella antiduplicados (servidor) | `SHA-256` del identificador normalizado (mayúsculas, solo letras y cifras), **global para todos los usuarios** | No incluye el total ni el CIF leídos: si una foto leyera un total distinto, una huella con el total dejaría pasar el tique dos veces. Ante la duda, el error va hacia el lado seguro. |
| Persistencia de huellas | `backend/tiques_usados.json` (escritura atómica) | Así no se olvidan al reiniciar el servidor. |
| Topes antifraude (servidor) | Máximo 200 € por tique, 3 tiques por usuario y día, antigüedad máxima 90 días, sin fechas futuras, foto JPEG de hasta 1,5 MB, petición de hasta unos 2 MB | El servidor no puede comprobar que el total sea real (lo lee la app), así que acota el daño. |
| Comercios adheridos | `COMERCIOS_ADHERIDOS = set()` → vacío = se acepta cualquiera | Para limitarlo, se rellena con CIF en mayúsculas. |
| Foto | A resolución completa con `TakePicture` + `FileProvider` | La miniatura anterior (`TakePicturePreview`, ~4 KB) no se podía leer. |
| Galería | Selector de fotos del sistema (`PickVisualMedia`), **sin permisos** | La app solo recibe la foto elegida. Se copia a la carpeta de la app porque el permiso de lectura es temporal. Se comprueba que sea una imagen y que pese menos de 20 MB. |
| Foto enviada al servidor | Reducida a 1600 px y JPEG ~80 % (≤ 1 MB) | Se guarda en `backend/tiques_recibidos/` como prueba para revisarla a mano. |
| Estado de cada tique en el móvil | Un `.json` junto a cada foto (`tique_<ms>.json`) | Más sencillo que añadir una tabla a Room y hacer una migración. |

---

## 3. Cambios, en el orden en que hay que aplicarlos

### 3.1 Backend · `backend/servidor_fidelia.py`
`servidor.py` (el backend común) **no se toca**.

1. **Imports nuevos:** `base64`, `binascii`, `datetime`, `hashlib`, `json`, `os`, `re`.
2. **Constantes nuevas** (después de `_lock = threading.Lock()`): `PORCENTAJE_PUNTOS = 5`, `TOTAL_MAXIMO_CENTIMOS = 20000`, `TIQUES_MAXIMOS_POR_DIA = 3`, `ANTIGUEDAD_MAXIMA_DIAS = 90`, `FOTO_MAXIMA_BYTES = 1_500_000`, `COMERCIOS_ADHERIDOS = set()`, las rutas `FICHERO_USADOS` y `CARPETA_FOTOS`, y el diccionario `TIQUES`.
3. **Funciones nuevas:**
   - `_cargar_usados()` / `_guardar_usados()`: leen y escriben el JSON de huellas (con fichero temporal y `os.replace`).
   - `huella_tique(codigo)`: SHA-256 del código normalizado.
   - `validar_tique(cuerpo, hoy)`: comprueba el código (≥ 8 letras o cifras, ≤ 64 caracteres), el CIF (≤ 16), los comercios adheridos, el total (entero, > 0, ≤ máximo, **no** booleano), la fecha (ISO, no futura, ≤ 90 días) y la foto (base64 válido, empieza por `FF D8`, ≤ 1,5 MB).
4. **Ruta nueva** en `do_POST`: `if ruta == "/api/tiques": return self._recibir_tique()`.
5. **Método `_recibir_tique`:**
   - Exige autenticación (401 si no la hay).
   - **Limita el tamaño antes de leer el cuerpo**, mirando `Content-Length` (413 si es demasiado grande).
   - Valida (422 con el motivo).
   - **Dentro de `_lock`**: si la huella ya está → 409 "Este tique ya se ha usado"; si el usuario ya ha enviado 3 tiques hoy → 429. Si no, apunta la huella, la guarda en el JSON, suma los puntos y registra el tique.
   - Guarda la foto como `tiques_recibidos/<primeros 32 caracteres de la huella>.jpg`.
   - Responde 201 con `{"puntos": N, "saldo": S}`.
6. Actualiza el docstring y el `print` de arranque para mencionar `/api/tiques`.

### 3.2 `.gitignore`
Se añaden `backend/tiques_usados.json`, `backend/tiques_usados.json.tmp` y `backend/tiques_recibidos/`: son datos de ejecución y fotos de tiques.

### 3.3 Dependencias
- `gradle/libs.versions.toml`:
  - en `[versions]`: `mlkitTexto = "16.0.1"` y `mlkitCodigos = "17.3.0"`;
  - en `[libraries]`: `mlkit-texto` y `mlkit-codigos`.
- `app/build.gradle.kts`: `implementation(libs.mlkit.texto)` e `implementation(libs.mlkit.codigos)`.

### 3.4 Manifiesto y `FileProvider`
- `AndroidManifest.xml`, dentro de `<application>`: un `<provider>` `androidx.core.content.FileProvider` con:
  - `authorities="${applicationId}.tiques"`;
  - `exported="false"` y `grantUriPermissions="true"`;
  - un `meta-data` que apunta a `@xml/rutas_tiques`.
- **Fichero nuevo** `app/src/main/res/xml/rutas_tiques.xml`: solo comparte `files/tiques/` (anexo A).
- No hace falta ningún permiso nuevo: `CAMERA` ya estaba, y el selector de fotos no necesita permisos.

### 3.5 Modelo · `modelo/Modelo.kt`
Se añaden al final:
- `enum class EstadoTique { ILEGIBLE, PENDIENTE, ACEPTADO, RECHAZADO }`, con `@Serializable`;
- `RegistroTique` (fichero, estado, codigo, cif, fecha, totalCentimos, puntos, motivo), con `@Serializable`;
- `PeticionTique` (codigo, cif, fecha, totalCentimos, foto);
- `RespuestaTique` (puntos, saldo);
- `RespuestaError` (error).

### 3.6 Lector · `datos/LectorTiques.kt` (fichero nuevo, anexo A)
- `leer(foto: File): LecturaTique`, que devuelve `Leido(codigo, cif, fecha, totalCentimos)` o `NoLeido(motivo)`.
- `InputImage.fromFilePath(...)`, que aplica la rotación EXIF.
- **Códigos:** `BarcodeScanning`. Si algún valor contiene `numserie=`, es un QR de VeriFactu: se leen `nif`, `numserie` e `importe` y el identificador es `VERIFACTU:<NIF>:<NUMSERIE>`. Si no, el primer código con ≥ 8 letras o cifras.
- **Texto:** `TextRecognition` (latín). Las líneas se **agrupan en filas** según su posición vertical (tolerancia: 0,6 × la altura) y se ordenan de izquierda a derecha, porque `TOTAL` y su importe suelen salir como líneas separadas.
- **Total:** filas con `\bTOTAL\b` que no contengan `SUBTOTAL|IVA|BASE|ENTREGAD|EFECTIVO|CAMBIO|DEVOL|AHORR|DESCUENTO|PUNTOS|ARTIC|UNIDAD` y que tengan algún importe. Si hay varias, se elige la de letra más grande y, a igualdad, la última. Se toma su último importe.
- **Comprobación con el QR:** si hay importe en el QR y no coincide con el total, se rechaza.
- **Artículos:**
  - empiezan después de la última fila de cabecera, detectada con raíces tolerantes al OCR: `IMPOR|INPOR|DESCR|CANTID|ARTIC|ARTÍC|CONCEPT|PRECIO`;
  - terminan en el desglose de impuestos (`\bBASE\b|IMPONIBLE|DESGLOSE|\bCUOTA\b|C\.\s?IVA`) o en la fila del TOTAL;
  - de cada fila se suma el importe más a la derecha, saltando las filas con `SUBTOTAL|\bIVA\b|BASE IMP`;
  - si no hay artículos, o la suma difiere del total en más de 1 céntimo, se rechaza.
- **Importes:** la regex acepta `0,96`, `12.50`, `1.234,56` y `-0,50`; el signo menos tiene que ir pegado al número. Corrige la `O` leída en lugar de un `0` dentro de los números.
- **CIF:** si va detrás de `CIF`/`NIF`, se toleran espacios y guiones dentro (el OCR lee `A830524 07`). Si no, se busca un patrón suelto de CIF, DNI o NIE.
- **Fecha:** la primera `dd/mm/aa(aa)` válida (también con `-` o `.`), devuelta en ISO.

### 3.7 Almacén · `datos/AlmacenTiques.kt` (se reescribe)
- `nuevaFoto()`: crea `tique_<ms>.jpg` y su `Uri` con `FileProvider`.
- `importar(uri)`: copia una foto de la galería con un tope de 20 MB y comprueba que se puede decodificar como imagen.
- `listar()`: devuelve los `.jpg` no vacíos, del más reciente al más antiguo.
- `foto(nombre)`: busca la foto por nombre e impide salir de la carpeta.
- `registro()` / `guardarRegistro()`: leen y escriben el `.json` que acompaña a cada foto.
- `borrar()`: borra la foto y su `.json`.
- `miniatura()` / `ultimaMiniatura()`: decodifican la foto reducida.
- `fotoParaEnviar()`: devuelve la foto en base64, reducida a 1600 px y JPEG de ≤ 1 MB.
- `borrarTodo()`: se usa al cerrar sesión.
- Clases `ResumenTiques` y `TiqueVista`.

### 3.8 API · `datos/ApiServicio.kt`
- `@POST("api/tiques") suspend fun enviarTique(@Header("Authorization") ..., @Body PeticionTique): RespuestaTique`.

### 3.9 Repositorio · `datos/Repositorio.kt`
- **Constructor:** parámetro nuevo `lector: LectorTiques`.
- **Constante:** `companion object { const val PORCENTAJE_PUNTOS = 5 }`. Solo sirve para enseñar una estimación; los puntos de verdad los decide el servidor.
- **Funciones que se quitan:** `guardarTique(Bitmap)`.
- **Funciones nuevas:**
  - `nuevaFotoTique()`;
  - `procesarFotoTique(foto, hecha)`: si se canceló la foto, borra el fichero vacío; si no, la analiza;
  - `importarTique(uri)`;
  - `listarTiques()`: analiza los tiques que aún no tienen `.json`;
  - `borrarTique()`;
  - `enviarTique(nombre)`;
  - `analizar()` (privada);
  - `mensajeDelServidor()` (privada): lee el campo `error` de la respuesta.
- **Cómo se interpretan las respuestas del servidor en `enviarTique`:**
  - 201 → ACEPTADO;
  - 409 / 422 → RECHAZADO, con el motivo;
  - 429 → sigue PENDIENTE, con el motivo;
  - 401 → sesión caducada;
  - error de red → "Sin conexión".
- **Imports:** `android.net.Uri`, `kotlinx.serialization.json.Json`, `java.io.File`. Se quita `android.graphics.Bitmap`.

### 3.10 `MainActivity.kt`
- Se le pasa `lector = LectorTiques(applicationContext)` al `Repositorio`.

### 3.11 `VistaModelo.kt`
- **Estados nuevos:** `listaTiques`, `trabajandoTique`, `avisoTique` y `fotoEnCurso`.
- **Funciones nuevas** (sustituyen a `guardarTique`):
  - `nuevaFotoTique()`;
  - `fotoTiqueTerminada(hecha)`;
  - `tiqueDeGaleria(uri)`;
  - `cargarListaTiques()`;
  - `enviarTique(nombre)`: al terminar, vuelve a pedir el saldo;
  - `borrarTique(nombre)`.
- **`salir()`:** también limpia `listaTiques` y `avisoTique`.

### 3.12 `ui/PantallaLista.kt`
- **Parámetros:** se quita `onFotoTomada: (Bitmap) -> Unit` y se añaden `trabajandoTique`, `avisoTique`, `onNuevaFoto: () -> Uri`, `onFotoTerminada: (Boolean) -> Unit`, `onFotoGaleria: (Uri) -> Unit` y `onMisTiques`.
- **Cámara:** `TakePicturePreview` pasa a ser `TakePicture` con `camara.launch(onNuevaFoto())`.
- **Arreglo del permiso:** la respuesta del diálogo de permisos ya no lanza la cámara directamente. Pone `abrirCamara = true`, y la cámara se abre desde un `LaunchedEffect(abrirCamara)`.
- **Galería:** `rememberLauncherForActivityResult(PickVisualMedia())`, un botón "Subir tique desde la galería" con `PickVisualMediaRequest(ImageOnly)`, y el texto del aviso en rojo debajo.
- **Durante la lectura:** indicador "Leyendo el tique..." y botones desactivados.
- **Acceso a la lista:** fila "Mis tiques (N): envíalos para sumar puntos · Ver ›", que se puede pulsar.
- **Aviso sin permiso de cámara:** ahora dice que se puede usar la galería.
- **Imports:** `android.net.Uri` y `androidx.activity.result.PickVisualMediaRequest`. Se quita `android.graphics.Bitmap`.

### 3.13 `ui/PantallaTiques.kt` (fichero nuevo, anexo A)
- Una tarjeta por tique con:
  - miniatura, total, etiqueta de estado, fecha y CIF;
  - los puntos ("Darían N puntos" o "+N puntos sumados") y el motivo;
  - botones **Enviar** (solo si está pendiente) y **Borrar** (si no está aceptado).
- **No hay ningún campo para editar el total.**

### 3.14 `ui/Navegacion.kt`
- **Ruta nueva** `"tiques"` → `PantallaTiques`, que llama a `cargarListaTiques()` al entrar.
- La pantalla de lista recibe los parámetros nuevos.
- **Arreglo de un fallo que ya existía:** la navegación del acceso a la lista se hacía desde la composición, en cada recomposición, y apilaba varias copias de `"lista"` (al pulsar Atrás salía otra vez la lista). Ahora va dentro de `LaunchedEffect(estadoLogin)` y con `launchSingleTop = true`. **Sin este cambio, la cámara no se abre al conceder el permiso.**

---

## 4. Cómo compilar y arrancar

```bash
# Backend (desde la carpeta backend/)
python3 servidor_fidelia.py

# App. En macOS, usar el JDK de Android Studio: con el Java 26 del sistema Gradle falla.
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- Si el emulador tiene puesto un proxy de la P3.2 y mitmproxy no está en marcha, la app no conecta ("Failed to connect to /10.0.2.2:8081"). Para quitarlo: `adb shell settings put global http_proxy :0`.
- El nombre de la actividad que ve `adb` es `es.uma.seguridad.puntoseguro/.MainActivity`.

---

## 5. Cómo comprobar que funciona (resultados obtenidos)

### 5.1 Backend (sin app)
Con el servidor arrancado, este script prueba todos los casos. Usa el usuario `luis` y códigos inventados (`PRUEBA-...`). Al terminar hay que **borrar `backend/tiques_usados.json` y `backend/tiques_recibidos/`** y reiniciar el servidor, para no dejar datos de prueba.

```python
import json, base64, datetime, urllib.request
B = "http://localhost:8080"
def pet(m, ruta, cuerpo=None, token=None):
    d = json.dumps(cuerpo).encode() if cuerpo is not None else None
    h = {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})}
    r = urllib.request.Request(B + ruta, data=d, method=m, headers=h)
    try:
        with urllib.request.urlopen(r) as x: return x.status, json.loads(x.read())
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read())
_, l = pet("POST", "/api/login", {"usuario": "luis", "clave": "Practica2024"}); t = l["token"]
foto = base64.b64encode(b"\xff\xd8" + b"x" * 100).decode()
hoy = datetime.date.today().isoformat()
def tq(**k):
    c = {"codigo": "PRUEBA-0000000001", "cif": "A83052407", "fecha": hoy, "totalCentimos": 4000, "foto": foto}
    c.update(k); return c
print(pet("POST", "/api/tiques", tq(), t))                                            # 201, 200 puntos
print(pet("POST", "/api/tiques", tq(codigo="prueba 0000000001", totalCentimos=999), t)) # 409 ya usado
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000009")))                      # 401
print(pet("POST", "/api/tiques", tq(codigo="123"), t))                                 # 422 sin código válido
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000002", totalCentimos=50000), t))  # 422 > 200 €
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000003", fecha="2099-01-01"), t))   # 422 futura
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000004", fecha="2020-01-01"), t))   # 422 > 90 días
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000005", foto=base64.b64encode(b"hola").decode()), t))  # 422 foto
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000006", totalCentimos="4000"), t))  # 422 total
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000007", totalCentimos=96), t))      # 201, 4 puntos
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000008", totalCentimos=1000), t))    # 201, 50 puntos
print(pet("POST", "/api/tiques", tq(codigo="PRUEBA-0000000010", totalCentimos=1000), t))    # 429 máximo diario
```

Los 14 casos dieron el resultado esperado: luis pasa de 800 a 1054 puntos.

### 5.2 App, con tiques reales

| Prueba | Resultado esperado y obtenido |
|---|---|
| Tique de **Correos** (código de barras, sin QR), subido desde la galería | Código `290001020261004F00011` · CIF `A83052407` · fecha `2026-10-04` · **0,96 €** · **+4 puntos** · saldo de ana 1500 → 1504 |
| La misma foto de Correos otra vez | **Rechazado: "Este tique ya se ha usado"**. El saldo no cambia. |
| Tique de **Comic Stores** (QR VeriFactu y desglose de IVA antes del total) | Identificador `VERIFACTU:B92973759:A/397250` · NIF `B92973759` · fecha `2026-10-01` · **5,00 €** (coincide con el QR) · **+25 puntos** · saldo 1504 → 1529 |
| Foto de la cámara del emulador (escena virtual, sin tique) | "No se pudo leer: No se ve el código de barras del tique..." |
| Retirar el permiso de cámara, pulsar Escanear y conceder | La cámara **se abre sola** al conceder |
| Pulsar Atrás en la pantalla principal | Sale de la app (antes volvía a mostrar otra copia de la lista) |
| Foto de la cámara | Se guarda a resolución completa (~200 KB en el emulador frente a 4 KB antes) |

Para meter una foto en la galería del emulador:
```bash
adb push tique.jpg /sdcard/Pictures/tique.jpg
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/tique.jpg
```

Para ver lo que ha leído la app de cada tique:
```bash
adb shell run-as es.uma.seguridad.puntoseguro sh -c 'cat files/tiques/*.json'
```

---

## 6. Problemas que aparecieron y cómo se resolvieron

| Problema | Causa | Solución |
|---|---|---|
| La app no conectaba con el backend | Al emulador le quedaba el proxy de la P3.2 (`10.0.2.2:8081`) y mitmproxy no estaba en marcha | `adb shell settings put global http_proxy :0` |
| Tras conceder el permiso, la cámara no se abría | Había copias duplicadas de la pantalla `"lista"` (navegación lanzada en cada recomposición) y la respuesta del permiso llegaba a la copia que no estaba en pantalla | `LaunchedEffect(estadoLogin)` + `launchSingleTop` en `Navegacion.kt`, y apertura de la cámara mediante el aviso `abrirCamara` + `LaunchedEffect` |
| El CIF de Correos salía vacío | El OCR lee `CIF: A830524 07`, con un espacio dentro | Detrás de `CIF`/`NIF` se quitan espacios y guiones antes de comprobar el patrón |
| La cabecera de artículos no se reconocía | El OCR lee `Desctipcion  Inpor te` | Regex con raíces cortas: `IMPOR|INPOR|DESCR|CANTID|...` |
| Comic Stores: "El total (5,00 €) no cuadra con la suma (9,00 €)" | El desglose de IVA (`4,81 4,00 0,19`) va antes del TOTAL y se sumaba como artículo | Los artículos terminan en la fila `BASE|IMPONIBLE|DESGLOSE|CUOTA|C. IVA` |
| La captura de pantalla sale negra | `FLAG_SECURE` en toda la ventana (viene de la P2.3) | No es un fallo. Para comprobar la pantalla se usó `uiautomator dump` |
| El emulador, tras reiniciarse, no deja usar los datos de la app (`RUNNING_LOCKED`) | Tiene PIN y los datos están cifrados hasta desbloquearlo | Desbloquearlo a mano con el PIN |
| `Gradle` falla con el Java del sistema | Java 26 es demasiado nuevo | `JAVA_HOME` del JDK que trae Android Studio |

---

## 7. Límites y riesgos (para el documento de diseño, apartado 5)

- **El servidor se fía del total que manda la app.** Quien modifique el APK puede enviar el total que quiera. Mitigaciones: topes (200 €/tique, 3/día, 90 días), foto guardada como prueba y lista opcional de comercios adheridos. No se puede verificar de verdad un tique de papel con coste 0.
- **Tique con dos códigos:** si se tapa el QR de VeriFactu en una foto y en otra no, se obtienen dos identificadores distintos y el mismo tique podría entrar dos veces. Posible mejora: guardar en el servidor una segunda huella con `CIF + fecha + total`.
- **La galería facilita usar fotos de tiques ajenos** (por ejemplo, sacadas de internet). La comprobación de duplicados lo frena en parte, y la cámara tampoco lo impide del todo (se puede fotografiar una pantalla).
- **Fotos de tiques sin cifrar** en `files/tiques/` del móvil y en `backend/tiques_recibidos/`. Son datos personales: lugar, hora y compra. Hasta la P3.2 viajan por HTTP sin cifrar.
- **Tamaño del APK:** el de depuración pasa de ~12,8 MB a ~78 MB por las librerías nativas de ML Kit (~17 MB por arquitectura, cuatro arquitecturas). Alternativas: limitar las arquitecturas (`abiFilters`) o usar la variante de ML Kit de Google Play Services (APK pequeño, pero necesita Google Play).
- **Superficie nueva para la P3.3:**
  - un `FileProvider` (no exportado, limitado a `files/tiques/`);
  - dos dependencias de Google con muchas dependencias transitivas;
  - una ruta nueva en el backend.

  Hay que incluirlos en el inventario de dependencias y en la revisión del manifiesto.
- **No probado:** la variante de publicación con R8 activo. Podría hacer falta alguna regla `keep` para ML Kit o para las clases serializables nuevas, aunque las del paquete `modelo` ya deberían estar cubiertas por la regla del modelo de la P3.3.

---

## Anexo A · Ficheros nuevos (contenido completo)

Se crean tal cual, en estas rutas.

### `app/src/main/res/xml/rutas_tiques.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Única carpeta que FileProvider puede compartir: la de las fotos de tiques. -->
<paths>
    <files-path name="tiques" path="tiques/" />
</paths>
```

### `app/src/main/java/es/uma/seguridad/puntoseguro/datos/LectorTiques.kt`

```kotlin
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
```

### `app/src/main/java/es/uma/seguridad/puntoseguro/ui/PantallaTiques.kt`

```kotlin
package es.uma.seguridad.puntoseguro.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import es.uma.seguridad.puntoseguro.datos.TiqueVista
import es.uma.seguridad.puntoseguro.modelo.EstadoTique

/**
 * «Mis tiques»: los tiques guardados en el dispositivo, lo que se ha leído de
 * cada uno y su estado. Desde aquí se envían al servidor para sumar puntos.
 *
 * Fíjate en lo que NO hay: ningún campo para escribir o corregir el total. Lo
 * que se envía es lo que se ha leído de la foto; si está mal, se repite.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaTiques(
    tiques: List<TiqueVista>?,
    trabajando: Boolean,
    onEnviar: (String) -> Unit,
    onBorrar: (String) -> Unit,
    onVolver: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Mis tiques", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary
                ),
                navigationIcon = {
                    TextButton(onClick = onVolver) {
                        Text("Volver", color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            )
        }
    ) { relleno ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(relleno)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Por cada tique enviado recibes el 5 % de lo que pagaste en puntos " +
                    "(1 punto = 1 céntimo). Cada tique sólo se puede usar una vez.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (trabajando) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            Spacer(Modifier.height(12.dp))

            when {
                tiques == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                tiques.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Text(
                        "No tienes tiques guardados",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(tiques, key = { it.registro.fichero }) { tique ->
                        TarjetaTique(tique, trabajando, onEnviar, onBorrar)
                    }
                }
            }
        }
    }
}

@Composable
private fun TarjetaTique(
    tique: TiqueVista,
    trabajando: Boolean,
    onEnviar: (String) -> Unit,
    onBorrar: (String) -> Unit
) {
    val r = tique.registro
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(14.dp)) {
            tique.miniatura?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "Foto del tique",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        r.totalCentimos?.let { euros(it) } ?: "Sin leer",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Etiqueta(r.estado)
                }
                if (r.fecha != null) {
                    Text(
                        listOfNotNull(r.fecha, r.cif?.takeIf { it.isNotBlank() }?.let { "CIF $it" })
                            .joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val puntos = when (r.estado) {
                    EstadoTique.ACEPTADO -> "+${r.puntos} puntos sumados"
                    EstadoTique.PENDIENTE -> "Darían ${r.puntos} puntos"
                    else -> null
                }
                puntos?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                }
                r.motivo?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (r.estado == EstadoTique.ACEPTADO) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.error
                    )
                }
                Row(Modifier.padding(top = 6.dp)) {
                    if (r.estado == EstadoTique.PENDIENTE) {
                        Button(
                            onClick = { onEnviar(r.fichero) },
                            enabled = !trabajando,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Enviar") }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (r.estado != EstadoTique.ACEPTADO) {
                        OutlinedButton(
                            onClick = { onBorrar(r.fichero) },
                            enabled = !trabajando,
                            shape = RoundedCornerShape(10.dp)
                        ) { Text("Borrar") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Etiqueta(estado: EstadoTique) {
    val (texto, color) = when (estado) {
        EstadoTique.PENDIENTE -> "Pendiente" to Color(0xFFB26A00)
        EstadoTique.ACEPTADO -> "Aceptado" to Color(0xFF2E7D32)
        EstadoTique.RECHAZADO -> "Rechazado" to MaterialTheme.colorScheme.error
        EstadoTique.ILEGIBLE -> "No se pudo leer" to MaterialTheme.colorScheme.error
    }
    Text(
        texto,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

private fun euros(centimos: Int) = "%d,%02d €".format(centimos / 100, centimos % 100)
```

## Anexo B · Diff exacto de los ficheros modificados

Hecho con `git diff` contra el commit `5c3c97a`. Las líneas que empiezan por `+` se añaden y las que empiezan por `-` se quitan; las demás son contexto para localizar el sitio. Sirve como parche (`git apply`) si el proyecto está en ese commit (ver sección 0).

```diff
diff --git a/.gitignore b/.gitignore
index 2431fd4..5d7afcf 100644
--- a/.gitignore
+++ b/.gitignore
@@ -19,3 +19,8 @@ local.properties
 /.idea/
 __pycache__/
 *.pyc
+
+# Datos de ejecución del backend (tiques recibidos)
+backend/tiques_usados.json
+backend/tiques_usados.json.tmp
+backend/tiques_recibidos/
diff --git a/app/build.gradle.kts b/app/build.gradle.kts
index 85971e1..1431b27 100644
--- a/app/build.gradle.kts
+++ b/app/build.gradle.kts
@@ -64,4 +64,6 @@ dependencies {
     implementation(libs.kotlinx.serialization)
     implementation(libs.lifecycle.viewmodel.compose)
     implementation(libs.navigation.compose)
+    implementation(libs.mlkit.texto)
+    implementation(libs.mlkit.codigos)
 }
\ No newline at end of file
diff --git a/app/src/main/AndroidManifest.xml b/app/src/main/AndroidManifest.xml
index e8f4c8e..8b19293 100644
--- a/app/src/main/AndroidManifest.xml
+++ b/app/src/main/AndroidManifest.xml
@@ -35,6 +35,21 @@
                 <data android:scheme="fidelia" android:host="detalle" />
             </intent-filter>
         </activity>
+
+        <!-- Tiques: la cámara del sistema escribe la foto a resolución completa
+             en files/tiques/ a través de este proveedor. No está exportado: la
+             cámara sólo recibe permiso temporal sobre UNA dirección concreta
+             (grantUriPermissions), y rutas_tiques.xml limita qué carpeta se
+             puede compartir. -->
+        <provider
+            android:name="androidx.core.content.FileProvider"
+            android:authorities="${applicationId}.tiques"
+            android:exported="false"
+            android:grantUriPermissions="true">
+            <meta-data
+                android:name="android.support.FILE_PROVIDER_PATHS"
+                android:resource="@xml/rutas_tiques" />
+        </provider>
     </application>
 
 </manifest>
\ No newline at end of file
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/MainActivity.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/MainActivity.kt
index d7c05eb..f5a3851 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/MainActivity.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/MainActivity.kt
@@ -36,7 +36,8 @@ class MainActivity : ComponentActivity() {
             sesion = SesionLocal(applicationContext),
             dao = baseDatos.movimientoDao(),
             tiques = AlmacenTiques(applicationContext),
-            canjeDao = baseDatos.canjeDao()
+            canjeDao = baseDatos.canjeDao(),
+            lector = LectorTiques(applicationContext)
         )
 
         setContent {
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/VistaModelo.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/VistaModelo.kt
index de77c32..0786ad4 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/VistaModelo.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/VistaModelo.kt
@@ -2,9 +2,11 @@ package es.uma.seguridad.puntoseguro
 
 import androidx.lifecycle.ViewModel
 import androidx.lifecycle.viewModelScope
-import android.graphics.Bitmap
+import android.net.Uri
 import es.uma.seguridad.puntoseguro.datos.Repositorio
 import es.uma.seguridad.puntoseguro.datos.ResumenTiques
+import es.uma.seguridad.puntoseguro.datos.TiqueVista
+import java.io.File
 import es.uma.seguridad.puntoseguro.modelo.*
 import kotlinx.coroutines.flow.MutableStateFlow
 import kotlinx.coroutines.flow.StateFlow
@@ -36,6 +38,21 @@ class VistaModelo(private val repositorio: Repositorio) : ViewModel() {
     private val _tiques = MutableStateFlow(ResumenTiques())
     val tiques: StateFlow<ResumenTiques> = _tiques.asStateFlow()
 
+    /** Lista completa de tiques, para la pantalla «Mis tiques». */
+    private val _listaTiques = MutableStateFlow<List<TiqueVista>?>(null)
+    val listaTiques: StateFlow<List<TiqueVista>?> = _listaTiques.asStateFlow()
+
+    /** true mientras se lee un tique recién fotografiado o se envía uno. */
+    private val _trabajandoTique = MutableStateFlow(false)
+    val trabajandoTique: StateFlow<Boolean> = _trabajandoTique.asStateFlow()
+
+    /** Aviso puntual sobre un tique (p. ej. una foto de la galería no válida). */
+    private val _avisoTique = MutableStateFlow<String?>(null)
+    val avisoTique: StateFlow<String?> = _avisoTique.asStateFlow()
+
+    /** Fichero que la cámara está escribiendo ahora mismo. */
+    private var fotoEnCurso: File? = null
+
     // Puntos y canje
     private val _estadoSaldo = MutableStateFlow<EstadoUi<Int>>(EstadoUi.Reposo)
     val estadoSaldo: StateFlow<EstadoUi<Int>> = _estadoSaldo.asStateFlow()
@@ -97,8 +114,61 @@ class VistaModelo(private val repositorio: Repositorio) : ViewModel() {
         viewModelScope.launch { _tiques.value = repositorio.resumenTiques() }
     }
 
-    fun guardarTique(foto: Bitmap) {
-        viewModelScope.launch { _tiques.value = repositorio.guardarTique(foto) }
+    /** Prepara el fichero de la próxima foto y devuelve la dirección que se le pasa a la cámara. */
+    fun nuevaFotoTique(): Uri {
+        val (fichero, uri) = repositorio.nuevaFotoTique()
+        fotoEnCurso = fichero
+        return uri
+    }
+
+    /** La cámara ha terminado: se lee el tique. */
+    fun fotoTiqueTerminada(hecha: Boolean) {
+        val foto = fotoEnCurso ?: return
+        fotoEnCurso = null
+        viewModelScope.launch {
+            _trabajandoTique.value = true
+            _tiques.value = repositorio.procesarFotoTique(foto, hecha)
+            _listaTiques.value = repositorio.listarTiques()
+            _trabajandoTique.value = false
+        }
+    }
+
+    /** El usuario ha elegido una foto en la galería: se copia y se lee el tique. */
+    fun tiqueDeGaleria(origen: Uri) {
+        viewModelScope.launch {
+            _trabajandoTique.value = true
+            _avisoTique.value = null
+            val resumen = repositorio.importarTique(origen)
+            if (resumen == null) _avisoTique.value = "Esa foto no se puede usar como tique"
+            else _tiques.value = resumen
+            _listaTiques.value = repositorio.listarTiques()
+            _trabajandoTique.value = false
+        }
+    }
+
+    fun cargarListaTiques() {
+        viewModelScope.launch {
+            _listaTiques.value = repositorio.listarTiques()
+            _tiques.value = repositorio.resumenTiques()
+        }
+    }
+
+    fun enviarTique(nombre: String) {
+        viewModelScope.launch {
+            _trabajandoTique.value = true
+            repositorio.enviarTique(nombre)
+            _listaTiques.value = repositorio.listarTiques()
+            _estadoSaldo.value = repositorio.obtenerSaldo()
+            _trabajandoTique.value = false
+        }
+    }
+
+    fun borrarTique(nombre: String) {
+        viewModelScope.launch {
+            repositorio.borrarTique(nombre)
+            _listaTiques.value = repositorio.listarTiques()
+            _tiques.value = repositorio.resumenTiques()
+        }
     }
 
     fun cargarDetalle(id: Int) {
@@ -129,6 +199,8 @@ class VistaModelo(private val repositorio: Repositorio) : ViewModel() {
             _estadoLista.value = EstadoUi.Reposo
             _estadoDetalle.value = EstadoUi.Reposo
             _tiques.value = ResumenTiques()
+            _listaTiques.value = null
+            _avisoTique.value = null
             _estadoSaldo.value = EstadoUi.Reposo
             _estadoCatalogo.value = EstadoUi.Reposo
             _estadoCanjes.value = EstadoUi.Reposo
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/AlmacenTiques.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/AlmacenTiques.kt
index 393ffa0..7988ad0 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/AlmacenTiques.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/AlmacenTiques.kt
@@ -3,45 +3,134 @@ package es.uma.seguridad.puntoseguro.datos
 import android.content.Context
 import android.graphics.Bitmap
 import android.graphics.BitmapFactory
+import android.net.Uri
+import android.util.Base64
+import androidx.core.content.FileProvider
+import es.uma.seguridad.puntoseguro.modelo.RegistroTique
+import kotlinx.serialization.json.Json
+import java.io.ByteArrayOutputStream
 import java.io.File
 
 /* ==========================================================================
    ALMACÉN DE TIQUES
-   Guarda las fotos de los tiques que se escanean con la cámara.
+   Guarda las fotos de los tiques que se escanean con la cámara y, junto a
+   cada una, un .json con lo que se ha leído y en qué estado está su envío.
 
-   AVISO: igual que el resto del Bloque II, se guarda SIN PROTECCIÓN, en el
-   directorio privado de la aplicación (files/tiques/). Es una entrada más del
-   inventario de datos sensibles; se protegerá en el Bloque III.
+   La foto se hace a RESOLUCIÓN COMPLETA: la cámara del sistema la escribe
+   directamente en files/tiques/ a través de un FileProvider (ver el
+   manifiesto). Con la miniatura de antes no se podía leer ni el total.
 
-   Nota: el backend común no tiene ningún endpoint para enviar tiques, así que
-   por ahora las fotos sólo se guardan en el dispositivo y no suman puntos.
+   AVISO: igual que el resto del Bloque II, se guarda SIN PROTECCIÓN, en el
+   directorio privado de la aplicación. Una foto de un tique dice dónde, cuándo
+   y qué compraste: es una entrada más del inventario de datos sensibles.
    ========================================================================== */
 
-/** Lo que la pantalla necesita saber de los tiques guardados. */
+/** Lo que la pantalla principal necesita saber de los tiques guardados. */
 data class ResumenTiques(val numero: Int = 0, val ultima: Bitmap? = null)
 
-class AlmacenTiques(contexto: Context) {
+/** Un tique tal como lo muestra la lista: su registro y su miniatura. */
+data class TiqueVista(val registro: RegistroTique, val miniatura: Bitmap?)
+
+class AlmacenTiques(private val contexto: Context) {
 
     private val carpeta = File(contexto.filesDir, CARPETA).apply { mkdirs() }
+    private val json = Json { ignoreUnknownKeys = true }
 
-    /** Guarda la foto como JPEG y devuelve el fichero creado. */
-    fun guardar(foto: Bitmap): File {
+    /** Fichero vacío donde la cámara escribirá la próxima foto, y su dirección compartible. */
+    fun nuevaFoto(): Pair<File, Uri> {
         val fichero = File(carpeta, "tique_${System.currentTimeMillis()}.jpg")
-        fichero.outputStream().use { salida ->
-            foto.compress(Bitmap.CompressFormat.JPEG, 90, salida)
+        val uri = FileProvider.getUriForFile(contexto, "${contexto.packageName}.tiques", fichero)
+        return fichero to uri
+    }
+
+    /**
+     * Copia a files/tiques/ una foto elegida en la galería. Se copia (y no se
+     * guarda sólo la dirección) porque el permiso para leer lo que devuelve el
+     * selector de fotos es temporal: al cerrar la app la dirección deja de valer.
+     *
+     * Devuelve null si no es una imagen o pesa demasiado: la galería es una
+     * entrada que viene de fuera, y no se copia a ciegas al disco de la app.
+     */
+    fun importar(origen: Uri): File? {
+        val destino = File(carpeta, "tique_${System.currentTimeMillis()}.jpg")
+        try {
+            val copiados = contexto.contentResolver.openInputStream(origen)?.use { entrada ->
+                destino.outputStream().use { salida ->
+                    val bufer = ByteArray(64 * 1024)
+                    var total = 0L
+                    while (true) {
+                        val leidos = entrada.read(bufer)
+                        if (leidos < 0) break
+                        total += leidos
+                        if (total > MAXIMO_IMPORTAR) return null.also { destino.delete() }
+                        salida.write(bufer, 0, leidos)
+                    }
+                    total
+                }
+            } ?: return null
+            // Comprobar que de verdad es una imagen que se puede decodificar
+            val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
+            BitmapFactory.decodeFile(destino.absolutePath, medidas)
+            if (copiados == 0L || medidas.outWidth <= 0) {
+                destino.delete()
+                return null
+            }
+            return destino
+        } catch (e: Exception) {
+            destino.delete()
+            return null
         }
-        return fichero
     }
 
-    /** Los tiques guardados, del más reciente al más antiguo. */
+    /** Las fotos guardadas, de la más reciente a la más antigua. */
     fun listar(): List<File> =
-        carpeta.listFiles { f -> f.extension == "jpg" }
+        carpeta.listFiles { f -> f.extension == "jpg" && f.length() > 0 }
             ?.sortedByDescending { it.lastModified() }
             ?: emptyList()
 
-    /** Carga la miniatura del tique más reciente, o null si no hay ninguno. */
-    fun ultimaMiniatura(): Bitmap? =
-        listar().firstOrNull()?.let { BitmapFactory.decodeFile(it.absolutePath) }
+    fun foto(nombre: String): File? =
+        File(carpeta, nombre).takeIf { it.parentFile == carpeta && it.isFile }
+
+    /** Registro guardado junto a la foto, o null si todavía no se ha analizado. */
+    fun registro(foto: File): RegistroTique? = try {
+        ficheroRegistro(foto).takeIf { it.exists() }
+            ?.let { json.decodeFromString(RegistroTique.serializer(), it.readText()) }
+    } catch (e: Exception) {
+        null
+    }
+
+    fun guardarRegistro(foto: File, registro: RegistroTique) {
+        ficheroRegistro(foto).writeText(json.encodeToString(RegistroTique.serializer(), registro))
+    }
+
+    /** Borra la foto y su registro. */
+    fun borrar(foto: File) {
+        foto.delete()
+        ficheroRegistro(foto).delete()
+    }
+
+    /** Miniatura reducida: no hace falta cargar una foto de 12 Mpx para un icono. */
+    fun miniatura(foto: File, lado: Int = 160): Bitmap? = decodificar(foto, lado)
+
+    fun ultimaMiniatura(): Bitmap? = listar().firstOrNull()?.let { miniatura(it) }
+
+    /**
+     * La foto que se envía al servidor como prueba: reducida a 1600 px como
+     * máximo y recomprimida, para que pese unos cientos de KB y no varios MB.
+     */
+    fun fotoParaEnviar(foto: File): String? {
+        val imagen = decodificar(foto, 1600) ?: return null
+        var calidad = 80
+        var bytes: ByteArray
+        do {
+            bytes = ByteArrayOutputStream().use { salida ->
+                imagen.compress(Bitmap.CompressFormat.JPEG, calidad, salida)
+                salida.toByteArray()
+            }
+            calidad -= 15
+        } while (bytes.size > 1_000_000 && calidad > 20)
+        return Base64.encodeToString(bytes, Base64.NO_WRAP)
+    }
 
     /**
      * Borra todos los tiques. Lo llama el cierre de sesión: es la lección de la
@@ -52,7 +141,29 @@ class AlmacenTiques(contexto: Context) {
         carpeta.listFiles()?.forEach { it.delete() }
     }
 
+    private fun ficheroRegistro(foto: File) = File(carpeta, foto.nameWithoutExtension + ".json")
+
+    /** Decodifica reduciendo por potencias de 2 hasta que el lado mayor quepa en [lado]. */
+    private fun decodificar(foto: File, lado: Int): Bitmap? {
+        val medidas = BitmapFactory.Options().apply { inJustDecodeBounds = true }
+        BitmapFactory.decodeFile(foto.absolutePath, medidas)
+        if (medidas.outWidth <= 0) return null
+        var muestreo = 1
+        while (maxOf(medidas.outWidth, medidas.outHeight) / (muestreo * 2) >= lado) muestreo *= 2
+        val imagen = BitmapFactory.decodeFile(
+            foto.absolutePath,
+            BitmapFactory.Options().apply { inSampleSize = muestreo }
+        ) ?: return null
+        val escala = lado.toFloat() / maxOf(imagen.width, imagen.height)
+        return if (escala >= 1f) imagen
+        else Bitmap.createScaledBitmap(
+            imagen, (imagen.width * escala).toInt(), (imagen.height * escala).toInt(), true
+        )
+    }
+
     companion object {
         const val CARPETA = "tiques"
+        /** Tamaño máximo de una foto importada de la galería. */
+        private const val MAXIMO_IMPORTAR = 20L * 1024 * 1024
     }
 }
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/ApiServicio.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/ApiServicio.kt
index fe848cd..98a2d3f 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/ApiServicio.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/ApiServicio.kt
@@ -63,6 +63,13 @@ interface ApiServicio {
         @Body peticion: PeticionCanje
     ): Canje
 
+    /** Envía un tique leído en el móvil. El servidor decide si suma puntos. */
+    @POST("api/tiques")
+    suspend fun enviarTique(
+        @Header("Authorization") autorizacion: String,
+        @Body peticion: PeticionTique
+    ): RespuestaTique
+
     @GET("api/perfil")
     suspend fun perfil(@Header("Authorization") autorizacion: String): Perfil
 }
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/Repositorio.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/Repositorio.kt
index 828667b..84558ef 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/datos/Repositorio.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/datos/Repositorio.kt
@@ -1,12 +1,14 @@
 package es.uma.seguridad.puntoseguro.datos
 
-import android.graphics.Bitmap
+import android.net.Uri
 import android.util.Log
 import es.uma.seguridad.puntoseguro.modelo.*
 import kotlinx.coroutines.Dispatchers
 import kotlinx.coroutines.NonCancellable
 import kotlinx.coroutines.withContext
+import kotlinx.serialization.json.Json
 import retrofit2.HttpException
+import java.io.File
 import java.io.IOException
 /* ==========================================================================
    EL REPOSITORIO
@@ -26,9 +28,19 @@ class Repositorio(
     private val sesion: SesionLocal,
     private val dao: MovimientoDao,
     private val tiques: AlmacenTiques,
-    private val canjeDao: CanjeDao
+    private val canjeDao: CanjeDao,
+    private val lector: LectorTiques
 ) {
 
+    companion object {
+        /**
+         * Porcentaje de lo pagado que se devuelve en puntos (1 punto = 1 céntimo).
+         * Aquí sólo sirve para ENSEÑAR una estimación antes de enviar: quien
+         * decide los puntos de verdad es el servidor.
+         */
+        const val PORCENTAJE_PUNTOS = 5
+    }
+
     /**
      * Inicia sesión contra el backend y guarda el token si todo va bien.
      *
@@ -236,10 +248,94 @@ class Repositorio(
     private fun Canje.aEntidad(propietario: String) =
         CanjeEntidad(codigo, descripcion, puntos, fecha, propietario)
 
-    /** Guarda la foto de un tique en el dispositivo y devuelve el resumen actualizado. */
-    suspend fun guardarTique(foto: Bitmap): ResumenTiques = withContext(Dispatchers.IO) {
-        tiques.guardar(foto)
-        ResumenTiques(tiques.listar().size, tiques.ultimaMiniatura())
+    /* ---------------------------------------------------------------------
+       TIQUES
+       La foto se lee en el móvil (LectorTiques) y lo leído se envía al
+       servidor, que comprueba que el tique no se haya usado y suma el 5 %
+       de lo pagado en puntos.
+       --------------------------------------------------------------------- */
+
+    /** Fichero donde la cámara escribirá la próxima foto, y su dirección para la cámara. */
+    fun nuevaFotoTique(): Pair<File, Uri> = tiques.nuevaFoto()
+
+    /**
+     * La cámara ha terminado. Si no hay foto (se canceló), se borra el fichero
+     * vacío; si la hay, se lee el tique y se guarda lo leído junto a la foto.
+     */
+    suspend fun procesarFotoTique(foto: File, hecha: Boolean): ResumenTiques =
+        withContext(Dispatchers.IO) {
+            if (!hecha || foto.length() == 0L) tiques.borrar(foto)
+            else analizar(foto)
+            resumenTiques()
+        }
+
+    /**
+     * Añade un tique desde la galería: se copia la foto y se lee igual que si
+     * se hubiera hecho con la cámara. Devuelve null si la foto no es válida.
+     */
+    suspend fun importarTique(origen: Uri): ResumenTiques? = withContext(Dispatchers.IO) {
+        val foto = tiques.importar(origen) ?: return@withContext null
+        analizar(foto)
+        resumenTiques()
+    }
+
+    /** Todos los tiques guardados. Los que no se habían analizado se analizan ahora. */
+    suspend fun listarTiques(): List<TiqueVista> = withContext(Dispatchers.IO) {
+        tiques.listar().map { foto ->
+            TiqueVista(tiques.registro(foto) ?: analizar(foto), tiques.miniatura(foto))
+        }
+    }
+
+    suspend fun borrarTique(nombre: String) = withContext(Dispatchers.IO) {
+        tiques.foto(nombre)?.let { tiques.borrar(it) }
+    }
+
+    /**
+     * Envía un tique al servidor. Devuelve el registro actualizado.
+     *
+     * Sólo se envía lo que se ha LEÍDO de la foto: el usuario no puede escribir
+     * ni corregir el total. Si la lectura está mal, se repite la foto.
+     */
+    suspend fun enviarTique(nombre: String): RegistroTique = withContext(Dispatchers.IO) {
+        val foto = tiques.foto(nombre)
+            ?: return@withContext RegistroTique(nombre, EstadoTique.ILEGIBLE, motivo = "La foto ya no existe")
+        val registro = tiques.registro(foto) ?: analizar(foto)
+        if (registro.estado != EstadoTique.PENDIENTE) return@withContext registro
+
+        val token = sesion.obtenerToken()
+            ?: return@withContext registro.copy(motivo = "La sesión ha caducado: vuelve a entrar")
+        val imagen = tiques.fotoParaEnviar(foto)
+            ?: return@withContext registro.copy(motivo = "No se ha podido preparar la foto")
+
+        val actualizado = try {
+            val respuesta = api.enviarTique(
+                "Bearer $token",
+                PeticionTique(
+                    codigo = registro.codigo!!,
+                    cif = registro.cif ?: "",
+                    fecha = registro.fecha!!,
+                    totalCentimos = registro.totalCentimos!!,
+                    foto = imagen
+                )
+            )
+            registro.copy(estado = EstadoTique.ACEPTADO, puntos = respuesta.puntos, motivo = null)
+        } catch (e: HttpException) {
+            val explicacion = mensajeDelServidor(e)
+            when (e.code()) {
+                // Rechazos definitivos: este tique no va a valer nunca
+                409, 422 -> registro.copy(estado = EstadoTique.RECHAZADO, motivo = explicacion)
+                // Rechazos temporales: se puede volver a intentar más tarde
+                429 -> registro.copy(motivo = explicacion ?: "Máximo de tiques por día alcanzado")
+                401 -> registro.copy(motivo = "La sesión ha caducado: vuelve a entrar")
+                else -> registro.copy(motivo = "El servidor no ha podido procesar el tique")
+            }
+        } catch (e: IOException) {
+            registro.copy(motivo = "Sin conexión con el servidor")
+        } catch (e: Exception) {
+            registro.copy(motivo = "No se ha podido enviar el tique")
+        }
+        tiques.guardarRegistro(foto, actualizado)
+        actualizado
     }
 
     /** Cuántos tiques hay guardados y la miniatura del último. */
@@ -247,6 +343,36 @@ class Repositorio(
         ResumenTiques(tiques.listar().size, tiques.ultimaMiniatura())
     }
 
+    /** Lee el tique de la foto y guarda el resultado junto a ella. */
+    private suspend fun analizar(foto: File): RegistroTique {
+        val registro = when (val lectura = lector.leer(foto)) {
+            is LecturaTique.Leido -> RegistroTique(
+                fichero = foto.name,
+                estado = EstadoTique.PENDIENTE,
+                codigo = lectura.codigo,
+                cif = lectura.cif,
+                fecha = lectura.fecha,
+                totalCentimos = lectura.totalCentimos,
+                puntos = lectura.totalCentimos * PORCENTAJE_PUNTOS / 100
+            )
+            is LecturaTique.NoLeido -> RegistroTique(foto.name, EstadoTique.ILEGIBLE, motivo = lectura.motivo)
+        }
+        tiques.guardarRegistro(foto, registro)
+        return registro
+    }
+
+    /**
+     * El texto del campo "error" de la respuesta, si lo hay. Lo escribe nuestro
+     * servidor y no lleva detalles internos, así que se puede mostrar tal cual.
+     */
+    private fun mensajeDelServidor(e: HttpException): String? = try {
+        e.response()?.errorBody()?.string()
+            ?.let { Json { ignoreUnknownKeys = true }.decodeFromString(RespuestaError.serializer(), it).error }
+            ?.takeIf { it.isNotBlank() }
+    } catch (ex: Exception) {
+        null
+    }
+
     /**
      * Cierra la sesión.
      *
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/modelo/Modelo.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/modelo/Modelo.kt
index 80b08f3..0dc309c 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/modelo/Modelo.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/modelo/Modelo.kt
@@ -167,3 +167,55 @@ sealed interface ResultadoCanje {
     data object SaldoInsuficiente : ResultadoCanje
     data class Fallo(val motivo: MotivoError) : ResultadoCanje
 }
+
+/* --------------------------------------------------------------------------
+   TIQUES: puntos por compra (POST /api/tiques)
+
+   El tique se lee EN EL MÓVIL (ML Kit, sin conexión y gratis): código de
+   barras, CIF, fecha y total. El servidor comprueba que el tique no se haya
+   usado antes y suma el 5 % de lo pagado en puntos.
+   -------------------------------------------------------------------------- */
+
+/** En qué punto está un tique guardado en el dispositivo. */
+@Serializable
+enum class EstadoTique { ILEGIBLE, PENDIENTE, ACEPTADO, RECHAZADO }
+
+/**
+ * Lo que la app sabe de un tique. Se guarda junto a la foto, en un .json con
+ * el mismo nombre, para que el estado sobreviva a cerrar la aplicación.
+ */
+@Serializable
+data class RegistroTique(
+    val fichero: String = "",
+    val estado: EstadoTique = EstadoTique.ILEGIBLE,
+    val codigo: String? = null,
+    val cif: String? = null,
+    val fecha: String? = null,
+    val totalCentimos: Int? = null,
+    val puntos: Int? = null,
+    /** Por qué no se pudo leer, o por qué lo rechazó el servidor. */
+    val motivo: String? = null
+)
+
+/** Petición de POST /api/tiques. La foto va en JPEG codificado en base64. */
+@Serializable
+data class PeticionTique(
+    val codigo: String,
+    val cif: String,
+    val fecha: String,
+    val totalCentimos: Int,
+    val foto: String
+)
+
+/** Respuesta de POST /api/tiques */
+@Serializable
+data class RespuestaTique(
+    val puntos: Int = 0,
+    val saldo: Int = 0
+)
+
+/** Cuerpo de error de las rutas de Fidelia: {"error": "..."} */
+@Serializable
+data class RespuestaError(
+    val error: String = ""
+)
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/ui/Navegacion.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/ui/Navegacion.kt
index ac2ac0b..d22ac9d 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/ui/Navegacion.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/ui/Navegacion.kt
@@ -26,6 +26,9 @@ fun Navegacion(vistaModelo: VistaModelo) {
     val estadoLista by vistaModelo.estadoLista.collectAsState()
     val estadoDetalle by vistaModelo.estadoDetalle.collectAsState()
     val tiques by vistaModelo.tiques.collectAsState()
+    val listaTiques by vistaModelo.listaTiques.collectAsState()
+    val trabajandoTique by vistaModelo.trabajandoTique.collectAsState()
+    val avisoTique by vistaModelo.avisoTique.collectAsState()
     val estadoSaldo by vistaModelo.estadoSaldo.collectAsState()
     val estadoCatalogo by vistaModelo.estadoCatalogo.collectAsState()
     val estadoCanjes by vistaModelo.estadoCanjes.collectAsState()
@@ -38,9 +41,17 @@ fun Navegacion(vistaModelo: VistaModelo) {
                 estado = estadoLogin,
                 onEntrar = { usuario, clave -> vistaModelo.entrar(usuario, clave) }
             )
-            if (estadoLogin is EstadoUi.Exito) {
-                navController.navigate("lista") {
-                    popUpTo("login") { inclusive = true }
+            // La navegación se lanza UNA vez por cambio de estado, no en cada
+            // recomposición: antes se llamaba desde la composición y apilaba
+            // varias copias de "lista" (al pulsar Atrás salía otra vez la lista),
+            // y el resultado del permiso de cámara podía llegar a la copia que
+            // no estaba en pantalla.
+            LaunchedEffect(estadoLogin) {
+                if (estadoLogin is EstadoUi.Exito) {
+                    navController.navigate("lista") {
+                        popUpTo("login") { inclusive = true }
+                        launchSingleTop = true
+                    }
                 }
             }
         }
@@ -54,8 +65,13 @@ fun Navegacion(vistaModelo: VistaModelo) {
                 estado = estadoLista,
                 saldo = estadoSaldo,
                 tiques = tiques,
+                trabajandoTique = trabajandoTique,
+                avisoTique = avisoTique,
                 onCanjes = { navController.navigate("canjes") },
-                onFotoTomada = { vistaModelo.guardarTique(it) },
+                onNuevaFoto = { vistaModelo.nuevaFotoTique() },
+                onFotoTerminada = { vistaModelo.fotoTiqueTerminada(it) },
+                onFotoGaleria = { vistaModelo.tiqueDeGaleria(it) },
+                onMisTiques = { navController.navigate("tiques") },
                 onRecargar = {
                     vistaModelo.cargarElementos()
                     vistaModelo.cargarSaldo()
@@ -70,6 +86,17 @@ fun Navegacion(vistaModelo: VistaModelo) {
             )
         }
 
+        composable("tiques") {
+            LaunchedEffect(Unit) { vistaModelo.cargarListaTiques() }
+            PantallaTiques(
+                tiques = listaTiques,
+                trabajando = trabajandoTique,
+                onEnviar = { vistaModelo.enviarTique(it) },
+                onBorrar = { vistaModelo.borrarTique(it) },
+                onVolver = { navController.popBackStack() }
+            )
+        }
+
         composable("canjes") {
             PantallaCanjes(
                 saldo = estadoSaldo,
diff --git a/app/src/main/java/es/uma/seguridad/puntoseguro/ui/PantallaLista.kt b/app/src/main/java/es/uma/seguridad/puntoseguro/ui/PantallaLista.kt
index 70d6dc6..1b92073 100644
--- a/app/src/main/java/es/uma/seguridad/puntoseguro/ui/PantallaLista.kt
+++ b/app/src/main/java/es/uma/seguridad/puntoseguro/ui/PantallaLista.kt
@@ -1,9 +1,10 @@
 package es.uma.seguridad.puntoseguro.ui
 
 import android.Manifest
-import android.graphics.Bitmap
 import android.content.pm.PackageManager
+import android.net.Uri
 import androidx.activity.compose.rememberLauncherForActivityResult
+import androidx.activity.result.PickVisualMediaRequest
 import androidx.activity.result.contract.ActivityResultContracts
 import androidx.compose.foundation.Image
 import androidx.compose.foundation.clickable
@@ -36,8 +37,13 @@ fun PantallaLista(
     estado: EstadoUi<List<Movimiento>>,
     saldo: EstadoUi<Int>,
     tiques: ResumenTiques,
+    trabajandoTique: Boolean,
+    avisoTique: String?,
     onCanjes: () -> Unit,
-    onFotoTomada: (Bitmap) -> Unit,
+    onNuevaFoto: () -> Uri,
+    onFotoTerminada: (Boolean) -> Unit,
+    onFotoGaleria: (Uri) -> Unit,
+    onMisTiques: () -> Unit,
     onRecargar: () -> Unit,
     onSalir: () -> Unit,
     onAbrir: (Int) -> Unit
@@ -50,17 +56,39 @@ fun PantallaLista(
                 == PackageManager.PERMISSION_GRANTED
         )
     }
-    // La cámara del sistema devuelve una miniatura del tique
+    // La cámara del sistema escribe la foto a resolución completa en el fichero
+    // que le indicamos (con la miniatura de antes no se podía leer el total)
     val camara = rememberLauncherForActivityResult(
-        ActivityResultContracts.TakePicturePreview()
-    ) { foto: Bitmap? ->
-        if (foto != null) onFotoTomada(foto)
-    }
+        ActivityResultContracts.TakePicture()
+    ) { hecha -> onFotoTerminada(hecha) }
+
+    /*
+     * Abrir la cámara justo después de conceder el permiso. Antes se lanzaba
+     * desde la propia respuesta del diálogo de permisos y, en el emulador, la
+     * cámara no llegaba a abrirse. Ahora la respuesta sólo deja un aviso y la
+     * cámara se abre en la siguiente composición, con la actividad ya de vuelta.
+     */
+    /*
+     * Tique desde la galería, con el selector de fotos del sistema. No pide
+     * ningún permiso: la app sólo recibe la foto que el usuario elige, no
+     * acceso a toda la galería.
+     */
+    val galeria = rememberLauncherForActivityResult(
+        ActivityResultContracts.PickVisualMedia()
+    ) { uri -> if (uri != null) onFotoGaleria(uri) }
+
+    var abrirCamara by remember { mutableStateOf(false) }
     val lanzador = rememberLauncherForActivityResult(
         ActivityResultContracts.RequestPermission()
     ) { resultado ->
         concedido = resultado
-        if (resultado) camara.launch(null)
+        if (resultado) abrirCamara = true
+    }
+    LaunchedEffect(abrirCamara) {
+        if (abrirCamara) {
+            abrirCamara = false
+            camara.launch(onNuevaFoto())
+        }
     }
 
     Scaffold(
@@ -145,9 +173,10 @@ fun PantallaLista(
             // ---------- Escanear tique (cámara) ----------
             Button(
                 onClick = {
-                    if (concedido) camara.launch(null)
+                    if (concedido) camara.launch(onNuevaFoto())
                     else lanzador.launch(Manifest.permission.CAMERA)
                 },
+                enabled = !trabajandoTique,
                 shape = RoundedCornerShape(12.dp),
                 colors = ButtonDefaults.buttonColors(
                     containerColor = MaterialTheme.colorScheme.secondary,
@@ -157,9 +186,45 @@ fun PantallaLista(
             ) {
                 Text("Escanear tique de compra")
             }
+            OutlinedButton(
+                onClick = {
+                    galeria.launch(
+                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
+                    )
+                },
+                enabled = !trabajandoTique,
+                shape = RoundedCornerShape(12.dp),
+                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp)
+            ) {
+                Text("Subir tique desde la galería")
+            }
+            avisoTique?.let {
+                Text(
+                    it,
+                    style = MaterialTheme.typography.bodySmall,
+                    color = MaterialTheme.colorScheme.error,
+                    modifier = Modifier.padding(top = 6.dp)
+                )
+            }
+            if (trabajandoTique) {
+                Row(
+                    verticalAlignment = Alignment.CenterVertically,
+                    modifier = Modifier.padding(top = 10.dp)
+                ) {
+                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
+                    Spacer(Modifier.width(10.dp))
+                    Text("Leyendo el tique...", style = MaterialTheme.typography.bodySmall)
+                }
+            }
             if (tiques.numero > 0) {
                 Spacer(Modifier.height(10.dp))
-                Row(verticalAlignment = Alignment.CenterVertically) {
+                Row(
+                    verticalAlignment = Alignment.CenterVertically,
+                    modifier = Modifier
+                        .fillMaxWidth()
+                        .clip(RoundedCornerShape(8.dp))
+                        .clickable { onMisTiques() }
+                ) {
                     tiques.ultima?.let { miniatura ->
                         Image(
                             bitmap = miniatura.asImageBitmap(),
@@ -172,15 +237,21 @@ fun PantallaLista(
                         Spacer(Modifier.width(10.dp))
                     }
                     Text(
-                        "Tiques escaneados: ${tiques.numero} (guardados en el dispositivo)",
+                        "Mis tiques (${tiques.numero}): envíalos para sumar puntos",
                         style = MaterialTheme.typography.bodySmall,
-                        color = MaterialTheme.colorScheme.onSurfaceVariant
+                        color = MaterialTheme.colorScheme.onSurfaceVariant,
+                        modifier = Modifier.weight(1f)
+                    )
+                    Text(
+                        "Ver ›",
+                        style = MaterialTheme.typography.labelLarge,
+                        color = MaterialTheme.colorScheme.primary
                     )
                 }
             }
             if (!concedido) {
                 Text(
-                    "Sin el permiso de cámara no se pueden añadir tiques. " +
+                    "Sin el permiso de cámara puedes subir el tique desde la galería. " +
                         "El resto de la aplicación sigue funcionando.",
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant,
diff --git a/backend/servidor_fidelia.py b/backend/servidor_fidelia.py
index 6740ad8..514d8df 100644
--- a/backend/servidor_fidelia.py
+++ b/backend/servidor_fidelia.py
@@ -19,6 +19,8 @@ Rutas añadidas (todas exigen la cabecera Authorization: Bearer <token>):
     GET  /api/catalogo    recompensas que se pueden canjear
     GET  /api/canjes      códigos canjeados por el usuario
     POST /api/canjes      canjea una recompensa: {"recompensa": <id>}
+    POST /api/tiques      envía un tique leído en el móvil y suma el 5 % en puntos:
+                          {"codigo", "cif", "fecha", "totalCentimos", "foto"(base64)}
 
 El servidor es quien comprueba el saldo y quien genera el código: la
 aplicación nunca puede fabricarse un código ni decidir cuántos puntos tiene.
@@ -27,6 +29,13 @@ ADVERTENCIA DOCENTE: igual que el backend común, sirve por HTTP sin cifrar y
 guarda todo en memoria. No debe usarse fuera del aula.
 """
 
+import base64
+import binascii
+import datetime
+import hashlib
+import json
+import os
+import re
 import secrets
 import ssl
 import threading
@@ -48,6 +57,95 @@ CANJES = {usuario: [] for usuario in comun.USUARIOS}
 
 _lock = threading.Lock()
 
+# --- Tiques: puntos por compra -------------------------------------------
+# Se devuelve un 5 % de lo pagado. 1 punto = 1 céntimo (500 pts = 5 €).
+PORCENTAJE_PUNTOS = 5
+# Límites contra el fraude. La app es quien lee el tique, así que el servidor NO
+# puede comprobar que el total sea real: estos topes acotan el daño de una app
+# manipulada (riesgo asumido, apartado 5 del documento de diseño).
+TOTAL_MAXIMO_CENTIMOS = 20000        # 200 € por tique
+TIQUES_MAXIMOS_POR_DIA = 3           # por usuario
+ANTIGUEDAD_MAXIMA_DIAS = 90
+FOTO_MAXIMA_BYTES = 1_500_000
+# Comercios adheridos (CIF). Vacío = se acepta cualquier comercio.
+COMERCIOS_ADHERIDOS = set()
+
+DIRECTORIO = os.path.dirname(os.path.abspath(__file__))
+FICHERO_USADOS = os.path.join(DIRECTORIO, "tiques_usados.json")
+CARPETA_FOTOS = os.path.join(DIRECTORIO, "tiques_recibidos")
+
+TIQUES = {usuario: [] for usuario in comun.USUARIOS}
+
+
+def _cargar_usados():
+    """Las huellas de los tiques ya aceptados sobreviven a un reinicio del servidor."""
+    try:
+        with open(FICHERO_USADOS, encoding="utf-8") as f:
+            return set(json.load(f))
+    except (OSError, ValueError):
+        return set()
+
+
+TIQUES_USADOS = _cargar_usados()
+
+
+def _guardar_usados():
+    temporal = FICHERO_USADOS + ".tmp"
+    with open(temporal, "w", encoding="utf-8") as f:
+        json.dump(sorted(TIQUES_USADOS), f)
+    os.replace(temporal, FICHERO_USADOS)
+
+
+def huella_tique(codigo):
+    """
+    Huella que identifica un tique. Se calcula SOLO con el código de barras,
+    normalizado, y no con el total ni con el CIF leídos: si dos fotos del mismo
+    tique leyeran un total distinto, una huella que lo incluyera dejaría pasar
+    el tique dos veces. Ante la duda, el error va hacia el lado seguro.
+    """
+    normalizado = re.sub(r"[^A-Z0-9]", "", codigo.upper())
+    return hashlib.sha256(normalizado.encode()).hexdigest()
+
+
+def validar_tique(cuerpo, hoy):
+    """Devuelve (datos, None) si el tique es válido o (None, motivo) si no."""
+    codigo = cuerpo.get("codigo")
+    cif = cuerpo.get("cif") or ""
+    fecha = cuerpo.get("fecha")
+    total = cuerpo.get("totalCentimos")
+
+    if not isinstance(codigo, str) or len(re.sub(r"[^A-Za-z0-9]", "", codigo)) < 8 or len(codigo) > 64:
+        return None, "El tique no tiene un código de barras válido"
+    if not isinstance(cif, str) or len(cif) > 16:
+        return None, "CIF no válido"
+    if COMERCIOS_ADHERIDOS and cif.upper() not in COMERCIOS_ADHERIDOS:
+        return None, "Este comercio no está adherido a Fidelia"
+    if not isinstance(total, int) or isinstance(total, bool) or total <= 0:
+        return None, "Total no válido"
+    if total > TOTAL_MAXIMO_CENTIMOS:
+        return None, "El total supera el máximo admitido por tique"
+    try:
+        dia = datetime.date.fromisoformat(fecha)
+    except (TypeError, ValueError):
+        return None, "Fecha no válida"
+    if dia > hoy:
+        return None, "La fecha del tique es futura"
+    if (hoy - dia).days > ANTIGUEDAD_MAXIMA_DIAS:
+        return None, "El tique tiene más de %d días" % ANTIGUEDAD_MAXIMA_DIAS
+
+    foto_b64 = cuerpo.get("foto")
+    if not isinstance(foto_b64, str):
+        return None, "Falta la foto del tique"
+    try:
+        foto = base64.b64decode(foto_b64, validate=True)
+    except (ValueError, binascii.Error):
+        return None, "Foto no válida"
+    if len(foto) > FOTO_MAXIMA_BYTES or not foto.startswith(b"\xff\xd8"):
+        return None, "Foto no válida"
+
+    return {"codigo": codigo, "cif": cif.upper(), "fecha": dia.isoformat(),
+            "total": total, "foto": foto}, None
+
 
 def generar_codigo():
     """Código aleatorio de 12 caracteres, agrupado de 4 en 4 (p. ej. FID-8K2Q-M7XA-R4TD)."""
@@ -101,8 +199,68 @@ class ManejadorFidelia(comun.Manejador):
                 CANJES.setdefault(usuario, []).insert(0, canje)
             return self._responder(201, canje)
 
+        if ruta == "/api/tiques":
+            return self._recibir_tique()
+
         return super().do_POST()
 
+    def _recibir_tique(self):
+        usuario = self._usuario_autenticado()
+        if usuario is None:
+            return self._responder(401, {"error": "Token ausente o no válido"})
+
+        # La foto va en base64 dentro del JSON: se limita el tamaño ANTES de leer
+        try:
+            largo = int(self.headers.get("Content-Length") or 0)
+        except ValueError:
+            largo = 0
+        if largo <= 0 or largo > FOTO_MAXIMA_BYTES * 4 // 3 + 4096:
+            self.close_connection = True
+            return self._responder(413, {"error": "Petición demasiado grande"})
+        try:
+            cuerpo = json.loads(self.rfile.read(largo).decode("utf-8"))
+        except (ValueError, UnicodeDecodeError):
+            cuerpo = None
+        if not isinstance(cuerpo, dict):
+            return self._responder(400, {"error": "Cuerpo no válido"})
+
+        hoy = datetime.date.today()
+        datos, motivo = validar_tique(cuerpo, hoy)
+        if datos is None:
+            return self._responder(422, {"error": motivo})
+
+        huella = huella_tique(datos["codigo"])
+        puntos = datos["total"] * PORCENTAJE_PUNTOS // 100
+
+        # Comprobar y apuntar dentro del mismo bloqueo: si dos peticiones con el
+        # mismo tique llegan a la vez, sólo una puede pasar.
+        with _lock:
+            if huella in TIQUES_USADOS:
+                return self._responder(409, {"error": "Este tique ya se ha usado"})
+            de_hoy = [t for t in TIQUES.get(usuario, []) if t["recibido"] == hoy.isoformat()]
+            if len(de_hoy) >= TIQUES_MAXIMOS_POR_DIA:
+                return self._responder(429, {"error": "Has alcanzado el máximo de tiques por día"})
+
+            TIQUES_USADOS.add(huella)
+            _guardar_usados()
+            SALDOS[usuario] = SALDOS.get(usuario, 0) + puntos
+            registro = {
+                "fecha": datos["fecha"],
+                "cif": datos["cif"],
+                "totalCentimos": datos["total"],
+                "puntos": puntos,
+                "recibido": hoy.isoformat(),
+            }
+            TIQUES.setdefault(usuario, []).insert(0, registro)
+            saldo = SALDOS[usuario]
+
+        # La foto se guarda como prueba, por si hay que revisar el tique a mano
+        os.makedirs(CARPETA_FOTOS, exist_ok=True)
+        with open(os.path.join(CARPETA_FOTOS, "%s.jpg" % huella[:32]), "wb") as f:
+            f.write(datos["foto"])
+
+        return self._responder(201, {"puntos": puntos, "saldo": saldo})
+
 
 if __name__ == "__main__":
     servidor = ThreadingHTTPServer(("0.0.0.0", comun.PUERTO), ManejadorFidelia)
@@ -117,7 +275,7 @@ if __name__ == "__main__":
         esquema = "http"
 
     print("Backend de Fidelia escuchando en %s://0.0.0.0:%d" % (esquema, comun.PUERTO))
-    print("Amplía el backend común con /api/saldo, /api/catalogo y /api/canjes.")
+    print("Amplía el backend común con /api/saldo, /api/catalogo, /api/canjes y /api/tiques.")
     if esquema == "http":
         print("MODO SIN CIFRAR: es el punto de partida de la práctica P3.2.")
     else:
diff --git a/gradle/libs.versions.toml b/gradle/libs.versions.toml
index 84fbb5e..7e4d55e 100644
--- a/gradle/libs.versions.toml
+++ b/gradle/libs.versions.toml
@@ -14,6 +14,8 @@ okhttp = "4.12.0"
 serializacion = "1.11.0"
 lifecycle = "2.8.7"
 navigation = "2.10.2"
+mlkitTexto = "16.0.1"
+mlkitCodigos = "17.3.0"
 
 [libraries]
 androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
@@ -39,6 +41,9 @@ okhttp-logging = { module = "com.squareup.okhttp3:logging-interceptor", version.
 kotlinx-serialization = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serializacion" }
 lifecycle-viewmodel-compose = { module = "androidx.lifecycle:lifecycle-viewmodel-compose", version.ref = "lifecycle" }
 navigation-compose = { module = "androidx.navigation:navigation-compose", version.ref = "navigation" }
+# ML Kit en su versión INCLUIDA en la app: gratis, sin conexión y sin Google Play
+mlkit-texto = { module = "com.google.mlkit:text-recognition", version.ref = "mlkitTexto" }
+mlkit-codigos = { module = "com.google.mlkit:barcode-scanning", version.ref = "mlkitCodigos" }
 
 [plugins]
 android-application = { id = "com.android.application", version.ref = "agp" }
```

# Fidelia · Nota de puesta en marcha para el grupo auditor

**Artefacto:** `app-release.apk` · paquete `es.uma.seguridad.puntoseguro` · versión 1.0

**SHA-256 del fichero:** `abe00aa4c936e1042a42781d9244dd40b5351a931226cd5d88455087a3a33288`

**Firmado por:** `CN=Fidelia Grupo C, OU=Seguridad en Entornos Moviles, O=Universidad de Malaga, C=ES`

Comprobad el resumen antes de nada (`(Get-FileHash app-release.apk -Algorithm SHA256).Hash.ToLower()` en Windows, `shasum -a 256 app-release.apk` en Linux y macOS). Si no coincide, no es el artefacto que entregamos.

## 1. Requisitos

- Python 3 (sin dependencias) para el backend.
- Un emulador **con imagen «Google APIs», no «Google Play»**, preferiblemente **Android 13 (API 33)**. Hace falta para el apartado 2: las imágenes con Google Play no admiten `adb root` y sin root no se puede instalar una autoridad del sistema. La aplicación admite desde API 26, así que API 33 vale.
- En ese emulador, **PIN y una huella registrada**: la sesión se guarda cifrada con una clave que exige autenticación biométrica. Ajustes → Seguridad → PIN; después buscar «fingerprint» y, cada vez que pida tocar el sensor, `adb emu finger touch 1` desde el ordenador.

## 2. Instalar la autoridad del laboratorio como autoridad del SISTEMA

El artefacto de publicación **sólo confía en las autoridades del sistema** (las excepciones de laboratorio están en `debug-overrides`, que en publicación se ignora). El certificado del backend lo firma una autoridad de laboratorio, `backend/ca.pem`, así que hay que añadirla al almacén del sistema del emulador. Instalarla como certificado de **usuario** no sirve: la aplicación no confía en ese almacén.

Una sola vez, desde PowerShell, en la carpeta del paquete:

```powershell
# 1. Arrancar el emulador con la partición de sistema escribible (sustituid el nombre del AVD)
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -list-avds
& "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -avd NOMBRE_DEL_AVD -writable-system
```

En otra ventana, cuando el emulador haya arrancado:

```powershell
adb root
adb disable-verity
adb reboot
# esperar a que vuelva a arrancar
adb root
adb remount
# El nombre del fichero es el hash de sujeto de ca.pem: ac692ebf.0
adb push backend\ca.pem /system/etc/security/cacerts/ac692ebf.0
adb shell chmod 644 /system/etc/security/cacerts/ac692ebf.0
adb reboot
```

Comprobación: Ajustes → Seguridad → Cifrado y credenciales → Credenciales de confianza, pestaña **Sistema**: debe aparecer «Autoridad de laboratorio SEM».

**El emulador hay que arrancarlo siempre con `-writable-system`.** Si se arranca desde el botón de Android Studio sin esa opción, la partición de sistema modificada no se monta, la autoridad desaparece y el acceso falla con `Trust anchor for certification path not found`. Si se regenera `ca.pem`, el nombre del fichero cambia: se calcula con `openssl x509 -subject_hash_old -in ca.pem -noout`.

En Android 14 o posterior las autoridades del sistema se leen de un módulo APEX y este método no funciona. Usad una imagen API 33 o anterior.

**Lo que esto no cambia:** el anclaje se sigue aplicando. La cadena valida contra esta autoridad y además la clave de la hoja tiene que coincidir con uno de los dos pines. Por eso hay que usar los certificados que entregamos (apartado 3).

## 3. Arrancar el backend (carpeta `backend/` del paquete)

El backend es **el nuestro**, `servidor_fidelia.py`: amplía el común con saldo, catálogo y canje. Contra `servidor.py` solo, el saldo y el canje no funcionan.

La aplicación espera **`https://10.0.2.2:8443/`** (10.0.2.2 es el ordenador visto desde el emulador) y **ancla la clave pública** de los certificados que van en la carpeta. Usad esos ficheros tal cual: `cert.pem` y `clave.pem`.

```powershell
cd backend
$env:PUERTO=8443; $env:CERT="cert.pem"; $env:CLAVE="clave.pem"; py servidor_fidelia.py
```

En Linux o macOS: `PUERTO=8443 CERT=cert.pem CLAVE=clave.pem python3 servidor_fidelia.py`.

Debe decir `Backend de Fidelia escuchando en https://0.0.0.0:8443`. Comprobación desde el ordenador:

```powershell
curl.exe --cacert backend\ca.pem https://localhost:8443/api/salud
```

**Si regeneráis los certificados** con `generar_certificado.sh`, la aplicación los rechazará con `Pin verification failed`, porque las claves de las hojas cambian. Es el anclaje funcionando, no un fallo. Para seguir usando la aplicación hay que usar los `cert.pem`/`clave.pem` entregados, o el de recambio (`cert_reserva.pem` con `clave_reserva.pem`, también anclado).

Si el emulador no llega a 10.0.2.2 (el acceso falla con `SocketTimeoutException`), casi siempre es el cortafuegos de Windows o un adaptador virtual de WSL, VirtualBox o Docker: permitid Python en el cortafuegos para redes privadas. `adb reverse` no sirve aquí, porque el artefacto apunta a `10.0.2.2` y no a `localhost`.

## 4. Instalar y abrir

**En Android 17 o posterior** la aplicación pide al arrancar el permiso **«Dispositivos cercanos / red local»** (`ACCESS_LOCAL_NETWORK`). Hay que concederlo: sin él, Android descarta las conexiones a `10.0.2.2` y el acceso falla con `SocketTimeoutException`. En la imagen API 33 recomendada no se pide.

```powershell
adb install app-release.apk
adb shell am start -n es.uma.seguridad.puntoseguro/.MainActivity
```

`adb install` no crea icono en la pantalla de inicio: está en el cajón de aplicaciones.

## 5. Credenciales de prueba

| Usuario | Contraseña | Notas |
|---|---|---|
| `ana` | `Practica2024` | 1500 puntos de saldo inicial |
| `luis` | `Practica2024` | 800 puntos |
| `admin` | `Administrador` | 0 puntos |

Son credenciales de laboratorio, sin valor fuera del aula. El backend guarda todo en memoria: al reiniciarlo, saldos y canjes vuelven al estado inicial.

## 6. Qué esperar

1. Acceso con usuario y contraseña → **«Proteger tu sesión»**: confirmad con la huella (`adb emu finger touch 1`).
2. Lista de movimientos, saldo, «Canjear puntos», «Escanear tique» (pide la cámara) y «Subir tique desde la galería».
   - **Tiques:** la foto se lee en el móvil y queda en «Mis tiques» como *Pendiente*; al pulsar **Enviar** el servidor suma el 5 % del total en puntos. Un mismo tique sólo puntúa una vez (409), hay un máximo de 3 por usuario y día (429) y de 200 € por tique. Para meter una foto en la galería del emulador: `adb push tique.jpg /sdcard/Pictures/` y `adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/tique.jpg`.
   - El backend guarda saldos, canjes, tiques usados y movimientos en `backend/estado_fidelia.json` y guarda las fotos en `backend/tiques_recibidos/`. Para empezar de cero, borrad ambos y reiniciadlo.
3. Cerrar la aplicación de verdad y volver a abrirla → **«Desbloquear tus datos»**:
   ```powershell
   adb shell am force-stop es.uma.seguridad.puntoseguro
   adb shell am start -n es.uma.seguridad.puntoseguro/.MainActivity
   ```
4. Enlace profundo: `adb shell am start -a android.intent.action.VIEW -d "fidelia://detalle/2" es.uma.seguridad.puntoseguro`

## 7. Si queréis interceptar el tráfico

El artefacto de publicación **no confía en el almacén de certificados del usuario** y ancla la clave del backend: un proxy como mitmproxy, con su autoridad instalada como certificado de usuario, verá el intento de conexión pero no el contenido. Aunque instalaseis la autoridad de mitmproxy también como autoridad del sistema, con el mismo método del apartado 2, la conexión fallaría con `Pin verification failed`. Es intencionado y está en el apartado 3 del documento de diseño.

## 8. Lo que va en la entrega

- **Proyecto completo con todo el código fuente**, como enlace al repositorio de GitHub.
- **`app-release.apk`** (firmado y reducido) y su **resumen SHA-256** (apartado 1 de este documento).
- **Memoria** del Bloque III: los tres documentos de grupo (`P3.1_datos_en_reposo.md`, `P3.2_datos_en_transito.md`, `P3.3_superficie_endurecimiento.md`), el documento de diseño en cinco apartados (`documento_diseno_seguridad.md`), la descripción de la aplicación (`descripcion_aplicacion.md`) y esta nota de puesta en marcha.
- La carpeta **`backend/`** tal como la usamos, que se entrega **siempre**: `servidor.py`, `servidor_fidelia.py`, `generar_certificado.sh`, `ca.pem`, `cert.pem`, `clave.pem`, `cert_reserva.pem`, `clave_reserva.pem`.

**No** se incluye la clave privada de la autoridad del laboratorio (`ca-clave.pem`), que no sale del grupo. Como `clave.pem` y `clave_reserva.pem` están en `.gitignore`, **no van en el repositorio**: se adjuntan aparte junto al APK y su hash, porque el auditor las necesita para arrancar el backend con TLS (si regenera los certificados, el anclaje de la app los rechazará; ver apartado 3 del documento de diseño).

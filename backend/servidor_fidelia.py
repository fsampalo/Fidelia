#!/usr/bin/env python3
"""
Backend de Fidelia (grupo C): amplía el backend común de la asignatura.

NO modifica servidor.py: lo importa, añade las rutas propias del dominio
(saldo de puntos, catálogo de recompensas, canje de códigos y tiques) y
SUSTITUYE la parte de autenticación y autorización del común, que tiene
debilidades intencionadas:

    - Token: aleatorio (secrets, 256 bits) y con caducidad, en lugar de
      base64(usuario:hora). Sólo valen los tokens emitidos aquí.
    - POST /api/login: misma respuesta (401) para usuario inexistente y para
      contraseña incorrecta, comparada en tiempo constante (sin enumeración).
    - GET /api/admin/usuarios: exige rol «administrador» (403 si no).
    - GET /api/elementos/{id}: sólo devuelve movimientos del propio usuario
      (404 si es ajeno, igual que si no existe).
    - POST /api/elementos: desactivado. Los movimientos sólo los crea el
      servidor al aceptar un tique; el cliente no puede escribirlos.

    python servidor_fidelia.py            # escucha en 0.0.0.0:8080
    PUERTO=9000 python servidor_fidelia.py

Admite el mismo modo TLS que el backend común (variables CERT y CLAVE), para
que sirva también en la práctica P3.2.

Rutas añadidas (todas exigen la cabecera Authorization: Bearer <token>):

    GET  /api/saldo       saldo de puntos del usuario
    GET  /api/catalogo    recompensas que se pueden canjear
    GET  /api/canjes      códigos canjeados por el usuario
    POST /api/canjes      canjea una recompensa: {"recompensa": <id>}
    POST /api/tiques      envía un tique leído en el móvil y suma el 5 % en puntos:
                          {"codigo", "cif", "fecha", "totalCentimos", "foto"(base64)}

El servidor es quien comprueba el saldo y quien genera el código: la
aplicación nunca puede fabricarse un código ni decidir cuántos puntos tiene.

ADVERTENCIA DOCENTE: las contraseñas siguen en claro en servidor.py y las
sesiones viven en memoria (al reiniciar hay que volver a entrar). No debe
usarse fuera del aula.
"""

import base64
import binascii
import datetime
import hashlib
import hmac
import json
import os
import re
import secrets
import ssl
import threading
import time
from http.server import ThreadingHTTPServer

import servidor as comun

# --- Datos del dominio (en memoria) --------------------------------------
SALDOS = {"ana": 1500, "luis": 800, "admin": 0}

CATALOGO = [
    {"id": 1, "descripcion": "Envío gratis en tu próxima compra", "puntos": 300},
    {"id": 2, "descripcion": "5 € de descuento", "puntos": 500},
    {"id": 3, "descripcion": "10 € de descuento", "puntos": 900},
]

CANJES = {usuario: [] for usuario in comun.USUARIOS}

# Historial de movimientos vacío POR AHORA: los elementos de ejemplo del
# backend común ("contraseña del router", "cuenta bancaria"...) no tienen nada
# que ver con Fidelia. Se vacían aquí, sin tocar servidor.py.
for _usuario in comun.ELEMENTOS:
    comun.ELEMENTOS[_usuario] = []

_lock = threading.Lock()

# --- Sesiones propias ------------------------------------------------------
# Sustituyen a comun.SESIONES, cuyo token es base64(usuario:hora): quien sepa
# un nombre de usuario y la hora aproximada de su acceso podía fabricarlo.
# Aquí el token es aleatorio y caduca. Viven en memoria: reiniciar el
# servidor cierra todas las sesiones.
DURACION_SESION_SEGUNDOS = 8 * 3600
SESIONES = {}            # token -> (usuario, caduca_en)
_lock_sesiones = threading.Lock()


def crear_sesion(usuario):
    token = secrets.token_urlsafe(32)
    with _lock_sesiones:
        ahora = time.time()
        # Limpieza de las caducadas para que el diccionario no crezca sin fin
        for t in [t for t, (_, caduca) in SESIONES.items() if caduca <= ahora]:
            del SESIONES[t]
        SESIONES[token] = (usuario, ahora + DURACION_SESION_SEGUNDOS)
    return token


def usuario_de_sesion(token):
    with _lock_sesiones:
        sesion = SESIONES.get(token)
        if sesion is None:
            return None
        usuario, caduca = sesion
        if caduca <= time.time():
            del SESIONES[token]
            return None
        return usuario


# Contraseña con la que se compara cuando el usuario no existe, para que la
# respuesta tarde lo mismo y no delate qué cuentas existen.
_CLAVE_FICTICIA = secrets.token_urlsafe(16)


def credenciales_validas(usuario, clave):
    datos = comun.USUARIOS.get(usuario)
    esperada = datos["clave"] if datos else _CLAVE_FICTICIA
    iguales = hmac.compare_digest(clave.encode("utf-8"), esperada.encode("utf-8"))
    return datos is not None and iguales


# --- Límite de intentos de acceso (V2) -----------------------------------
# El backend común no limita los intentos de /api/login: una contraseña se
# puede probar sin fin. Aquí se cuenta por dirección de origen y, tras varios
# fallos seguidos, se bloquea esa dirección durante un rato (respuesta 429).
# En memoria, como las sesiones: reiniciar el servidor limpia los contadores.
INTENTOS_MAXIMOS = 5
VENTANA_BLOQUEO_SEGUNDOS = 300          # 5 minutos
_fallos_acceso = {}                     # ip -> [marcas de tiempo de los fallos recientes]
_lock_acceso = threading.Lock()


def _acceso_bloqueado(ip):
    ahora = time.time()
    with _lock_acceso:
        recientes = [t for t in _fallos_acceso.get(ip, []) if ahora - t < VENTANA_BLOQUEO_SEGUNDOS]
        _fallos_acceso[ip] = recientes
        return len(recientes) >= INTENTOS_MAXIMOS


def _anotar_fallo_acceso(ip):
    with _lock_acceso:
        _fallos_acceso.setdefault(ip, []).append(time.time())


def _limpiar_fallos_acceso(ip):
    with _lock_acceso:
        _fallos_acceso.pop(ip, None)


# --- Tiques: puntos por compra -------------------------------------------
# Se devuelve un 5 % de lo pagado. 1 punto = 1 céntimo (500 pts = 5 €).
PORCENTAJE_PUNTOS = 5
# Límites contra el fraude. La app es quien lee el tique, así que el servidor NO
# puede comprobar que el total sea real: estos topes acotan el daño de una app
# manipulada (riesgo asumido, apartado 5 del documento de diseño).
TOTAL_MAXIMO_CENTIMOS = 20000        # 200 € por tique
TIQUES_MAXIMOS_POR_DIA = 3           # por usuario
ANTIGUEDAD_MAXIMA_DIAS = 90
FOTO_MAXIMA_BYTES = 1_500_000
# Comercios adheridos (CIF). Vacío = se acepta cualquier comercio.
COMERCIOS_ADHERIDOS = set()

DIRECTORIO = os.path.dirname(os.path.abspath(__file__))
FICHERO_ESTADO = os.path.join(DIRECTORIO, "estado_fidelia.json")
CARPETA_FOTOS = os.path.join(DIRECTORIO, "tiques_recibidos")

TIQUES = {usuario: [] for usuario in comun.USUARIOS}
TIQUES_USADOS = set()


# --- Estado persistente ----------------------------------------------------
# Saldos, canjes, tiques usados y movimientos se guardan JUNTOS en un único
# fichero. Si sólo se guardaran los tiques usados (como al principio), tras un
# reinicio el tique seguiría rechazándose como «ya usado» pero sus puntos y su
# movimiento habrían desaparecido. Juntos, o todo o nada.
# Para volver al estado inicial: borrar estado_fidelia.json y reiniciar.

def _guardar_estado():
    """Escritura atómica: fichero temporal y os.replace. Llamar con _lock tomado."""
    estado = {
        "saldos": SALDOS,
        "canjes": CANJES,
        "tiques": TIQUES,
        "usados": sorted(TIQUES_USADOS),
        "movimientos": comun.ELEMENTOS,
    }
    temporal = FICHERO_ESTADO + ".tmp"
    with open(temporal, "w", encoding="utf-8") as f:
        json.dump(estado, f, ensure_ascii=False)
    os.replace(temporal, FICHERO_ESTADO)


def _cargar_estado():
    try:
        with open(FICHERO_ESTADO, encoding="utf-8") as f:
            estado = json.load(f)
    except (OSError, ValueError):
        return
    SALDOS.update(estado.get("saldos", {}))
    CANJES.update(estado.get("canjes", {}))
    TIQUES.update(estado.get("tiques", {}))
    TIQUES_USADOS.update(estado.get("usados", []))
    for usuario, lista in estado.get("movimientos", {}).items():
        comun.ELEMENTOS[usuario] = lista
    # Que los identificadores nuevos no repitan ninguno de los guardados
    ids = [e["id"] for lista in comun.ELEMENTOS.values() for e in lista]
    if ids:
        comun._siguiente_id = max(comun._siguiente_id, max(ids) + 1)


_cargar_estado()


def huella_tique(codigo):
    """
    Huella que identifica un tique. Se calcula SOLO con el código de barras,
    normalizado, y no con el total ni con el CIF leídos: si dos fotos del mismo
    tique leyeran un total distinto, una huella que lo incluyera dejaría pasar
    el tique dos veces. Ante la duda, el error va hacia el lado seguro.
    """
    normalizado = re.sub(r"[^A-Z0-9]", "", codigo.upper())
    return hashlib.sha256(normalizado.encode()).hexdigest()


def validar_tique(cuerpo, hoy):
    """Devuelve (datos, None) si el tique es válido o (None, motivo) si no."""
    codigo = cuerpo.get("codigo")
    cif = cuerpo.get("cif") or ""
    fecha = cuerpo.get("fecha")
    total = cuerpo.get("totalCentimos")

    if not isinstance(codigo, str) or len(re.sub(r"[^A-Za-z0-9]", "", codigo)) < 8 or len(codigo) > 64:
        return None, "El tique no tiene un código de barras válido"
    if not isinstance(cif, str) or len(cif) > 16:
        return None, "CIF no válido"
    if COMERCIOS_ADHERIDOS and cif.upper() not in COMERCIOS_ADHERIDOS:
        return None, "Este comercio no está adherido a Fidelia"
    if not isinstance(total, int) or isinstance(total, bool) or total <= 0:
        return None, "Total no válido"
    if total > TOTAL_MAXIMO_CENTIMOS:
        return None, "El total supera el máximo admitido por tique"
    try:
        dia = datetime.date.fromisoformat(fecha)
    except (TypeError, ValueError):
        return None, "Fecha no válida"
    if dia > hoy:
        return None, "La fecha del tique es futura"
    if (hoy - dia).days > ANTIGUEDAD_MAXIMA_DIAS:
        return None, "El tique tiene más de %d días" % ANTIGUEDAD_MAXIMA_DIAS

    foto_b64 = cuerpo.get("foto")
    if not isinstance(foto_b64, str):
        return None, "Falta la foto del tique"
    try:
        foto = base64.b64decode(foto_b64, validate=True)
    except (ValueError, binascii.Error):
        return None, "Foto no válida"
    if len(foto) > FOTO_MAXIMA_BYTES or not foto.startswith(b"\xff\xd8"):
        return None, "Foto no válida"

    return {"codigo": codigo, "cif": cif.upper(), "fecha": dia.isoformat(),
            "total": total, "foto": foto}, None


def generar_codigo():
    """Código aleatorio de 12 caracteres, agrupado de 4 en 4 (p. ej. FID-8K2Q-M7XA-R4TD)."""
    alfabeto = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   # sin 0/O ni 1/I para evitar confusiones
    crudo = "".join(secrets.choice(alfabeto) for _ in range(12))
    return "FID-%s-%s-%s" % (crudo[0:4], crudo[4:8], crudo[8:12])


class ManejadorFidelia(comun.Manejador):
    server_version = "Fidelia/1.0"
    timeout = 15   # segundos maximos esperando a un cliente lento o mudo

    def _usuario_autenticado(self):
        """Sustituye la del común: sólo valen los tokens emitidos por crear_sesion."""
        cabecera = self.headers.get("Authorization", "")
        if not cabecera.startswith("Bearer "):
            return None
        return usuario_de_sesion(cabecera[7:].strip())

    def version_string(self):
        """Oculta la versión de Python del backend común (que la anuncia en la
        cabecera Server: delata el software y facilita el reconocimiento)."""
        return "Fidelia"

    def _responder(self, codigo, cuerpo):
        """Sustituye al del común para NO emitir `Access-Control-Allow-Origin: *`.
        La API la consume la app nativa (sin navegador), así que no necesita
        CORS; abrirlo a cualquier origen dejaría que una web llamara a la API
        desde el navegador del usuario."""
        datos = json.dumps(cuerpo, ensure_ascii=False).encode("utf-8")
        self.send_response(codigo)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(datos)))
        self.end_headers()
        self.wfile.write(datos)

    # Tope de tamaño para los cuerpos JSON pequeños (login, canje). El _cuerpo()
    # del común hace rfile.read(Content-Length) SIN límite: una petición con un
    # Content-Length enorme haría que el servidor reservara esa memoria por
    # conexión (un hilo por conexión) y agotara la RAM. La ruta de tiques ya lo
    # capa; aquí se capa todo lo demás.
    CUERPO_MAXIMO_BYTES = 64 * 1024

    def _cuerpo_pequeno(self):
        try:
            largo = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            largo = 0
        if largo > self.CUERPO_MAXIMO_BYTES:
            self.close_connection = True
            self._responder(413, {"error": "Petición demasiado grande"})
            return None
        return self._cuerpo()

    def _login(self):
        ip = self.client_address[0]
        if _acceso_bloqueado(ip):
            return self._responder(429, {"error": "Demasiados intentos. Inténtalo de nuevo en unos minutos."})
        cuerpo = self._cuerpo_pequeno()
        if cuerpo is None:
            return
        usuario = cuerpo.get("usuario") if isinstance(cuerpo, dict) else None
        clave = cuerpo.get("clave") if isinstance(cuerpo, dict) else None
        if not isinstance(usuario, str) or not isinstance(clave, str):
            _anotar_fallo_acceso(ip)
            return self._responder(401, {"error": "Usuario o contraseña incorrectos"})
        usuario = usuario.strip().lower()
        if not credenciales_validas(usuario, clave):
            # Mismo código y mismo mensaje exista o no el usuario
            _anotar_fallo_acceso(ip)
            return self._responder(401, {"error": "Usuario o contraseña incorrectos"})
        _limpiar_fallos_acceso(ip)      # acceso correcto: se reinicia el contador
        datos = comun.USUARIOS[usuario]
        return self._responder(200, {
            "token": crear_sesion(usuario),
            "usuario": usuario,
            "nombre": datos["nombre"],
            "rol": datos["rol"],
        })

    def do_GET(self):
        ruta = self.path.split("?")[0]

        if ruta == "/api/admin/usuarios":
            usuario = self._usuario_autenticado()
            if usuario is None:
                return self._responder(401, {"error": "Token ausente o no válido"})
            if comun.USUARIOS[usuario]["rol"] != "administrador":
                return self._responder(403, {"error": "Acceso restringido a administradores"})
            return super().do_GET()

        m = re.match(r"^/api/elementos/(\d+)$", ruta)
        if m:
            usuario = self._usuario_autenticado()
            if usuario is None:
                return self._responder(401, {"error": "Token ausente o no válido"})
            idn = int(m.group(1))
            # Sólo se busca entre los movimientos del propio usuario. Un
            # movimiento ajeno responde igual que uno inexistente, para no
            # revelar qué identificadores existen.
            for e in comun.ELEMENTOS.get(usuario, []):
                if e["id"] == idn:
                    return self._responder(200, e)
            return self._responder(404, {"error": "No encontrado"})

        if ruta in ("/api/saldo", "/api/catalogo", "/api/canjes"):
            usuario = self._usuario_autenticado()
            if usuario is None:
                return self._responder(401, {"error": "Token ausente o no válido"})

            if ruta == "/api/saldo":
                return self._responder(200, {"usuario": usuario, "puntos": SALDOS.get(usuario, 0)})
            if ruta == "/api/catalogo":
                return self._responder(200, {"recompensas": CATALOGO})
            return self._responder(200, {"canjes": CANJES.get(usuario, [])})

        return super().do_GET()

    def do_POST(self):
        ruta = self.path.split("?")[0]

        if ruta == "/api/login":
            return self._login()

        if ruta == "/api/elementos":
            # El historial de movimientos sólo lo escribe el servidor (tiques
            # aceptados). Permitir que el cliente cree movimientos dejaría
            # meter entradas falsas en el historial.
            return self._responder(404, {"error": "Ruta no encontrada", "ruta": ruta})

        if ruta == "/api/canjes":
            usuario = self._usuario_autenticado()
            if usuario is None:
                return self._responder(401, {"error": "Token ausente o no válido"})

            cuerpo = self._cuerpo_pequeno()
            if cuerpo is None:
                return
            recompensa = next((r for r in CATALOGO if r["id"] == cuerpo.get("recompensa")), None)
            if recompensa is None:
                return self._responder(400, {"error": "Recompensa no válida"})

            with _lock:
                if SALDOS.get(usuario, 0) < recompensa["puntos"]:
                    return self._responder(409, {"error": "Saldo insuficiente"})
                SALDOS[usuario] -= recompensa["puntos"]
                canje = {
                    "codigo": generar_codigo(),
                    "descripcion": recompensa["descripcion"],
                    "puntos": recompensa["puntos"],
                    "fecha": time.strftime("%Y-%m-%d"),
                }
                CANJES.setdefault(usuario, []).insert(0, canje)
                _guardar_estado()
            return self._responder(201, canje)

        if ruta == "/api/tiques":
            return self._recibir_tique()

        return super().do_POST()

    def _recibir_tique(self):
        usuario = self._usuario_autenticado()
        if usuario is None:
            return self._responder(401, {"error": "Token ausente o no válido"})

        # La foto va en base64 dentro del JSON: se limita el tamaño ANTES de leer
        try:
            largo = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            largo = 0
        if largo <= 0 or largo > FOTO_MAXIMA_BYTES * 4 // 3 + 4096:
            self.close_connection = True
            return self._responder(413, {"error": "Petición demasiado grande"})
        try:
            cuerpo = json.loads(self.rfile.read(largo).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            cuerpo = None
        if not isinstance(cuerpo, dict):
            return self._responder(400, {"error": "Cuerpo no válido"})

        hoy = datetime.date.today()
        datos, motivo = validar_tique(cuerpo, hoy)
        if datos is None:
            return self._responder(422, {"error": motivo})

        huella = huella_tique(datos["codigo"])
        puntos = datos["total"] * PORCENTAJE_PUNTOS // 100

        # Comprobar y apuntar dentro del mismo bloqueo: si dos peticiones con el
        # mismo tique llegan a la vez, sólo una puede pasar.
        with _lock:
            if huella in TIQUES_USADOS:
                return self._responder(409, {"error": "Este tique ya se ha usado"})
            de_hoy = [t for t in TIQUES.get(usuario, []) if t["recibido"] == hoy.isoformat()]
            if len(de_hoy) >= TIQUES_MAXIMOS_POR_DIA:
                return self._responder(429, {"error": "Has alcanzado el máximo de tiques por día"})

            TIQUES_USADOS.add(huella)
            SALDOS[usuario] = SALDOS.get(usuario, 0) + puntos
            registro = {
                "fecha": datos["fecha"],
                "cif": datos["cif"],
                "totalCentimos": datos["total"],
                "puntos": puntos,
                "recibido": hoy.isoformat(),
            }
            TIQUES.setdefault(usuario, []).insert(0, registro)
            saldo = SALDOS[usuario]

            # El tique aceptado aparece en el historial de movimientos del
            # usuario (GET /api/elementos). El identificador sale del mismo
            # contador que usa el backend común, para que no choque con nada.
            with comun._lock:
                identificador = comun._siguiente_id
                comun._siguiente_id += 1
                comun.ELEMENTOS.setdefault(usuario, []).insert(0, {
                    "id": identificador,
                    "titulo": "Tique de compra · +%d puntos" % puntos,
                    "contenido": "Total %d,%02d € · CIF %s · tique del %s" % (
                        datos["total"] // 100, datos["total"] % 100,
                        datos["cif"] or "desconocido", datos["fecha"]),
                    "fecha": hoy.isoformat(),
                })
                # Huella, puntos y movimiento se guardan a la vez
                _guardar_estado()

        # La foto se guarda como prueba, por si hay que revisar el tique a mano
        os.makedirs(CARPETA_FOTOS, exist_ok=True)
        with open(os.path.join(CARPETA_FOTOS, "%s.jpg" % huella[:32]), "wb") as f:
            f.write(datos["foto"])

        return self._responder(201, {"puntos": puntos, "saldo": saldo})


if __name__ == "__main__":
    servidor = ThreadingHTTPServer(("0.0.0.0", comun.PUERTO), ManejadorFidelia)

    if comun.CERT and comun.CLAVE:
        contexto = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        contexto.load_cert_chain(certfile=comun.CERT, keyfile=comun.CLAVE)
        contexto.minimum_version = ssl.TLSVersion.TLSv1_2
        # El saludo TLS se hace en el hilo de cada conexion, no en accept():
        # asi una conexion que no completa el saludo no bloquea al resto.
        servidor.socket = contexto.wrap_socket(
            servidor.socket, server_side=True, do_handshake_on_connect=False)
        esquema = "https"
    else:
        esquema = "http"

    print("Backend de Fidelia escuchando en %s://0.0.0.0:%d" % (esquema, comun.PUERTO))
    print("Amplía el backend común con /api/saldo, /api/catalogo, /api/canjes y /api/tiques.")
    print("Sesiones con token aleatorio (caducan en %d h); admin/usuarios sólo para administradores;"
          % (DURACION_SESION_SEGUNDOS // 3600))
    print("cada usuario sólo ve sus propios movimientos.")
    if esquema == "http":
        print("MODO SIN CIFRAR: es el punto de partida de la práctica P3.2.")
    else:
        print("MODO TLS: certificado %s" % comun.CERT)
    print("Desde el emulador de Android, la dirección del anfitrión es 10.0.2.2")
    print("Usuarios de prueba: ana / luis / admin  ·  contraseña: Practica2024 (admin: Administrador)")
    servidor.serve_forever()

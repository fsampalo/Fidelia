#!/usr/bin/env python3
"""
Backend de Fidelia (grupo C): amplía el backend común de la asignatura.

NO modifica servidor.py: lo importa y añade las rutas propias del dominio
(saldo de puntos, catálogo de recompensas y canje de códigos). Todas las rutas
del backend común siguen funcionando igual, con los mismos usuarios, datos y
debilidades intencionadas.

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

ADVERTENCIA DOCENTE: igual que el backend común, sirve por HTTP sin cifrar y
guarda todo en memoria. No debe usarse fuera del aula.
"""

import base64
import binascii
import datetime
import hashlib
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
# que ver con Fidelia. Se vacían aquí, sin tocar servidor.py. Las rutas
# /api/elementos siguen existiendo igual (y con su mismo fallo de autorización).
for _usuario in comun.ELEMENTOS:
    comun.ELEMENTOS[_usuario] = []

_lock = threading.Lock()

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

    def do_GET(self):
        ruta = self.path.split("?")[0]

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

        if ruta == "/api/canjes":
            usuario = self._usuario_autenticado()
            if usuario is None:
                return self._responder(401, {"error": "Token ausente o no válido"})

            cuerpo = self._cuerpo()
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
    if esquema == "http":
        print("MODO SIN CIFRAR: es el punto de partida de la práctica P3.2.")
    else:
        print("MODO TLS: certificado %s" % comun.CERT)
    print("Desde el emulador de Android, la dirección del anfitrión es 10.0.2.2")
    print("Usuarios de prueba: ana / luis / admin  ·  contraseña: Practica2024 (admin: Administrador)")
    servidor.serve_forever()

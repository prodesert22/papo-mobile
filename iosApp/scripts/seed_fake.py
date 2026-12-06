"""Semeia o backend falso (tools/dev/fake_papo.py com FAKE_PERMISSIONS=demo) para o teste de interface do iOS: `bia`, um
usuário inventado do cenário, manda no canal `papo` uma mensagem com uma imagem, que a conversa tem de mostrar.
Uso: python3 -I iosApp/scripts/seed_fake.py http://127.0.0.1:8099
"""

import http.cookiejar
import json
import struct
import sys
import time
import urllib.request
import uuid
import zlib


def png(width, height, rgb):
    """Um PNG de uma cor só, sem biblioteca."""

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    row = b"\x00" + bytes(rgb) * width
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(row * height))
        + chunk(b"IEND", b"")
    )


def main(base):
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))

    def call(method, path, body=None, headers=None):
        request = urllib.request.Request(base + path, data=body, method=method, headers=headers or {})
        with opener.open(request, timeout=30) as response:
            text = response.read().decode()
            return json.loads(text) if text else None

    for _ in range(60):
        try:
            call("GET", "/server")
            break
        except OSError:
            time.sleep(1)
    call("POST", "/auth/login", json.dumps({"username": "bia", "password": "Senha@456"}).encode(), {"Content-Type": "application/json"})
    channels = call("GET", "/channels")["channels"]
    papo = next(c for c in channels if c["name"] == "papo")

    boundary = uuid.uuid4().hex
    parts = [
        f'--{boundary}\r\nContent-Disposition: form-data; name="channel_id"\r\n\r\n{papo["id"]}\r\n'.encode(),
        f'--{boundary}\r\nContent-Disposition: form-data; name="content"\r\n\r\nFoto do **mural** novo\r\n'.encode(),
        f'--{boundary}\r\nContent-Disposition: form-data; name="attachments"; filename="mural.png"\r\nContent-Type: image/png\r\n\r\n'.encode()
        + png(320, 200, (0xFF, 0xB2, 0x38))
        + b"\r\n",
        f"--{boundary}--\r\n".encode(),
    ]
    call("POST", "/messages", b"".join(parts), {"Content-Type": f"multipart/form-data; boundary={boundary}"})
    print("semeado:", papo["id"])


if __name__ == "__main__":
    main(sys.argv[1].rstrip("/"))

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
from pathlib import Path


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

    def send(content, name, mime, data):
        boundary = uuid.uuid4().hex
        parts = [
            f'--{boundary}\r\nContent-Disposition: form-data; name="channel_id"\r\n\r\n{papo["id"]}\r\n'.encode(),
            f'--{boundary}\r\nContent-Disposition: form-data; name="content"\r\n\r\n{content}\r\n'.encode(),
            f'--{boundary}\r\nContent-Disposition: form-data; name="attachments"; filename="{name}"\r\nContent-Type: {mime}\r\n\r\n'.encode()
            + data
            + b"\r\n",
            f"--{boundary}--\r\n".encode(),
        ]
        call("POST", "/messages", b"".join(parts), {"Content-Type": f"multipart/form-data; boundary={boundary}"})

    fixtures = Path(__file__).resolve().parent / "fixtures"
    # Um vídeo e uma gravação de voz em Opus/WebM, como o web e o Android gravam; a imagem fica por último, na vista.
    send("Vídeo do passeio", "video_teste.mp4", "video/mp4", (fixtures / "video_teste.mp4").read_bytes())
    send("Recado de voz", "audio_teste.webm", "audio/webm", (fixtures / "audio_teste.webm").read_bytes())
    send("Foto do **mural** novo", "mural.png", "image/png", png(320, 200, (0xFF, 0xB2, 0x38)))
    print("semeado:", papo["id"])


if __name__ == "__main__":
    main(sys.argv[1].rstrip("/"))

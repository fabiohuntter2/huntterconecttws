"""Implementacao independente do Protocolo HUNTTER v0 (docs/PROTOCOLO_HUNTTER_v0.md).

Gera core/src/test/resources/vetores-v0.txt. O teste em Kotlin compara com este arquivo:
duas implementacoes escritas separadamente precisam produzir os mesmos bytes.
Uso: pip install cryptography && python tools/vetores_v0.py > core/src/test/resources/vetores-v0.txt
"""
import hashlib, hmac, struct
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey
from cryptography.hazmat.primitives.ciphers.aead import ChaCha20Poly1305
from cryptography.hazmat.primitives.kdf.hkdf import HKDF


def sha(*parts):
    return hashlib.sha256(b"".join(parts)).digest()


def hkdf(ikm, salt, info, n):
    return HKDF(hashes.SHA256(), n, salt, info).derive(ikm)


def pub(key):
    return key.public_key().public_bytes_raw()


def name(text):
    b = text.encode()
    return bytes([len(b)]) + b


idc, idn = (Ed25519PrivateKey.from_private_bytes(bytes([v]) * 32) for v in (1, 2))
ec, en = (X25519PrivateKey.from_private_bytes(bytes([v]) * 32) for v in (3, 4))
nc, nn = b"\x05" * 16, b"\x06" * 16
dc, dn = sha(pub(idc))[:16], sha(pub(idn))[:16]
shared = ec.exchange(en.public_key())

# Secao 6: pareamento
commit = sha(b"HUNTTER v0 commit", nc, pub(idc), pub(ec))
request = pub(idc) + pub(ec) + commit + name("App")
response = pub(idn) + pub(en) + nn + name("Link")
transcript = sha(sha(request), sha(response), nc)
okm = hkdf(shared, transcript, b"HUNTTER v0 pair", 72)
print("%06d" % (struct.unpack("<Q", okm[:8])[0] % 1_000_000))
print(hmac.new(okm[8:40], transcript, "sha256").hexdigest())
print(hmac.new(okm[40:72], transcript, "sha256").hexdigest())

# Secao 7: sessao
init = dc + pub(ec) + nc + idc.sign(b"HUNTTER v0 session init" + dc + pub(ec) + nc + dn)
accept = pub(en) + nn + idn.sign(b"HUNTTER v0 session accept" + sha(init) + pub(en) + nn + dn)
okm = hkdf(shared, nc + nn, b"HUNTTER v0 session" + sha(init, accept), 64)
print(okm[:32].hex())
print(okm[32:].hex())

# Quadro COMMAND SET_LED(id 7, ligado), contador 0
plain = struct.pack("<HHB", 7, 0x10, 1)
counter = struct.pack("<Q", 0)
header = struct.pack("<BBH", 0, 0x20, len(plain) + 8)
print((header + counter + ChaCha20Poly1305(okm[:32]).encrypt(b"\0" * 4 + counter, plain, header + counter)).hex())

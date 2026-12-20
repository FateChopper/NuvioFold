#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Sign one Android apksig v2 request for a reviewed Nuvio Fold build, offline."""
from base64 import b64decode, b64encode
from pathlib import Path
from struct import unpack_from
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding
from cryptography.hazmat.primitives.serialization import pkcs12

ROOT = Path(__file__).resolve().parents[1]
CERT = ROOT / 'android/fold-release.pem'


def field(data):
    if len(data) < 4:
        raise ValueError('Missing field')
    length, = unpack_from('<I', data)
    if length > len(data) - 4:
        raise ValueError('Truncated APK signature request')
    return data[4:4+length], data[4+length:]


def validate(message, cert):
    digests, rest = field(message)
    certs, rest = field(rest)
    attributes, rest = field(rest)
    # Android apksig emits one optional empty reserved field.
    if attributes or rest not in (b'', bytes(4)):
        raise ValueError('Unexpected APK v2 attributes')
    record, tail = field(digests)
    if tail or record[:4] != bytes.fromhex('03010000'):
        raise ValueError('Expected the APK v2 RSA/SHA-256 algorithm')
    digest, tail = field(record[4:])
    if tail or len(digest) != 32:
        raise ValueError('Expected one Android APK content digest')
    leaf, tail = field(certs)
    if tail or leaf != cert.public_bytes(serialization.Encoding.DER):
        raise ValueError('Wrong app signing certificate')
    return digest


def sign(message, folder):
    public = x509.load_pem_x509_certificate(CERT.read_bytes())
    validate(message, public)
    if folder.stat().st_mode & 0o077:
        raise PermissionError('Use an owner-only signing directory')
    key, cert, _ = pkcs12.load_key_and_certificates(
        (folder / 'fold-release.p12').read_bytes(), (folder / 'keystore.pass').read_bytes().strip())
    if cert != public:
        raise ValueError('Keystore does not match the published certificate')
    signature = key.sign(message, padding.PKCS1v15(), hashes.SHA256())
    public.public_key().verify(signature, message, padding.PKCS1v15(), hashes.SHA256())
    return signature


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('Supply the private signing directory. Pipe the reviewed request on stdin.')
    request = b64decode(sys.stdin.read(8192).strip(), validate=True)
    print(b64encode(sign(request, Path(sys.argv[1]))).decode('ascii'))

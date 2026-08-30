"""Protocolo de transporte do Omin USB Mirror.

O Android envia tudo em network byte order:

    header: 4s magic, I version, I width, I height, I fps, I bitrate
    frame:  I payload_length, Q pts_us, I flags, payload bytes

O receptor remove o envelope e encaminha apenas os bytes H.264 ao ffplay.
"""

from __future__ import annotations

import socket
import struct
from dataclasses import dataclass

MAGIC = b"OMN1"
HEADER = struct.Struct("!4sIIIII")
FRAME_HEADER = struct.Struct("!IQI")
MAX_FRAME_SIZE = 32 * 1024 * 1024


class ProtocolError(RuntimeError):
    """Indica que o stream não segue o protocolo esperado."""


@dataclass(frozen=True)
class StreamHeader:
    version: int
    width: int
    height: int
    frame_rate: int
    bit_rate: int


def read_exact(stream: socket.socket, size: int) -> bytes:
    chunks: list[bytes] = []
    remaining = size
    while remaining:
        chunk = stream.recv(remaining)
        if not chunk:
            raise EOFError("conexão encerrada pelo dispositivo")
        chunks.append(chunk)
        remaining -= len(chunk)
    return b"".join(chunks)


def read_header(stream: socket.socket) -> StreamHeader:
    magic, version, width, height, frame_rate, bit_rate = HEADER.unpack(
        read_exact(stream, HEADER.size)
    )
    if magic != MAGIC:
        raise ProtocolError(f"magic inválido: {magic!r}")
    if version != 1:
        raise ProtocolError(f"versão não suportada: {version}")
    if not 2 <= width <= 16_384 or not 2 <= height <= 16_384:
        raise ProtocolError(f"dimensões inválidas: {width}x{height}")
    if not 1 <= frame_rate <= 240:
        raise ProtocolError(f"frame rate inválido: {frame_rate}")
    return StreamHeader(version, width, height, frame_rate, bit_rate)


def iter_frames(stream: socket.socket):
    while True:
        raw_header = read_exact(stream, FRAME_HEADER.size)
        payload_size, pts_us, flags = FRAME_HEADER.unpack(raw_header)
        if payload_size <= 0 or payload_size > MAX_FRAME_SIZE:
            raise ProtocolError(f"tamanho de frame inválido: {payload_size}")
        payload = read_exact(stream, payload_size)
        yield pts_us, flags, payload

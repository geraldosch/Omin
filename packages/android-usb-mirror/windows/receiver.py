"""Receptor Windows do Omin USB Mirror.

Uso normal:
    python receiver.py

O processo usa somente ADB para encaminhar a porta TCP do aparelho para o
localhost. O vídeo é entregue ao ffplay como H.264 bruto, sem reencodificação.
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
import time
from protocol import ProtocolError, iter_frames, read_header

DEFAULT_PORT = 27183


def executable(value: str | None, fallback: str) -> str:
    if value:
        return value
    located = shutil.which(fallback)
    if located:
        return located
    return fallback


def run_capture(command: list[str]) -> subprocess.CompletedProcess[str]:
    return subprocess.run(command, check=False, capture_output=True, text=True)


def list_devices(adb: str) -> list[tuple[str, str]]:
    result = run_capture([adb, "devices"])
    if result.returncode != 0:
        detail = (result.stderr or result.stdout).strip()
        raise RuntimeError(f"não foi possível executar ADB: {detail}")
    devices: list[tuple[str, str]] = []
    for line in result.stdout.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2:
            devices.append((parts[0], parts[1]))
    return devices


def choose_device(
    adb: str, requested_serial: str | None, timeout_seconds: float = 120.0
) -> str:
    deadline = time.monotonic() + timeout_seconds
    last_status: str | None = None
    while time.monotonic() < deadline:
        devices = list_devices(adb)
        states = {serial: state for serial, state in devices}

        if requested_serial:
            if states.get(requested_serial) == "device":
                return requested_serial
            state = states.get(requested_serial, "ausente")
            status = f"{requested_serial}:{state}"
            if status != last_status:
                print(
                    f"Aguardando o aparelho {requested_serial} ficar pronto "
                    f"(estado atual: {state})..."
                )
                last_status = status
            time.sleep(1)
            continue

        ready = [serial for serial, state in devices if state == "device"]
        if len(ready) == 1:
            return ready[0]
        if len(ready) > 1:
            raise RuntimeError(
                "há mais de um aparelho conectado; execute com --serial "
                + ", ".join(ready)
            )

        unauthorized = [serial for serial, state in devices if state == "unauthorized"]
        if unauthorized:
            status = "unauthorized:" + ",".join(unauthorized)
            if status != last_status:
                print(
                    "Aguardando autorização RSA no celular. Desbloqueie o aparelho "
                    "e toque em Permitir."
                )
                last_status = status
        else:
            status = "none"
            if status != last_status:
                print(
                    "Aguardando aparelho: ative a Depuração USB e conecte um cabo "
                    "de dados..."
                )
                last_status = status
        time.sleep(1)

    raise RuntimeError(
        "tempo esgotado aguardando o ADB. Verifique a Depuração USB, o cabo e a "
        "autorização RSA no celular."
    )


def forward_port(adb: str, serial: str, port: int) -> None:
    result = run_capture(
        [adb, "-s", serial, "forward", f"tcp:{port}", f"tcp:{port}"]
    )
    if result.returncode != 0:
        detail = (result.stderr or result.stdout).strip()
        raise RuntimeError(f"falha ao criar túnel ADB: {detail}")


def remove_forward(adb: str, serial: str, port: int) -> None:
    run_capture([adb, "-s", serial, "forward", "--remove", f"tcp:{port}"])


def start_player(ffplay: str) -> subprocess.Popen:
    command = [
        ffplay,
        "-hide_banner",
        "-loglevel",
        "warning",
        "-window_title",
        "Omin USB Mirror",
        "-f",
        "h264",
        "-fflags",
        "nobuffer",
        "-flags",
        "low_delay",
        "-framedrop",
        "-sync",
        "ext",
        "-an",
        "-sn",
        "-i",
        "pipe:0",
    ]
    startupinfo = None
    creationflags = 0
    if os.name == "nt":
        startupinfo = subprocess.STARTUPINFO()
        startupinfo.dwFlags |= subprocess.STARTF_USESHOWWINDOW
        creationflags = subprocess.CREATE_NEW_PROCESS_GROUP
    return subprocess.Popen(
        command,
        stdin=subprocess.PIPE,
        stdout=subprocess.DEVNULL,
        stderr=None,
        startupinfo=startupinfo,
        creationflags=creationflags,
        bufsize=0,
    )


def connect_with_retry(port: int, timeout_seconds: float = 120.0):
    import socket

    deadline = time.monotonic() + timeout_seconds
    last_error: BaseException | None = None
    while time.monotonic() < deadline:
        connection = None
        try:
            connection = socket.create_connection(("127.0.0.1", port), timeout=2)
            connection.settimeout(2)
            header = read_header(connection)
            connection.settimeout(None)
            return connection, header
        except (OSError, EOFError, ProtocolError) as error:
            last_error = error
            if connection is not None:
                connection.close()
            time.sleep(0.25)
    raise RuntimeError(
        "o serviço de captura não abriu o fluxo no celular. "
        "Toque em Iniciar captura e autorize a projeção da tela."
    ) from last_error


def stream_to_player(connection, header, ffplay: str) -> None:
    print(
        f"Fluxo recebido: {header.width}x{header.height} @ {header.frame_rate} fps "
        f"({header.bit_rate // 1_000_000} Mbps)"
    )
    player = start_player(ffplay)

    assert player.stdin is not None
    try:
        for _pts_us, _flags, payload in iter_frames(connection):
            if player.poll() is not None:
                raise RuntimeError("o ffplay foi encerrado antes do fim da sessão")
            try:
                player.stdin.write(payload)
                player.stdin.flush()
            except (BrokenPipeError, OSError) as error:
                raise RuntimeError("a janela de vídeo foi fechada") from error
    finally:
        try:
            player.stdin.close()
        except OSError:
            pass
        try:
            player.wait(timeout=3)
        except subprocess.TimeoutExpired:
            player.terminate()
            player.wait(timeout=3)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Receptor USB do Omin USB Mirror")
    parser.add_argument("--adb", help="caminho para adb.exe")
    parser.add_argument("--ffplay", help="caminho para ffplay.exe")
    parser.add_argument("--serial", help="serial do aparelho quando houver mais de um")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    adb = executable(args.adb, "adb")
    ffplay = executable(args.ffplay, "ffplay")
    serial: str | None = None
    try:
        serial = choose_device(adb, args.serial)
        print(f"Aparelho autorizado: {serial}")
        forward_port(adb, serial, args.port)
        print("Túnel USB ativo. Inicie a captura no celular; Ctrl+C encerra a sessão.")
        connection, header = connect_with_retry(args.port)
        with connection:
            stream_to_player(connection, header, ffplay)
        return 0
    except KeyboardInterrupt:
        print("\nSessão encerrada pelo usuário.")
        return 0
    except (OSError, EOFError, ProtocolError, RuntimeError) as error:
        print(f"Erro: {error}", file=sys.stderr)
        return 1
    finally:
        if serial:
            remove_forward(adb, serial, args.port)


if __name__ == "__main__":
    raise SystemExit(main())

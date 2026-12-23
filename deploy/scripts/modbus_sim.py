#!/usr/bin/env python3
"""
Zero-dependency Modbus TCP simulator for testing the Industrial Data Platform.
Listens on 127.0.0.1:5020 and serves dynamic holding/input registers and coils
matching %MW20500..20700 and %MX20000..21100 (iecMxAsHoldingBit=true).
"""

from __future__ import annotations

import argparse
import math
import socket
import struct
import threading
import time


def compute_register(addr: int, now: float) -> int:
    # Analog area (%MW20500 ~ %MW20750): smooth waves for realistic live charts
    if 20500 <= addr <= 20750:
        phase = (addr - 20500) * 0.37
        wave = math.sin(now * 0.45 + phase)
        base = 3500 + (addr % 7) * 450
        val = int(base + wave * 1800)
        return max(0, min(65535, val))

    # Status / Fault / IO / Comm bit-packed words (%MX20000 ~ %MX21100)
    if 20000 <= addr <= 21100:
        tick = int(now // 3)
        # Keep fault area (20000..20099) mostly 0 with occasional bit toggles
        if 20000 <= addr < 20100:
            return 0x0002 if (tick % 5 == 0 and addr == 20000) else 0x0000
        # Status / IO / Comm words: steady active bits + slow toggling bits
        steady = 0b0000_0000_0010_0101
        toggling = 1 << ((tick + addr) % 8)
        return steady ^ toggling

    # Default fallback for any other register
    return int((math.sin(now * 0.3 + addr) + 1.0) * 500) & 0xFFFF


def handle_client(conn: socket.socket, addr: tuple[str, int]) -> None:
    req_count = 0
    print(f"Client connected: {addr}", flush=True)
    conn.settimeout(30.0)
    try:
        while True:
            header = recv_exact(conn, 7)
            if not header:
                if req_count == 0:
                    print("  EOF before header", flush=True)
                break
            tx_id, proto_id, length, unit_id = struct.unpack(">HHHB", header)
            if req_count < 5:
                print(f"  HDR tx={tx_id} proto={proto_id} len={length} unit={unit_id}", flush=True)
            if proto_id != 0 or length < 2 or length > 260:
                break
            pdu = recv_exact(conn, length - 1)
            if not pdu:
                break

            func = pdu[0]
            now = time.time()
            if req_count < 10:
                print(f"  REQ #{req_count} func=0x{func:02x} pdu={pdu.hex()}", flush=True)
                req_count += 1

            if func in (0x03, 0x04) and len(pdu) >= 5:
                start_addr, qty = struct.unpack(">HH", pdu[1:5])
                qty = max(1, min(qty, 125))
                regs = [compute_register(start_addr + i, now) for i in range(qty)]
                payload = struct.pack(f">BB{qty}H", func, qty * 2, *regs)
            elif func in (0x01, 0x02) and len(pdu) >= 5:
                start_addr, qty = struct.unpack(">HH", pdu[1:5])
                qty = max(1, min(qty, 2000))
                byte_count = (qty + 7) // 8
                buf = bytearray(byte_count)
                tick = int(now // 3)
                for i in range(qty):
                    if ((start_addr + i + tick) % 5) == 0:
                        buf[i // 8] |= 1 << (i % 8)
                payload = struct.pack(">BB", func, byte_count) + bytes(buf)
            else:
                payload = struct.pack(">BB", func | 0x80, 0x01)

            mbap = struct.pack(">HHHB", tx_id, 0, len(payload) + 1, unit_id)
            conn.sendall(mbap + payload)
    except (ConnectionResetError, BrokenPipeError, OSError):
        pass
    finally:
        conn.close()


def recv_exact(conn: socket.socket, n: int) -> bytes | None:
    chunks = bytearray()
    while len(chunks) < n:
        part = conn.recv(n - len(chunks))
        if not part:
            return None
        chunks.extend(part)
    return bytes(chunks)


def main() -> None:
    parser = argparse.ArgumentParser(description="Lightweight Modbus TCP simulator.")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=5020)
    args = parser.parse_args()

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((args.host, args.port))
    srv.listen(32)
    print(f"Modbus TCP simulator listening on {args.host}:{args.port}", flush=True)

    while True:
        conn, client_addr = srv.accept()
        t = threading.Thread(target=handle_client, args=(conn, client_addr), daemon=True)
        t.start()


if __name__ == "__main__":
    main()
